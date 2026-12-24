package com.trentcowden.kol

import com.trentcowden.kol.downloads.Downloads
import com.trentcowden.kol.storage.AuthStore
import com.trentcowden.kol.storage.LibraryCache
import com.trentcowden.kol.storage.LocalProgress
import com.trentcowden.kol.storage.SettingsStore
import java.io.File

/**
 * One-time wiring of the process-wide stores. There's no Application class in a
 * Light tool, so every screen calls this (cheap after the first time) with
 * `lightContext.filesDir`.
 */
object AppInit {
    fun init(filesDir: File) {
        AuthStore.init(filesDir)
        SettingsStore.init(filesDir)
        LocalProgress.init(filesDir)
        LibraryCache.init(filesDir)
        Downloads.init(filesDir)
    }
}
