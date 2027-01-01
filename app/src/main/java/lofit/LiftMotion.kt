package lofit

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Screen-space joints in cm, with the origin on the floor between the feet. */
internal data class Joint(val x: Float, val y: Float) {
    operator fun plus(other: Joint) = Joint(x + other.x, y + other.y)

    operator fun minus(other: Joint) = Joint(x - other.x, y - other.y)

    operator fun times(scale: Float) = Joint(x * scale, y * scale)

    fun towards(other: Joint, fraction: Float) = this + (other - this) * fraction
}

internal data class BodySide(
    val hip: Joint,
    val knee: Joint,
    val ankle: Joint,
    val toe: Joint,
    val shoulder: Joint,
    val elbow: Joint,
    val wrist: Joint,
    val grip: Joint,
)

/** The centre and projected half-length vector control the entire bar, including its plates. */
internal data class Barbell(val centre: Joint, val axis: Joint) {
    fun at(fraction: Float) = centre + axis * fraction
}

internal data class LiftPose(
    val near: BodySide,
    val far: BodySide,
    val neck: Joint,
    val head: Joint,
    val bar: Barbell,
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

internal enum class LiftView(val width: Float, val centreX: Float) {
    THREE_QUARTER(180f, 6f),
    FRONT(230f, 0f),
}

// Interpolate the joint angles before posing either skeleton. Interpolating
// screen positions would shorten rotating limbs between keyframes.
private data class Angles(val shin: Int, val thigh: Int, val spine: Int, val head: Int)

internal enum class LiftMotion(
    val title: String,
    val view: LiftView,
    private vararg val keys: Angles,
) {
    ROMANIAN_DEADLIFT(
        "Romanian Deadlift",
        LiftView.THREE_QUARTER,
        Angles(5, 6, 4, 2),
        Angles(4, 15, 21, 10),
        Angles(3, 24, 38, 19),
        Angles(1, 28, 55, 29),
        Angles(0, 33, 72, 39),
    ),
    BARBELL_SQUAT(
        "Barbell Squat",
        LiftView.FRONT,
        Angles(3, 2, 8, 2),
        Angles(12, 25, 19, 5),
        Angles(21, 49, 28, 8),
        Angles(28, 73, 31, 11),
        Angles(33, 95, 29, 12),
    );

    fun pose(millis: Int, athlete: Athlete): LiftPose {
        val depth =
            when {
                millis < 2000 -> millis.coerceAtLeast(0) / 2000f
                millis < 3500 -> (3500 - millis) / 1500f
                else -> 0f
            }
        val position = depth * depth * (3 - 2 * depth) * keys.lastIndex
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
        return when (this) {
            ROMANIAN_DEADLIFT -> athlete.hinge(shin, thigh, spine, head)
            BARBELL_SQUAT -> athlete.squat(shin, thigh, spine, head)
        }
    }

    companion object {
        const val DURATION_MS = 4000
    }
}

// Build the skeleton in the sagittal plane, then project it into the chosen view.
private fun up(length: Float, degrees: Float): Joint {
    val radians = Math.toRadians(degrees.toDouble()).toFloat()
    return Joint(length * sin(radians), -length * cos(radians))
}

private fun Athlete.hinge(shin: Float, thigh: Float, spine: Float, head: Float): LiftPose {
    fun Joint.project(across: Float = 0f) = Joint(0.79f * x + 0.61f * across, y - 0.09f * across)
    val ankle = Joint(0f, -8f)
    val knee = ankle + up(this.shin, shin)
    val hip = knee + up(this.thigh, -thigh)
    val shoulder = hip + up(this.spine, spine)
    val neck = shoulder + up(10f, spine) + Joint(2.5f, 0f)
    val centre = neck + up(14f, head)
    // Keep an overhand grip just outside the legs, arms long and bar close.
    val forward = knee.x + 13f - shoulder.x
    val barCentre = shoulder + Joint(forward, sqrt(reach * reach - forward * forward - 4f * 4f))
    val bar = Barbell(barCentre.project(), Joint(0f, 0f).project(108f))
    fun side(sign: Float): BodySide {
        val stance = sign * 17f
        val arm = shoulder.project(sign * this.shoulder)
        val grip = bar.at(sign * (this.shoulder + 4f) / 108f)
        return BodySide(
            hip.project(sign * this.hip),
            knee.project(stance),
            ankle.project(stance),
            Joint(19f, -3f).project(stance + sign * 2f),
            arm,
            arm.towards(grip, 0.48f),
            arm.towards(grip, 0.88f),
            grip,
        )
    }
    return LiftPose(side(-1f), side(1f), neck.project(), centre.project(), bar)
}

// Account for lateral travel before projecting the fixed-length leg bones.
private fun Athlete.squat(shin: Float, thigh: Float, spine: Float, head: Float): LiftPose {
    fun Joint.front(across: Float = 0f) = Joint(across, y + x * 0.08f)
    fun projectedLength(length: Float, lateral: Float) = sqrt(length * length - lateral * lateral)

    val ankle = Joint(0f, -8f)
    val stance = 21f
    val kneeOut = up(this.shin, shin).x * 0.45f - 3f
    val knee = ankle + up(projectedLength(this.shin, kneeOut), shin)
    val hip = knee + up(projectedLength(this.thigh, stance + kneeOut - this.hip), -thigh)
    val shoulder = hip + up(this.spine, spine)
    val neck = shoulder + up(10f, spine)
    val bar = Barbell((shoulder + up(6f, spine - 90) + up(3.5f, spine)).front(), Joint(108f, 0f))
    fun side(sign: Float): BodySide {
        val grip = bar.at(sign * (this.shoulder + 21f) / 108f)
        val elbow = (shoulder + Joint(-9f, 22f)).front(sign * (this.shoulder + 23f))
        return BodySide(
            hip.front(sign * this.hip),
            knee.front(sign * (stance + kneeOut)),
            ankle.front(sign * stance),
            Joint(19f, -3f).front(sign * (stance + 8f)),
            shoulder.front(sign * this.shoulder),
            elbow,
            elbow.towards(grip, 0.76f),
            grip,
        )
    }
    return LiftPose(side(-1f), side(1f), neck.front(), (neck + up(14f, head)).front(), bar)
}
