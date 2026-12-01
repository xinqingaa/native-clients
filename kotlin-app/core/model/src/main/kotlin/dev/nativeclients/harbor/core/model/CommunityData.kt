package dev.nativeclients.harbor.core.model

enum class CommunityFilter(val wireValue: String) {
    RECOMMEND("recommend"), FOLLOWING("following"), RESEARCH("research"),
    SHOWCASE("showcase"), TRENDING("trending"),
}

data class CommunityPage<T>(val items: List<T>, val nextCursor: String?)

data class CommunityAuthor(val id: String, val name: String, val badge: String, val color: String)

data class CommunityImage(
    val title: String,
    val subtitle: String,
    val width: Int,
    val height: Int,
    val thumbnailUrl: String,
    val originalUrl: String,
    val darkThumbnailUrl: String,
    val darkOriginalUrl: String,
) {
    fun thumbnail(dark: Boolean) = if (dark) darkThumbnailUrl else thumbnailUrl
    fun original(dark: Boolean) = if (dark) darkOriginalUrl else originalUrl
}

data class CommunityPost(
    val id: String,
    val category: String,
    val author: CommunityAuthor,
    val text: String,
    val createdAt: Long,
    val instrumentIds: List<String>,
    val images: List<CommunityImage>,
    val likeCount: Int,
    val commentCount: Int,
    val following: Boolean,
    val liked: Boolean,
    val saved: Boolean,
    val shareUrl: String,
)

data class CommunityComment(val id: String, val author: String, val text: String)

data class RoadshowVideo(
    val id: String,
    val author: String,
    val title: String,
    val instrumentId: String,
    val coverUrl: String,
    val videoUrl: String,
    val durationMs: Long,
    val bitrate: Int,
    val likeCount: Int,
    val commentCount: Int,
    val liked: Boolean,
)

enum class CommunityFlag { LIKE_POST, SAVE_POST, FOLLOW_AUTHOR, LIKE_VIDEO }

interface CommunityStore {
    suspend fun posts(filter: CommunityFilter, cursor: String?, sessionId: Long?): CommunityPage<CommunityPost>
    suspend fun videos(cursor: String?, sessionId: Long?): CommunityPage<RoadshowVideo>
    suspend fun comments(postId: String): List<CommunityComment>
    suspend fun publish(text: String, requestId: String, sessionId: Long): CommunityPost
    suspend fun comment(postId: String, text: String, requestId: String, sessionId: Long): List<CommunityComment>
    suspend fun setPostFlag(flag: CommunityFlag, postId: String, enabled: Boolean, sessionId: Long): CommunityPost
    suspend fun setFollowing(authorId: String, enabled: Boolean, sessionId: Long): Boolean
    suspend fun setVideoLiked(videoId: String, enabled: Boolean, sessionId: Long): RoadshowVideo
}
