package com.trentcowden.kol.screens

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.trentcowden.kol.downloads.Downloads
import com.trentcowden.kol.library.BookRow
import com.trentcowden.kol.library.BookSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/** The books matching [query]. */
data class SearchResults(val query: String, val books: List<BookRow>)

/**
 * Holds the whole state of the search page, because the screen's own state is
 * discarded while a book is open: coming back finds the page as it was.
 */
class SearchViewModel(books: List<BookRow>) : LightViewModel<Unit>() {
    /** What the keyboard types into. */
    val text = TextFieldState()

    /** Whether the keyboard is up. */
    val typing = MutableStateFlow(true)

    val listState = LazyListState()

    /** The query [listState] was last scrolled for, so only a new one goes back to the top. */
    var scrolledFor = ""

    /** Searched off the main thread, so typing stays smooth in a big library. */
    val results: StateFlow<SearchResults> = flow {
        val search = BookSearch(books)
        snapshotFlow { text.text.toString().trim() }.conflate().collect { query ->
            emit(SearchResults(query, search.search(query)))
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, SearchResults("", books))
}

/**
 * The books already loaded on the Library screen, narrowed as you type, so it's
 * instant and works offline. The keyboard is up from the start; scrolling the
 * list or pressing return puts it away, and tapping the search line brings it back.
 */
class SearchScreen(
    private val sealedActivity: SealedLightActivity,
    private val books: List<BookRow>,
) : AbsScreen<Unit, SearchViewModel>(sealedActivity) {

    override val viewModelClass = SearchViewModel::class.java
    override fun createViewModel() = SearchViewModel(books)

    @Composable
    override fun ScreenContent() {
        val results by viewModel.results.collectAsState()
        val typing by viewModel.typing.collectAsState()
        val downloads by Downloads.states.collectAsState()
        val listState = viewModel.listState
        LaunchedEffect(results.query) {
            if (results.query != viewModel.scrolledFor) {
                viewModel.scrolledFor = results.query
                listState.scrollToItem(0)
            }
        }
        LaunchedEffect(listState) {
            listState.interactionSource.interactions.collect {
                if (it is DragInteraction.Start) viewModel.typing.value = false
            }
        }
        AbsScreenScaffold {
            Box {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(
                        icon = LightIcons.BACK,
                        onClick = { goBack() },
                        contentDescription = "Back",
                    ),
                )
                SearchField(
                    state = viewModel.text,
                    showCursor = typing,
                    onTap = { viewModel.typing.value = true },
                    modifier = Modifier
                        .matchParentSize()
                        .padding(start = FIELD_START.gridUnitsAsDp(), end = 1f.gridUnitsAsDp()),
                )
            }
            BookList(modifier = Modifier.weight(1f).fillMaxWidth(), listState = listState, steadyWidth = true) {
                item(key = "top") { Spacer(Modifier.height(0.5f.gridUnitsAsDp())) }
                if (results.books.isEmpty()) item { NoMatches() }
                items(results.books, key = { it.id }) { row ->
                    BookListRow(row, downloads[row.id]) {
                        navigateTo(screenFactory = { PlayerScreen(it, row.id, row.title, row.author) })
                    }
                }
            }
            if (typing) {
                SearchKeyboard(viewModel.text, sealedActivity.vibrator, onReturn = { viewModel.typing.value = false })
            }
        }
    }
}

@Composable
private fun NoMatches() {
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ROW_HEIGHT.gridUnitsAsDp())
            .padding(start = LIST_GUTTER.gridUnitsAsDp()),
    ) {
        LightText(text = "No matches", variant = LightTextVariant.Fine, lighten = true)
    }
}

/** Light's usual row height (grid units). */
private const val ROW_HEIGHT = 3f

/** Clears the back arrow (grid units). */
private const val FIELD_START = 4f
