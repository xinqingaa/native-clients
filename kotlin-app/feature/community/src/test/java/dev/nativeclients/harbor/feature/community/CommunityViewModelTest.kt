package dev.nativeclients.harbor.feature.community

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.nativeclients.harbor.core.model.CommunityAuthor
import dev.nativeclients.harbor.core.model.CommunityComment
import dev.nativeclients.harbor.core.model.CommunityFilter
import dev.nativeclients.harbor.core.model.CommunityFlag
import dev.nativeclients.harbor.core.model.CommunityImage
import dev.nativeclients.harbor.core.model.CommunityPage
import dev.nativeclients.harbor.core.model.CommunityPost
import dev.nativeclients.harbor.core.model.CommunityStore
import dev.nativeclients.harbor.core.model.RoadshowVideo
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.UserProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CommunityViewModelTest {
    @Test fun `switching filter cancels the former request and ignores its late result`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val late = CompletableDeferred<CommunityPage<CommunityPost>>()
        val session = MutableStateFlow<SessionState>(SessionState.Guest)
        val model = CommunityViewModel(Store { filter, _, _ ->
            if (filter == CommunityFilter.RECOMMEND) late.await() else page("research")
        }, session, SavedStateHandle())
        try {
            model.dispatch(CommunityAction.Visible(true))
            runCurrent()
            model.dispatch(CommunityAction.SelectFilter(CommunityFilter.RESEARCH))
            advanceUntilIdle()
            late.complete(page("old"))
            advanceUntilIdle()
            assertEquals(listOf("research"), model.state.value.posts.items.map { it.id })
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun `append failure preserves list and retry deduplicates by stable id`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var failed = false
        val model = CommunityViewModel(Store { _, cursor, _ ->
            if (cursor == null) CommunityPage(listOf(post("a")), "page2")
            else if (!failed) {
                failed = true
                error("Injected failure")
            } else CommunityPage(listOf(post("a"), post("b")), null)
        }, MutableStateFlow(SessionState.Guest), SavedStateHandle())
        try {
            model.dispatch(CommunityAction.Visible(true))
            advanceUntilIdle()
            model.dispatch(CommunityAction.LoadPage)
            advanceUntilIdle()
            assertTrue(model.state.value.posts.failed)
            assertEquals(listOf("a"), model.state.value.posts.items.map { it.id })
            model.dispatch(CommunityAction.LoadPage)
            advanceUntilIdle()
            assertEquals(listOf("a", "b"), model.state.value.posts.items.map { it.id })
            assertFalse(model.state.value.posts.failed)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun `guest write resumes with login and old account content is cleared on change`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val late = CompletableDeferred<CommunityPage<CommunityPost>>()
        val session = MutableStateFlow<SessionState>(SessionState.Guest)
        val model = CommunityViewModel(Store { _, _, id ->
            if (id == 1L) late.await() else page(if (id == 2L) "second" else "guest")
        }, session, SavedStateHandle())
        try {
            model.dispatch(CommunityAction.Visible(true))
            advanceUntilIdle()
            model.dispatch(CommunityAction.OpenComposer)
            val effect = model.effects.first() as CommunityEffect.Login
            session.value = authenticated(1)
            model.dispatch(effect.retry)
            runCurrent()
            assertTrue(model.state.value.dialog is CommunityDialog.ComposePost)
            session.value = authenticated(2)
            advanceUntilIdle()
            late.complete(page("first"))
            advanceUntilIdle()
            assertEquals(listOf("second"), model.state.value.posts.items.map { it.id })
            assertEquals(null, model.state.value.dialog)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun `grid includes one two and three column layouts`() {
        assertEquals(listOf(1, 1, 2, 2, 3, 3), listOf(0, 1, 2, 4, 5, 9).map(::galleryColumns))
    }

    @Test fun `image preview ignores empty galleries and clamps its opening index`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val model = CommunityViewModel(Store { _, _, _ -> page("a") },
            MutableStateFlow(SessionState.Guest), SavedStateHandle())
        val images = listOf(image("走势"), image("成交量"), image("财报"))
        try {
            model.dispatch(CommunityAction.OpenImage(emptyList(), 0))
            for ((index, expected) in listOf(1 to 1, -1 to 0, 3 to 2)) {
                model.dispatch(CommunityAction.OpenImage(images, index))
                assertEquals(CommunityEffect.Preview(images, expected), model.effects.first())
            }
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun `media source preload protects the current player and only targets the next page`() {
        assertEquals(0L, neighborPreloadMs(1, 0, false))
        assertEquals(1_500L, neighborPreloadMs(1, 0, true))
        assertEquals(0L, neighborPreloadMs(2, 0, true))
        assertEquals(0L, neighborPreloadMs(0, 1, true))
        assertEquals(0L, neighborPreloadMs(0, 0, true))
        assertEquals(0..1, trackedVideoIndices(4, 0))
        assertEquals(1..3, trackedVideoIndices(4, 2))
    }

    @Test fun `prefetch targets the next three videos in order and clips at the end`() {
        val videos = (1..6).map { video("v$it") }
        assertEquals(listOf("v3", "v4", "v5"), prefetchWindowIds(videos, current = 1).map { it.id })
        assertEquals(listOf("v5", "v6"), prefetchWindowIds(videos, current = 3).map { it.id })
        assertEquals(emptyList<RoadshowVideo>(), prefetchWindowIds(videos, videos.lastIndex))
        assertEquals(emptyList<RoadshowVideo>(), prefetchWindowIds(emptyList(), current = 0))
    }

    @Test fun `buffering indicator waits 350 ms and clears when buffering stops or playback pauses or fails`() {
        val since = 1_000L
        assertFalse(shouldShowBuffering(true, false, false, since, 1_349L))
        assertTrue(shouldShowBuffering(true, false, false, since, 1_350L))
        assertTrue(shouldShowBuffering(true, false, false, since, 1_500L))
        assertFalse(shouldShowBuffering(false, false, false, since, 1_500L))
        assertFalse(shouldShowBuffering(true, true, false, since, 1_500L))
        assertFalse(shouldShowBuffering(true, false, true, since, 1_500L))
        assertFalse(shouldShowBuffering(true, false, false, null, 1_500L))
    }

    private fun authenticated(id: Long) = SessionState.Authenticated(id, UserProfile("$id", "", "测试"))
    private fun page(id: String) = CommunityPage(listOf(post(id)), null)
    private fun image(title: String) = CommunityImage(title, "研报", 100, 100, "", "", "", "")
    private fun post(id: String) = CommunityPost(id, "research", CommunityAuthor("a", "作者", "", ""), id, 0,
        emptyList(), emptyList(), 0, 0, false, false, false, "")
    private fun video(id: String) = RoadshowVideo(id, "作者", id, "HK.00700", "", "", 12_000, 850_000, 0, 0, false)

    private class Store(
        private val lists: suspend (CommunityFilter, String?, Long?) -> CommunityPage<CommunityPost>,
    ) : CommunityStore {
        override suspend fun posts(filter: CommunityFilter, cursor: String?, sessionId: Long?) = lists(filter, cursor, sessionId)
        override suspend fun videos(cursor: String?, sessionId: Long?) = CommunityPage<RoadshowVideo>(emptyList(), null)
        override suspend fun comments(postId: String) = emptyList<CommunityComment>()
        override suspend fun publish(text: String, requestId: String, sessionId: Long): CommunityPost = error("Unexpected publish")
        override suspend fun comment(postId: String, text: String, requestId: String, sessionId: Long): List<CommunityComment> = error("Unexpected comment")
        override suspend fun setPostFlag(flag: CommunityFlag, postId: String, enabled: Boolean, sessionId: Long): CommunityPost = error("Unexpected flag")
        override suspend fun setFollowing(authorId: String, enabled: Boolean, sessionId: Long): Boolean = error("Unexpected follow")
        override suspend fun setVideoLiked(videoId: String, enabled: Boolean, sessionId: Long): RoadshowVideo = error("Unexpected like")
    }
}
