package com.trentcowden.kol.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.trentcowden.kol.AppInit
import com.trentcowden.kol.api.AbsApi
import com.trentcowden.kol.api.AbsException
import com.trentcowden.kol.api.SignedOutException
import com.trentcowden.kol.downloads.Downloads
import com.trentcowden.kol.library.BookRow
import com.trentcowden.kol.library.bookRow
import com.trentcowden.kol.library.continueIds
import com.trentcowden.kol.library.isListenable
import com.trentcowden.kol.library.sortBooks
import com.trentcowden.kol.library.toCatalogBook
import com.trentcowden.kol.playback.Playback
import com.trentcowden.kol.storage.AuthStore
import com.trentcowden.kol.storage.CachedLibrary
import com.trentcowden.kol.storage.LibraryCache
import com.trentcowden.kol.storage.LocalProgress
import com.trentcowden.kol.storage.Settings
import com.trentcowden.kol.storage.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LibraryUiState(
    val signedIn: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val continueListening: List<BookRow> = emptyList(),
    val allBooks: List<BookRow> = emptyList(),
    /** Heading for the full list: "All Books", or the chosen library's name. */
    val allBooksLabel: String = "All Books",
    val loadedOnce: Boolean = false,
)

/**
 * Why the last library refresh failed, when the list shown is from last time;
 * null when it worked.
 * Shown quietly in Settings, not on the home screen.
 */
object LibraryStatus {
    val problem = MutableStateFlow<String?>(null)
}

class LibraryViewModel : LightViewModel<Unit>() {
    /** The full catalog is reloaded at most this often; progress refreshes on every show. */
    private var lastFullLoadAt = 0L
    private var library = LibraryCache.load() ?: CachedLibrary()
    private var rowsJob: Job? = null

    private val _ui = MutableStateFlow(LibraryUiState(signedIn = AuthStore.current != null))
    val ui = _ui.asStateFlow()

    /** Ask for a login automatically only once; after that the user taps LOG IN. */
    var promptedLogin = false

