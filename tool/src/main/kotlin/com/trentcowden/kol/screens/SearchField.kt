package com.trentcowden.kol.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.designVerticalPxToSp
import com.thelightphone.sdk.ui.gridUnitsAsDp

/**
 * One line of text typed with [SearchKeyboard], with a steady cursor like the SDK editor's.
 * Tapping it puts the cursor there.
 */
@Composable
fun SearchField(
    state: TextFieldState,
    showCursor: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val text = state.text.toString()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val currentOnTap by rememberUpdatedState(onTap)

    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = modifier.pointerInput(state) {
            detectTapGestures { tap ->
                // An empty field has laid out the placeholder, not its own text.
                val offset = layout?.getOffsetForPosition(Offset(tap.x, 0f)) ?: 0
                state.edit { selection = TextRange(offset.coerceIn(0, length)) }
                currentOnTap()
            }
        },
    ) {
        Box {
            // Not LightText, which doesn't report its layout for the cursor to follow.
            BasicText(
                text = text.ifEmpty { "Search" },
                style = fineStyle().copy(
                    color = with(LightThemeTokens.colors) { if (text.isEmpty()) contentSecondary else content },
                ),
                maxLines = 1,
                // Keep the end in view, where the typing is.
                overflow = TextOverflow.StartEllipsis,
                onTextLayout = { layout = it },
                modifier = Modifier.fillMaxWidth(),
            )
            val line = layout
            if (showCursor && line != null) {
                // The layout can be a keystroke behind the text.
                val position = state.selection.min.coerceAtMost(minOf(text.length, line.layoutInput.text.length))
                val cursor = line.getCursorRect(position)
                Box(
                    modifier = Modifier
                        .offset { IntOffset(cursor.left.toInt(), cursor.top.toInt()) }
                        .width(CURSOR_WIDTH_UNITS.gridUnitsAsDp())
                        .height(with(LocalDensity.current) { cursor.height.toDp() })
                        .background(LightThemeTokens.colors.content),
                )
            }
        }
    }
}

/** [com.thelightphone.sdk.ui.LightTextVariant.Fine] at the size LightText draws it, to match the rows. */
@Composable
private fun fineStyle(): TextStyle {
    val fine = LightThemeTokens.typography.fine
    return fine.copy(
        fontSize = fine.fontSize.value.designVerticalPxToSp(),
        lineHeight = fine.lineHeight.value.designVerticalPxToSp(),
        letterSpacing = fine.letterSpacing.value.designVerticalPxToSp(),
    )
}

private const val CURSOR_WIDTH_UNITS = 0.15f
