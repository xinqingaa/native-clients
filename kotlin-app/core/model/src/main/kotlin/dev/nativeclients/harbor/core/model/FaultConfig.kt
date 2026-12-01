package dev.nativeclients.harbor.core.model

data class FaultConfig(
    val routeRules: List<RouteFaultRule>,
    val quoteTickIntervalMs: Int,
    val wsDropPong: Boolean,
    val wsSkipNextSequence: Boolean,
    val dropNextOrderCommitResponse: Boolean,
    val marketClosed: Boolean = false,
    val allowOrderFill: Boolean = true,
)

data class RouteFaultRule(
    val path: String,
    val method: String? = null,
    val delayMs: Int? = null,
    val statusCode: Int? = null,
    val once: Boolean? = null,
)
