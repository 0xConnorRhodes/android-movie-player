package com.connor.movieplayer.ui

import android.content.pm.ActivityInfo
import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Test

class OrientationLockTest {
    @Test fun mapsEveryRotation() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, orientationForRotation(Surface.ROTATION_0))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, orientationForRotation(Surface.ROTATION_90))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT, orientationForRotation(Surface.ROTATION_180))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE, orientationForRotation(Surface.ROTATION_270))
    }
}
