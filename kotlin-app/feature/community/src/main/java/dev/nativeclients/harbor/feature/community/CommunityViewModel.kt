package dev.nativeclients.harbor.feature.community

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.nativeclients.harbor.core.model.ApiException
import dev.nativeclients.harbor.core.model.CommunityComment
import dev.nativeclients.harbor.core.model.CommunityFilter
import dev.nativeclients.harbor.core.model.CommunityFlag
import dev.nativeclients.harbor.core.model.CommunityImage
import dev.nativeclients.harbor.core.model.CommunityPage
import dev.nativeclients.harbor.core.model.CommunityPost
import dev.nativeclients.harbor.core.model.CommunityStore
import dev.nativeclients.harbor.core.model.RoadshowVideo
import dev.nativeclients.harbor.core.model.SessionState
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class CommunityTab { FEED, VIDEO }

internal data class FeedPage<T>(
    val items: List<T> = emptyList(),
    val nextCursor: String? = null,
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val failed: Boolean = false,
) {
    fun accept(page: CommunityPage<T>, id: (T) -> String) = FeedPage(
        items = (items + page.items).distinctBy(id),
        nextCursor = page.nextCursor?.takeUnless { it == nextCursor },
        loaded = true,
    )
}

internal sealed interface CommunityDialog {
    data class ComposePost(val text: String = "", val requestId: String = UUID.randomUUID().toString()) : CommunityDialog
    data class Comments(
        val postId: String,
        val items: List<CommunityComment>? = null,
        val failed: Boolean = false,
        val text: String = "",
        val requestId: String = UUID.randomUUID().toString(),
    ) : CommunityDialog
}

internal data class CommunityUiState(
    val tab: CommunityTab,
    val filter: CommunityFilter,
    val posts: FeedPage<CommunityPost> = FeedPage(),
    val videos: FeedPage<RoadshowVideo> = FeedPage(),
    val dialog: CommunityDialog? = null,
    val writing: Boolean = false,
)

internal sealed interface CommunityAction {
    data class Visible(val value: Boolean) : CommunityAction
    data class SelectTab(val tab: CommunityTab) : CommunityAction
    data class SelectFilter(val filter: CommunityFilter) : CommunityAction
    data object LoadPage : CommunityAction
    data object OpenComposer : CommunityAction
    data class OpenComments(val postId: String) : CommunityAction
    data class ChangeDraft(val text: String) : CommunityAction
    data object SubmitDraft : CommunityAction
    data object DismissDialog : CommunityAction
    data class ChangeFlag(val flag: CommunityFlag, val id: String, val enabled: Boolean) : CommunityAction
    data class OpenInstrument(val id: String) : CommunityAction
    data class OpenImage(val images: List<CommunityImage>, val index: Int) : CommunityAction
    data class CopyShare(val url: String) : CommunityAction
}

internal sealed interface CommunityEffect {
    data class Login(val retry: CommunityAction) : CommunityEffect
    data class Instrument(val id: String) : CommunityEffect
    data class Preview(val images: List<CommunityImage>, val index: Int) : CommunityEffect
    data class Copy(val url: String) : CommunityEffect
    data class Message(val text: String) : CommunityEffect
}

internal data class PlaybackMark(val id: String, val position: Long = 0, val paused: Boolean = false)

