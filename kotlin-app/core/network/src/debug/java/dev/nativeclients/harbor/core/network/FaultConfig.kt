package dev.nativeclients.harbor.core.network

data class FaultConfig(
    val routeRules: List<RouteFaultRule>,
    val quoteTickIntervalMs: Int,
    val wsDropPong: Boolean,
    val wsSkipNextSequence: Boolean,
    val dropNextOrderCommitResponse: Boolean,
    val marketClosed: Boolean = false,
    val allowOrderFill: Boolean = true,
    val mediaImages: MediaFault? = null,
    val mediaVideos: MediaFault? = null,
)

data class RouteFaultRule(
    val path: String,
    val method: String? = null,
    val delayMs: Int? = null,
    val statusCode: Int? = null,
    val once: Boolean? = null,
)

data class MediaFault(val delayMs: Int?, val bytesPerSecond: Int?, val statusCode: Int?)
