package dev.nativeclients.harbor.feature.account

import android.os.Bundle
import android.view.View
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.feature.account.databinding.FragmentAccountBinding
import dev.nativeclients.harbor.core.design.R as DesignR

class AccountFragment : Fragment(R.layout.fragment_account) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentAccountBinding.bind(view)
        val host = requireActivity() as HarborHost
        ViewCompat.setAccessibilityHeading(binding.heading, true)
        binding.login.setOnClickListener { host.navigator.showNotice(DesignR.string.login_register, DesignR.string.login_gate) }
        binding.demo.setOnClickListener { host.navigator.showNotice(DesignR.string.demo_account, DesignR.string.demo_gate) }
        binding.settings.setOnClickListener { host.navigator.openSettings() }
    }
}
