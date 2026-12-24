package com.trentcowden.audiobookshelf

import com.trentcowden.audiobookshelf.screens.ActivityWatch
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Each test replays the calls LightActivity makes, in its order. */
class ActivityWatchTest {
    private val library = Any()
    private val player = Any()

    @Test
    fun openingAndLeavingAnotherScreenIsNotTeardown() {
        ActivityWatch.shown(library)
        ActivityWatch.hidden(library)
        ActivityWatch.shown(player)
        assertFalse(ActivityWatch.disposed(library))
        ActivityWatch.hidden(player)
        ActivityWatch.shown(library)
        assertFalse(ActivityWatch.disposed(player))
    }

    @Test
    fun theSdksOwnEditorScreenIsNotTeardown() {
        ActivityWatch.shown(library)
        ActivityWatch.hidden(library) // the editor never reports itself as shown
        assertFalse(ActivityWatch.disposed(library))
        ActivityWatch.shown(library)
        assertTrue(ActivityWatch.disposed(library), "teardown is still noticed afterwards")
    }

    @Test
    fun aDestroyedActivityIsTeardownOnce() {
        ActivityWatch.shown(player)
        ActivityWatch.shown(player) // every resume shows the screen again
        assertTrue(ActivityWatch.disposed(player))
        assertFalse(ActivityWatch.disposed(player))
    }

    @Test
    fun goingBackFromTheInitialScreenIsTeardown() {
        ActivityWatch.shown(library)
        ActivityWatch.hidden(library)
        ActivityWatch.shown(library) // onScreenDestroy
        assertTrue(ActivityWatch.disposed(library))
    }
}