    init {
        // Show the last listing straight away (and with no signal at all).
        if (library.books.isNotEmpty()) publishRows(loadedOnce = true)
        // A different library or sort order re-sorts what's already loaded.
        viewModelScope.launch { SettingsStore.settings.drop(1).collect { publishRows() } }
        // Marking a book finished can complete after you've come back here.
        viewModelScope.launch { LibraryCache.progressChanges.drop(1).collect { publishRows() } }
    }

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        super.onScreenShow(screen)
        Downloads.resumeUnfinished()
        // What you just listened to, without waiting for the server (or offline).
        if (AuthStore.current != null && library.books.isNotEmpty()) publishRows(loadedOnce = true)
        refresh()
    }

    fun refresh(force: Boolean = false) {
        val signedIn = AuthStore.current != null
        if (!signedIn) {
            showSignedOut()
            return
        }
        // Not after the listing below: that can time out on a poor connection.
        Playback.flushOfflineProgress()
        _ui.update { it.copy(signedIn = true) }
        if (_ui.value.loading) return
        val fullLoad = force || library.books.isEmpty() ||
            System.currentTimeMillis() - lastFullLoadAt > CATALOG_MAX_AGE_MS
        _ui.update { it.copy(loading = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { fetch(fullLoad) } }
            result.fold(
                onSuccess = { fetched ->
                    if (fullLoad) lastFullLoadAt = System.currentTimeMillis()
                    library = fetched
                    withContext(Dispatchers.IO) { LibraryCache.save(fetched) }
                    LibraryStatus.problem.value = null
                    _ui.update { it.copy(loading = false, error = null) }
                    publishRows(loadedOnce = true)
                },
                onFailure = { e ->
                    if (e is SignedOutException) {
                        showSignedOut()
                        return@fold
                    }
                    // With a listing to show, failing quietly is enough (Settings says so).
                    val message = (e as? AbsException)?.message ?: "Couldn't load your library."
                    LibraryStatus.problem.value = message.takeIf { _ui.value.loadedOnce }
                    _ui.update {
                        it.copy(
                            loading = false,
                            error = if (it.loadedOnce) null else message,
                        )
                    }
                },
            )
        }
    }

    /**
     * Logging out forgets the library, so nothing is left to show. A sign-in
     * that expired keeps it: the books on the phone still play, which matters
     * most where there's no signal to sign in again.
     */
    private fun showSignedOut() {
        library = LibraryCache.load() ?: CachedLibrary()
        LibraryStatus.problem.value = null
        lastFullLoadAt = 0
        if (library.books.isEmpty()) {
            rowsJob?.cancel()
            _ui.value = LibraryUiState(signedIn = false)
        } else {
            _ui.update { it.copy(signedIn = false, loading = false, error = null) }
            publishRows()
        }
    }

    /** Progress always; the whole catalog only when [fullLoad]. */
    private suspend fun fetch(fullLoad: Boolean): CachedLibrary = coroutineScope {
        val inProgress = async { AbsApi.itemsInProgress() }
        val progress = async { AbsApi.mediaProgress() }
        val (libraries, books) = if (fullLoad) {
            val libraries = AbsApi.bookLibraries()
            val books = libraries.map { lib -> async { AbsApi.allItems(lib.id) } }.awaitAll()
                .flatten()
                .filter { it.isListenable() }
                .map { it.toCatalogBook() }
            libraries to books
        } else {
            library.libraries to library.books
        }
        CachedLibrary(
            libraries = libraries,
            books = books,
            inProgressIds = inProgress.await().map { it.id },
            progress = progress.await(),
            savedAt = System.currentTimeMillis(),
        )
    }

    /** Builds the rows for the chosen library and sort order, off the main thread. */
    private fun publishRows(loadedOnce: Boolean = _ui.value.loadedOnce) {
        val snapshot = library
        val settings = SettingsStore.settings.value
        val downloadedOnly = !_ui.value.signedIn
        rowsJob?.cancel()
        rowsJob = viewModelScope.launch {
            val (continueRows, allRows, label) = withContext(Dispatchers.Default) { buildRows(snapshot, settings, downloadedOnly) }
            _ui.update {
                it.copy(continueListening = continueRows, allBooks = allRows, allBooksLabel = label, loadedOnce = loadedOnce)
            }
        }
    }

    private fun buildRows(
        lib: CachedLibrary,
        settings: Settings,
        downloadedOnly: Boolean,
    ): Triple<List<BookRow>, List<BookRow>, String> {
        // A library that's gone from the server falls back to all of them.
        val chosen = lib.libraries.firstOrNull { it.id == settings.libraryId }.takeUnless { downloadedOnly }
        val books = when {
            downloadedOnly -> lib.books.filter { Downloads.book(it.id) != null }
            chosen == null -> lib.books
            else -> lib.books.filter { it.libraryId == chosen.id }
        }
        val byId = books.associateBy { it.id }
        fun row(book: com.trentcowden.kol.library.CatalogBook) =
            bookRow(book, lib.progress[book.id], LocalProgress.get(book.id))
        val continueRows = continueIds(lib.inProgressIds, lib.progress, LocalProgress::get).mapNotNull { byId[it] }.map(::row)
        val allRows = sortBooks(books, settings.sort).map(::row)
        val label = if (downloadedOnly) "Downloaded" else if (chosen != null && lib.libraries.size > 1) chosen.name else "All Books"
        return Triple(continueRows, allRows, label)
    }

    private companion object {
        const val CATALOG_MAX_AGE_MS = 10 * 60_000L
    }
}

/** Space above the first row (grid units). */
private const val TOP_MARGIN = 1f

