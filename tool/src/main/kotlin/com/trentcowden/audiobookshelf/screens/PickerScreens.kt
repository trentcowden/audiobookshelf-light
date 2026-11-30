package com.trentcowden.audiobookshelf.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import com.trentcowden.audiobookshelf.api.Chapter

class PickerViewModel<T> : LightViewModel<T>()

/**
 * Chapter list; returns the chosen index. The player applies the result, so a
 * selection is never lost to this screen's teardown.
 */
class ChaptersScreen(
    sealedActivity: SealedLightActivity,
    private val chapters: List<Chapter>,
    private val currentIndex: Int,
) : AbsScreen<Int, PickerViewModel<Int>>(sealedActivity) {

    @Suppress("UNCHECKED_CAST")
    override val viewModelClass = PickerViewModel::class.java as Class<PickerViewModel<Int>>
    override fun createViewModel() = PickerViewModel<Int>()

    @Composable
    override fun ScreenContent() {
        // Lazy: a book can have over a thousand chapters (a Bible has 1,189).
        // Opens with the current chapter at the top.
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = currentIndex.coerceIn(0, chapters.lastIndex.coerceAtLeast(0)))
        AbsScreenScaffold {
            BackTopBar(title = "Chapters", onBack = { goBack() })
            BookList(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(start = 1f.gridUnitsAsDp()),
                listState = listState,
            ) {
                itemsIndexed(chapters, key = { index, _ -> index }) { index, chapter ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .lightClickable { goBack(index) }
                            .padding(vertical = 0.75f.gridUnitsAsDp()),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LightText(
                            text = chapter.title.ifBlank { "Chapter ${index + 1}" },
                            variant = LightTextVariant.Copy,
                            underline = index == currentIndex,
                            modifier = Modifier.weight(1f),
                        )
                        val length = ((chapter.end - chapter.start) * 1000).toLong()
                        if (length > 0) {
                            LightText(
                                text = formatTime(length),
                                variant = LightTextVariant.Fine,
                                modifier = Modifier.padding(start = 0.5f.gridUnitsAsDp()),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** One option in a [ChoiceScreen]. */
data class Choice<T : Any>(val label: String, val value: T, val detail: String? = null)

/**
 * A list of options in the stock Light style (large text, the current one
 * underlined); returns the chosen value. Used for speed, sleep timer,
 * library, sort and the book menu.
 */
class ChoiceScreen<T : Any>(
    sealedActivity: SealedLightActivity,
    private val title: String,
    private val choices: List<Choice<T>>,
    private val selected: T? = null,
) : AbsScreen<T, PickerViewModel<T>>(sealedActivity) {

    @Suppress("UNCHECKED_CAST")
    override val viewModelClass = PickerViewModel::class.java as Class<PickerViewModel<T>>
    override fun createViewModel() = PickerViewModel<T>()

    @Composable
    override fun ScreenContent() {
        AbsScreenScaffold {
            BackTopBar(title = title, onBack = { goBack() })
            LightScrollView(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(start = 1f.gridUnitsAsDp()),
            ) {
                choices.forEach { choice ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .lightClickable { goBack(choice.value) }
                            .padding(vertical = 0.75f.gridUnitsAsDp()),
                    ) {
                        LightText(
                            text = choice.label,
                            variant = LightTextVariant.Heading,
                            underline = choice.value == selected,
                        )
                        choice.detail?.let { LightText(text = it, variant = LightTextVariant.Detail) }
                    }
                }
            }
        }
    }
}
