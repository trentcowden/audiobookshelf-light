package com.trentcowden.kol

import com.trentcowden.kol.api.FinalSync
import com.trentcowden.kol.api.MediaProgress
import com.trentcowden.kol.api.PlaybackSession
import com.trentcowden.kol.api.ProgressServer
import com.trentcowden.kol.api.SessionGoneException
import com.trentcowden.kol.api.Chapter
import com.trentcowden.kol.playback.ProgressPolicy
import com.trentcowden.kol.playback.ProgressPolicy.Decision
import com.trentcowden.kol.playback.ProgressSync
import com.trentcowden.kol.playback.TrackPosition
import com.trentcowden.kol.playback.FilePositionReader
import com.trentcowden.kol.playback.bookPositionMs
import com.trentcowden.kol.playback.chapterEndAfter
import com.trentcowden.kol.playback.trackPositionAt
import com.trentcowden.kol.storage.LocalPosition
import com.trentcowden.kol.storage.LocalPositions
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProgressPolicyTest {
    private fun local(pos: Double, at: Long, unsynced: Boolean) = LocalPosition(pos, 1000.0, at, unsynced)
    private fun server(pos: Double, at: Long) = MediaProgress(libraryItemId = "b", currentTime = pos, lastUpdate = at)

    @Test
    fun newestWins() {
        // Another device listened after this phone: take the server's spot.
        assertEquals(Decision.AdoptServer(500.0, 200), ProgressPolicy.reconcile(local(100.0, 100, true), server(500.0, 200)))
        // Never listened here: the server's spot.
        assertEquals(Decision.AdoptServer(500.0, 200), ProgressPolicy.reconcile(null, server(500.0, 200)))
        // Offline listening here is newer and unsent: send it.
        val newer = local(700.0, 300, true)
        assertEquals(Decision.SendLocal(newer), ProgressPolicy.reconcile(newer, server(500.0, 200)))
        assertEquals(Decision.SendLocal(newer), ProgressPolicy.reconcile(newer, null))
        // Newer but already sent, or nothing anywhere: nothing to do.
        assertEquals(Decision.InSync, ProgressPolicy.reconcile(local(700.0, 300, false), server(500.0, 200)))
        assertEquals(Decision.InSync, ProgressPolicy.reconcile(null, null))
        // A tie goes to the phone (the server isn't *newer*).
        assertEquals(Decision.InSync, ProgressPolicy.reconcile(local(100.0, 200, false), server(500.0, 200)))
    }

    @Test
    fun offlineUsesNewerOfPhoneAndLastListing() {
        assertEquals(500.0, ProgressPolicy.bestKnownPositionSec(local(100.0, 100, false), server(500.0, 200)))
        assertEquals(100.0, ProgressPolicy.bestKnownPositionSec(local(100.0, 300, false), server(500.0, 200)))
        assertEquals(500.0, ProgressPolicy.bestKnownPositionSec(null, server(500.0, 200)))
        assertEquals(0.0, ProgressPolicy.bestKnownPositionSec(null, null))
    }

    @Test
    fun rewindsOnlyAfterALongPause() {
        val now = 10_000_000L
        assertEquals(60_000, ProgressPolicy.rewindAfterPause(75_000, now - ProgressPolicy.REWIND_AFTER_PAUSE_MS, now))
        assertEquals(75_000, ProgressPolicy.rewindAfterPause(75_000, now - 60_000, now))
        assertEquals(75_000, ProgressPolicy.rewindAfterPause(75_000, 0, now)) // never paused
        assertEquals(0, ProgressPolicy.rewindAfterPause(5_000, 1, now)) // not before the start
    }

    @Test
    fun finishedBooksRestart() {
        assertEquals(0, ProgressPolicy.restartIfFinished(99_000, 100_000))
        assertEquals(97_000, ProgressPolicy.restartIfFinished(97_000, 100_000))
        assertEquals(5_000, ProgressPolicy.restartIfFinished(5_000, 0)) // unknown duration
    }

    @Test
    fun onlyRealMovementIsSaved() {
        assertTrue(ProgressPolicy.worthSaving(5_000, -1))
        assertFalse(ProgressPolicy.worthSaving(5_400, 5_000))
        assertTrue(ProgressPolicy.worthSaving(6_000, 5_000))
        assertTrue(ProgressPolicy.worthSaving(4_000, 5_000))
    }

    @Test
    fun adoptsOnlyARealJumpFromTheServer() {
        // Another device moved on: go there.
        assertEquals(600_000, ProgressPolicy.adoptedPositionMs(600.0, 100_000))
        // Within drift of where we are, or nothing newer on the server: stay.
        assertNull(ProgressPolicy.adoptedPositionMs(102.0, 100_000))
        assertNull(ProgressPolicy.adoptedPositionMs(null, 100_000))
        // Backwards counts too (someone rewound elsewhere).
        assertEquals(40_000, ProgressPolicy.adoptedPositionMs(40.0, 100_000))
    }

    @Test
    fun playSeeksWhenThePlayerIsElsewhere() {
        // The bug: the screen already showed the server's spot, so comparing
        // with the screen skipped the seek. The player is what has to move.
        assertTrue(ProgressPolicy.needsSeek(targetMs = 600_000, playerAtMs = 100_000))
        assertFalse(ProgressPolicy.needsSeek(targetMs = 100_000, playerAtMs = 100_400))
        assertTrue(ProgressPolicy.needsSeek(targetMs = 85_000, playerAtMs = 100_000)) // rewind after a pause
        assertTrue(ProgressPolicy.needsSeek(targetMs = 0, playerAtMs = null)) // unknown: seek to be sure
    }

    @Test
    fun aFileChangeWithoutANewPositionStartsTheNewFileAtZero() {
        // Found on the phone (2026-11-30): an end-of-chapter timer paused right at
        // the end of Genesis (file 1 of the split Bible); the player then moved to
        // file 2 while paused, and the screen showed 8:08:15 (file 2's start +
        // file 1's end position).
        val starts = listOf(0.0, 14_647.503)
        val reader = FilePositionReader()
        assertEquals(14_640_000, reader.withinMs(0, 14_640_000))
        assertEquals(14_647_504, reader.withinMs(0, 14_647_504)) // paused at the end
        // Index moves on, position not updated (no polling while paused).
        assertEquals(0, reader.withinMs(1, 14_647_504))
        assertEquals(14_647_503, bookPositionMs(starts, 1, reader.withinMs(1, 14_647_504)))
        // Still nothing new: still the start of file 2.
        assertEquals(0, reader.withinMs(1, 14_647_504))
        // Playing again: real positions in file 2 come through.
        assertEquals(250, reader.withinMs(1, 250))
        assertEquals(500, reader.withinMs(1, 500))
    }

    @Test
    fun aFileChangeWithANewPositionIsTrusted() {
        val reader = FilePositionReader()
        reader.withinMs(0, 10_000)
        // Index and position both changed (a seek into file 3, or a reconnect).
        assertEquals(42_000, reader.withinMs(2, 42_000))
        // A fresh reader (new player) trusts whatever it's first told.
        val fresh = FilePositionReader()
        assertEquals(10_000, fresh.withinMs(1, 10_000))
        // reset() forgets the last file, so a same-looking position isn't stale.
        reader.reset()
        assertEquals(42_000, reader.withinMs(3, 42_000))
    }

    @Test
    fun mapsMultiFileBooksOntoOneTimeline() {
        // Three files: 0–90 s, 90–180 s, 180–270.5 s.
        val starts = listOf(0.0, 90.0, 180.0)
        assertEquals(TrackPosition(0, 0), trackPositionAt(starts, 0))
        assertEquals(TrackPosition(0, 89_999), trackPositionAt(starts, 89_999))
        assertEquals(TrackPosition(1, 0), trackPositionAt(starts, 90_000))
        assertEquals(TrackPosition(1, 45_000), trackPositionAt(starts, 135_000))
        assertEquals(TrackPosition(2, 90_500), trackPositionAt(starts, 270_500))
        assertEquals(TrackPosition(0, 0), trackPositionAt(starts, -10)) // clamps
        for (ms in listOf(0L, 89_999L, 90_000L, 135_000L, 200_123L)) {
            val at = trackPositionAt(starts, ms)
            assertEquals(ms, bookPositionMs(starts, at.index, at.withinMs))
        }
        // Single-file books: the timeline is the file.
        assertEquals(TrackPosition(0, 42_000), trackPositionAt(listOf(0.0), 42_000))
    }

    @Test
    fun endOfChapterTimerTargetsTheCurrentChapter() {
        val chapters = listOf(Chapter(0, 0.0, 60.5, "One"), Chapter(1, 60.5, 120.0, "Two"))
        assertEquals(60_500, chapterEndAfter(chapters, 10_000))
        assertEquals(120_000, chapterEndAfter(chapters, 60_500))
        assertEquals(120_000, chapterEndAfter(chapters, 500_000)) // past the end: the last chapter
        assertNull(chapterEndAfter(emptyList(), 0))
    }
}

