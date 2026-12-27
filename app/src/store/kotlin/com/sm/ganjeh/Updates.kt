package com.sm.ganjeh

import android.app.Activity
import androidx.compose.runtime.Composable

// The copy for app stores: they bring the updates, so there is no updater in it.
const val UPDATES = false

fun lookForUpdate(@Suppress("UNUSED_PARAMETER") a: Activity) = Unit

@Composable
fun UpdateStrip() = Unit

@Composable
fun UpdateSettings() = Unit
