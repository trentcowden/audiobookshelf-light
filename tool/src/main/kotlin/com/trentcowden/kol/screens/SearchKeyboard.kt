package com.trentcowden.kol.screens

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.viewModelScope
import com.thelightphone.lp3Keyboard.ui.KeyboardOptions
import com.thelightphone.lp3Keyboard.ui.LayoutOptions
import com.thelightphone.lp3Keyboard.ui.viewmodel.EnQwertyLp3KeyboardViewModel
import com.thelightphone.lp3Keyboard.ui.viewmodel.TextFieldKeyboardCallback
import com.thelightphone.sdk.LightVibrator
import com.thelightphone.sdk.refreshKeyboardOptions
import com.thelightphone.sdk.ui.LocalHapticsEnabled
import com.thelightphone.sdk.ui.defaultKeyboardOptions
import com.thelightphone.sdk.ui.keyboard.LightEmbeddedLp3Keyboard
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow

/** Emoji and dictation have no use in a book search. */
private fun KeyboardOptions.forSearch() = copy(emojis = emptyList(), displayVoice = false)

/** The phone's keyboard settings as last read, so the keyboard doesn't change just after opening. */
private var lastOptions = defaultKeyboardOptions().forSearch()

/**
 * Light's own keyboard as part of a page, typing into [state]. The SDK's editor takes the whole
 * screen, which leaves no room for results that change as you type.
 */
@Composable
fun SearchKeyboard(state: TextFieldState, vibrator: LightVibrator, onReturn: () -> Unit) {
    val options = remember { MutableStateFlow(lastOptions) }
    LaunchedEffect(Unit) {
        refreshKeyboardOptions()?.forSearch()?.let {
            lastOptions = it
            options.value = it
        }
    }
    val currentOnReturn by rememberUpdatedState(onReturn)
    val haptics by rememberUpdatedState(LocalHapticsEnabled.current)
    val keyboard = remember(state) {
        EnQwertyLp3KeyboardViewModel<Unit>(
            TextFieldKeyboardCallback(
                state = state,
                singleLine = true,
                onReturn = { currentOnReturn() },
                onHaptic = { if (haptics) vibrator.click() },
                onCapsModeChange = null,
            ),
            keyboardOptionsFlow = options,
            optionsForLayout = { LayoutOptions(!it.isRootLayout) },
        )
    }
    // Not held by a ViewModelStore, so nothing else would stop it.
    DisposableEffect(keyboard) {
        onDispose {
            keyboard.cancelHeldKeys()
            keyboard.viewModelScope.cancel()
        }
    }
    LightEmbeddedLp3Keyboard(viewModel = keyboard)
}
