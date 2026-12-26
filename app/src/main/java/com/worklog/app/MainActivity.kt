package com.worklog.app

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.worklog.app.ui.APP_LOCK_AUTHENTICATORS
import com.worklog.app.ui.WorkLogApp
import com.worklog.app.ui.WorkLogViewModel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private val viewModel: WorkLogViewModel by viewModels()

    /** True when the user must unlock before seeing data. Only used when the app lock is on. */
    private var lockRequired by mutableStateOf(true)
    private var backgroundAt = 0L
    private lateinit var prompt: BiometricPrompt

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            lockRequired = savedInstanceState.getBoolean(STATE_LOCK_REQUIRED, true)
            backgroundAt = savedInstanceState.getLong(STATE_BACKGROUND_AT, 0L)
        }
        prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    lockRequired = false
                }
            },
        )
        lifecycleScope.launch {
            var lastLock: Boolean? = null
            viewModel.preferences.filterNotNull().collect { prefs ->
                // Hide the app preview in Recents and block screenshots while the lock is on.
                if (prefs.appLock) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                // With the lock off there is nothing to unlock. Turning it on during this session
                // keeps the app open and locks it next time.
                if (!prefs.appLock || lastLock == false) lockRequired = false
                lastLock = prefs.appLock
            }
        }
        viewModel.handleNotificationIntent(intent)
        setContent {
            WorkLogApp(viewModel, lockRequired = lockRequired, onUnlock = ::showUnlockPrompt)
        }
    }

    override fun onStart() {
        super.onStart()
        // Relock after a longer time away, also when Android restored the app in the background.
        if (backgroundAt > 0L && SystemClock.elapsedRealtime() - backgroundAt > LOCK_AFTER_MS) {
            lockRequired = true
        }
        backgroundAt = 0L
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) backgroundAt = SystemClock.elapsedRealtime()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_LOCK_REQUIRED, lockRequired)
        outState.putLong(STATE_BACKGROUND_AT, backgroundAt)
    }

    private fun showUnlockPrompt() {
        if (!lockRequired || isFinishing) return
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.app_lock_prompt_title))
            .setAllowedAuthenticators(APP_LOCK_AUTHENTICATORS)
            .build()
        runCatching { prompt.authenticate(info) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.handleNotificationIntent(intent)
    }

    companion object {
        const val EXTRA_OPEN_INVOICES = "com.worklog.app.extra.OPEN_INVOICES"
        private const val STATE_LOCK_REQUIRED = "lock_required"
        private const val STATE_BACKGROUND_AT = "background_at"

        /** The app locks again after this long out of view. */
        private const val LOCK_AFTER_MS = 60_000L
    }
}
