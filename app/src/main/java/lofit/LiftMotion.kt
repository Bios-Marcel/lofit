package lofit

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Centimetres forward, down and across, measured from the floor between the feet. */
internal data class Joint(val x: Float, val y: Float, val across: Float = 0f) {
    operator fun plus(other: Joint) = Joint(x + other.x, y + other.y, across + other.across)

    operator fun minus(other: Joint) = Joint(x - other.x, y - other.y, across - other.across)

    operator fun times(scale: Float) = Joint(x * scale, y * scale, across * scale)

    fun dot(other: Joint) = x * other.x + y * other.y + across * other.across

    fun towards(other: Joint, fraction: Float) = this + (other - this) * fraction
}

internal data class BodySide(
    val hip: Joint,
    val knee: Joint,
    val ankle: Joint,
    val toe: Joint,
    val shoulder: Joint,
    val elbow: Joint,
    val grip: Joint,
    val footPitch: Float = 0f,
)

internal data class Barbell(val centre: Joint, val axis: Joint = Joint(0f, 0f, 108f)) {

    fun at(fraction: Float) = centre + axis * fraction
}

internal data class LiftPose(
    val near: BodySide,
    val far: BodySide,
    val neck: Joint,
    val head: Joint,
    val bar: Barbell? = null,
)

// Proportions from the two style sheets, normalised to a common drawing height.
// Shoulder and hip spans are distances from the centre to a joint.
internal enum class Athlete(
    val shin: Float,
    val thigh: Float,
    val spine: Float,
    val shoulder: Float,
    val hip: Float,
    val reach: Float,
) {
    MALE(45f, 40f, 50f, 18f, 9f, 64f),
    FEMALE(45f, 42f, 48f, 16.5f, 10f, 62f),
}

// Interpolate the joint angles before posing either skeleton. Interpolating
// screen positions would shorten rotating limbs between keyframes.
private data class Angles(val shin: Int, val thigh: Int, val spine: Int, val head: Int)

internal enum class LiftMotion(
    val exerciseId: Long,
    private vararg val keys: Angles,
) {
    ROMANIAN_DEADLIFT(
        catalogId("barbell-romanian-deadlift"),
        Angles(5, 6, 4, 2),
        Angles(4, 15, 21, 10),
        Angles(3, 24, 38, 19),
        Angles(1, 28, 55, 29),
        Angles(0, 33, 72, 39),
    ),
    BARBELL_SQUAT(
        catalogId("barbell-squat"),
        Angles(3, 2, 8, 2),
        Angles(12, 25, 19, 5),
        Angles(21, 49, 28, 8),
        Angles(28, 73, 31, 11),
        Angles(33, 95, 29, 12),
    ),
    BENCH_PRESS(catalogId("bench-press")),
    BULGARIAN_SPLIT_SQUAT(catalogId("dumbbell-bulgarian-split-squat")),
    COSSACK_SQUAT(catalogId("cossack-squat"));

    val durationMs
        get() = if (this == COSSACK_SQUAT) 2 * DURATION_MS else DURATION_MS

    val defaultAngle
        get() =
            when (this) {
                COSSACK_SQUAT -> 15f
                BENCH_PRESS -> 34f
                else -> 52f
            }

    fun pose(millis: Int, athlete: Athlete): LiftPose {
        val time = millis.coerceIn(0, durationMs) % DURATION_MS
        val depth =
            when {
                time < 2000 -> time / 2000f
                time < 3500 -> (3500 - time) / 1500f
                else -> 0f
            }
        val phase = depth * depth * (3 - 2 * depth)
        return when (this) {
            BENCH_PRESS -> athlete.benchPress(phase)
            BULGARIAN_SPLIT_SQUAT -> athlete.bulgarianSplitSquat(phase)
            COSSACK_SQUAT -> {
                val secondSide = phase > 0f && millis >= DURATION_MS
                athlete.cossack(phase, if (secondSide) 1f else -1f)
            }
            ROMANIAN_DEADLIFT,
            BARBELL_SQUAT -> poseFromAngles(phase, athlete)
        }
    }

    private fun poseFromAngles(phase: Float, athlete: Athlete): LiftPose {
        val position = phase * keys.lastIndex
        val index = position.toInt().coerceAtMost(keys.lastIndex - 1)
        val t = position - index
        // Catmull-Rom interpolation through the five poses.
        fun angle(get: (Angles) -> Int): Float {
            val a = get(keys[index])
            val b = get(keys[index + 1])
            val before = get(keys[maxOf(0, index - 1)])
            val after = get(keys[minOf(keys.lastIndex, index + 2)])
            return a +
                (b - a) * t * t * (3 - 2 * t) +
                ((b - before) * (1 - t) - (after - a) * t) * t * (1 - t) / 2
        }
        val shin = angle { it.shin }
        val thigh = angle { it.thigh }
        val spine = angle { it.spine }
        val head = angle { it.head }
        return if (this == ROMANIAN_DEADLIFT) athlete.hinge(shin, thigh, spine, head)
        else athlete.squat(shin, thigh, spine, head)
    }

    companion object {
        const val DURATION_MS = 4000
    }
}

