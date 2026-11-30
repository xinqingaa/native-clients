package dev.nativeclients.harbor.feature.market

import android.content.Context
import android.widget.ImageButton
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.model.SessionStore
import dev.nativeclients.harbor.core.model.WatchlistUpdateResult
import kotlinx.coroutines.launch
import dev.nativeclients.harbor.core.design.R as DesignR

internal class WatchlistActions : ViewModel() {
    fun setMembership(host: HarborHost, context: Context, id: String, included: Boolean) {
        val session = host.dependencies.session
        val application = context.applicationContext
        host.navigator.openAuth { update(session, application, id, included) }
    }

    private fun update(session: SessionStore, context: Context, id: String, included: Boolean) {
        viewModelScope.launch {
            val message = when (val result = session.setWatchlistMembership(id, included)) {
                is WatchlistUpdateResult.Conflict -> result.message
                is WatchlistUpdateResult.Failed -> result.message
                WatchlistUpdateResult.Saved, WatchlistUpdateResult.SessionEnded -> null
            }
            if (message != null) Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
}

internal fun ImageButton.showWatchlistStar(starred: Boolean) {
    isSelected = starred
    setImageResource(if (starred) DesignR.drawable.ic_star_filled else DesignR.drawable.ic_star)
    contentDescription = context.getText(if (starred) R.string.remove_watchlist else R.string.add_watchlist)
}
