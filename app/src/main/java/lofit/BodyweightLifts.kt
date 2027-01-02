package lofit

import kotlin.math.*
import lofit.LiftMotion.*

internal const val HIGH_BAR = 227f
internal const val DIP_HEIGHT = 120f
internal const val PARALLETTE_HEIGHT = 21f

internal fun Athlete.pullUp(t: Float): LiftPose {
    val width = shoulder + 10f
    // Set the shoulder blades before bending the elbows. The shoulders travel
    // back to clear the bar, then the upper chest comes in to meet it.
    val set = t.during(0f, 0.32f)
    val pull = t * t.during(0.08f, 0.4f)
    val hang = projectedLength(reach, width - shoulder)
    val below = hang + (2f - hang) * pull
    val behind = pull * (39f - 23f * pull)
    val shoulders = Joint(-behind, -HIGH_BAR + below)
    val tilt = -5f * set - 12f * pull
    val chest = shoulders + Joint(2f * set, 4f - 6f * set)
    val rig = LiftRig(this, chest - up(spine, tilt), tilt, -6f * set)
    return rig.pose(arch = 3f * pull) { s ->
        // Rotate the bend plane with the upper body, drawing the elbows in at the top.
        val pole = Joint(below, behind).unit().lateral(s * (1.15f - 0.78f * pull))
        val knee = rig.hip(s) + up(thigh, 180f - 6f * pull)
        rig.side(
            s,
            knee + up(shin, 180f + 12f * pull),
            Joint(0f, -HIGH_BAR, s * width),
            elbowPole = pole,
            knee = knee,
            pitch = 24f,
            arm = shoulders.lateral(s * shoulder),
        )
    }
}

internal fun Athlete.muscleUp(time: Float): LiftPose {
    // Swing the whole body about the hands before driving the knees up.
    // The end of the descent supplies the backswing for the next rep.
    val drive = time.during(0.15f, 0.235f)
    val swing = 12f * (2f * time.during(0f, 0.15f) - 1f - drive - time.during(0.845f, 1f))
    val sweep = drive - time.during(0.78f, 0.93f)
    val tuck = time.during(0.15f, 0.28f) - time.during(0.292f, 0.405f)
    val leanBack = drive - time.during(0.72f, 0.91f)
    val pull = time.during(0.20f, 0.363f) - time.during(0.67f, 0.86f)
    val turn = time.during(0.275f, 0.385f) - time.during(0.65f, 0.77f)
    val press = time.during(0.37f, 0.495f) - time.during(0.54f, 0.67f)

    // Pull around the bar, then fold over it with the hips still behind it.
    val width = 28f
    val armHeight = projectedLength(reach, width - shoulder)
    val x = up(armHeight, swing).x - 34f * leanBack + 46f * turn - 12f * press
    val hang = projectedLength(armHeight, x)
    val height = -hang * (1f - pull) + 35f * pull + (armHeight - 35f) * press
    val tilt = -swing - 27f * leanBack + 77f * turn - 24f * press
    val chest = Joint(x, -HIGH_BAR - height)
    val rig = LiftRig(this, chest - up(spine, tilt), tilt, tilt * 0.5f)
    val thighAngle = 180f - swing - 37f * sweep - 62f * tuck + 16f * press
    val shinAngle = 180f - swing - 31f * sweep + 40f * tuck + 10f * press
    return rig.pose { s ->
        val knee = rig.hip(s) + up(thigh, thighAngle)
        val pole = Joint(-0.2f, 1f, s * 0.6f).towards(Joint(-1f, 0f, s * 0.35f), turn)
        rig.side(
            s,
            knee + up(shin, shinAngle),
            Joint(0f, -HIGH_BAR, s * width),
            elbowPole = pole,
            knee = knee,
            pitch = shinAngle - 156f,
        )
    }
}

