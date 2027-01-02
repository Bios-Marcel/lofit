package lofit

import lofit.LiftMotion.*

// Solve the bottom height from plate radius and arm length. The knees straighten
// first so the shaft can clear them before the hips come through.
private fun Athlete.pullRig(motion: LiftMotion, progress: Float): LiftRig {
    val sumo = motion == SUMO_DEADLIFT
    val trap = motion == TRAP_BAR_DEADLIFT
    val stance = if (sumo) 41f else 14f
    val tilt = if (sumo) 39f else if (trap) 45f else 57f
    val startX = if (sumo) -20f else 7f - thigh
    val width = pullWidth(motion)
    val dx = pullX(motion) - startX - up(spine, tilt).x
    val height =
        21f + projectedLength(projectedLength(reach, width - shoulder), dx) + up(spine, tilt).y
    // At lockout the legs are straight. Move the hips back before dropping them:
    // a linear drop here forces the knees forward into the bar, then back again.
    val depth = 1f - progress
    val hinge = depth * (1f + 0.7f * progress)
    val back = startX * hinge
    val standing = standingHeight(stance)
    val rise = standing - (standing - height) * depth * depth
    val angle = tilt * hinge
    return LiftRig(this, Joint(back, -rise), angle, angle * 0.68f)
}

private fun pullX(motion: LiftMotion) = if (motion == TRAP_BAR_DEADLIFT) 5f else 14f

private fun pullWidth(motion: LiftMotion) =
    when (motion) {
        CLEAN -> 35f
        TRAP_BAR_DEADLIFT -> 32f
        SUMO_DEADLIFT -> 18f
        else -> 24f
    }

private fun LiftRig.pullBar(motion: LiftMotion): Joint {
    val x = pullX(motion)
    val length = projectedLength(athlete.reach, pullWidth(motion) - athlete.shoulder)
    return Joint(x, chest.y + projectedLength(length, chest.x - x))
}

internal fun Athlete.floorPull(motion: LiftMotion, progress: Float): LiftPose {
    val rig = pullRig(motion, progress)
    val bar = rig.pullBar(motion)
    val wide = motion == SUMO_DEADLIFT
    return rig.pose(bar) { s ->
        rig.side(
            s,
            Joint(0f, -8f, s * if (wide) 41f else 14f),
            bar.lateral(s * pullWidth(motion)),
            kneePole = Joint(1f, 0f, s * if (wide) 1.7f else 0.13f),
            turn = if (wide) 42f else 8f,
        )
    }
}

internal fun Athlete.overheadPress(t: Float): LiftPose {
    val clear = t.during(0.42f, 0.88f)
    val rig = LiftRig(this, Joint(0f, -standingHeight(15f)), -6f * (1 - clear), -13f * (1 - clear))
    val bar = rig.chest + Joint(16f * (1 - clear), -3f - (projectedLength(reach, 9f) - 3f) * t)
    return rig.pose(bar) { s ->
        rig.side(
            s,
            Joint(0f, -8f, s * 15f),
            bar.lateral(s * (shoulder + 9f)),
            elbowPole = Joint(0.45f, 1f, s * 0.64f),
            turn = 7f,
        )
    }
}

internal fun Athlete.barbellRow(t: Float): LiftPose {
    val rig = LiftRig(this, Joint(-33f, -78f), 76f, 55f)
    // Keep the shaft over midfoot from the straight-arm hang to the lower ribs.
    val barX = 9f
    val drop = projectedLength(projectedLength(reach, 9f), rig.chest.x - barX)
    val bar = Joint(barX, rig.chest.y + drop + (18f - drop) * t)
    return rig.pose(bar) { s ->
        rig.side(
            s,
            Joint(0f, -8f, s * 14f),
            bar.lateral(s * (shoulder + 9f)),
            elbowPole = Joint(-1f, -0.5f, s * 0.26f),
            turn = 8f,
        )
    }
}