internal class CommunityViewModel(
    private val store: CommunityStore,
    private val sessions: StateFlow<SessionState>,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val mutable = MutableStateFlow(
        CommunityUiState(
            tab = saved.get<String>("tab")?.let(CommunityTab::valueOf) ?: CommunityTab.FEED,
            filter = saved.get<String>("filter")?.let(CommunityFilter::valueOf) ?: CommunityFilter.RECOMMEND,
        ),
    )
    val state = mutable.asStateFlow()
    private val effectsChannel = Channel<CommunityEffect>(Channel.BUFFERED)
    val effects = effectsChannel.receiveAsFlow()
    private var visible = false
    private var sessionId = currentSession()
    private var postLoad: Job? = null
    private var videoLoad: Job? = null
    private var commentLoad: Job? = null
    private var write: Job? = null

    var postAnchor: Int
        get() = saved["postAnchor"] ?: 0
        set(value) { saved["postAnchor"] = value }
    var postOffset: Int
        get() = saved["postOffset"] ?: 0
        set(value) { saved["postOffset"] = value }

    var playbackMark: PlaybackMark?
        get() {
            val id = saved.get<String>("videoId") ?: return null
            return PlaybackMark(id, saved["position"] ?: 0L, saved["paused"] ?: false)
        }
        set(value) {
            saved["videoId"] = value?.id
            saved["position"] = value?.position
            saved["paused"] = value?.paused
        }

    init {
        viewModelScope.launch { sessions.collect { syncSession() } }
    }

    fun dispatch(action: CommunityAction) {
        syncSession()
        when (action) {
            is CommunityAction.Visible -> {
                visible = action.value
                if (visible) ensureLoaded()
            }
            is CommunityAction.SelectTab -> {
                saved["tab"] = action.tab.name
                mutable.update { it.copy(tab = action.tab) }
                ensureLoaded()
            }
            is CommunityAction.SelectFilter -> {
                if (action.filter == state.value.filter) return
                postLoad?.cancel()
                saved["filter"] = action.filter.name
                postAnchor = 0
                postOffset = 0
                mutable.update { it.copy(filter = action.filter, posts = FeedPage()) }
                ensureLoaded()
            }
            CommunityAction.LoadPage -> if (state.value.tab == CommunityTab.FEED) loadPosts() else loadVideos()
            CommunityAction.OpenComposer -> authorized(action) {
                mutable.update { it.copy(dialog = CommunityDialog.ComposePost()) }
            }
            is CommunityAction.OpenComments -> loadComments(action.postId)
            is CommunityAction.ChangeDraft -> changeDraft(action.text)
            CommunityAction.SubmitDraft -> authorized(action, ::submitDraft)
            CommunityAction.DismissDialog -> {
                commentLoad?.cancel()
                mutable.update { it.copy(dialog = null) }
            }
            is CommunityAction.ChangeFlag -> authorized(action) { id -> changeFlag(action, id) }
            is CommunityAction.OpenInstrument -> emit(CommunityEffect.Instrument(action.id))
            is CommunityAction.OpenImage -> {
                if (action.images.isNotEmpty()) {
                    emit(CommunityEffect.Preview(action.images, action.index.coerceIn(action.images.indices)))
                }
            }
            is CommunityAction.CopyShare -> emit(CommunityEffect.Copy(action.url))
        }
    }

    private fun currentSession() = (sessions.value as? SessionState.Authenticated)?.sessionId

    private fun syncSession() {
        val newSession = currentSession()
        if (sessionId == newSession) return
        val retainedComment = (state.value.dialog as? CommunityDialog.Comments)?.takeIf { sessionId == null }
        sessionId = newSession
        postLoad?.cancel()
        videoLoad?.cancel()
        commentLoad?.cancel()
        write?.cancel()
        mutable.update { it.copy(posts = FeedPage(), videos = FeedPage(), dialog = retainedComment, writing = false) }
        ensureLoaded()
    }

    private fun ensureLoaded() {
        if (!visible) return
        val current = state.value
        when (current.tab) {
            CommunityTab.FEED -> if (!current.posts.loaded && !current.posts.failed) loadPosts()
            CommunityTab.VIDEO -> if (!current.videos.loaded && !current.videos.failed) loadVideos()
        }
    }

    private fun loadPosts() {
        val current = state.value
        val page = current.posts
        if (!visible || page.loading || current.writing || page.loaded && page.nextCursor == null) return
        val session = sessionId
        mutable.update { it.copy(posts = page.copy(loading = true, failed = false)) }
        postLoad = viewModelScope.launch {
            try {
                val loaded = store.posts(current.filter, page.nextCursor, session)
                if (currentSession() == session && state.value.filter == current.filter) {
                    mutable.update { it.copy(posts = page.accept(loaded, CommunityPost::id)) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.update { it.copy(posts = page.copy(failed = true)) }
            }
        }
    }

    private fun loadVideos() {
        val current = state.value
        val page = current.videos
        if (!visible || page.loading || current.writing || page.loaded && page.nextCursor == null) return
        val session = sessionId
        mutable.update { it.copy(videos = page.copy(loading = true, failed = false)) }
        videoLoad = viewModelScope.launch {
            try {
                val loaded = store.videos(page.nextCursor, session)
                if (currentSession() == session) {
                    mutable.update { it.copy(videos = page.accept(loaded, RoadshowVideo::id)) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.update { it.copy(videos = page.copy(failed = true)) }
            }
        }
    }

    private fun loadComments(postId: String) {
        commentLoad?.cancel()
        val existing = (state.value.dialog as? CommunityDialog.Comments)?.takeIf { it.postId == postId }
        mutable.update { it.copy(dialog = existing?.copy(failed = false) ?: CommunityDialog.Comments(postId)) }
        commentLoad = viewModelScope.launch {
            try {
                val comments = store.comments(postId)
                updateComments(postId) { it.copy(items = comments) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                updateComments(postId) { it.copy(failed = true) }
            }
        }
    }

    private fun updateComments(postId: String, transform: (CommunityDialog.Comments) -> CommunityDialog.Comments) {
        mutable.update { current ->
            val dialog = current.dialog as? CommunityDialog.Comments
            if (dialog?.postId == postId) current.copy(dialog = transform(dialog)) else current
        }
    }

    private fun changeDraft(text: String) {
        if (state.value.writing) return
        mutable.update { current ->
            val dialog = when (val draft = current.dialog) {
                is CommunityDialog.ComposePost -> if (draft.text == text) draft else CommunityDialog.ComposePost(text)
                is CommunityDialog.Comments -> if (draft.text == text) draft else draft.copy(text = text, requestId = UUID.randomUUID().toString())
                null -> null
            }
            current.copy(dialog = dialog)
        }
    }

    private fun submitDraft(session: Long) {
        when (val dialog = state.value.dialog) {
            is CommunityDialog.ComposePost -> if (dialog.text.isNotBlank()) mutate(session) {
                val post = store.publish(dialog.text.trim(), dialog.requestId, session)
                if (currentSession() != session) return@mutate
                if (state.value.filter != CommunityFilter.RECOMMEND) dispatch(CommunityAction.SelectFilter(CommunityFilter.RECOMMEND))
                mutable.update { current ->
                    val items = current.posts.items.filterNot { it.id == post.id }
                    current.copy(dialog = null, posts = current.posts.copy(items = listOf(post) + items))
                }
                emit(CommunityEffect.Message("动态已发布"))
            }
            is CommunityDialog.Comments -> if (dialog.text.isNotBlank()) mutate(session) {
                val comments = store.comment(dialog.postId, dialog.text.trim(), dialog.requestId, session)
                if (currentSession() != session) return@mutate
                updateComments(dialog.postId) { it.copy(items = comments, text = "", requestId = UUID.randomUUID().toString()) }
                updatePosts { post -> if (post.id == dialog.postId) post.copy(commentCount = comments.size) else post }
            }
            null -> Unit
        }
    }

    private fun changeFlag(action: CommunityAction.ChangeFlag, session: Long) = mutate(session) {
        when (action.flag) {
            CommunityFlag.LIKE_POST, CommunityFlag.SAVE_POST -> {
                val updated = store.setPostFlag(action.flag, action.id, action.enabled, session)
                if (currentSession() == session) updatePosts { if (it.id == updated.id) updated else it }
            }
            CommunityFlag.FOLLOW_AUTHOR -> {
                val following = store.setFollowing(action.id, action.enabled, session)
                if (currentSession() != session) return@mutate
                if (state.value.filter == CommunityFilter.FOLLOWING) {
                    mutable.update { it.copy(posts = FeedPage()) }
                } else {
                    updatePosts { post -> if (post.author.id == action.id) post.copy(following = following) else post }
                }
            }
            CommunityFlag.LIKE_VIDEO -> {
                val updated = store.setVideoLiked(action.id, action.enabled, session)
                if (currentSession() == session) mutable.update { current ->
                    current.copy(videos = current.videos.copy(items = current.videos.items.map {
                        if (it.id == updated.id) updated else it
                    }))
                }
            }
        }
    }

    private fun updatePosts(transform: (CommunityPost) -> CommunityPost) {
        mutable.update { it.copy(posts = it.posts.copy(items = it.posts.items.map(transform))) }
    }

    private fun authorized(action: CommunityAction, run: (Long) -> Unit) {
        val session = currentSession()
        if (session == null) emit(CommunityEffect.Login(action)) else run(session)
    }

    private fun mutate(session: Long, perform: suspend () -> Unit) {
        if (state.value.writing) return
        val current = state.value
        // Cancel in-flight list reads so an older response cannot replace confirmed interaction state.
        postLoad?.cancel()
        videoLoad?.cancel()
        mutable.update {
            it.copy(writing = true, posts = current.posts.copy(loading = false), videos = current.videos.copy(loading = false))
        }
        write = viewModelScope.launch {
            try {
                perform()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (currentSession() == session) emit(CommunityEffect.Message((failure as? ApiException)?.message ?: "操作失败，请重试"))
            } finally {
                if (currentSession() == session) {
                    mutable.update { it.copy(writing = false) }
                    ensureLoaded()
                }
            }
        }
    }

    private fun emit(effect: CommunityEffect) { effectsChannel.trySend(effect) }
}
