package com.idimus.sevenui

import android.app.Activity
import android.content.Context

/** GitHub build: no store, so no rating prompt or store link. */
object Store {
    const val canRate = false

    fun onResume(activity: Activity, isIdle: () -> Boolean) {}

    fun onPause() {}

    fun openListing(context: Context) {}
}
