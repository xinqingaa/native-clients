package dev.nativeclients.harbor.feature.account

import android.app.Dialog
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.core.os.bundleOf
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.nativeclients.harbor.core.design.HarborHost
import dev.nativeclients.harbor.core.model.SessionState
import dev.nativeclients.harbor.feature.account.databinding.FragmentAuthBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class AuthFragment : DialogFragment(R.layout.fragment_auth) {
    private var submission: Job? = null
    private var finished = false

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        super.onCreateDialog(savedInstanceState).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.62f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentAuthBinding.bind(view)
        val session = (requireActivity() as HarborHost).dependencies.session
        val owner = viewLifecycleOwner

        fun renderError(message: CharSequence?) {
            binding.authError.text = message
            binding.authError.isInvisible = message == null
        }

        fun submit(request: suspend () -> Unit) {
            if (submission?.isActive == true) return
            renderError(null)
            binding.submit.isEnabled = false
            binding.demo.isEnabled = false
            submission = owner.lifecycleScope.launch {
                try {
                    request()
                    if (session.sessionState.value is SessionState.Guest) {
                        renderError(session.sessionError.value)
                    }
                } finally {
                    binding.submit.isEnabled = true
                    binding.demo.isEnabled = true
                }
            }
        }

        binding.mode.setOnCheckedChangeListener { _, _ ->
            binding.renderMode()
            renderError(null)
        }
        binding.cancel.setOnClickListener {
            finishAuthentication(authenticated = false)
            dismiss()
        }
        binding.demo.setOnClickListener { submit { session.loginDemo() } }
        binding.submit.setOnClickListener {
            val email = binding.email.text.toString().trim()
            val password = binding.password.text.toString()
            if (email.isBlank() || password.isBlank()) {
                renderError(getText(R.string.auth_required))
            } else if (binding.mode.checkedRadioButtonId == R.id.register_mode) {
                val nickname = binding.nickname.text.toString().trim()
                submit { session.register(email, password, nickname) }
            } else {
                submit { session.login(email, password) }
            }
        }
        binding.renderMode()
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                session.sessionState.collect { state ->
                    if (state is SessionState.Authenticated && !finished) {
                        dismiss()
                        finishAuthentication(authenticated = true)
                    }
                }
            }
        }
    }

    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)
        FragmentAuthBinding.bind(requireView()).renderMode()
    }

    override fun onCancel(dialog: DialogInterface) {
        finishAuthentication(authenticated = false)
        super.onCancel(dialog)
    }

    private fun FragmentAuthBinding.renderMode() {
        val registering = mode.checkedRadioButtonId == R.id.register_mode
        nickname.isVisible = registering
        nicknameLabel.isVisible = registering
        submit.setText(if (registering) R.string.register_submit else R.string.login_submit)
    }

    private fun finishAuthentication(authenticated: Boolean) {
        if (finished) return
        finished = true
        if (!authenticated) submission?.cancel()
        parentFragmentManager.setFragmentResult(RESULT, bundleOf(AUTHENTICATED to authenticated))
    }

    companion object {
        const val RESULT = "authResult"
        const val AUTHENTICATED = "authenticated"
    }
}