internal fun Athlete.hanging(motion: LiftMotion, t: Float): LiftPose {
    val width = 31f
    val armHeight = projectedLength(reach, width - shoulder)
    val hold = Joint(0f, -HIGH_BAR)
    val hang = hold + Joint(0f, armHeight)
    val legRaise = if (motion == HANGING_LEG_RAISE) t else 0f
    // A straight-arm scapular pull moves the trunk relative to the shoulder joints.
    val shrug = if (motion == SCAPULAR_PULL_UP) 4f - 7f * t else 0f
    val tilt = -9f * legRaise
    val chest = hang + Joint(0f, shrug)
    val rig = LiftRig(this, chest - up(spine, tilt), tilt, tilt * 0.5f, shrug)
    return rig.pose { s ->
        val angle = 178f - 91f * legRaise
        val knee = rig.hip(s) + up(thigh, angle)
        val ankle = knee + up(shin, angle)
        rig.side(
            s,
            ankle,
            hold.lateral(s * width),
            knee = knee,
            pitch = 24f * (1 - legRaise) - 81f * legRaise,
        )
    }
}

internal fun Athlete.parallelBars(motion: LiftMotion, t: Float): LiftPose {
    val sit = motion == L_SIT
    val support = if (sit) PARALLETTE_HEIGHT else DIP_HEIGHT
    val lower = if (sit) 0f else t
    val extend = if (sit) t.during(0f, 0.65f) else 0f
    val tilt = 5f + 19f * lower
    // Counterbalance the extending legs while pressing down through straight arms.
    val offset = if (sit) -6f - 4f * extend else 6f
    val armHeight = projectedLength(projectedLength(reach, 29f - shoulder), offset)
    val shoulders = Joint(offset + 15f * lower, -support - armHeight + 31f * lower)
    val shoulderLift = if (sit) -4f else 0f
    val pelvis = shoulders - up(spine + shoulderLift, tilt)
    val rig = LiftRig(this, pelvis, tilt, tilt * 0.4f, shoulderLift)
    return rig.pose { s ->
        val knee = rig.hip(s) + up(thigh, if (sit) 55f + 35f * extend else 180f + tilt)
        val ankle = knee + up(shin, if (sit) 145f - 55f * extend else 218f)
        rig.side(
            s,
            ankle,
            Joint(0f, -support, s * 29f),
            knee = knee,
            pitch = if (sit) -67f else 48f,
        )
    }
}

internal fun Athlete.handstand(t: Float): LiftPose {
    val span = shoulder + 10f
    val top = 3f + projectedLength(reach, span - shoulder)
    // Inverted, the athlete faces -X. The fingers and crown point toward +X
    // while the elbows fold in front of the chest, toward the toes (-X).
    val chest = Joint(26f * t, -top + (top - 37.5f) * t * t)
    val lean = -24f * t
    val tilt = 180f + lean
    val rig = LiftRig(this, chest - up(spine, tilt), tilt, 128f + 15f * t)
    val leg = up(projectedLength(thigh + shin, hip - 6f), lean)
    return rig.pose { s ->
        val ankle = rig.hip(s) + leg.lateral(s * (6f - hip))
        rig.side(
            s,
            ankle,
            Joint(0f, -3f, s * span),
            elbowPole = Joint(-1f, 0f, s * 0.52f),
            pitch = tilt + 54f,
            knee = rig.hip(s).towards(ankle, thigh / (thigh + shin)),
        )
    }
}

