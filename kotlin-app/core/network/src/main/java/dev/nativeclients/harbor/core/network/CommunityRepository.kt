package dev.nativeclients.harbor.core.network

import dev.nativeclients.harbor.core.model.ApiException
import dev.nativeclients.harbor.core.model.CommunityAuthor
import dev.nativeclients.harbor.core.model.CommunityComment
import dev.nativeclients.harbor.core.model.CommunityFilter
import dev.nativeclients.harbor.core.model.CommunityFlag
import dev.nativeclients.harbor.core.model.CommunityImage
import dev.nativeclients.harbor.core.model.CommunityPage
import dev.nativeclients.harbor.core.model.CommunityPost
import dev.nativeclients.harbor.core.model.CommunityStore
import dev.nativeclients.harbor.core.model.RoadshowVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

class CommunityRepository(
    private val origin: HttpUrl?,
    private val client: () -> OkHttpClient,
    private val sessions: SessionManager,
) : CommunityStore {
    override suspend fun posts(filter: CommunityFilter, cursor: String?, sessionId: Long?) =
        withContext(Dispatchers.Default) {
            request(listOf("posts"), sessionId, query = mapOf("tab" to filter.wireValue, "cursor" to cursor))
                .page(::post)
        }

    override suspend fun videos(cursor: String?, sessionId: Long?) =
        request(listOf("videos"), sessionId, query = mapOf("cursor" to cursor, "limit" to "6")).page(::video)

    override suspend fun comments(postId: String) =
        request(listOf("posts", postId, "comments")).comments()

    override suspend fun publish(text: String, requestId: String, sessionId: Long) =
        post(request(listOf("posts"), sessionId, "POST", textBody(text, requestId)))

    override suspend fun comment(postId: String, text: String, requestId: String, sessionId: Long) =
        request(listOf("posts", postId, "comments"), sessionId, "POST", textBody(text, requestId)).comments()

    override suspend fun setPostFlag(flag: CommunityFlag, postId: String, enabled: Boolean, sessionId: Long): CommunityPost {
        val action = when (flag) {
            CommunityFlag.LIKE_POST -> "like"
            CommunityFlag.SAVE_POST -> "save"
            else -> error("Expected post flag")
        }
        return post(setFlag(listOf("posts", postId, action), enabled, sessionId))
    }

    override suspend fun setFollowing(authorId: String, enabled: Boolean, sessionId: Long) =
        setFlag(listOf("authors", authorId, "follow"), enabled, sessionId).getBoolean("following")

    override suspend fun setVideoLiked(videoId: String, enabled: Boolean, sessionId: Long) =
        video(setFlag(listOf("videos", videoId, "like"), enabled, sessionId))

    private suspend fun setFlag(path: List<String>, enabled: Boolean, sessionId: Long) =
        request(path, sessionId, "PUT", JSONObject().put("enabled", enabled))

    private suspend fun request(
        path: List<String>,
        sessionId: Long? = null,
        method: String = "GET",
        body: JSONObject? = null,
        query: Map<String, String?> = emptyMap(),
    ): JSONObject {
        val baseUrl = origin ?: throw ApiException("COMMUNITY_UNAVAILABLE", "社区服务暂不可用", 503)
        val url = baseUrl.newBuilder().addPathSegments("api/v1/community").apply {
            path.forEach(::addPathSegment)
            query.forEach { (key, value) -> if (value != null) addQueryParameter(key, value) }
        }.build()

        suspend fun read(token: String?): JSONObject {
            val request = Request.Builder().url(url).method(method, body?.asBody())
            if (token != null) request.bearer(token)
            return client().readData(request.build())
        }
        if (sessionId == null) return read(null)
        return sessions.inSession { session ->
            if (session.sessionId != sessionId) throw CancellationException("Community account changed")
            sessions.withAccessToken(session, ::read)
        } ?: throw CancellationException("Community session ended")
    }

    private fun post(json: JSONObject): CommunityPost {
        val author = json.getJSONObject("author")
        val instruments = json.getJSONArray("instrumentIds")
        return CommunityPost(
            id = json.getString("id"), category = json.getString("category"),
            author = CommunityAuthor(author.getString("id"), author.getString("name"), author.getString("badge"), author.getString("color")),
            text = json.getString("text"), createdAt = json.getLong("createdAt"),
            instrumentIds = List(instruments.length(), instruments::getString),
            images = json.objects("images").map(::image),
            likeCount = json.getInt("likeCount"), commentCount = json.getInt("commentCount"),
            following = json.getBoolean("following"), liked = json.getBoolean("liked"), saved = json.getBoolean("saved"),
            shareUrl = sameOrigin(json.getString("sharePath"), "/api/v1/community/posts/"),
        )
    }

    private fun image(json: JSONObject) = CommunityImage(
        json.getString("title"), json.getString("subtitle"), json.getInt("width"), json.getInt("height"),
        sameOrigin(json.getString("thumbnailUrl"), "/media/images/"),
        sameOrigin(json.getString("originalUrl"), "/media/images/"),
        sameOrigin(json.getString("darkThumbnailUrl"), "/media/images/"),
        sameOrigin(json.getString("darkOriginalUrl"), "/media/images/"),
    )

    private fun video(json: JSONObject) = RoadshowVideo(
        json.getString("id"), json.getString("author"), json.getString("title"), json.getString("instrumentId"),
        sameOrigin(json.getString("coverUrl"), "/media/images/"), sameOrigin(json.getString("videoUrl"), "/media/videos/"),
        json.getLong("durationMs"), json.getInt("bitrate"), json.getInt("likeCount"), json.getInt("commentCount"), json.getBoolean("liked"),
    )

    private fun sameOrigin(path: String, prefix: String): String {
        val baseUrl = checkNotNull(origin)
        val resolved = baseUrl.resolve(path)
        require(resolved != null && resolved.scheme == baseUrl.scheme && resolved.host == baseUrl.host &&
            resolved.port == baseUrl.port && resolved.encodedPath.startsWith(prefix))
        return resolved.toString()
    }

    private fun JSONObject.comments() = objects("items").map {
        CommunityComment(it.getString("id"), it.getString("author"), it.getString("text"))
    }

    private fun <T> JSONObject.page(map: (JSONObject) -> T) =
        CommunityPage(objects("items").map(map), optString("nextCursor").takeUnless { it.isBlank() || it == "null" })

    private fun textBody(text: String, requestId: String) = JSONObject().put("text", text).put("requestId", requestId)
}
