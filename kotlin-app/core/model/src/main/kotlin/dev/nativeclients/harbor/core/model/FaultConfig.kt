package dev.nativeclients.harbor.core.model

data class FaultConfig(
    val routeRules: List<RouteFaultRule>,
    val quoteTickIntervalMs: Int,
    val wsDropPong: Boolean,
    val wsSkipNextSequence: Boolean,
    val dropNextOrderCommitResponse: Boolean,
)

data class RouteFaultRule(
    val path: String,
    val method: String? = null,
    val delayMs: Int? = null,
    val statusCode: Int? = null,
    val once: Boolean? = null,
)
