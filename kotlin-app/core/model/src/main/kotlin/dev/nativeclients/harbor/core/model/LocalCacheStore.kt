package dev.nativeclients.harbor.core.model

interface LocalCacheStore {
    suspend fun loadMarketSeed(): WatchlistSeed?
    suspend fun saveMarketSeed(seed: WatchlistSeed)
    suspend fun saveQuote(quote: Quote)

    suspend fun loadWatchlist(userId: String): WatchlistSnapshot?
    suspend fun saveWatchlist(userId: String, watchlist: WatchlistSnapshot)
    suspend fun loadAccount(userId: String): AccountSnapshot?
    suspend fun saveAccount(userId: String, account: AccountSnapshot)

    suspend fun loadPendingOrders(userId: String): List<PendingOrderIntent>
    suspend fun savePendingOrder(order: PendingOrderIntent)
    suspend fun removePendingOrder(userId: String, clientOrderId: String)
}

interface CredentialStore {
    suspend fun load(): AuthSession?
    suspend fun save(session: AuthSession)
    suspend fun clear()
}
