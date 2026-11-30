package dev.nativeclients.harbor.feature.market

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.model.Instrument
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.core.model.WatchlistSnapshot
import dev.nativeclients.harbor.core.model.WatchlistUpdateResult
import dev.nativeclients.harbor.feature.market.databinding.FragmentManageWatchlistBinding
import dev.nativeclients.harbor.feature.market.databinding.RowManageWatchlistBinding
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class ManageWatchlistFragment : Fragment(R.layout.fragment_manage_watchlist) {
    private val draftIds = mutableListOf<String>()
    private var draftVersion: Int? = null
    private var conflictedVersion: Int? = null
    private var editorSessionId: Long? = null
    private var editorUserId: String? = null
    private var message: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.let { state ->
            draftIds.addAll(state.getStringArrayList(DRAFT_IDS).orEmpty())
            draftVersion = state.getInt(DRAFT_VERSION).takeIf { state.containsKey(DRAFT_VERSION) }
            conflictedVersion = state.getInt(CONFLICTED_VERSION).takeIf { state.containsKey(CONFLICTED_VERSION) }
            editorSessionId = state.getLong(SESSION_ID).takeIf { state.containsKey(SESSION_ID) }
            editorUserId = state.getString(USER_ID)
            message = state.getString(MESSAGE)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putStringArrayList(DRAFT_IDS, ArrayList(draftIds))
        draftVersion?.let { outState.putInt(DRAFT_VERSION, it) }
        conflictedVersion?.let { outState.putInt(CONFLICTED_VERSION, it) }
        editorSessionId?.let { outState.putLong(SESSION_ID, it) }
        outState.putString(USER_ID, editorUserId)
        outState.putString(MESSAGE, message)
        super.onSaveInstanceState(outState)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentManageWatchlistBinding.bind(view)
        val host = requireActivity() as HarborHost
        val session = host.dependencies.session
        val owner = viewLifecycleOwner
        var busy = false
        var leaving = false
        val blockBack = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = Unit
        }
        requireActivity().onBackPressedDispatcher.addCallback(owner, blockBack)
        ViewCompat.setAccessibilityHeading(binding.heading, true)

        fun renderControls() {
            val editable = draftVersion != null
            binding.save.isEnabled = editable && !busy
            binding.discard.isEnabled = !busy
            blockBack.isEnabled = busy
            binding.reload.isVisible = !editable && (conflictedVersion != null || session.sessionError.value != null)
            binding.reload.isEnabled = !busy
            binding.hint.isVisible = editable && draftIds.isNotEmpty()
            binding.empty.isVisible = editable && draftIds.isEmpty()
            binding.message.text = message ?: if (!editable) {
                session.sessionError.value ?: getText(R.string.watchlist_loading)
            } else null
            binding.message.isVisible = !binding.message.text.isNullOrEmpty()
        }

        fun close() {
            if (leaving) return
            leaving = true
            parentFragmentManager.popBackStack()
        }

        val adapter = DraftAdapter(draftIds) { position ->
            if (!busy) {
                draftIds.removeAt(position)
                binding.draft.adapter?.notifyItemRemoved(position)
                renderControls()
            }
        }
        binding.draft.layoutManager = LinearLayoutManager(requireContext())
        binding.draft.adapter = adapter

        val touch = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun isLongPressDragEnabled() = !busy

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder,
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (busy || from !in draftIds.indices || to !in draftIds.indices) return false
                draftIds.add(to, draftIds.removeAt(from))
                adapter.notifyItemMoved(from, to)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit
        })
        touch.attachToRecyclerView(binding.draft)

        fun loadDraft(snapshot: WatchlistSnapshot) {
            draftIds.clear()
            draftIds.addAll(snapshot.instrumentIds)
            draftVersion = snapshot.version
            conflictedVersion = null
            adapter.notifyDataSetChanged()
        }

        binding.discard.setOnClickListener { close() }
        binding.reload.setOnClickListener {
            busy = true
            renderControls()
            owner.lifecycleScope.launch {
                try {
                    session.refreshPrivateSnapshots()
                    session.userWatchlist.value?.takeIf { it.version != conflictedVersion }?.let(::loadDraft)
                } finally {
                    busy = false
                    renderControls()
                }
            }
        }
        binding.save.setOnClickListener {
            val version = draftVersion ?: return@setOnClickListener
            busy = true
            message = null
            renderControls()
            owner.lifecycleScope.launch {
                try {
                    when (val result = session.updateWatchlist(draftIds, version)) {
                        WatchlistUpdateResult.Saved, WatchlistUpdateResult.SessionEnded -> close()
                        is WatchlistUpdateResult.Failed -> message = result.message
                        is WatchlistUpdateResult.Conflict -> {
                            message = result.message
                            val latest = result.latest ?: session.userWatchlist.value?.takeIf { it.version != version }
                            if (latest != null) {
                                loadDraft(latest)
                            } else {
                                draftIds.clear()
                                draftVersion = null
                                conflictedVersion = version
                                adapter.notifyDataSetChanged()
                            }
                        }
                    }
                } finally {
                    busy = false
                    renderControls()
                }
            }
        }
        renderControls()
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    session.sessionState, session.userWatchlist,
                    host.dependencies.market.state.map { it.catalog }.distinctUntilChanged(),
                    session.sessionError,
                ) { identity, snapshot, catalog, _ -> Triple(identity, snapshot, catalog) }.collect { (identity, snapshot, catalog) ->
                    if (identity !is SessionState.Authenticated ||
                        editorSessionId != null && (editorSessionId != identity.sessionId || editorUserId != identity.user.id)
                    ) {
                        close()
                        return@collect
                    }
                    editorSessionId = identity.sessionId
                    editorUserId = identity.user.id
                    adapter.showCatalog(catalog)
                    if (!busy && draftVersion == null && snapshot != null && snapshot.version != conflictedVersion) {
                        loadDraft(snapshot)
                    }
                    renderControls()
                }
            }
        }
    }

    private class DraftAdapter(
        private val ids: List<String>,
        private val remove: (Int) -> Unit,
    ) : RecyclerView.Adapter<DraftAdapter.Holder>() {
        private var instruments = emptyMap<String, Instrument>()

        class Holder(val binding: RowManageWatchlistBinding) : RecyclerView.ViewHolder(binding.root)

        fun showCatalog(catalog: List<Instrument>) {
            val next = catalog.associateBy(Instrument::id)
            if (instruments == next) return
            instruments = next
            notifyItemRangeChanged(0, ids.size)
        }

        override fun getItemCount() = ids.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(RowManageWatchlistBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.binding) {
            val id = ids[position]
            val instrument = instruments[id]
            name.text = instrument?.name ?: id
            symbol.text = instrument?.symbol
            symbol.isVisible = instrument != null
            removeItem.contentDescription = root.context.getString(R.string.watchlist_remove_stock, name.text)
            removeItem.setOnClickListener {
                val index = holder.bindingAdapterPosition
                if (index in ids.indices) remove(index)
            }
        }
    }

    private companion object {
        const val DRAFT_IDS = "draftIds"
        const val DRAFT_VERSION = "draftVersion"
        const val CONFLICTED_VERSION = "conflictedVersion"
        const val SESSION_ID = "editorSessionId"
        const val USER_ID = "editorUserId"
        const val MESSAGE = "message"
    }
}