@InitialScreen
class LibraryScreen(sealedActivity: SealedLightActivity) :
    AbsScreen<Unit, LibraryViewModel>(sealedActivity) {

    override val viewModelClass = LibraryViewModel::class.java

    override fun createViewModel(): LibraryViewModel {
        AppInit.init(lightContext.filesDir)
        return LibraryViewModel()
    }

    override fun willShow() {
        super.willShow()
        val hasBooks = LibraryCache.load()?.books.orEmpty().any { Downloads.book(it.id) != null }
        if (AuthStore.current == null && !viewModel.promptedLogin && !hasBooks) {
            viewModel.promptedLogin = true
            openLogin()
        }
    }

    @Composable
    override fun ScreenContent() {
        val ui by viewModel.ui.collectAsState()
        val nowPlaying by Playback.state.collectAsState()
        val downloads by Downloads.states.collectAsState()

        AbsScreenScaffold {
            when {
                !ui.signedIn && ui.allBooks.isEmpty() -> CenteredMessage("Sign in to your Audiobookshelf server to see your books.")
                !ui.loadedOnce && ui.loading -> CenteredMessage("Loading your library…")
                !ui.loadedOnce && ui.error != null -> CenteredMessage(ui.error!!)
                ui.allBooks.isEmpty() && !ui.loadedOnce -> CenteredMessage("Loading your library…")
                ui.allBooks.isEmpty() -> CenteredMessage("No audiobooks in this library yet.")
                else -> BookList(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (!ui.signedIn) {
                        item(key = "signed-out") {
                            SectionLabel("Signed out. Log in to sync and see all your books.", top = TOP_MARGIN)
                        }
                    }
                    // The top margin scrolls with the list, so rows reach the
                    // screen's edge instead of being cut off below it.
                    if (ui.continueListening.isEmpty()) {
                        item(key = "top") { Spacer(Modifier.height(TOP_MARGIN.gridUnitsAsDp())) }
                    } else {
                        item(key = "continue") { SectionLabel("Continue", top = TOP_MARGIN) }
                        items(ui.continueListening, key = { "c-${it.id}" }) { Book(it, downloads[it.id]) }
                        item(key = "all") { SectionLabel(ui.allBooksLabel, top = 1f) }
                    }
                    items(ui.allBooks, key = { "a-${it.id}" }) { Book(it, downloads[it.id]) }
                }
            }
            LightBottomBar(
                items = listOf(
                    LightBarButton.LightIcon(
                        icon = LightIcons.SETTINGS,
                        onClick = { navigateTo(screenFactory = { SettingsScreen(it) }) },
                        contentDescription = "Settings",
                    ),
                    nowPlaying.let { np ->
                        when {
                            !ui.signedIn -> LightBarButton.Text(text = "LOG IN", onClick = { openLogin() })
                            np != null -> LightBarButton.Text(text = "NOW PLAYING", onClick = {
                                openPlayer(np.itemId, np.title, np.author)
                            })
                            else -> null
                        }
                    },
                    if (ui.signedIn && ui.allBooks.isNotEmpty()) {
                        LightBarButton.LightIcon(
                            icon = LightIcons.SEARCH,
                            onClick = { openSearch(ui.allBooks) },
                            contentDescription = "Search",
                        )
                    } else {
                        null // keeps the middle button centered
                    },
                ),
            )
        }
    }

    @Composable
    private fun SectionLabel(text: String, top: Float = 0f) {
        LightText(
            text = text,
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.padding(
                start = LIST_GUTTER.gridUnitsAsDp(),
                top = top.gridUnitsAsDp(),
                bottom = 0.5f.gridUnitsAsDp(),
            ),
        )
    }

    @Composable
    private fun Book(row: BookRow, download: com.trentcowden.kol.downloads.DownloadState?) {
        BookListRow(row, download) { openPlayer(row.id, row.title, row.author) }
    }

    private fun openPlayer(id: String, title: String, author: String?) {
        navigateTo(screenFactory = { PlayerScreen(it, id, title, author) })
    }

    /** Keyboard first; the results screen is pushed once there's a query. */
    private fun openSearch(books: List<BookRow>) {
        editLine(title = "Search", initial = "", submitLabel = "SEARCH") { query ->
            if (query.isNotBlank()) navigateTo(screenFactory = { SearchScreen(it, books, query.trim()) })
        }
    }

    private fun openLogin() {
        navigateTo(screenFactory = { LoginScreen(it) }) { signedIn ->
            if (signedIn) viewModel.refresh(force = true)
        }
    }
}
