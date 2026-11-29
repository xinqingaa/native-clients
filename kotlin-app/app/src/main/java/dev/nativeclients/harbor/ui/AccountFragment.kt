package dev.nativeclients.harbor.ui

import android.os.Bundle
import android.view.View
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import dev.nativeclients.harbor.R
import dev.nativeclients.harbor.databinding.FragmentAccountBinding

class AccountFragment : Fragment(R.layout.fragment_account) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentAccountBinding.bind(view)
        val host = requireActivity() as MainActivity
        ViewCompat.setAccessibilityHeading(binding.heading, true)
        binding.login.setOnClickListener { host.showGuestGate(R.string.login_register, R.string.login_gate) }
        binding.demo.setOnClickListener { host.showGuestGate(R.string.demo_account, R.string.demo_gate) }
        binding.settings.setOnClickListener { host.showGuestGate(R.string.settings, R.string.settings_gate) }
    }
}
