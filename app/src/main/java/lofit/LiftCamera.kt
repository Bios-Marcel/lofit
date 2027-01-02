package lofit

import lofit.LiftMotion.*

/** Frame the whole path, keeping the camera stationary through the rep. */
internal data class LiftCamera(
    val width: Float = 230f,
    val height: Float = 206f,
    val centerHeight: Float = 89f,
    val centerX: Float = 6f,
    val elevation: Float = 6f,
)

internal fun LiftMotion.camera() =
    when (this) {
        BENCH_PRESS,
        DUMBBELL_BENCH -> LiftCamera(248f, 190f, 70f, -16f, 14f)
        HIP_THRUST -> LiftCamera(244f, 152f, 54f, -6f, 12f)
        OVERHEAD_PRESS -> LiftCamera(238f, 264f, 112f, 4f)
        HANDSTAND_PUSH_UP -> LiftCamera(200f, 249f, 111f, 0f)
        PULL_UP -> LiftCamera(200f, 282f, 139f, 0f)
        SCAPULAR_PULL_UP,
        HANGING_LEG_RAISE ->
            LiftCamera(200f, 272f, 134f, if (this == HANGING_LEG_RAISE) 20f else 0f)
        MUSCLE_UP -> LiftCamera(210f, 370f, 181f, 0f)
        DIPS -> LiftCamera(183f, 254f, 113f, 0f)
        L_SIT -> LiftCamera(184f, 144f, 58f, 24f, 11f)
        PUSH_UP,
        PLANK,
        ARCHER_PUSH_UP,
        RENEGADE_ROW,
        SERRATUS_PUSH_UP -> LiftCamera(225f, 148f, 47f, 11f, 14f)
        AB_ROLLER -> LiftCamera(248f, 149f, 46f, -10f, 12f)
        DEAD_BUG -> LiftCamera(270f, 154f, 47f, -19f, 12f)
        TURKISH_GET_UP -> LiftCamera(235f, 254f, 107f, 0f)
        STEP_UP -> LiftCamera(208f, 246f, 106f, 10f)
        BARBELL_ROW -> LiftCamera(230f, 154f, 63f, 5f)
        DUMBBELL_ROW -> LiftCamera(211f, 163f, 67f, -3f, 12f)
        NORDIC_CURL -> LiftCamera(203f, 163f, 64f, 8f, 10f)
        SWING -> LiftCamera(226f, 206f, 89f, 35f)
        SINGLE_LEG_DEADLIFT -> LiftCamera(221f, 206f, 89f, -19f)
        PISTOL_SQUAT -> LiftCamera(213f, 206f, 89f, 23f)
        DEADLIFT,
        TRAP_BAR_DEADLIFT,
        SUMO_DEADLIFT,
        CLEAN -> LiftCamera(240f, 213f, 87f, 7f)
        else -> LiftCamera()
    }
