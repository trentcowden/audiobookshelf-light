package com.trentcowden.audiobookshelf.playback

import com.trentcowden.audiobookshelf.api.ItemTrack
import com.trentcowden.audiobookshelf.downloads.DownloadedTrack
import kotlin.math.roundToLong

/**
 * Audio files too long for the Light Phone's player.
 *
 * The SDK's player runs Media3 in this tool's own process. Before playing an
 * MP4/M4B/M4A file, Media3 loads the file's whole sample table into the Java
 * heap: about 36 bytes per AAC frame (1,024 samples), partly as single arrays
 * of up to 8 bytes per frame. Measured on a Light Phone III (2026-11-30):
 * with Android's default 128 MB heap, 2.6M frames opened and 3.5M ran out of
 * memory (a 45-hour Audible book at 22 kHz); with `largeHeap = true` in
 * lighttool.toml (256 MB), 6.2M frames opened and 7.8M didn't. So the limit is
 * about 7M frames: ~44 hours at 44.1 kHz, ~88 hours at 22.05 kHz. Past it
 * Media3 reports the out-of-memory error as `ERROR_CODE_IO_UNSPECIFIED`.
 * Re-downloading can't fix that; the file has to be split on the server. MP3s
 * don't build a sample table, and a book in several shorter files is fine
 * however long it is in total.
 */
object LongFiles {
    /** Warn before downloading a book with an MP4-family file of at least this many (estimated) frames. */
    const val WARN_FRAMES = 6_500_000L

    /**
     * An [IO_UNSPECIFIED] failure on an MP4-family file at least this long is probably its length
     * (a downloaded file's sample rate isn't known; at 44.1 kHz the limit is ~44 hours, at 22 kHz ~88).
     */
    const val FAILURE_SEC = 40 * 3600.0

    const val IO_UNSPECIFIED = "ERROR_CODE_IO_UNSPECIFIED"

    /** What the rules need to know about one audio file. */
    data class AudioFile(val durationSec: Double, val isMp4: Boolean, val sampleRate: Int? = null) {
        /** AAC frames; an unknown sample rate counts as 44.1 kHz (the common worst case). */
        val estimatedFrames: Long get() = (durationSec * (sampleRate ?: 44_100) / 1024).toLong()
    }

    private val MP4_EXTENSIONS = setOf("m4b", "m4a", "mp4", "m4p")

    fun isMp4(mimeType: String?, fileName: String?): Boolean =
        mimeType?.contains("mp4") == true || mimeType?.contains("m4") == true ||
            fileName?.substringAfterLast('.', "")?.lowercase() in MP4_EXTENSIONS

    /** "1/22050" → 22050. For MP4 audio the track timescale is (almost always) the sample rate. */
    fun sampleRateFrom(timeBase: String?): Int? =
        timeBase?.substringAfter("1/", "")?.toIntOrNull()?.takeIf { it in 8_000..96_000 }

    fun from(track: ItemTrack): AudioFile =
        AudioFile(track.duration, isMp4(track.mimeType, track.metadata.ext), sampleRateFrom(track.timeBase))

    fun from(track: DownloadedTrack, fallbackDurationSec: Double): AudioFile =
        AudioFile(track.duration.takeIf { it > 0 } ?: fallbackDurationSec, isMp4(null, track.fileName))

    /** Shown under Download, or null when every file should open. */
    fun downloadWarning(files: List<AudioFile>): String? {
        val longest = files.filter { it.isMp4 && it.estimatedFrames >= WARN_FRAMES }
            .maxByOrNull { it.estimatedFrames } ?: return null
        val what = if (files.size == 1) {
            "This book is one ${hours(longest.durationSec)}-hour file"
        } else {
            "One of this book's files is ${hours(longest.durationSec)} hours long"
        }
        return "$what, which is probably too long for the Light Phone's player. " +
            "If it won't play, split it into shorter files on your Audiobookshelf server."
    }

    /** The message for a playback failure ([diagnostic] is the Media3 error code name). */
    fun playbackFailure(diagnostic: String, files: List<AudioFile>): String {
        val longest = files.filter { it.isMp4 }.maxOfOrNull { it.durationSec } ?: 0.0
        return if (diagnostic == IO_UNSPECIFIED && longest >= FAILURE_SEC) {
            "This book's audio file is probably too long for the Light Phone's player (${hours(longest)} hours " +
                "in one file). Split it into shorter files on your Audiobookshelf server, then remove " +
                "this download and download it again."
        } else {
            "Couldn't play the downloaded file ($diagnostic). Try removing the download and downloading it again."
        }
    }

    private fun hours(sec: Double): Long = (sec / 3600).roundToLong()
}
