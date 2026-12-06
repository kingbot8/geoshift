package app.geoshift.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Tracks continuous directional deflection on the floating joystick so holding the same heading for
 * the configured lock duration engages hands-free movement until unlocked or redirected.
 */
class JoystickLockTracker {
    var locked: Boolean = false
        private set
    var lockedDx: Float = 0f
        private set
    var lockedDy: Float = 0f
        private set
    var holdStartMs: Long = 0L
        private set
    var anchorHeadingDeg: Double = 0.0
        private set
    var progress: Float = 0f
        private set

    data class LockUpdate(
        val engagedNow: Boolean,
        val progress: Float,
        val locked: Boolean,
    )

    fun onInput(
        dx: Float,
        dy: Float,
        nowMs: Long,
        enabled: Boolean,
        lockDurationMs: Long,
    ): LockUpdate {
        if (!enabled || lockDurationMs <= 0L) {
            holdStartMs = 0L
            progress = if (locked) 1f else 0f
            return LockUpdate(engagedNow = false, progress = progress, locked = locked)
        }
        if (locked) {
            return LockUpdate(engagedNow = false, progress = 1f, locked = true)
        }
        val len = hypot(dx.toDouble(), dy.toDouble())
        if (len < MIN_DEFLECTION) {
            holdStartMs = 0L
            progress = 0f
            return LockUpdate(engagedNow = false, progress = 0f, locked = false)
        }
        val heading = Geo.normalizeBearing(Math.toDegrees(atan2(dx.toDouble(), (-dy).toDouble())))
        if (holdStartMs == 0L || angularDiff(heading, anchorHeadingDeg) > MAX_HEADING_DRIFT_DEG) {
            holdStartMs = nowMs
            anchorHeadingDeg = heading
            progress = 0f
            return LockUpdate(engagedNow = false, progress = 0f, locked = false)
        }
        val elapsed = (nowMs - holdStartMs).coerceAtLeast(0L)
        progress = (elapsed.toFloat() / lockDurationMs.toFloat()).coerceIn(0f, 1f)
        if (elapsed >= lockDurationMs) {
            locked = true
            lockedDx = dx
            lockedDy = dy
            holdStartMs = 0L
            progress = 1f
            return LockUpdate(engagedNow = true, progress = 1f, locked = true)
        }
        return LockUpdate(engagedNow = false, progress = progress, locked = false)
    }

    /** Called when the finger lifts off the stick. Returns true if locked movement should continue. */
    fun onRelease(): Boolean {
        holdStartMs = 0L
        if (locked) {
            progress = 1f
            return true
        }
        progress = 0f
        return false
    }

    fun unlock() {
        locked = false
        lockedDx = 0f
        lockedDy = 0f
        holdStartMs = 0L
        progress = 0f
    }

    companion object {
        const val MIN_DEFLECTION = 0.35
        const val MAX_HEADING_DRIFT_DEG = 22.0

        internal fun angularDiff(a: Double, b: Double): Double =
            abs(((a - b + 540.0) % 360.0) - 180.0)
    }
}
