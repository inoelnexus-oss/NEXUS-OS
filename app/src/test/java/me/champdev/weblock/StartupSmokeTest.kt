package me.champdev.weblock

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StartupSmokeTest {

    @Test
    fun homeStartsAndTransitionsToAuthGateWhenClockAdvances() {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        val controller = Robolectric.buildActivity(Home::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val act = controller.get()
        assertNotNull(act)
        val next = shadowOf(act).nextStartedActivity
        assertNotNull("Expected Home to launch NexusComposeActivity auth gate", next)
        assertEquals(NexusComposeActivity::class.java.name, next.component?.className)
        controller.pause().stop().destroy()
    }

    @Test
    fun nexusComposeAuthGateStartsWithSpanishLocale() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("fmhyplay", Context.MODE_PRIVATE)
            .edit()
            .putString(AppLanguages.PREF_APP_LANG, "es")
            .commit()
        val intent = NexusComposeActivity.openAuthGate(ctx)
        val controller = Robolectric.buildActivity(NexusComposeActivity::class.java, intent).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(controller.get())
        controller.pause().stop().destroy()
    }

    @Test
    fun introActivityStartsWithoutCrash() {
        val controller = Robolectric.buildActivity(IntroActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(controller.get())
        controller.pause().stop().destroy()
    }

    @Test
    fun watchPartyActivityStartsOnSdk34WithoutReceiverException() {
        val controller = Robolectric.buildActivity(WatchPartyActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(controller.get())
        controller.pause().stop().destroy()
    }

    @Test
    fun clockEstimatorRejectsSpikeAndSelectsLowestRttOffset() {
        val est = LocalWatchPartyManager.ClockEstimator(5)
        // True host clock is +500ms ahead of guest clock
        est.recordSample(clientSendMs = 1000L, hostTsMs = 1520L, clientRecvMs = 1040L) // rtt 40, offset +500
        est.recordSample(clientSendMs = 2000L, hostTsMs = 2510L, clientRecvMs = 2020L) // rtt 20, offset +500 (best)
        est.recordSample(clientSendMs = 3000L, hostTsMs = 3530L, clientRecvMs = 3060L) // rtt 60, offset +500
        // Inject massive Wi-Fi queuing spike (rtt 400ms, skewed offset +900)
        est.recordSample(clientSendMs = 4000L, hostTsMs = 5100L, clientRecvMs = 4400L)
        assertEquals(500L, est.offsetMs())
        assertTrue("Expected smoothed RTT well below spike", est.rttMs() in 20L..120L)
        assertEquals(10500L, est.estimatedHostNow(10000L))
    }

    @Test
    fun driftCorrectionUsesTieredThresholdsAndHysteresis() {
        val synced = LocalWatchPartyManager.computeDriftCorrection(100L, 1.0f, false, false)
        assertEquals(LocalWatchPartyManager.DriftMode.NONE, synced.mode)
        assertEquals(LocalWatchPartyManager.SyncHealth.SYNCED, synced.health)
        assertEquals(1.0f, synced.playbackRate, 0.001f)

        val behind = LocalWatchPartyManager.computeDriftCorrection(450L, 1.0f, false, false)
        assertEquals(LocalWatchPartyManager.DriftMode.RATE_NUDGE, behind.mode)
        assertEquals(LocalWatchPartyManager.SyncHealth.DRIFTING, behind.health)
        assertTrue(behind.playbackRate > 1.0f)

        val ahead = LocalWatchPartyManager.computeDriftCorrection(-450L, 1.0f, false, false)
        assertEquals(LocalWatchPartyManager.DriftMode.RATE_NUDGE, ahead.mode)
        assertTrue(ahead.playbackRate < 1.0f)

        // Hysteresis keeps nudging at 150ms when already nudging, stops at 90ms
        val hold = LocalWatchPartyManager.computeDriftCorrection(150L, 1.0f, false, true)
        assertEquals(LocalWatchPartyManager.DriftMode.RATE_NUDGE, hold.mode)
        val release = LocalWatchPartyManager.computeDriftCorrection(90L, 1.0f, false, true)
        assertEquals(LocalWatchPartyManager.DriftMode.NONE, release.mode)

        // Large drift or forced seek uses HARD_SEEK
        val big = LocalWatchPartyManager.computeDriftCorrection(1400L, 1.0f, false, false)
        assertEquals(LocalWatchPartyManager.DriftMode.HARD_SEEK, big.mode)
        val forced = LocalWatchPartyManager.computeDriftCorrection(50L, 1.0f, true, false)
        assertEquals(LocalWatchPartyManager.DriftMode.HARD_SEEK, forced.mode)
    }
}
