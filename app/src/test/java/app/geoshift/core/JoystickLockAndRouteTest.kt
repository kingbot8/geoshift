package app.geoshift.core

import app.geoshift.data.Runtime
import app.geoshift.data.SimMode
import app.geoshift.data.exitRouteModeRuntime
import app.geoshift.data.stepRuntimeWithJoystick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JoystickLockAndRouteTest {

    @Test
    fun lockEngagesAfterConsistentHeadingDurationAndResetsOnDriftOrLowDeflection() {
        val tracker = JoystickLockTracker()
        // Initial push North for 1s -> 33% progress, not locked.
        val u1 = tracker.onInput(0f, -0.8f, nowMs = 1000L, enabled = true, lockDurationMs = 3000L)
        assertFalse(u1.engagedNow || u1.locked)
        assertEquals(0f, u1.progress, 1e-4f)

        val u2 = tracker.onInput(0.05f, -0.85f, nowMs = 2500L, enabled = true, lockDurationMs = 3000L)
        assertFalse(u2.engagedNow || u2.locked)
        assertEquals(0.5f, u2.progress, 0.02f)

        // Turn sharply East (> 22 deg drift) -> resets hold timer.
        val uDrift = tracker.onInput(0.8f, 0f, nowMs = 3500L, enabled = true, lockDurationMs = 3000L)
        assertFalse(uDrift.engagedNow || uDrift.locked)
        assertEquals(0f, uDrift.progress, 1e-4f)

        // Hold East steadily until 3000ms elapses -> engages lock.
        val uPre = tracker.onInput(0.82f, 0.02f, nowMs = 5500L, enabled = true, lockDurationMs = 3000L)
        assertFalse(uPre.locked)
        val uLock = tracker.onInput(0.82f, 0.02f, nowMs = 6600L, enabled = true, lockDurationMs = 3000L)
        assertTrue(uLock.engagedNow)
        assertTrue(uLock.locked)
        assertEquals(1f, uLock.progress, 1e-4f)

        // Releasing finger preserves movement while locked.
        assertTrue(tracker.onRelease())
        assertEquals(0.82f, tracker.lockedDx, 1e-4f)
        assertEquals(0.02f, tracker.lockedDy, 1e-4f)

        // Manual unlock stops movement cleanly.
        tracker.unlock()
        assertFalse(tracker.locked)
        assertFalse(tracker.onRelease())
    }

    @Test
    fun lockDoesNotEngageForLowDeflectionOrDisabledSetting() {
        val tracker = JoystickLockTracker()
        val tiny = tracker.onInput(0.2f, 0.1f, nowMs = 1000L, enabled = true, lockDurationMs = 1000L)
        assertFalse(tiny.locked)
        assertEquals(0f, tiny.progress, 1e-4f)

        val disabled = tracker.onInput(0.9f, 0f, nowMs = 5000L, enabled = false, lockDurationMs = 1000L)
        assertFalse(disabled.locked)
        assertEquals(0f, disabled.progress, 1e-4f)
    }

    @Test
    fun joystickAutoPausesActiveRouteWhilePreservingRouteProgressAndAllowsResumingOrExiting() {
        val start = LatLon(39.9000, 116.4000)
        val end = Geo.move(start, 1000.0, 90.0)
        val plan = RoutePlan("route-1", listOf(start, end))
        val anchor = RouteAnchor("route-1", distance = 200.0, at = 10_000L, speed = 5.0, repeat = Repeat.ONCE)
        val runningRoute = Runtime(
            enabled = true,
            paused = false,
            mode = SimMode.ROUTE,
            position = start,
            routeId = "route-1",
            routeName = "长安街",
            anchor = anchor,
            progress = 0.2,
            routeIndex = 0,
        )

        // First joystick push moves North 10 m and auto-pauses the route instead of cancelling it.
        val (pausedByStick, pausedNow) = stepRuntimeWithJoystick(runningRoute, metres = 10.0, heading = 0.0, speed = 3.0, nowMs = 20_000L, plan = plan)
        assertTrue(pausedNow)
        assertEquals(SimMode.ROUTE, pausedByStick.mode)
        assertTrue(pausedByStick.paused)
        assertEquals("route-1", pausedByStick.routeId)
        assertEquals("长安街", pausedByStick.routeName)
        assertNotNull(pausedByStick.anchor)
        assertTrue(pausedByStick.anchor!!.distance > 200.0)
        assertTrue(pausedByStick.progress > 0.2)

        // Subsequent joystick push while paused moves from the paused off-route position without re-triggering pause toast.
        val (steppedMore, secondPause) = stepRuntimeWithJoystick(pausedByStick, metres = 15.0, heading = 90.0, speed = 3.0, nowMs = 21_000L, plan = null)
        assertFalse(secondPause)
        assertTrue(steppedMore.paused)
        assertEquals(SimMode.ROUTE, steppedMore.mode)
        assertNotNull(steppedMore.anchor)
        assertEquals(15.0, Geo.distance(pausedByStick.position, steppedMore.position), 0.5)

        // Exiting route cleanly switches to POINT at the current off-route position without stopping simulation.
        val pointAfterExit = exitRouteModeRuntime(steppedMore)
        assertTrue(pointAfterExit.enabled)
        assertFalse(pointAfterExit.routeMode)
        assertFalse(pointAfterExit.paused)
        assertNull(pointAfterExit.anchor)
        assertEquals("", pointAfterExit.routeId)
        assertEquals(steppedMore.position, pointAfterExit.position)
    }

    @Test
    fun fixBuilderHonorsJoystickMovedPositionWhenPausedRouteSendsNullRoute() {
        val offRoutePos = LatLon(39.9150, 116.4250)
        val cfg = SimConfig(active = true, paused = false, position = offRoutePos, speed = 3.0, bearing = 90.0, route = null, noiseSeed = 11L)
        val clock = TestClock(elapsed = 50_000L)
        val fix = FixBuilder.build(cfg, "gps", 0L, clock, plan = null)
        assertTrue(Geo.distance(offRoutePos, fix.point) <= 3.0)
        assertEquals(3.0f, fix.speed!!, 0.1f)
    }
}
