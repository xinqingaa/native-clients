package dev.nativeclients.harbor.feature.trade

import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.feature.trade.databinding.FragmentTradeDeskBinding
import dev.nativeclients.harbor.core.design.R as DesignR

class TradeDeskFragment : Fragment(R.layout.fragment_trade_desk) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val host = requireActivity() as HarborHost
        FragmentTradeDeskBinding.bind(view).login.setOnClickListener {
            host.navigator.showNotice(DesignR.string.login_register, DesignR.string.login_gate)
        }
    }
}