internal fun Athlete.loadedSquat(motion: LiftMotion, t: Float): LiftPose {
    val hinge = motion == GOOD_MORNING
    val stance = if (hinge) 15f else 21f
    val shinAngle = if (hinge) 4f else 3f + 33f * t
    val kneeOut = if (hinge) 0f else 9f * t
    val knee = Joint(0f, -8f) + up(projectedLength(shin, kneeOut), shinAngle)
    val pelvis =
        knee + up(projectedLength(thigh, stance + kneeOut - hip), -4f - t * if (hinge) 46f else 98f)
    val tilt = if (hinge) 7f + 56f * t else 18f * t
    val rig = LiftRig(this, pelvis, tilt, tilt * 0.55f)
    val bar =
        when (motion) {
            GOOD_MORNING -> rig.chest + up(9f, tilt - 90f) + up(5f, tilt)
            FRONT_SQUAT -> rig.chest + Joint(12f, -4f)
            else -> null
        }
    return rig.pose(bar) { s ->
        val grip =
            when (motion) {
                GOOD_MORNING -> requireNotNull(bar).lateral(s * 38f)
                FRONT_SQUAT -> requireNotNull(bar).lateral(s * 29f)
                else -> rig.chest + Joint(23f, 0f, s * 6f)
            }
        val pole =
            when (motion) {
                GOOD_MORNING -> Joint(-0.45f, 1f)
                FRONT_SQUAT -> Joint(1f, 0.12f, -s * 0.8f)
                else -> Joint(0f, 1f, s * 0.4f)
            }
        rig.side(
            s,
            Joint(0f, -8f, s * stance),
            grip,
            elbowPole = pole,
            knee = knee.lateral(s * (stance + kneeOut)),
            turn = if (hinge) 10f else 24f,
        )
    }
}

internal fun Athlete.hipThrust(t: Float): LiftPose {
    val tilt = -57f - 33f * t
    val shoulder = Joint(-45f, -BENCH_HEIGHT - 11f)
    val rig = LiftRig(this, shoulder - up(spine, tilt), tilt, -40f)
    val bar = rig.pelvis + Joint(0f, -14f)
    return rig.pose(bar) { s ->
        rig.side(
            s,
            Joint(45f, -8f, s * 20f),
            bar.lateral(s * 38f),
            kneePole = Joint(0f, -1f, s * 0.1f),
            elbowPole = Joint(0f, 1f, s * 1.6f),
            turn = 12f,
        )
    }
}

// Follow a pull, turnover, front squat recovery, then return the bar to the floor.
internal fun Athlete.clean(time: Float): LiftPose {
    val pull = time.during(0f, 0.24f) - time.during(0.79f, 0.98f)
    val base = pullRig(CLEAN, pull)
    val rack = time.during(0.23f, 0.39f) - time.during(0.68f, 0.80f)
    val catch = time.during(0.29f, 0.42f) - time.during(0.43f, 0.63f)
    val rig =
        LiftRig(
            this,
            base.pelvis + Joint(-16f, 44f) * catch,
            base.tilt + 16f * catch,
            base.gaze + 6f * catch,
        )
    // Let the bar clear the chest before the elbows come through. Reach the
    // shoulders forward under the bar without sliding either hand along it.
    val high = rack * (2f - rack)
    val bar =
        base.pullBar(CLEAN).towards(rig.chest + Joint(10f, -7.5f), high) +
            Joint(24f * high * (1f - high), 0f)
    val turn = rack.during(0.29f, 1f)
    // Sweep from behind the wrists, down under the bar, then straight forward.
    val pole = up(1f, 270f - 180f * turn)
    return rig.pose(bar) { s ->
        rig.side(
            s,
            Joint(0f, -8f, s * 14f),
            bar.lateral(s * pullWidth(CLEAN)),
            kneePole = Joint(1f, 0f, s * 0.4f),
            elbowPole = pole.lateral(s * 1.25f * (1f - turn)),
            arm = rig.shoulder(s) + Joint(6f * high, 0f),
            turn = 14f,
        )
    }
}
