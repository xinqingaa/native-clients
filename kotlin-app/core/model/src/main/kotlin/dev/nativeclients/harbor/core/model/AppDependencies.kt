package dev.nativeclients.harbor.core.model

import kotlinx.coroutines.flow.StateFlow

interface AppDependencies {
    val market: MarketStore
}

interface MarketStore {
    val state: StateFlow<MarketState>
    fun selectChart(selection: ChartSelection?)
    suspend fun loadFunds(id: String, range: String): Funds
    fun retry()
    fun retryMarketSummary()
}

interface HarborNavigator {
    fun openDetail(instrument: Instrument)
    fun openSearch(browse: Boolean = false)
    fun openSettings()
    fun openDevTools()
    fun showNotice(title: Int, message: Int)
}

interface DevToolsBridge {
    val isAvailable: Boolean
}
