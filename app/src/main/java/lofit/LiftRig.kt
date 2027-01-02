package lofit

import kotlin.math.*

internal fun smooth(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}

internal fun Float.during(start: Float, end: Float) = smooth((this - start) / (end - start))

internal fun Joint.lateral(distance: Float) = copy(across = across + distance)

internal fun Joint.length() = sqrt(dot(this))

internal fun Joint.unit() = this * (1f / length())

/**
 * Place both sides around a rigid spine. Positive tilt bends the torso forward. Endpoints can be
 * pinned to the floor or equipment, or supplied by a straight limb. Knee and elbow poles
 * distinguish different bends for the same pair of endpoints.
 */
internal class LiftRig(
    val athlete: Athlete,
    val pelvis: Joint,
    val tilt: Float,
    val gaze: Float = tilt,
    val shoulderLift: Float = 0f,
    val twist: Float = 0f,
) {
    val chest = pelvis + up(athlete.spine, tilt)

    fun hip(s: Float) = pelvis.lateral(s * athlete.hip)

    private val shoulderCenter = chest + up(shoulderLift, tilt)
    private val span = up(athlete.shoulder, twist)
    private val shoulderAxis = up(span.x, tilt - 90f).lateral(-span.y)

    fun shoulder(s: Float) = shoulderCenter + shoulderAxis * s

    fun side(
        s: Float,
        ankle: Joint,
        grip: Joint,
        kneePole: Joint = Joint(1f, 0f),
        elbowPole: Joint = Joint(-1f, 0f, s * 0.4f),
        pitch: Float = 0f,
        turn: Float = 0f,
        knee: Joint? = null,
        elbow: Joint? = null,
        arm: Joint = shoulder(s),
    ): BodySide {
        val foot = up(19f, turn)
        return BodySide(
            hip(s),
            knee ?: bend(hip(s), ankle, athlete.thigh, athlete.shin, kneePole),
            ankle,
            ankle + Joint(-foot.y, 5f, foot.x * s),
            arm,
            elbow ?: athlete.elbow(arm, grip, elbowPole),
            grip,
            pitch,
        )
    }

    inline fun pose(bar: Joint? = null, arch: Float = 0f, side: (Float) -> BodySide): LiftPose {
        val neck = chest + up(10f, tilt)
        return LiftPose(
            side(-1f),
            side(1f),
            neck,
            neck + up(14f, gaze),
            bar?.let { Barbell(it) },
            twist,
            arch,
        )
    }
}

internal fun Athlete.standingHeight(stance: Float) =
    8f + projectedLength(thigh + shin, stance - hip)

internal fun Athlete.hangingHand(shoulder: Joint, s: Float, out: Float = 11f) =
    shoulder + Joint(0f, projectedLength(reach, out), s * out)
