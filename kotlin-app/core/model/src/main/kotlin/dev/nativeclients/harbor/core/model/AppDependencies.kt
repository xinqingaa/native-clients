package dev.nativeclients.harbor.core.model

import kotlinx.coroutines.flow.StateFlow

interface AppDependencies {
    val market: MarketStore
    val chartIndicators: ChartIndicatorCalculator get() = ChartIndicators
    val session: SessionStore
    val trade: TradeStore
    val preferences: PreferencesStore
    val community: CommunityStore
}

interface MarketStore {
    val state: StateFlow<MarketState>
    val telemetry: StateFlow<StreamTelemetry>
    fun setCoalescingEnabled(enabled: Boolean)
    fun selectChart(selection: ChartSelection?)
    suspend fun loadFunds(id: String, range: String): Funds
    fun retry()
    fun retryMarketSummary()
}

interface HarborNavigator {
    fun openTrade(instrumentId: String, side: OrderSide = OrderSide.BUY, limitPrice: String? = null)
    fun openOrderDetail(orderId: String)
    fun openDetail(instrument: Instrument)
    fun openSearch(browse: Boolean = false)
    fun openAuth(onAuthenticated: (() -> Unit)? = null)
    fun openManageWatchlist()
    fun openSettings()
    fun openDevTools()
    fun showNotice(title: Int, message: Int)
}

interface DevToolsBridge {
    val isAvailable: Boolean
}
