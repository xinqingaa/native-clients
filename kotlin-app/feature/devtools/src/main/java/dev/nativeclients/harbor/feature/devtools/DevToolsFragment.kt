package dev.nativeclients.harbor.feature.devtools

import android.app.Dialog
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.nativeclients.harbor.core.chartnative.ChartBenchmarkReport
import dev.nativeclients.harbor.core.chartnative.ChartIndicatorBenchmark
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.network.FaultConfig
import dev.nativeclients.harbor.core.network.VIDEO_LIMIT_BYTES_PER_SECOND
import dev.nativeclients.harbor.core.network.feedRule
import dev.nativeclients.harbor.core.network.roadshowRule
import dev.nativeclients.harbor.core.network.FaultsApi
import dev.nativeclients.harbor.core.network.MARKET_DELAY_MS
import dev.nativeclients.harbor.core.network.MARKET_ERROR_STATUS
import dev.nativeclients.harbor.core.network.marketRule
import dev.nativeclients.harbor.feature.devtools.databinding.FragmentDevToolsBinding
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.nativeclients.harbor.core.design.R as DesignR

class DevToolsFragment : Fragment(R.layout.fragment_dev_tools) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentDevToolsBinding.bind(view)
        val activity = requireActivity()
        val host = activity as HarborHost
        val dependencies = host.devToolsEntry as DevToolsDependencies
        val frameMetrics = activity.window.frameMetricsTracker(activity)
        val dash = getString(DesignR.string.dash)
        binding.back.setOnClickListener { activity.onBackPressedDispatcher.onBackPressed() }
        binding.guide.setOnClickListener {
            val manager = childFragmentManager
            if (!manager.isStateSaved && manager.findFragmentByTag(GUIDE_TAG) == null) {
                DevToolsGuideDialog().showNow(manager, GUIDE_TAG)
            }
        }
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
        binding.bindPerformanceControls(dependencies)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    dependencies.startupMetrics.collect { metrics ->
                        binding.startup.text = getString(
                            R.string.startup_metrics,
                            metrics.ttidMs?.toString() ?: dash,
                            metrics.ttfdMs?.toString() ?: dash,
                        )
                    }
                }
                launch {
                    combine(dependencies.market.streamMetrics(), dependencies.session.sessionState, ::Pair)
                        .collect { (stream, identity) ->
                            binding.stream.text = stream.label(activity)
                            binding.sessionNetwork.text = getString(
                                R.string.session_network, identity.debugLabel(activity), stream.networkGeneration,
                            )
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
                        binding.frameMetrics.text = getString(R.string.s6_frame_metrics, frames.p95Ms, frames.slowPercent)
                    }
                }
                launch {
                    dependencies.mainThreadStalls.collect { stall ->
                        binding.stallReadout.text = if (stall.stallCount == 0) {
                            getString(R.string.s9_no_stalls)
                        } else {
                            getString(R.string.s9_stall_readout, stall.lastStallMs, stall.stallCount)
                        }
                        binding.stallStack.text = stall.lastStackSummary
                    }
                }
            }
        }
        dependencies.communityMedia.forEach { item ->
            val control = layoutInflater.inflate(R.layout.row_community_lab_switch, binding.communityLocal, false) as SwitchCompat
            control.text = item.title
            control.isChecked = item.checked()
            control.setOnCheckedChangeListener { _, checked -> item.setChecked(checked) }
            binding.communityLocal.addView(control)
        }
        binding.bindFaultControls(dependencies.faultsApi, dependencies.baseUrl ?: dash)
    }

    private fun FragmentDevToolsBinding.bindPerformanceControls(dependencies: DevToolsDependencies) {
        strictModeIo.setOnClickListener {
            try {
                val probe = File.createTempFile("strict-mode-", ".probe", requireContext().cacheDir)
                try {
                    probe.writeText("Harbor StrictMode")
                    probe.readText()
                } finally {
                    if (!probe.delete()) throw IOException("Could not delete the StrictMode probe file")
                }
                strictModeStatus.setText(R.string.s9_disk_io_done)
            } catch (error: IOException) {
                strictModeStatus.text = getString(R.string.s9_disk_io_error, error.localizedMessage.orEmpty())
            }
        }
        stallMainThread.setOnClickListener { Thread.sleep(600) }

        nativeChartEnabled.isChecked = dependencies.nativeChartEnabled
        nativeChartEnabled.setOnCheckedChangeListener { _, enabled -> dependencies.nativeChartEnabled = enabled }
        chartBenchmark.setOnClickListener {
            chartBenchmark.isEnabled = false
            chartBenchmarkReport.setText(R.string.s10_benchmark_running)
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val report = withContext(Dispatchers.Default) { ChartIndicatorBenchmark.run() }
                    chartBenchmarkReport.text = formatChartBenchmark(report)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: LinkageError) {
                    chartBenchmarkReport.text = getString(R.string.s10_benchmark_error, error.localizedMessage.orEmpty())
                } finally {
                    if (isActive) chartBenchmark.isEnabled = true
                }
            }
        }
    }

    private fun formatChartBenchmark(report: ChartBenchmarkReport): String {
        val kotlinLine = getString(R.string.s10_kotlin_time, report.kotlinMeanMs)
        val total = report.jniTotalMeanMs
        val compute = report.nativeComputeMeanMs
        val comparison = report.comparison
        if (total == null || compute == null || comparison == null) {
            return "$kotlinLine\n${getString(R.string.s10_native_unavailable)}"
        }
        val speedup = report.speedup?.let { getString(R.string.s10_speedup, it) } ?: getString(DesignR.string.dash)
        val accuracy = getString(if (comparison.isConsistent) R.string.s10_compare_passed else R.string.s10_compare_failed)
        return "$kotlinLine\n" + getString(R.string.s10_native_result, total, compute, speedup, comparison.maxAbsDiff, accuracy)
    }

    private fun FragmentDevToolsBinding.bindFaultControls(api: FaultsApi?, origin: String) {
        val switches = mapOf(
            marketClosed to FaultsApi::setMarketClosed,
            allowOrderFill to FaultsApi::setAllowOrderFill,
            marketSlow to FaultsApi::setMarketSlow,
            marketError to FaultsApi::setMarketError,
            silentHeartbeat to FaultsApi::setSilentHeartbeat,
            dropOrderReceipt to FaultsApi::setDropOrderReceipt,
            communityFeedError to FaultsApi::setFeedError,
            communityVideoError to FaultsApi::setRoadshowError,
            communityImageFailure to FaultsApi::setImageFailure,
            communityVideoFailure to FaultsApi::setVideoFailure,
            communityVideoLimit to FaultsApi::setVideoLimit,
        )
        val tickOptions = mapOf(tickNormal.id to 1500, tickFast.id to 200, tickStress.id to 50)
        val configControls = switches.keys + listOf(tickNormal, tickFast, tickStress, skipSequence)
        val originLabel = getString(R.string.mock_origin, origin)
        var confirmed: FaultConfig? = null
        var rendering = false
        var requesting = false

        fun updateEnabled() {
            configControls.forEach { it.isEnabled = api != null && confirmed != null && !requesting }
            refresh.isEnabled = api != null && !requesting
            reset.isEnabled = refresh.isEnabled
            reset.alpha = if (reset.isEnabled) 1f else 0.45f
        }
        updateEnabled()
        faultsSummary.text = originLabel
        if (api == null) {
            faultsStatus.setText(R.string.faults_unconfigured)
            return
        }

        fun render(config: FaultConfig?) {
            val marketRule = config?.marketRule
            rendering = true
            marketClosed.isChecked = config?.marketClosed == true
            allowOrderFill.isChecked = config?.allowOrderFill == true
            marketSlow.isChecked = marketRule?.delayMs == MARKET_DELAY_MS
            marketError.isChecked = marketRule?.statusCode == MARKET_ERROR_STATUS
            silentHeartbeat.isChecked = config?.wsDropPong == true
            dropOrderReceipt.isChecked = config?.dropNextOrderCommitResponse == true
            communityFeedError.isChecked = config?.feedRule?.statusCode == MARKET_ERROR_STATUS
            communityVideoError.isChecked = config?.roadshowRule?.statusCode == MARKET_ERROR_STATUS
            communityImageFailure.isChecked = config?.mediaImages?.statusCode == 503
            communityVideoFailure.isChecked = config?.mediaVideos?.statusCode == 503
            communityVideoLimit.isChecked = config?.mediaVideos?.bytesPerSecond == VIDEO_LIMIT_BYTES_PER_SECOND
            tickFrequency.check(tickOptions.entries.firstOrNull { it.value == config?.quoteTickIntervalMs }?.key ?: View.NO_ID)
            rendering = false
            faultsSummary.text = if (config == null) originLabel else "$originLabel\n${formatFaults(config)}"
        }

        fun run(action: suspend (FaultsApi) -> FaultConfig) {
            if (rendering || requesting) return
            requesting = true
            updateEnabled()
            faultsStatus.setText(R.string.faults_loading)
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    confirmed = action(api)
                    faultsStatus.setText(R.string.faults_synced)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    faultsStatus.text = getString(R.string.faults_error, error.localizedMessage.orEmpty())
                } finally {
                    requesting = false
                    if (isActive) {
                        render(confirmed)
                        updateEnabled()
                    }
                }
            }
        }

        switches.forEach { (control, action) ->
            control.setOnCheckedChangeListener { _, checked -> run { action(it, checked) } }
        }
        tickFrequency.setOnCheckedChangeListener { _, id ->
            tickOptions[id]?.let { interval -> run { it.setQuoteTickInterval(interval) } }
        }
        skipSequence.setOnClickListener { run(FaultsApi::skipNextSequence) }
        refresh.setOnClickListener { run(FaultsApi::get) }
        reset.setOnClickListener { run(FaultsApi::reset) }
        run(FaultsApi::get)
    }

    private fun formatFaults(config: FaultConfig): String = buildString {
        fun label(enabled: Boolean) = getString(if (enabled) R.string.faults_on else R.string.faults_off)
        append(getString(
            R.string.faults_config,
            config.quoteTickIntervalMs,
            label(config.marketClosed),
            label(config.allowOrderFill),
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

    private companion object {
        const val GUIDE_TAG = "devToolsGuide"
    }
}

class DevToolsGuideDialog : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.guide_title)
            .setMessage(R.string.guide_message)
            .setPositiveButton(DesignR.string.understood, null)
            .create()
}
