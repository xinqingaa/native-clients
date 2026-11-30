package dev.nativeclients.harbor.core.model

/** Milestone times in milliseconds relative to Application.onCreate. */
data class StartupMetrics(
    val appCreateMs: Long = 0,
    val activityCreateMs: Long? = null,
    val ttidMs: Long? = null,
    val ttfdMs: Long? = null,
    val freshQuoteMs: Long? = null,
)
