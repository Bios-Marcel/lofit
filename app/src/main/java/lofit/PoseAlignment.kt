package lofit

import kotlin.math.abs

internal enum class PoseFeedback(val sound: Int? = null) {
    MATCH,
    UNRESOLVED,
    LEFT(R.raw.pose_left),
    RIGHT(R.raw.pose_right),
    FORWARD(R.raw.pose_forward),
    BACKWARD(R.raw.pose_backward),
    CLOSER(R.raw.pose_closer),
    AWAY(R.raw.pose_away),
}

// Positions in the visible 3:4 photo, independent of sensor resolution.
internal data class BodyPoint(val x: Float, val y: Float) {
    fun near(other: BodyPoint) = abs(x - other.x) <= .035f && abs(y - other.y) <= .04f
}

internal data class BodyFrame(
    val shoulders: BodyPoint,
    val hips: BodyPoint?,
    val shoulderSpan: Float,
    val noseOffset: Float?,
    val earHeight: Float? = null,
) {
    fun usableFor(pose: PhotoPose): Boolean {
        val torso = hips?.let { it.y - shoulders.y }
        if (torso != null && torso < .12f) return false
        // The model labels anatomical left/right in the image it sees, including selfies.
        // A close crop can place even the hips outside the frame.
        val profile = torso?.let { (it * .45f).coerceIn(.10f, .24f) } ?: .17f
        return when (pose) {
            PhotoPose.FRONT -> shoulderSpan > profile
            PhotoPose.BACK -> shoulderSpan < -profile
            PhotoPose.SIDE -> abs(shoulderSpan) <= profile
        }
    }

    fun matches(pose: PhotoPose, reference: BodyFrame?) =
        feedback(pose, reference, mirrored = false) == PoseFeedback.MATCH

    fun feedback(pose: PhotoPose, reference: BodyFrame?, mirrored: Boolean): PoseFeedback {
        if (!usableFor(pose)) return PoseFeedback.UNRESOLVED
        if (
            pose == PhotoPose.SIDE &&
                noseOffset != null &&
                reference?.noseOffset != null &&
                noseOffset * reference.noseOffset < 0 &&
                abs(noseOffset - reference.noseOffset) > .09f
        )
            return PoseFeedback.UNRESOLVED

        // Compare the same landmarks in both images. Averaging reduces joint jitter, but a
        // sideways step moves both points, so limit that shift to 1.5% of the photo width.
        val shoulderShift = shoulders.x - (reference?.shoulders?.x ?: .5f)
        val shift =
            if (hips != null && (reference == null || reference.hips != null)) {
                val hipShift = hips.x - (reference?.hips?.x ?: .5f)
                (shoulderShift + hipShift) / 2
            } else shoulderShift
        val centered = abs(shift) <= .015f
        val framed =
            if (reference == null) {
                shoulders.y in 0.12f..0.60f && abs(shoulderShift) <= .045f
            } else
                shoulders.near(reference.shoulders) &&
                    (hips == null || reference.hips == null || hips.near(reference.hips)) &&
                    abs(shoulderSpan - reference.shoulderSpan) <= .075f
        if (centered && framed) return PoseFeedback.MATCH

        // Use the size of the torso, not its vertical position, to estimate camera distance.
        if (reference != null) {
            if (hips != null && reference.hips != null) {
                val torsoDelta = (hips.y - shoulders.y) - (reference.hips.y - reference.shoulders.y)
                if (torsoDelta > .04f) return PoseFeedback.AWAY
                if (torsoDelta < -.04f) return PoseFeedback.CLOSER
            } else if (pose != PhotoPose.SIDE) {
                val widthDelta = abs(shoulderSpan) - abs(reference.shoulderSpan)
                if (widthDelta > .075f) return PoseFeedback.AWAY
                if (widthDelta < -.075f) return PoseFeedback.CLOSER
            } else if (earHeight != null && reference.earHeight != null) {
                // In a cropped profile the shoulder line can disappear regardless of distance.
                if (earHeight - reference.earHeight > .04f) return PoseFeedback.AWAY
                if (earHeight - reference.earHeight < -.04f) return PoseFeedback.CLOSER
            }
        }
        if (centered) return PoseFeedback.UNRESOLVED
        if (pose == PhotoPose.SIDE) {
            // Both the nose and the displacement are already in preview coordinates.
            if (noseOffset == null || abs(noseOffset) < .035f) return PoseFeedback.UNRESOLVED
            return if (shift * noseOffset < 0) PoseFeedback.FORWARD else PoseFeedback.BACKWARD
        }
        // Speak from the subject's perspective. Turning around reverses left and right.
        val rightIncreasesX = if (pose == PhotoPose.FRONT) mirrored else !mirrored
        return if ((shift > 0) == rightIncreasesX) PoseFeedback.LEFT else PoseFeedback.RIGHT
    }
}

/** Wait for a consistent correction and leave time to hear it and move. */
internal class PoseHints {
    private var candidate: PoseFeedback? = null
    private var since = 0L
    private var lastFrame = 0L
    private var nextPrompt = 0L

    fun update(feedback: PoseFeedback?, now: Long): PoseFeedback? {
        val hint = feedback?.takeIf { it.sound != null }
        if (hint != candidate || now - lastFrame > 500) {
            candidate = hint
            since = now
        }
        lastFrame = now
        if (hint == null || now - since < 500 || now < nextPrompt) return null
        nextPrompt = now + 3_000
        return hint
    }
}

/** Ignore brief matches and tracking dropouts. Chime once per sustained alignment. */
internal class PoseAlignment(autoCapture: Boolean = false) {
    enum class Action {
        NONE,
        MATCH,
        CAPTURE,
    }

    var armed = autoCapture
        private set

    var aligned = false
        private set

    private var since: Long? = null
    private var lastSample: Long? = null
    private var missedFrame = false

    fun update(matches: Boolean?, now: Long): Action {
        val gap = lastSample?.let { now - it } ?: 0L
        lastSample = now
        if (gap > 500) since = null
        val onTarget = matches == true
        if (onTarget == aligned) {
            // Tolerate a single lost detection, never a measured move out of position.
            if (matches == null && since != null && !missedFrame && gap <= 200) missedFrame = true
            else since = null
            return Action.NONE
        }
        val start =
            since
                ?: now.also {
                    since = it
                    missedFrame = false
                }
        if (now - start < 500) return Action.NONE
        aligned = onTarget
        since = null
        if (!aligned) return Action.NONE
        if (!armed) return Action.MATCH
        armed = false
        return Action.CAPTURE
    }
}
