package dev.nativeclients.harbor.feature.account

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatButton
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.model.PriceColorScheme
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.ThemeMode
import dev.nativeclients.harbor.feature.account.databinding.FragmentSettingsBinding
import kotlinx.coroutines.launch
import dev.nativeclients.harbor.core.design.R as DesignR

class SettingsFragment : Fragment(R.layout.fragment_settings) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentSettingsBinding.bind(view)
        val host = requireActivity() as HarborHost
        val preferences = host.dependencies.preferences
        val session = host.dependencies.session
        val owner = viewLifecycleOwner
        ViewCompat.setAccessibilityHeading(binding.heading, true)
        binding.back.setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        binding.appearance.setOnClickListener {
            choose(R.string.appearance, THEMES, preferences.themeMode.value) { preferences.setThemeMode(it) }
        }
        binding.priceColors.setOnClickListener {
            choose(R.string.price_colors, PRICE_COLORS, preferences.priceColorScheme.value) {
                preferences.setPriceColorScheme(it)
            }
        }
        binding.logout.setOnClickListener {
            binding.logout.isEnabled = false
            owner.lifecycleScope.launch {
                try {
                    session.logout()
                } finally {
                    binding.logout.isEnabled = true
                }
            }
        }
        binding.simulationRules.setOnClickListener {
            host.navigator.showNotice(R.string.simulation_rules, R.string.simulation_rules_description)
        }
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    preferences.themeMode.collect { mode ->
                        binding.appearance.text = settingLabel(R.string.appearance, THEMES.getValue(mode))
                    }
                }
                launch {
                    preferences.priceColorScheme.collect { scheme ->
                        binding.priceColors.text = settingLabel(R.string.price_colors, PRICE_COLORS.getValue(scheme))
                    }
                }
                launch {
                    session.sessionState.collect { binding.logout.isVisible = it is SessionState.Authenticated }
                }
            }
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

    private fun settingLabel(title: Int, value: Int) = getString(R.string.setting_value, getText(title), getText(value))

    private fun <T> choose(title: Int, choices: Map<T, Int>, current: T, select: suspend (T) -> Unit) {
        val values = choices.keys.toList()
        val labels = choices.values.map { getText(it) }.toTypedArray()
        val scope = viewLifecycleOwner.lifecycleScope
        AlertDialog.Builder(requireContext())
            .setTitle(title)
            .setSingleChoiceItems(labels, values.indexOf(current)) { dialog, index ->
                dialog.dismiss()
                scope.launch { select(values[index]) }
            }.show()
    }

    private companion object {
        val THEMES = mapOf(
            ThemeMode.SYSTEM to R.string.theme_system,
            ThemeMode.LIGHT to R.string.theme_light,
            ThemeMode.DARK to R.string.theme_dark,
        )
        val PRICE_COLORS = mapOf(
            PriceColorScheme.CN_RED_UP to R.string.price_colors_cn,
            PriceColorScheme.US_GREEN_UP to R.string.price_colors_us,
        )
    }
}