/** Records what reaches the "server". [online] = false makes every call fail like no signal. */
private class FakeServer : ProgressServer {
    var online = true
    var progress: MediaProgress? = null
    var sessionGone = false
    var delayMs = 0L
    val calls = mutableListOf<String>()

    private fun check() {
        if (!online) throw IOException("offline")
    }

    override suspend fun progressFor(itemId: String): MediaProgress? = check().let { progress }

    override suspend fun patchProgress(itemId: String, currentTimeSec: Double, durationSec: Double) {
        check()
        calls += "patch $currentTimeSec"
    }

    override suspend fun startPlayback(itemId: String): PlaybackSession {
        check()
        calls += "start"
        return PlaybackSession("s1", itemId)
    }

    override suspend fun syncSession(sessionId: String, currentTimeSec: Double, timeListenedSec: Double, durationSec: Double) {
        check()
        kotlinx.coroutines.delay(delayMs)
        if (sessionGone) throw SessionGoneException()
        calls += "sync $currentTimeSec listened $timeListenedSec"
    }

    override suspend fun closeSession(sessionId: String, final: FinalSync?) {
        check()
        kotlinx.coroutines.delay(delayMs)
        calls += if (final == null) "close" else "close ${final.currentTimeSec}"
    }
}

private class FakeLocal(var now: () -> Long) : LocalPositions {
    val positions = mutableMapOf<String, LocalPosition>()
    override fun get(itemId: String) = positions[itemId]
    override fun save(itemId: String, positionSec: Double, durationSec: Double): Long {
        val at = now()
        positions[itemId] = LocalPosition(positionSec, durationSec, at, unsynced = true)
        return at
    }
    override fun adoptServer(itemId: String, positionSec: Double, durationSec: Double, updatedAt: Long) {
        positions[itemId] = LocalPosition(positionSec, durationSec, updatedAt, unsynced = false)
    }
    override fun markSynced(itemId: String, at: Long) {
        val p = positions[itemId] ?: return
        if (p.updatedAt <= at) positions[itemId] = p.copy(unsynced = false)
    }
}

class ProgressSyncTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private var clock = 1_000_000L
    private val server = FakeServer()
    private val local = FakeLocal { clock }
    private val sync = ProgressSync(server, local, scope, dispatcher) { clock }

    @Test
    fun adoptsANewerServerPosition() = scope.runTest {
        local.positions["b"] = LocalPosition(100.0, 1000.0, 100, unsynced = false)
        server.progress = MediaProgress(libraryItemId = "b", currentTime = 600.0, lastUpdate = 200)
        assertEquals(600.0, sync.reconcile("b", 1000.0))
        assertEquals(LocalPosition(600.0, 1000.0, 200, unsynced = false), local.positions["b"])
    }

    @Test
    fun sendsNewerOfflineListening() = scope.runTest {
        local.positions["b"] = LocalPosition(700.0, 1000.0, 300, unsynced = true)
        server.progress = MediaProgress(libraryItemId = "b", currentTime = 600.0, lastUpdate = 200)
        assertNull(sync.reconcile("b", 1000.0))
        assertEquals(listOf("patch 700.0"), server.calls)
        assertFalse(local.positions["b"]!!.unsynced)
    }

    @Test
    fun offlineReconcileFailsWithoutTouchingThePhone() = scope.runTest {
        server.online = false
        val before = LocalPosition(700.0, 1000.0, 300, unsynced = true)
        local.positions["b"] = before
        assertTrue(sync.tryReconcile("b", 1000.0).isFailure)
        assertEquals(before, local.positions["b"])
    }

    @Test
    fun loggingOutSendsEveryBooksProgress() = scope.runTest {
        local.positions["a"] = LocalPosition(50.0, 1000.0, 300, unsynced = true)
        local.positions["b"] = LocalPosition(700.0, 1000.0, 300, unsynced = true)
        assertEquals(emptySet(), sync.sendUnsent(local.positions.toMap()))
        assertEquals(listOf("patch 50.0", "patch 700.0"), server.calls)
        assertTrue(local.positions.values.none { it.unsynced })
    }

    @Test
    fun loggingOutOfflineReportsWhatWouldBeLost() = scope.runTest {
        server.online = false
        local.positions["a"] = LocalPosition(50.0, 1000.0, 300, unsynced = true)
        local.positions["b"] = LocalPosition(700.0, 1000.0, 300, unsynced = true)
        val before = local.positions.toMap()
        assertEquals(setOf("a", "b"), sync.sendUnsent(before))
        assertEquals(before, local.positions.toMap())
    }

    /**
     * Paused here, listened on another device, came back: the phone takes the
     * other device's spot and never sends its old one back.
     */
    @Test
    fun resumingAfterAnotherDeviceKeepsItsProgress() = scope.runTest {
        sync.adopt(PlaybackSession("s1", "b"))
        // Listened to 100 s here, paused, and that reached the server.
        sync.markSaved(-1)
        sync.saveLocal("b", 100_000, 1000.0)
        sync.syncNow("b", 100_000, 1000.0)
        testScheduler.advanceUntilIdle()
        server.calls.clear()
        // Later, another device listens to 600 s.
        clock += 30 * 60_000
        server.progress = MediaProgress(libraryItemId = "b", currentTime = 600.0, lastUpdate = clock)
        clock += 60_000
        // Opening the player / pressing Play checks the server first.
        val serverSec = sync.reconcile("b", 1000.0)
        val adopted = ProgressPolicy.adoptedPositionMs(serverSec, shownMs = 100_000)
        assertEquals(600_000, adopted)
        sync.markSaved(adopted!!)
        // Playback starts from there; nothing old goes up, and the next real
        // progress is the new spot.
        sync.saveLocal("b", 600_000, 1000.0)
        sync.syncNow("b", 600_000, 1000.0)
        testScheduler.advanceUntilIdle()
        assertTrue(server.calls.none { it.startsWith("sync 100") || it.startsWith("patch 100") })
        sync.saveLocal("b", 605_000, 1000.0)
        sync.syncNow("b", 605_000, 1000.0)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("sync 605.0 listened 0.0"), server.calls)
    }

    @Test
    fun aRestampedOldPositionWouldBeatTheOtherDevice() = scope.runTest {
        // Why resuming must not re-save before checking the server: saving the
        // old spot again (it drifted a second while paused) makes it the newest.
        local.positions["b"] = LocalPosition(100.0, 1000.0, clock, unsynced = false)
        server.progress = MediaProgress(libraryItemId = "b", currentTime = 600.0, lastUpdate = clock + 60_000)
        clock += 120_000
        sync.markSaved(100_000)
        sync.saveLocal("b", 101_500, 1000.0)
        assertNull(sync.reconcile("b", 1000.0))
        assertEquals(listOf("patch 101.5"), server.calls)
    }

    @Test
    fun savesOnlyMovement() {
        sync.markSaved(10_000)
        sync.saveLocal("b", 10_400, 1000.0)
        assertNull(local.positions["b"])
        sync.saveLocal("b", 12_000, 1000.0)
        assertEquals(12.0, local.positions["b"]!!.positionSec)
    }

    @Test
    fun syncsPositionAndListeningTime() = scope.runTest {
        sync.adopt(PlaybackSession("s1", "b"))
        sync.markSaved(-1)
        sync.tick(wasPlaying = false, isPlaying = true)
        clock += 3_000
        sync.tick(wasPlaying = true, isPlaying = true)
        sync.saveLocal("b", 20_000, 1000.0)
        sync.syncNow("b", 20_000, 1000.0)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("sync 20.0 listened 3.0"), server.calls)
        assertFalse(local.positions["b"]!!.unsynced)
        // Nothing new since: nothing is sent.
        sync.syncNow("b", 20_000, 1000.0)
        testScheduler.advanceUntilIdle()
        assertEquals(1, server.calls.size)
    }

    @Test
    fun offlineSyncKeepsListeningTimeForLater() = scope.runTest {
        sync.adopt(PlaybackSession("s1", "b"))
        sync.markSaved(-1)
        sync.tick(wasPlaying = false, isPlaying = true)
        clock += 4_000
        sync.tick(wasPlaying = true, isPlaying = true)
        sync.saveLocal("b", 30_000, 1000.0)
        server.online = false
        sync.syncNow("b", 30_000, 1000.0)
        testScheduler.advanceUntilIdle()
        assertTrue(local.positions["b"]!!.unsynced)
        server.online = true
        sync.syncNow("b", 30_000, 1000.0)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("sync 30.0 listened 4.0"), server.calls)
    }

    @Test
    fun aDroppedSessionFallsBackToWritingProgress() = scope.runTest {
        sync.adopt(PlaybackSession("s1", "b"))
        sync.markSaved(-1)
        server.sessionGone = true
        sync.saveLocal("b", 40_000, 1000.0)
        sync.syncNow("b", 40_000, 1000.0)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("patch 40.0"), server.calls)
        // From now on progress is written directly, without trying the dead session.
        clock += 1_000
        sync.saveLocal("b", 50_000, 1000.0)
        sync.syncNow("b", 50_000, 1000.0)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("patch 40.0", "patch 50.0"), server.calls)
    }

    @Test
    fun aSlowServerGetsOnePositionAtATimeThenTheNewest() = scope.runTest {
        sync.adopt(PlaybackSession("s1", "b"))
        sync.markSaved(-1)
        server.delayMs = 5_000
        for (sec in listOf(10, 20, 30)) {
            clock += 1_000
            sync.saveLocal("b", sec * 1000L, 1000.0)
            sync.syncNow("b", sec * 1000L, 1000.0)
            testScheduler.advanceTimeBy(1_000)
        }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("sync 10.0 listened 0.0", "sync 30.0 listened 0.0"), server.calls)
        assertFalse(local.positions["b"]!!.unsynced)
    }

    @Test
    fun aHungSyncIsDroppedAndTheNextOneGoesThrough() = scope.runTest {
        sync.adopt(PlaybackSession("s1", "b"))
        sync.markSaved(-1)
        server.delayMs = 60_000
        sync.saveLocal("b", 10_000, 1000.0)
        sync.syncNow("b", 10_000, 1000.0)
        testScheduler.advanceUntilIdle()
        assertTrue(local.positions["b"]!!.unsynced)
        server.delayMs = 0
        sync.syncNow("b", 10_000, 1000.0)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("sync 10.0 listened 0.0"), server.calls)
        assertFalse(local.positions["b"]!!.unsynced)
    }

    @Test
    fun closingInTheBackgroundSavesAtOnceAndSendsAfterAnEarlierSync() = scope.runTest {
        sync.adopt(PlaybackSession("s1", "b"))
        sync.markSaved(-1)
        server.delayMs = 3_000
        sync.saveLocal("b", 10_000, 1000.0)
        sync.syncNow("b", 10_000, 1000.0)
        testScheduler.advanceTimeBy(1_000)
        clock += 1_000
        sync.closeInBackground("b", 70_000, 1000.0)
        assertEquals(70.0, local.positions["b"]!!.positionSec)
        assertNull(sync.session)
        assertTrue(server.calls.isEmpty())
        sync.awaitClosed()
        assertEquals(listOf("sync 10.0 listened 0.0", "close 70.0"), server.calls)
        assertFalse(local.positions["b"]!!.unsynced)
    }

    @Test
    fun closingWithNothingNewDoesNotSendAnOldPosition() = scope.runTest {
        sync.adopt(PlaybackSession("s1", "b"))
        sync.markSaved(60_000)
        sync.close("b", 60_000, 1000.0)
        assertEquals(listOf("close"), server.calls)
        assertNull(sync.session)
    }

    @Test
    fun closingSendsTheFinalPosition() = scope.runTest {
        sync.adopt(PlaybackSession("s1", "b"))
        sync.markSaved(-1)
        sync.close("b", 70_000, 1000.0)
        assertEquals(listOf("close 70.0"), server.calls)
        assertFalse(local.positions["b"]!!.unsynced)
    }

    @Test
    fun closingOfflineWritesProgressLater() = scope.runTest {
        // No session (offline when the book opened): the final position is patched.
        sync.markSaved(-1)
        sync.close("b", 80_000, 1000.0)
        assertEquals(listOf("patch 80.0"), server.calls)
    }
}
