package com.worklog.app.ui

import android.os.Handler
import android.os.Looper

/**
 * Runs a UI callback on the Android main thread. Repository calls finish on a database worker
 * thread; navigation and dialog dismissal must always happen on main, including under test
 * dispatchers that resume coroutines on the calling thread.
 */
internal fun onMain(block: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
        block()
    } else {
        Handler(Looper.getMainLooper()).post(block)
    }
}
