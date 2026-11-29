package dev.tempus.app

import android.content.Context

/** "tablet" or "phone", by screen size: the same line where the app switches to its tablet layout. */
fun Context.deviceWord(): String = if (resources.configuration.smallestScreenWidthDp >= 600) "tablet" else "phone"