private fun up(length: Float, degrees: Float): Joint {
    val radians = Math.toRadians(degrees.toDouble()).toFloat()
    return Joint(length * sin(radians), -length * cos(radians))
}

// Only the component in the sagittal plane contributes to the forward and vertical travel.
private fun projectedLength(length: Float, lateral: Float) =
    sqrt(length * length - lateral * lateral)

private fun Athlete.hinge(shin: Float, thigh: Float, spine: Float, head: Float): LiftPose {
    val ankle = Joint(0f, -8f)
    val knee = ankle + up(this.shin, shin)
    val stance = 17f
    val hip = knee + up(projectedLength(this.thigh, stance - this.hip), -thigh)
    val shoulder = hip + up(this.spine, spine)
    val neck = shoulder + up(10f, spine) + Joint(2.5f, 0f)
    val centre = neck + up(14f, head)
    // Keep an overhand grip just outside the legs, arms long and bar close.
    val forward = knee.x + 13f - shoulder.x
    val barCentre = shoulder + Joint(forward, sqrt(reach * reach - forward * forward - 4f * 4f))
    val bar = Barbell(barCentre)
    fun side(sign: Float): BodySide {
        val foot = sign * stance
        val arm = shoulder.copy(across = sign * this.shoulder)
        val grip = bar.at(sign * (this.shoulder + 4f) / 108f)
        return BodySide(
            hip.copy(across = sign * this.hip),
            knee.copy(across = foot),
            ankle.copy(across = foot),
            Joint(19f, -3f, foot + sign * 2f),
            arm,
            arm.towards(grip, 0.49f),
            grip,
        )
    }
    return LiftPose(side(-1f), side(1f), neck, centre, bar)
}

// Account for lateral travel before projecting the fixed-length leg bones.
private fun Athlete.squat(shin: Float, thigh: Float, spine: Float, head: Float): LiftPose {
    val ankle = Joint(0f, -8f)
    val stance = 21f
    val kneeOut = up(this.shin, shin).x * 0.45f - 3f
    val knee = ankle + up(projectedLength(this.shin, kneeOut), shin)
    val hip = knee + up(projectedLength(this.thigh, stance + kneeOut - this.hip), -thigh)
    val shoulder = hip + up(this.spine, spine)
    val neck = shoulder + up(10f, spine)
    val bar = Barbell(shoulder + up(8f, spine - 90) + up(5f, spine))
    fun side(sign: Float): BodySide {
        val grip = bar.at(sign * (this.shoulder + 21f) / 108f)
        val arm = shoulder.copy(across = sign * this.shoulder)
        val elbow = elbow(arm, grip, Joint(-0.45f, 1f))
        return BodySide(
            hip.copy(across = sign * this.hip),
            knee.copy(across = sign * (stance + kneeOut)),
            ankle.copy(across = sign * stance),
            Joint(19f, -3f, sign * (stance + 8f)),
            arm,
            elbow,
            grip,
        )
    }
    return LiftPose(side(-1f), side(1f), neck, neck + up(14f, head), bar)
}

// Intersect the two bone-length spheres. The pole selects the bend direction around their axis.
private fun bend(start: Joint, end: Joint, first: Float, second: Float, pole: Joint): Joint {
    val axis = end - start
    val length = sqrt(axis.dot(axis))
    val direction = axis * (1f / length)
    val along = (first * first - second * second + length * length) / (2 * length)
    val normal = pole - direction * pole.dot(direction)
    val radiusSquared = (first * first - along * along).coerceAtLeast(0f)
    return start + direction * along + normal * sqrt(radiusSquared / normal.dot(normal))
}

private fun Athlete.elbow(shoulder: Joint, grip: Joint, pole: Joint) =
    bend(shoulder, grip, reach * 0.49f, reach * 0.51f, pole)

internal const val BENCH_HEIGHT = 42f
internal const val REAR_SUPPORT_X = -65f
internal const val REAR_SUPPORT_HEIGHT = 35f

