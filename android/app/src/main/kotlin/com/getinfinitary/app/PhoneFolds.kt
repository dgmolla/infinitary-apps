package com.getinfinitary.app

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import android.util.Log
import androidx.compose.ui.geometry.Rect
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import com.getinfinitary.kit.PhoneSaved
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A fold as Jetpack WindowManager reports it, in the window's pixels. */
data class WindowFold(val bounds: Rect, val halfOpened: Boolean)

/** The folds across this window, flat or half folded; none on a phone, a tablet or a closed foldable. */
val LocalFolds = compositionLocalOf<List<WindowFold>> { emptyList() }

/**
 * Reads the window's folds through Jetpack WindowManager for as long as the window shows, and notes once that this device
 * has shown one, so Split at the fold stays in Settings while the foldable is closed.
 */
@Composable
fun rememberFolds(activity: ComponentActivity, prefs: PhoneFoldPrefs): List<WindowFold> {
    val info by remember(activity) { WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity) }
        .collectAsState(initial = WindowLayoutInfo(emptyList()))
    // A flat fold with no hinge is not separating, yet it still divides the window, so every fold counts.
    val folds = info.displayFeatures.filterIsInstance<FoldingFeature>().map { feature ->
        val box = feature.bounds
        WindowFold(Rect(box.left.toFloat(), box.top.toFloat(), box.right.toFloat(), box.bottom.toFloat()), feature.state == FoldingFeature.State.HALF_OPENED)
    }
    LaunchedEffect(folds.isNotEmpty()) { if (folds.isNotEmpty()) prefs.sawFold() }
    // What the window reports, so a device or emulator that lays out unlike its fold shows why in its log.
    LaunchedEffect(info) { Log.i("PhoneFolds", "display features ${info.displayFeatures.map { "${it.javaClass.simpleName} ${it.bounds}" + ((it as? FoldingFeature)?.let { f -> " ${f.state} ${f.orientation}" } ?: "") }}") }
    return folds
}

/**
 * This device's own layout choices, saved beside Theme and never sent to the computer, as the iPhone's `PhoneFoldSplit`
 * and `PhoneCardMaximized`: Split at the fold, whether a fold was ever seen, Maximize card, and Fold or Show panels.
 */
class PhoneFoldPrefs(private val saved: PhoneSaved) {
    private val _split = MutableStateFlow(saved.read(SPLIT) != "off")
    val split: StateFlow<Boolean> = _split.asStateFlow()
    private val _seen = MutableStateFlow(saved.read(SEEN) == "yes")
    val seen: StateFlow<Boolean> = _seen.asStateFlow()
    private val _maximized = MutableStateFlow(saved.read(MAXIMIZED) == "yes")
    val maximized: StateFlow<Boolean> = _maximized.asStateFlow()
    private val _panels = MutableStateFlow(when (saved.read(PANELS)) { "shown" -> true; "folded" -> false; else -> null })
    /** The person's Fold panels (false) or Show panels (true), kept across cards; null until they press either. */
    val panels: StateFlow<Boolean?> = _panels.asStateFlow()

    fun split(on: Boolean) { _split.value = on; saved.write(SPLIT, if (on) null else "off") }
    fun sawFold() { if (!_seen.value) { _seen.value = true; saved.write(SEEN, "yes") } }
    fun maximize(on: Boolean) { _maximized.value = on; saved.write(MAXIMIZED, if (on) "yes" else null) }
    fun panels(shown: Boolean) { _panels.value = shown; saved.write(PANELS, if (shown) "shown" else "folded") }

    private companion object {
        const val SPLIT = "foldSplit"
        const val SEEN = "foldSeen"
        const val MAXIMIZED = "cardMaximized"
        const val PANELS = "panelsShown"
    }
}

/** The process's one owner of the layout choices, or a fresh one where the app's own is not there, as in a picture test. */
val LocalFoldPrefs = compositionLocalOf<PhoneFoldPrefs?> { null }

/** Choices kept for one window only, where the app's own preferences are not there, as in a picture test. */
class MemorySaved : PhoneSaved {
    private val values = mutableMapOf<String, String>()
    override fun read(key: String): String? = values[key]
    override fun write(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value }
}
