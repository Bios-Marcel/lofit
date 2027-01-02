package lofit

import kotlin.math.*
import lofit.LiftMotion.*

internal const val STEP_HEIGHT = 34f
internal const val STEP_CENTER = 31f

internal fun Athlete.splitStep(motion: LiftMotion, t: Float): LiftPose {
    val step = motion == STEP_UP
    val down = if (step) 1f - t else t
    val front = if (step) STEP_CENTER else 22f
    val top = standingHeight(hip + 3f) + (if (step) STEP_HEIGHT else 0f)
    val travel = if (step) 48f else 25f
    val rig =
        LiftRig(
            this,
            Joint(front - travel * down, -top + (top - (if (step) 85f else 48f)) * down),
            4f + 15f * down,
            6f,
        )
    val back = t.during(0f, 0.65f)
    return rig.pose { s ->
        val lead = s < 0
        val z = s * (hip + 3f)
        val pitch = if (lead) 0f else if (step) 38f * t else 75f * back
        val ankle =
            when {
                lead -> Joint(front, -8f - if (step) STEP_HEIGHT else 0f, z)
                step -> Joint(-32f + 43f * t.during(0.55f, 1f), -8f - 49f * t, z)
                else ->
                    Joint(front - 82f * back, -8f - 13f * back - 8f * sin(PI.toFloat() * back), z)
            }
        rig.side(s, ankle, hangingHand(rig.shoulder(s), s), pitch = pitch)
    }
}

internal fun Athlete.singleLegHinge(t: Float): LiftPose {
    val rig =
        LiftRig(this, Joint(-24f * t, -standingHeight(hip) + 13f * t, -8f * t), 78f * t, 56f * t)
    return rig.pose { s ->
        val planted = s < 0
        val ankle =
            if (planted) Joint(0f, -8f, s * hip) else rig.hip(s) + up(thigh + shin, 180f + 77f * t)
        val grip =
            if (planted) rig.shoulder(s) + up(reach, 176f - 58f * t)
            else hangingHand(rig.shoulder(s), s, 7f)
        rig.side(s, ankle, grip, pitch = if (planted) 0f else 90f * t)
    }
}

internal fun Athlete.pistol(t: Float): LiftPose {
    val knee = Joint(0f, -8f) + up(shin, 4f + 36f * t)
    val rig = LiftRig(this, knee + up(thigh, -5f - 112f * t), 10f + 29f * t, 8f)
    return rig.pose { s ->
        val planted = s < 0
        val ankle =
            if (planted) Joint(0f, -8f, s * hip) else rig.hip(s) + up(thigh + shin, 153f - 64f * t)
        rig.side(
            s,
            ankle,
            rig.shoulder(s) + up(reach, 98f - 12f * t),
            knee = if (planted) knee.lateral(s * hip) else null,
            pitch = if (planted) 0f else -35f - 39f * t,
        )
    }
}

internal fun Athlete.lateralLunge(t: Float, work: Float): LiftPose {
    val reachOut = t.during(0f, 0.58f)
    val sit = t.during(0.23f, 1f)
    val step = 2f * thigh * reachOut
    val stance = 5f
    val sitBack = 29f
    // At depth the lead thigh is level and the trailing leg stays straight.
    // Solve the weight shift from each model's leg length and shin height.
    val fullShift = projectedLength(projectedLength(thigh + shin, shin), sitBack) - stance
    val shift = step / 2f + (fullShift - thigh) * sit
    val back = -sitBack * sit
    val rise = projectedLength(projectedLength(thigh + shin, back), shift + stance)
    val rig = LiftRig(this, Joint(back, -8f - rise, work * shift), 5f + 30f * sit, 7f)
    return rig.pose { s ->
        val lead = s == work
        val lifted = if (lead && reachOut < 1f) sin(PI.toFloat() * reachOut) else 0f
        val ankle = Joint(0f, -8f - 7f * lifted, s * (hip + stance + if (lead) step else 0f))
        rig.side(
            s,
            ankle,
            rig.chest + Joint(24f, 0f, s * 4f),
            kneePole = Joint(1f, 0f, s * 0.8f),
            elbowPole = Joint(0f, 1f, s * 0.25f),
            turn = 12f,
        )
    }
}

internal fun Athlete.dumbbellRow(t: Float): LiftPose {
    val rig = LiftRig(this, Joint(-21f, -BENCH_HEIGHT - 5f - up(thigh, 168f).y, -8f), 73f, 55f)
    return rig.pose { s ->
        if (s < 0) {
            val grip =
                hangingHand(rig.shoulder(s), s, 5f)
                    .towards(rig.shoulder(s) + Joint(-26f, 20f, -10f), t)
            rig.side(s, Joint(-33f, -8f, -38f), grip, elbowPole = Joint(-1f, -0.5f, -0.2f))
        } else {
            val knee = rig.hip(s) + up(thigh, 168f)
            rig.side(
                s,
                knee + up(shin, -82f),
                Joint(39f, -BENCH_HEIGHT - 3f, 4f),
                pitch = 135f,
                knee = knee,
            )
        }
    }
}

internal fun Athlete.carry(progress: Float): LiftPose {
    // The feet travel backward in stance and return off the ground in swing.
    val stride = 2f * PI.toFloat() * progress
    val rig =
        LiftRig(
            this,
            Joint(0f, -standingHeight(hip) + 5f + 2f * cos(2f * stride), 2f * sin(stride)),
            2f,
            0f,
        )
    return rig.pose { s ->
        val lift = max(0f, -s * sin(stride))
        val ankle = Joint(28f * s * cos(stride), -8f - 12f * lift, s * hip)
        val hand =
            rig.shoulder(s) +
                up(projectedLength(reach, 13f), 180f + 5f * s * cos(stride)).lateral(s * 13f)
        rig.side(s, ankle, hand, pitch = 18f * lift)
    }
}