private fun Athlete.benchPress(depth: Float): LiftPose {
    val hip = Joint(6f, -BENCH_HEIGHT - 12f)
    val shoulder = hip + Joint(-spine, 0.5f)
    val neck = shoulder + Joint(-10f, 0.5f)
    val gripWidth = 22f
    val top = shoulder + Joint(0f, -projectedLength(reach, gripWidth))
    val bottom = shoulder + Joint(14f, -15.5f)
    val bar = Barbell(top.towards(bottom, depth))
    fun side(sign: Float): BodySide {
        val pelvis = hip.copy(across = sign * this.hip)
        val ankle = Joint(43f, -8f, sign * 32f)
        val knee = bend(pelvis, ankle, thigh, shin, Joint(1f, 0f, sign * 0.4f))
        val arm = shoulder.copy(across = sign * this.shoulder)
        val grip = bar.at(sign * (this.shoulder + gripWidth) / 108f)
        return BodySide(
            pelvis,
            knee,
            ankle,
            ankle + Joint(19f, 5f, sign * 6f),
            arm,
            elbow(arm, grip, Joint(0f, 1f)),
            grip,
        )
    }
    return LiftPose(side(-1f), side(1f), neck, neck + Joint(-14f, 0f), bar)
}

private fun Athlete.bulgarianSplitSquat(depth: Float): LiftPose {
    val hip = Joint(-1f + 9f * depth, -82f + 33f * depth)
    // Rest the toe box on the pad with the sole facing up.
    val rearPitch = 137f
    val angle = Math.toRadians(rearPitch.toDouble()).toFloat()
    val rearHeight = REAR_SUPPORT_HEIGHT + 20f * sin(angle) + 4f * cos(angle)
    val tilt = 10f + depth * 13f
    val shoulder = hip + up(spine, tilt)
    val neck = shoulder + up(10f, tilt)
    fun side(sign: Float): BodySide {
        val front = sign < 0
        val pelvis = hip.copy(across = sign * this.hip)
        val ankle =
            if (front) Joint(38f, -8f, -13f) else Joint(REAR_SUPPORT_X + 16f, -rearHeight, 13f)
        val pitch = if (front) 0f else rearPitch
        val knee = bend(pelvis, ankle, thigh, shin, if (front) Joint(1f, 0f) else Joint(0f, 1f))
        val arm = shoulder.copy(across = sign * this.shoulder)
        val grip = arm + Joint(0f, projectedLength(reach, 10f), sign * 10f)
        val elbow = arm.towards(grip, 0.49f)
        return BodySide(pelvis, knee, ankle, ankle + Joint(19f, 5f), arm, elbow, grip, pitch)
    }
    return LiftPose(side(-1f), side(1f), neck, neck + up(14f, tilt * 0.35f))
}

private fun Athlete.cossack(depth: Float, workingSide: Float): LiftPose {
    val stance = 54f
    val stride = shin + thigh
    val startHeight = 8f + projectedLength(stride, stance - hip)
    val height = startHeight + (39f - startHeight) * depth
    val back = -17f * depth
    // Pivot the straight leg's shoe about its heel as the toes lift.
    val pitch = -60f * depth
    val angle = Math.toRadians(pitch.toDouble()).toFloat()
    val heel = 7f * cos(angle) + 8f * sin(angle) - 7f
    val rise = 8f * cos(angle) - 7f * sin(angle)
    val fixed = Joint(0f, -8f, workingSide * stance)
    val extended = Joint(heel * 0.6f, -rise, -workingSide * (stance + heel * 0.8f))
    val dx = back - extended.x
    val dy = -height - extended.y
    val shift =
        if (depth == 0f) 0f
        else sqrt(stride * stride - dx * dx - dy * dy) + hip - stance - heel * 0.8f
    val pelvis = Joint(back, -height, workingSide * shift)
    val tilt = 5f + depth * 24f
    val shoulder = pelvis + up(spine, tilt)
    val neck = shoulder + up(10f, tilt)
    fun side(sign: Float): BodySide {
        val working = sign == workingSide
        val ankle = if (working) fixed else extended
        val hipJoint = pelvis + Joint(0f, 0f, sign * hip)
        val knee =
            if (working) bend(hipJoint, ankle, thigh, shin, Joint(1f, 0f, sign * 0.55f))
            else hipJoint.towards(ankle, thigh / stride)
        val arm = shoulder + Joint(0f, 0f, sign * this.shoulder)
        val grip = shoulder + Joint(23f, 0f, sign * 6f)
        return BodySide(
            hipJoint,
            knee,
            ankle,
            ankle + Joint(12f, 5f, sign * 16f),
            arm,
            elbow(arm, grip, Joint(0f, 1f, sign * 0.4f)),
            grip,
            if (working) 0f else pitch,
        )
    }
    return LiftPose(side(-1f), side(1f), neck, neck + up(14f, tilt * 0.3f))
}
