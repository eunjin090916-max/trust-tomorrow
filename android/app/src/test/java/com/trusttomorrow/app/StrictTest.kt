package com.trusttomorrow.app

import com.trusttomorrow.app.core.Mode
import com.trusttomorrow.app.guard.Strict
import com.trusttomorrow.app.guard.Strict.ShadeAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrictTest {
    private val shade = "android.widget.FrameLayout"

    @Test
    fun shadeClosesOnlyDuringProtection() {
        assertEquals(ShadeAction.NONE, Strict.shadeAction(Mode.FREE, shade, false, false, 34))
        assertEquals(ShadeAction.DISMISS, Strict.shadeAction(Mode.LOCKED, shade, false, false, 34))
        assertEquals(ShadeAction.DISMISS, Strict.shadeAction(Mode.LIMITED, shade, false, false, 31))
        assertEquals(ShadeAction.BACK, Strict.shadeAction(Mode.LOCKED, shade, false, false, 30))
    }

    @Test
    fun callsLockScreenAndPowerMenuAreNeverTouched() {
        assertEquals(ShadeAction.NONE, Strict.shadeAction(Mode.LOCKED, shade, true, false, 34))
        assertEquals(ShadeAction.NONE, Strict.shadeAction(Mode.LOCKED, shade, false, true, 34))
        assertEquals(ShadeAction.NONE, Strict.shadeAction(Mode.LOCKED, "com.android.systemui.globalactions.GlobalActionsDialogLite", false, false, 34))
        assertEquals(ShadeAction.NONE, Strict.shadeAction(Mode.LOCKED, "com.android.systemui.volume.VolumeDialogImpl", false, false, 34))
    }

    @Test
    fun recentsScreenIsDetected() {
        assertTrue(Strict.isRecents("com.android.quickstep.RecentsActivity"))
        assertTrue(Strict.isRecents("com.android.systemui.recents.RecentsActivity"))
        assertFalse(Strict.isRecents("com.kakao.talk.activity.main.MainActivity"))
    }

    @Test
    fun lastForegroundSkipsTransientWindows() {
        val transient = { p: String, _: String -> p == "com.android.systemui" || p == "com.samsung.keyboard" }
        val events = listOf("com.kakao.talk" to "Main", "com.android.systemui" to "Shade", "com.samsung.keyboard" to "Ime")
        assertEquals("com.kakao.talk" to "Main", Strict.lastForeground(events, null, transient))
        assertEquals("com.youtube" to "Watch", Strict.lastForeground(emptyList(), "com.youtube" to "Watch", transient))
        assertEquals("com.youtube" to "Watch", Strict.lastForeground(listOf("com.android.systemui" to "x"), "com.youtube" to "Watch", transient))
    }
}
