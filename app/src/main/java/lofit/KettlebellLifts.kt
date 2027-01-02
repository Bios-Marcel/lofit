package lofit

import lofit.LiftMotion.*

internal fun Athlete.swing(motion: LiftMotion, t: Float): LiftPose {
    val clean = motion == KETTLEBELL_CLEAN
    // Extend the hip early. Let the bell continue on its arc after the body is tall.
    val rise = t.during(0f, 0.78f)
    val load = 1f - rise
    val rig =
        LiftRig(
            this,
            Joint(-29f * load, -standingHeight(24f) + 24f * load),
            4f + 58f * load,
            42f * load,
        )
    val angle = 217f - (if (clean) 94f else 127f) * t
    return rig.pose { s ->
        val grip =
            when {
                !clean ->
                    rig.shoulder(s) +
                        up(projectedLength(reach, shoulder - 6f), angle)
                            .lateral(s * (6f - shoulder))
                s > 0 -> rig.shoulder(s) + up(projectedLength(reach, 15f), angle + 14f).lateral(15f)
                else -> {
                    val pull = rig.shoulder(s) + up(projectedLength(reach, 12f), angle).lateral(12f)
                    pull.towards(rig.shoulder(s) + Joint(12f, -2f, 2f), t.during(0.39f, 0.94f))
                }
            }
        rig.side(
            s,
            Joint(0f, -8f, s * 24f),
            grip,
            kneePole = Joint(1f, 0f, s * 0.55f),
            elbowPole = Joint(-0.2f, 1f, -0.36f),
            turn = 20f,
        )
    }
}

// Ground press, roll to the supporting elbow, post, sweep under, kneel, stand.
// Run the same contacts in reverse on the descent.
internal fun Athlete.getUp(t: Float): LiftPose {
    val roll = t.during(0f, 0.17f)
    val post = t.during(0.17f, 0.32f)
    val bridge = t.during(0.32f, 0.45f)
    val sweep = t.during(0.43f, 0.58f)
    val kneel = t.during(0.58f, 0.74f)
    val stand = t.during(0.74f, 0.94f)
    val step = t.during(0.74f, 0.98f)
    val pelvis =
        Joint(
            -7f - 7f * post + 12f * bridge + 40f * stand,
            -13f - 15f * bridge - 18f * kneel - (standingHeight(hip) - 46f) * stand,
        )
    val tilt = -90f + 21f * roll + 16f * post + 1f * bridge + 60f * kneel - 8f * stand
    val rig =
        LiftRig(this, pelvis, tilt, tilt - 8f * bridge + 8f * stand, twist = 35f * (roll - kneel))
    return rig.pose { s ->
        if (s < 0) {
            rig.side(s, Joint(38f, -8f, s * hip), rig.shoulder(s) + Joint(0f, -reach))
        } else {
            val start = Joint(-7f + thigh + shin - 11f, -9f, hip + 19f)
            val rear = Joint(-57f, -21f, hip + 5f)
            val foot = start.towards(rear, sweep).towards(Joint(38f, -8f, hip), step)
            val ankle =
                foot +
                    Joint(
                        0f,
                        -12f * sweep * (1 - sweep) - 40f * step * (1 - step),
                        183f * sweep * (1 - sweep),
                    )
            val ground = Joint(-48f, -3f, 51f)
            val hand =
                Joint(-26f, -4f, 57f)
                    .towards(ground, post)
                    .towards(hangingHand(rig.shoulder(s), s), t.during(0.5f, 0.648f))
            val target = hand.copy(y = hand.y.coerceAtMost(-3f))
            val delta = target - rig.shoulder(s)
            val grip = rig.shoulder(s) + delta * minOf(1f, (reach - 0.4f) / delta.length())
            rig.side(
                s,
                ankle,
                grip,
                kneePole = Joint(0.8f, -0.6f + 1.23f * sweep, 1.3f * (1 - kneel)),
                elbowPole = Joint(-1f, 0.12f, 1f),
                pitch = -80f + 153f * sweep - 73f * step,
            )
        }
    }
}