// Use the toes as the pivot. The shoulders and pelvis follow the same rigid
// line, leaving only the arms to absorb the change in height.
internal fun Athlete.pushUp(motion: LiftMotion, t: Float, work: Float): LiftPose {
    val archer = motion == ARCHER_PUSH_UP
    val plank = motion == PLANK
    val row = motion == RENEGADE_ROW
    val serratus = motion == SERRATUS_PUSH_UP
    val width =
        when {
            archer -> 62f
            plank -> shoulder
            row -> 26f
            else -> 27f
        }
    val gripHeight = if (row) 8f else 3f
    val high = projectedLength(reach, width - shoulder) + gripHeight
    val shift = if (archer) work * 14f * t else 0f
    val height =
        when {
            plank -> 4.5f + reach * 0.49f + 1.6f * t
            row -> high - 1.5f
            serratus -> high - 6f * t
            else -> high + (18f - high) * t
        }
    val stance = if (row) 30f else hip
    val toe = Joint(-74f, -20.4f)
    val stride = projectedLength(projectedLength(shin + thigh, stance - hip), shift)
    val angle = Math.toDegrees(acos(((height + toe.y) / (stride + spine)).toDouble())).toFloat()
    val rig = LiftRig(this, toe + up(stride, angle).lateral(shift), angle, angle - 6f)
    val handX =
        toe.x + projectedLength(projectedLength(shin + thigh, stance - hip) + spine, high + toe.y)
    return rig.pose { s ->
        val ankle = toe.lateral(s * stance)
        val grip = Joint(handX, -gripHeight, s * width)
        val arm =
            when {
                plank ->
                    Joint(
                        toe.x + projectedLength(stride + spine, 4.5f + reach * 0.49f + toe.y),
                        -4.5f - reach * 0.49f,
                        s * shoulder,
                    )
                serratus -> Joint(handX, -high, s * shoulder)
                else -> rig.shoulder(s)
            }
        val wrist =
            when {
                plank -> arm + Joint(reach * 0.51f, reach * 0.49f)
                row && s == work -> grip.towards(rig.shoulder(s) + Joint(-21f, 13f, s * 13f), t)
                else -> grip
            }
        val pole = Joint(-1f, 0f, s * 0.68f)
        rig.side(
            s,
            ankle,
            wrist,
            elbowPole = pole,
            pitch = 84f,
            knee = rig.hip(s).towards(ankle, thigh / (thigh + shin)),
            arm = arm,
            elbow = if (plank) arm + Joint(0f, reach * 0.49f) else null,
        )
    }
}

internal fun Athlete.deadBug(t: Float, work: Float): LiftPose {
    val rig = LiftRig(this, Joint(0f, -13f), -90f, -87f)
    return rig.pose { s ->
        val leg = if (s == work) t else 0f
        val arm = if (s != work) t else 0f
        val knee = rig.hip(s) + up(thigh, 85f * leg)
        val ankle = knee + up(shin, 90f)
        val hand = rig.shoulder(s) + up(reach, -83f * arm)
        rig.side(s, ankle, hand, knee = knee, pitch = -86f)
    }
}

internal fun Athlete.rollout(t: Float): LiftPose {
    val tilt = 50f + 32f * t
    val knee = Joint(-65f, -6f)
    val rig = LiftRig(this, knee + up(thigh, -46f + 113f * t), tilt, tilt - 5f)
    val dy = -10f - rig.chest.y
    val wheel = rig.chest + Joint(projectedLength(projectedLength(reach, shoulder - 13f), dy), dy)
    return rig.pose { s ->
        val ankle = knee.lateral(s * hip) + up(shin, -63f)
        rig.side(s, ankle, wheel.lateral(13f * s), knee = knee.lateral(s * hip), pitch = 83f)
    }
}

internal fun Athlete.nordic(t: Float): LiftPose {
    val knee = Joint(-24f, -9f)
    val angle = 3f + 56f * t
    val rig = LiftRig(this, knee + up(thigh, angle), angle, angle)
    return rig.pose { s ->
        val ankle = knee.lateral(s * hip) + up(shin, -70f)
        val hands = rig.chest + up(19f, angle + 99f)
        rig.side(
            s,
            ankle,
            hands.lateral(s * 5f),
            elbowPole = up(1f, angle + 175f).lateral(s * 0.4f),
            pitch = 81f,
            knee = knee.lateral(s * hip),
        )
    }
}
