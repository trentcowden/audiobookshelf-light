package com.trentcowden.audiobookshelf

import com.trentcowden.audiobookshelf.api.ItemTrack
import com.trentcowden.audiobookshelf.api.TrackFileMetadata
import com.trentcowden.audiobookshelf.downloads.DownloadedTrack
import com.trentcowden.audiobookshelf.playback.LongFiles
import com.trentcowden.audiobookshelf.playback.LongFiles.AudioFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LongFilesTest {
    private val hour = 3600.0

    private fun m4b(hours: Double, timeBase: String?) = ItemTrack(
        duration = hours * hour,
        mimeType = "audio/mp4",
        timeBase = timeBase,
        metadata = TrackFileMetadata(ext = ".m4b"),
    )

    @Test
    fun readsWhatTheServerSaysAboutAFile() {
        val file = LongFiles.from(m4b(83.3, "1/44100"))
        assertTrue(file.isMp4)
        assertEquals(44_100, file.sampleRate)
        // A timescale that isn't a sample rate is ignored (44.1 kHz assumed).
        assertNull(LongFiles.from(m4b(1.0, "1/1000")).sampleRate)
        assertNull(LongFiles.sampleRateFrom("1/14112000"))
        assertFalse(LongFiles.isMp4("audio/mpeg", ".mp3"))
        assertTrue(LongFiles.isMp4(null, "1.m4b"))
        assertTrue(LongFiles.isMp4(null, "1.M4A"))
    }

    @Test
    fun warnsAboutFilesWithTooManyFramesNotLongBooks() {
        assertNull(LongFiles.downloadWarning(emptyList()))
        // Measured on the phone (2026-11-30): the 55 h Oathbringer at 22.05 kHz (4.3M frames) and
        // a 40 h file at 44.1 kHz (6.2M) open; 50 h at 44.1 kHz (7.8M) doesn't.
        assertNull(LongFiles.downloadWarning(listOf(LongFiles.from(m4b(55.1, "1/22050")))))
        assertNull(LongFiles.downloadWarning(listOf(LongFiles.from(m4b(40.0, "1/44100")))))
        assertTrue(LongFiles.downloadWarning(listOf(LongFiles.from(m4b(50.0, "1/44100")))) != null)
        // The NIV Bible as one file at 44.1 kHz (12.9M frames): not fine.
        assertEquals(
            "This book is one 83-hour file, which is probably too long for the Light Phone's player. " +
                "If it won't play, split it into shorter files on your Audiobookshelf server.",
            LongFiles.downloadWarning(listOf(LongFiles.from(m4b(83.3, "1/44100")))),
        )
        // The same Bible in 66 files is fine.
        assertNull(LongFiles.downloadWarning(List(66) { LongFiles.from(m4b(83.3 / 66, "1/44100")) }))
        // MP3s don't load a sample table.
        assertNull(LongFiles.downloadWarning(listOf(AudioFile(72 * hour, isMp4 = false))))
        // Unknown sample rate counts as 44.1 kHz.
        assertNull(LongFiles.downloadWarning(listOf(AudioFile(40 * hour, true))))
        val multi = LongFiles.downloadWarning(listOf(AudioFile(2 * hour, true), AudioFile(45 * hour, true)))!!
        assertTrue(multi.startsWith("One of this book's files is 45 hours long"), multi)
    }

    @Test
    fun explainsAFailureByLengthOnlyWhenItFits() {
        val bible = listOf(LongFiles.from(DownloadedTrack(1, "x", 0.0, 83.3 * hour, "1.m4b"), 0.0))
        val tooLong = LongFiles.playbackFailure(LongFiles.IO_UNSPECIFIED, bible)
        assertTrue(tooLong.startsWith("This book's audio file is probably too long for the Light Phone's player (83 hours"), tooLong)
        // Old manifests without a track duration fall back to the book's.
        val noDuration = listOf(LongFiles.from(DownloadedTrack(1, "x", 0.0, 0.0, "1.m4b"), 83.3 * hour))
        assertEquals(tooLong, LongFiles.playbackFailure(LongFiles.IO_UNSPECIFIED, noDuration))

        val generic = "Couldn't play the downloaded file (ERROR_CODE_IO_UNSPECIFIED). " +
            "Try removing the download and downloading it again."
        // A file under the limit failing isn't about length, and MP3s don't have the problem.
        assertEquals(generic, LongFiles.playbackFailure(LongFiles.IO_UNSPECIFIED, listOf(AudioFile(30 * hour, true))))
        assertEquals(generic, LongFiles.playbackFailure(LongFiles.IO_UNSPECIFIED, listOf(AudioFile(72 * hour, false))))
        // Nor is a different error on a long file.
        assertEquals(
            "Couldn't play the downloaded file (ERROR_CODE_DECODING_FAILED). " +
                "Try removing the download and downloading it again.",
            LongFiles.playbackFailure("ERROR_CODE_DECODING_FAILED", bible),
        )
    }
}
