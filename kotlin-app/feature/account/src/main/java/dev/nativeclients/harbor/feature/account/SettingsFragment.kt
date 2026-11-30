package dev.nativeclients.harbor.feature.account

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.AppCompatButton
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.feature.account.databinding.FragmentSettingsBinding
import dev.nativeclients.harbor.core.design.R as DesignR

class SettingsFragment : Fragment(R.layout.fragment_settings) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentSettingsBinding.bind(view)
        val host = requireActivity() as HarborHost
        ViewCompat.setAccessibilityHeading(binding.heading, true)
        binding.back.setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        binding.appearance.setOnClickListener {
            host.navigator.showNotice(R.string.appearance, R.string.appearance_description)
        }
        binding.simulationRules.setOnClickListener {
            host.navigator.showNotice(R.string.simulation_rules, R.string.simulation_rules_description)
        }
        val entry = host.devToolsEntry
        if (entry.isAvailable) entry.label?.let { label ->
            val button = AppCompatButton(requireContext(), null, android.R.attr.borderlessButtonStyle).apply {
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(context.getColor(DesignR.color.accent))
                setText(label)
                setOnClickListener { host.navigator.openDevTools() }
            }
            binding.options.addView(button, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }
}
