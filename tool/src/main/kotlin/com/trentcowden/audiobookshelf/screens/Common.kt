package com.trentcowden.audiobookshelf.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.text.style.TextAlign
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.rememberKeyboardOptions
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextInputEditor
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.trentcowden.audiobookshelf.downloads.Downloads

/**
 * Theme + background every screen shares (LightActivity doesn't theme screens
 * itself). Also keeps the screen on while a download is going: the SDK can't
 * download in the background (light-sdk #187), so a sleeping phone stalls it.
 */
@Composable
fun AbsScreenScaffold(content: @Composable ColumnScope.() -> Unit) {
    val themeColors by LightThemeController.colors.collectAsState()
    val downloading by Downloads.active.collectAsState()
    LightTheme(colors = themeColors) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (downloading) Modifier.keepScreenOn() else Modifier)
                .background(LightThemeTokens.colors.background),
            content = content,
        )
    }
}

/** Top bar with a back arrow and a title — the stock Light sub-screen header. */
@Composable
fun BackTopBar(title: String, onBack: () -> Unit) {
    LightTopBar(
        leftButton = LightBarButton.LightIcon(
            icon = LightIcons.BACK,
            onClick = onBack,
            contentDescription = "Back",
        ),
        center = LightTopBarCenter.Text(title),
        modifier = Modifier.padding(bottom = 1f.gridUnitsAsDp()),
    )
}

/** Centered message filling the remaining space — loading / empty / error states. */
@Composable
fun ColumnScope.CenteredMessage(text: String) {
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .padding(horizontal = 2f.gridUnitsAsDp()),
        contentAlignment = Alignment.Center,
    ) {
        LightText(text = text, variant = LightTextVariant.Copy, align = TextAlign.Center)
    }
}

data class EditorRequest(
    val title: String,
    val initialValue: String,
    val autoCapitalize: Boolean = false,
    val submitLabel: String = "DONE",
    /** Shown as dots, and the keyboard app is told not to treat it as ordinary text. */
    val secret: Boolean = false,
)

/** Full-screen Light keyboard editor; returns the entered text (or nothing on back). */
class TextEditorScreen(
    sealedActivity: SealedLightActivity,
    private val request: EditorRequest,
) : AbsSimpleScreen<String>(sealedActivity) {
    @Composable
    override fun ScreenContent() {
        val keyboardOptionsFlow = rememberKeyboardOptions()
        val textState = rememberTextFieldState(request.initialValue)
        val themeColors by LightThemeController.colors.collectAsState()
        LightTheme(colors = themeColors) {
            LightTextInputEditor(
                title = request.title,
                state = textState,
                keyboardOptionsFlow = keyboardOptionsFlow,
                onSubmit = { goBack(it.toString()) },
                onBack = { goBack(null) },
                modifier = Modifier.background(LightThemeTokens.colors.background),
                submitLabel = request.submitLabel,
                singleLine = true,
                autoCapitalize = request.autoCapitalize,
                password = request.secret,
            )
        }
    }
}
