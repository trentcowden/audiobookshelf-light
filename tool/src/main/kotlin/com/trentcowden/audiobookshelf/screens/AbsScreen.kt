package com.trentcowden.audiobookshelf.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.audio.DefaultLightAudio
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.trentcowden.audiobookshelf.AppInit
import com.trentcowden.audiobookshelf.playback.Playback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Detects the activity being torn down, which the SDK doesn't report
 * (LightActivity has no onDestroy, and a destroyed activity's screens are never
 * destroyed or their view models cleared).
 *
 * LightActivity composes only the current screen, and before it navigates it
 * calls that screen's willHide. So when a screen's content is disposed while it
 * is still showing (willShow, but no willHide since), nothing replaced it: the
 * activity is going away. That's the moment to release the audio player handle
 * — synchronously, while the binding it was created through is still valid.
 *
 * This doesn't depend on the screen that comes next, which may be the SDK's own
 * (its text editor).
 */
object ActivityWatch {
    @Volatile
    private var current: Any? = null

    /**
     * Activity "generation": bumped each time LightActivity builds its initial
     * screen (= a new activity). Every other screen is pushed from the
     * foreground activity, so it inherits the generation current at its
     * construction. Lets the player tell which activity a handle belongs to.
     */
    @Volatile
    var generation = 0
        private set

    fun newActivity(): Int = ++generation

    fun shown(screen: Any) {
        current = screen
    }

    fun hidden(screen: Any) {
        if (current === screen) current = null
    }

    /** [screen]'s content left composition. True if that means its activity is going away. */
    fun disposed(screen: Any): Boolean {
        if (current !== screen) return false
        current = null
        return true
    }

    @Composable
    fun Track(screen: Any, generation: Int) {
        DisposableEffect(screen) {
            onDispose {
                if (disposed(screen)) Playback.onActivityGone(generation)
            }
        }
    }
}

/** Common wiring for this tool's screens: stores, the shared player, teardown detection, text entry. */
abstract class AbsScreen<R, VM : LightViewModel<R>>(
    private val sealedActivity: SealedLightActivity,
) : LightScreen<R, VM>(sealedActivity) {

    /** The initial screen marks a new activity; pushed screens join the current one. */
    private val generation =
        if (this is LibraryScreen) ActivityWatch.newActivity() else ActivityWatch.generation

    override fun willShow() {
        super.willShow()
        AppInit.init(lightContext.filesDir)
        ActivityWatch.shown(this)
        Playback.attach(DefaultLightAudio(sealedActivity), generation)
    }

    override fun willHide() {
        super.willHide()
        ActivityWatch.hidden(this)
    }

    override fun onScreenDestroy() {
        super.onScreenDestroy()
        // Going back from the initial screen hides it and then finishes the
        // activity: nothing replaces it, so its disposal must count as teardown.
        if (this is LibraryScreen) ActivityWatch.shown(this)
    }

    private var editing = false

    /**
     * Edits one line of text in the user's keyboard app, or the SDK's editor
     * when there is none. [onDone] gets the text if they submit it.
     */
    protected fun editLine(
        title: String,
        initial: String,
        submitLabel: String = "DONE",
        secret: Boolean = false,
        onDone: (String) -> Unit,
    ) {
        if (editing) return // a second tap while the keyboard app is opening
        editing = true
        editText(
            title = title,
            text = initial,
            singleLine = true,
            autoCapitalize = false,
            password = secret,
            submitLabel = submitLabel,
        ) { result ->
            editing = false
            if (result is LightTextEditResult.Submitted) {
                // The SDK's editor reports its result just before it closes. Wait for
                // that (Main posts, Main.immediate wouldn't): if [onDone] opened a
                // screen now, the editor would close that one instead of itself.
                viewModel.viewModelScope.launch(Dispatchers.Main) { onDone(result.text) }
            }
        }
    }

    @Composable
    final override fun Content() {
        ActivityWatch.Track(this, generation)
        ScreenContent()
    }

    @Composable
    abstract fun ScreenContent()
}
