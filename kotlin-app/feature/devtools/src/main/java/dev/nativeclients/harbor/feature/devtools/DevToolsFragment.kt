package dev.nativeclients.harbor.feature.devtools

import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.model.FaultConfig
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.network.FaultsApi
import dev.nativeclients.harbor.feature.devtools.databinding.FragmentDevToolsBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import dev.nativeclients.harbor.core.design.R as DesignR

class DevToolsFragment : Fragment(R.layout.fragment_dev_tools) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentDevToolsBinding.bind(view)
        val activity = requireActivity()
        val host = activity as HarborHost
        val dependencies = host.devToolsEntry as DevToolsDependencies
        val frameMetrics = activity.window.frameMetricsTracker(activity)
        val dash = getString(DesignR.string.dash)
        binding.back.setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        binding.origin.text = getString(R.string.mock_origin, dependencies.baseUrl ?: dash)
        binding.hudEnabled.isChecked = dependencies.preferences.debugHudEnabled.value
        binding.hudEnabled.setOnClickListener {
            val enabled = binding.hudEnabled.isChecked
            viewLifecycleOwner.lifecycleScope.launch { dependencies.preferences.setDebugHudEnabled(enabled) }
        }
        binding.coalescingEnabled.isChecked = dependencies.market.telemetry.value.coalescingEnabled
        binding.coalescingEnabled.setOnClickListener {
            dependencies.market.setCoalescingEnabled(binding.coalescingEnabled.isChecked)
        }
        binding.resetFrameMetrics.setOnClickListener { frameMetrics.reset() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    dependencies.startupMetrics.collect { metrics ->
                        binding.startup.text = getString(
                            R.string.startup_metrics,
                            metrics.appCreateMs,
                            metrics.activityCreateMs?.toString() ?: dash,
                            metrics.ttidMs?.toString() ?: dash,
                            metrics.ttfdMs?.toString() ?: dash,
                            metrics.freshQuoteMs?.toString() ?: dash,
                        )
                    }
                }
                launch {
                    dependencies.market.streamMetrics().collect {
                        binding.stream.text = it.label(requireContext())
                        binding.network.text = getString(R.string.network_generation, it.networkGeneration)
                    }
                }
                launch {
                    val session = dependencies.session
                    combine(session.sessionState, session.privateStale, ::Pair).collect { (identity, stale) ->
                        val label = identity.debugLabel(requireContext())
                        binding.session.text = when (identity) {
                            SessionState.Guest -> label
                            is SessionState.Authenticated -> getString(R.string.session_details, label, identity.user.email, stale.toString())
                        }
                    }
                }
                launch {
                    dependencies.preferences.debugHudEnabled.collect { binding.hudEnabled.isChecked = it }
                }
                launch {
                    dependencies.market.telemetry.collect { telemetry ->
                        binding.streamTelemetry.text = getString(
                            R.string.s6_stream_metrics,
                            telemetry.incomingEventsPerSec,
                            telemetry.publishedBatchesPerSec,
                            telemetry.coalescedFrames,
                        )
                        binding.coalescingEnabled.isChecked = telemetry.coalescingEnabled
                    }
                }
                launch {
                    frameMetrics.snapshot.collect { frames ->
                        binding.frameMetrics.text = getString(
                            R.string.s6_frame_metrics,
                            frames.slowPercent, frames.p95Ms, frames.slowFrames, frames.totalFrames, frames.frozenFrames,
                        )
                    }
                }
            }
        }
        binding.bindFaultControls(dependencies.faultsApi)
    }

    private fun FragmentDevToolsBinding.bindFaultControls(api: FaultsApi?) {
        val actions = mapOf(
            refresh to FaultsApi::get,
            marketSlow to FaultsApi::delayMarket,
            marketError to FaultsApi::failMarket,
            highFrequency to FaultsApi::enableHighFrequency,
            silentHeartbeat to FaultsApi::silenceHeartbeat,
            skipSequence to FaultsApi::skipNextSequence,
            dropOrderReceipt to FaultsApi::dropNextOrderReceipt,
            reset to FaultsApi::reset,
        )
        if (api == null) {
            faultsStatus.setText(R.string.faults_unconfigured)
            actions.keys.forEach { it.isEnabled = false }
            return
        }

        fun run(action: suspend (FaultsApi) -> FaultConfig) {
            actions.keys.forEach { it.isEnabled = false }
            faultsStatus.setText(R.string.faults_loading)
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    faultsStatus.text = formatFaults(action(api))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    faultsStatus.text = getString(R.string.faults_error, error.localizedMessage.orEmpty())
                } finally {
                    actions.keys.forEach { it.isEnabled = true }
                }
            }
        }

        actions.forEach { (button, action) -> button.setOnClickListener { run(action) } }
        run(FaultsApi::get)
    }

    private fun formatFaults(config: FaultConfig): String = buildString {
        fun label(enabled: Boolean) = getString(if (enabled) R.string.faults_on else R.string.faults_off)
        append(getString(
            R.string.faults_config,
            config.quoteTickIntervalMs,
            label(config.wsDropPong),
            label(config.wsSkipNextSequence),
            label(config.dropNextOrderCommitResponse),
            config.routeRules.size,
        ))
        config.routeRules.forEach { rule ->
            val details = listOfNotNull(
                rule.delayMs?.let { getString(R.string.faults_rule_delay, it) },
                rule.statusCode?.let { getString(R.string.faults_rule_status, it) },
            ).joinToString(" · ")
            append('\n')
            append(getString(R.string.faults_rule, rule.path, details))
        }
    }
}
