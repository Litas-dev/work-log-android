package com.worklog.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import com.worklog.app.ui.WorkLogApp
import com.worklog.app.ui.WorkLogViewModel

class MainActivity : AppCompatActivity() {
    private val viewModel: WorkLogViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        viewModel.handleNotificationIntent(intent)
        setContent {
            WorkLogApp(viewModel)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.handleNotificationIntent(intent)
    }

    companion object {
        const val EXTRA_OPEN_INVOICES = "com.worklog.app.extra.OPEN_INVOICES"
    }
}
