package com.worklog.app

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
        setContent {
            WorkLogApp(viewModel)
        }
    }
}
