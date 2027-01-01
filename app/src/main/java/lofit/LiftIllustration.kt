package lofit

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.PathParser
import androidx.core.graphics.withSave
import kotlin.math.atan2
import kotlin.math.hypot

/** Local vector artwork. Each segment's positive Y axis runs from joint to joint. */
internal class LiftIllustration(athlete: Athlete) {
    private val female = athlete == Athlete.FEMALE
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shapes = mutableMapOf<String, Path>()
    private val skin = 0xfff8b586.toInt()
    private val shade = 0xffe3956a.toInt()
    private val light = 0xffffc79b.toInt()
    private val shirt = 0xfff7ebdc.toInt()
    private val fold = 0xffe1d2c4.toInt()
    private val shorts = 0xff34534a.toInt()
    private val seam = 0xff203d37.toInt()
    private val hair = 0xff684638.toInt()
    private val brown = 0xff482e29.toInt()

    private fun Canvas.fill(color: Int, path: String) {
        paint.color = color
        drawPath(shapes.getOrPut(path) { PathParser.createPathFromPathData(path) }, paint)
    }

    private fun Canvas.oval(color: Int, x: Float, y: Float, rx: Float, ry: Float) {
        paint.color = color
        drawOval(x - rx, y - ry, x + rx, y + ry, paint)
    }

    private inline fun Canvas.segment(
        start: Joint,
        end: Joint,
        length: Float,
        width: Float = 1f,
        draw: Canvas.() -> Unit,
    ) = withSave {
        val delta = end - start
        translate(start.x, start.y)
        rotate(Math.toDegrees(atan2(-delta.x, delta.y).toDouble()).toFloat())
        scale(width, hypot(delta.x, delta.y) / length)
        draw()
    }

    private inline fun Canvas.portrait(
        head: Joint,
        neck: Joint,
        width: Float,
        draw: Canvas.() -> Unit,
    ) = withSave {
        translate(head.x, head.y)
        rotate(Math.toDegrees(atan2(head.x - neck.x, neck.y - head.y).toDouble()).toFloat())
        scale(width, 1.11f)
        draw()
    }

    fun draw(canvas: Canvas, pose: LiftPose, view: LiftView) =
        with(canvas) {
            oval(0x70000000, view.centreX, 0f, 42f, 3f)
            if (view == LiftView.FRONT) {
                front(pose)
                return@with
            }
            val (near, far, neck, head, bar) = pose
            val hip = near.hip.towards(far.hip, 0.5f)
            val shoulder = near.shoulder.towards(far.shoulder, 0.5f)
            barEnd(bar, far = true)
            arm(far, distant = true)
            leg(far, distant = true)
            segment(shoulder, hip, 49f, 0.85f) {
                fill(shorts, "M-14 39 L14 39 Q14 57 1 57 Q-14 57 -14 39")
            }
            leg(near, distant = false)
            torso(shoulder, hip)
            segment(shoulder, head, 24f, if (female) 0.79f else 0.91f) {
                fill(skin, "M-8 8 Q-5 10 -6 20 L6 20 Q4 10 8 7 Q4 -1 -8 8")
                fill(shade, "M-6 13 L-5 20 L5 18 L5 11 Q0 13 -6 13")
            }
            if (female) ponytail(head, neck)
            portrait(head, neck, if (female) 0.84f else 0.88f) { face() }
            // Separate the foreground arm from the knee as the two overlap.
            segment(near.elbow, near.wrist, 26f, if (female) 0.75f else 0.86f) {
                fill(0x802d1f1b.toInt(), "M-5 1 Q-8 6 -4 25 L-3 27 L3 27 L4 25 Q8 5 5 1 Z")
            }
            arm(near, distant = false)
            shaft(bar)
            fingers(far.grip, bar)
            fingers(near.grip, bar)
            barEnd(bar, far = false)
        }

    // The hem rises on the thigh as the hip flexes. Keep the kneecap the
    // same size even when most of the thigh points towards the viewer.
    private fun Canvas.frontLeg(side: BodySide, sign: Float) {
        val width = sign * if (female) 0.84f else 0.9f
        segment(side.knee, side.ankle, 45f, width) {
            fill(skin, "M-6 -2 C-5 8 -10 12 -7 21 Q-4 32 -4 42 L4 42 C3 28 11 20 7 11 Q5 5 6 -2 Z")
            fill(shade, "M-5 0 Q1 5 5 1 Q4 5 0 7 Q-5 9 -5 26 C-11 13 -5 11 -5 0")
            fill(light, "M3 9 Q6 11 3 21 L1 28 Q3 15 3 9")
            fill(shirt, "M-6 26 Q0 27 6 26 Q4 38 4 46 L-4 46 Z")
            fill(fold, "M-6 26 L-3 27 L-1 44 L-4 44 Z")
        }
        withSave {
            translate(side.ankle.x, side.ankle.y)
            oval(shirt, 0f, 0f, 3.8f, 3f)
            scale((side.toe.x - side.ankle.x) / 8f, 1f)
            fill(0xffcbbeb1.toInt(), "M-5 0 Q0 1 2 -3 Q6 -4 7 0 Q8 2 11 4 Q14 6 13 9 Q5 12 -5 8 Z")
            fill(0xffe6ddd3.toInt(), "M-3 1 Q1 -1 3 -3 Q5 -3 7 0 L11 4 Q13 5 12 6 Q6 8 0 5 Z")
            fill(0xffb5a89d.toInt(), "M-5 6 Q6 9 13 7 L13 9 Q6 11 -5 8 Z")
        }
        val extension = ((side.knee.y - side.hip.y) / 40f).coerceIn(0f, 1f)
        segment(side.hip, side.knee, 44f, sign * 0.9f) {
            // Start inside the shortest hem and keep the shaded edge inside the fabric.
            fill(skin, "M-9 15 C-10 26 -6 33 -6 44 Q0 48 6 44 C6 35 11 31 9 15 Z")
            fill(shade, "M-9 16 Q-9 31 -6 40 Q-8 30 -3 25 L9 23 L9 16 Z")
            fill(light, "M2 25 Q8 21 7 29 Q6 34 3 37 Q5 29 2 25")
            scale(1f, 0.75f + extension * if (female) 0.22f else 0.66f)
            fill(shorts, "M-10 0 Q-8 -10 1 -10 Q10 -10 11 3 Q11 11 11 23 Q2 25 -10.5 23 Z")
            fill(seam, "M-10 3 Q-7 11 1 13 L-6 11 Q-6 19 -10 23 Z")
            fill(0xff47685b.toInt(), "M9 5 Q6 10 0 12 Q9 10 10 9 L11 19 Z")
        }
        withSave {
            translate(side.knee.x, side.knee.y)
            scale(width * (1.36f - 0.36f * extension), 1.15f - 0.15f * extension)
            fill(skin, "M-6 -1 Q-7 -8 0 -8 Q7 -8 6 -1 Q6 6 1 6 Q-5 6 -6 -1")
            fill(shade, "M-6 -5 Q-5 -2 -3 0 Q-5 4 0 6 Q-6 5 -6 -5 M3 -5 Q7 -2 5 2 L4 0 Z")
            fill(light, "M-3 -3 Q0 -5 4 -4 L3 -2 Q2 -3 -3 -3")
        }
    }

    private fun Canvas.frontTorso(shoulder: Joint, hip: Joint) =
        segment(shoulder, hip, 49f, if (female) 0.81f else 0.89f) {
            fill(
                shirt,
                "M-22 0 Q-19 -8 -8 -11 Q0 -8 8 -11 Q19 -8 22 0 C21 20 14 24 18 47 Q0 50 -18 47 C-14 24 -21 20 -22 0",
            )
            fill(fold, "M-20 8 Q-17 16 -12 19 Q-17 17 -17 21 Z M20 8 Q17 17 12 20 L16 19 L17 21 Z")
            fill(fold, "M-17 36 Q-10 39 5 37 Q-8 41 -17 38 Z M17 33 Q8 43 -6 43 Q10 44 17 37 Z")
            fill(0xfffff6e8.toInt(), "M-11 -7 Q0 6 11 -7 Q0 8 -11 -7")
            if (female)
                fill(fold, "M-19 12 Q-12 17 -1 15 Q-14 20 -19 12 M19 12 Q12 17 1 15 Q14 20 19 12")
        }

    private fun Canvas.frontFace() {
        fill(hair, "M-10 1 C-15 -15 11 -19 10 -1 L8 6 L-8 6 Z")
        for (sign in -1..1 step 2) {
            oval(skin, sign * 9f, 1f, 1.8f, 3.3f)
            oval(shade, sign * 9f, 1f, 1f, 2f)
        }
        fill(skin, "M-9 -5 Q-10 3 -6 7 L-2 10 Q0 11 2 10 L7 6 Q10 2 9 -6 L2 -10 Z")
        fill(
            shade,
            "M-9 -5 Q-9 6 -4 8 L-1 10 Q-6 4 -7 -3 L5 -8 Z M0 0 L-0.8 3 L1.6 3 L0 3.8 L-1.6 3 Z",
        )
        for (sign in -1..1 step 2) withSave {
            scale(sign.toFloat(), 1f)
            fill(brown, "M1.5 -2.7 Q5 -4 7.3 -2.6 Q5 -3 1.8 -1.9 Z")
            fill(shirt, "M2 0 Q4 -2 7 -1 Q6 1 2 0")
            oval(brown, 4.2f, -0.3f, 0.95f, 1f)
            fill(brown, "M2 0 Q4 -2 7 -1 L6 -0.5 Q5 -1 2 0")
        }
        fill(0xff994f41.toInt(), "M-3 5.5 Q0 6 3 5.5 Q0 6.7 -3 5.5")
        fill(brown, "M-9 1 Q-14 -12 -3 -13 Q13 -14 9 1 L7 -6 Q2 -8 -4 -4 L-3 -6 L-8 -4 Z")
        fill(
            hair,
            if (female) "M-10 2 Q-15 -12 -1 -14 Q14 -15 10 3 Q7 -3 3 -9 Q1 -6 -8 -4 Z"
            else
                "M-10 -1 Q-13 -8 -10 -10 L-12 -10 Q-10 -14 -4 -13 Q-1 -17 6 -14 L4 -16 Q11 -15 10 -11 Q14 -9 10 -4 L7 -7 Q4 -6 0 -7 L1 -6 Q-2 -5 -4 -7 L-8 -4 Z",
        )
    }

    private fun Canvas.front(pose: LiftPose) {
        val (left, right, neck, head, bar) = pose
        val hip = left.hip.towards(right.hip, 0.5f)
        val shoulder = left.shoulder.towards(right.shoulder, 0.5f)
        frontBar(bar)
        arm(left, false)
        arm(right, false, mirror = -1f)
        fingers(left.grip, bar)
        fingers(right.grip, bar)
        withSave {
            translate(hip.x, hip.y)
            fill(shorts, "M-14 -8 Q0 -6 14 -8 L16 10 Q10 13 0 12 Q-10 13 -16 10 Z")
        }
        frontLeg(left, -1f)
        frontLeg(right, 1f)
        // A continuous panel across the pelvis covers the rotating thigh seams.
        withSave {
            translate(hip.x, hip.y)
            fill(shorts, "M-14 -7 L14 -7 L13 9 Q4 8 0 11 Q-4 8 -13 9 Z")
            fill(0xff405e53.toInt(), "M-12 -1 Q-7 1 4 0 Q-3 3 -12 -1 M12 -3 Q6 3 -3 4 Q10 4 12 -3")
        }
        // The shirt bunches above the thighs as the hips flex.
        val compression = ((15f - (left.knee.y - left.hip.y)) / 15f).coerceIn(0f, 1f)
        frontTorso(shoulder, hip + Joint(0f, -6f * compression))
        segment(shoulder, head, 24f, if (female) 0.79f else 0.91f) {
            fill(fold, "M-10 10 Q0 -4 10 10 Q0 -2 -10 10")
            fill(skin, "M-9 9 Q-6 11 -6 20 L6 20 Q6 11 9 9 Q0 -1 -9 9")
            fill(shade, "M-6 12 L-6 16 L6 16 L6 12 Q0 8 -6 12")
        }
        portrait(head, neck, if (female) 0.87f else 0.92f) { frontFace() }
    }

    private fun Canvas.frontBar(bar: Barbell) {
        shaft(bar)
        for (sign in -1..1 step 2) withSave {
            val centre = bar.at(sign * 78f / 108f)
            translate(centre.x, centre.y)
            rotate(bar.angle())
            scale(sign * hypot(bar.axis.x, bar.axis.y) / 108f, 1f)
            fill(0xff898583.toInt(), "M-4 -3 H30 V3 H-4 Z")
            fill(0xffd8d1c9.toInt(), "M-4 -3 H30 V-1 H-4 Z")
            oval(0xff615b56.toInt(), 30f, 0f, 1.1f, 3f)
            for (i in 0..1) withSave {
                translate(i * 7f, 0f)
                fill(0xffa84435.toInt(), "M-4 -21 Q-8 0 -4 21 H4 Q9 0 4 -21 Z")
                fill(0xffe56c55.toInt(), "M-4 -21 Q-6 0 -4 21 H2 Q7 0 2 -21 Z")
                fill(0xfff98b6f.toInt(), "M-4 -21 Q-6 -15 -5 -4 L-3 -19 H2 L2 -21 Z")
            }
        }
    }

    private fun Canvas.leg(side: BodySide, distant: Boolean) {
        val base = if (distant) 0xffe69b71.toInt() else skin
        segment(side.knee, side.ankle, 45f, if (female) 0.83f else 0.88f) {
            fill(base, "M-6 0 Q-7 6 -8 12 C-10 19 -5 26 -4 40 L4 40 Q4 27 6 17 Q7 9 6 0 Q1 -7 -6 0")
            fill(shade, "M-6 1 Q-7 6 -8 12 Q-10 19 -5 27 Q-7 14 -3 10 L-1 6 L3 5 Z")
            fill(shirt, "M-6 26 Q0 27 5 26 L4 46 L-4 46 Z")
            fill(fold, "M-6 26 L-3 27 L-2 40 L-4 42 Z")
        }
        withSave {
            val foot = side.toe - side.ankle
            translate(side.ankle.x, side.ankle.y)
            rotate(Math.toDegrees(atan2(foot.y - 5f, foot.x).toDouble()).toFloat())
            oval(shirt, 0f, 0f, 4f, 4f)
            scale(hypot(foot.x, foot.y - 5f) / 16f, 1f)
            fill(
                0xffc7baad.toInt(),
                "M-6 -1 Q-3 1 1 -1 Q4 -5 6 -3 Q9 1 17 3 Q21 4 20 7 Q15 10 -6 8 Q-8 7 -6 -1",
            )
            fill(0xffe3d8cb.toInt(), "M1 -1 Q4 -5 6 -3 Q10 1 17 3 Q20 4 20 5 Q6 7 3 4 Z")
            fill(0xffab9e92.toInt(), "M-7 6 Q5 8 20 6 L20 8 Q10 10 -6 8 Z")
        }
        segment(side.hip, side.knee, 44f, if (female) 0.83f else 0.84f) {
            fill(base, "M-9 20 C-10 30 -7 33 -6 45 Q-4 51 3 50 Q8 49 7 41 C8 32 10 29 9.5 20 Z")
            fill(shade, "M-9 20 Q-9 30 -6 43 Q-6 36 -2 32 Q-6 34 -5 25 L9 26 L9 20 Z")
            fill(shade, "M6 38 Q7 44 3 47 Q6 47 7 43 Z")
            if (!female) scale(1f, 1.19f)
            fill(
                if (distant) seam else shorts,
                "M-11 0 Q-10 -9 0 -9 Q11 -9 11 3 L11 24 Q5 23 -6 25 L-9 22 L-10 25 L-11 25 Z",
            )
            fill(
                seam,
                "M-11 0 Q-10 12 -5 17 L-9 15 L-7 23 L-9 22 L-10 25 L-11 25 Z M0 20 Q8 17 11 11 L11 18 L9 17 Z",
            )
        }
    }

    private fun Canvas.torso(shoulder: Joint, hip: Joint) =
        segment(
            shoulder,
            hip,
            49f,
            if (female) 0.75f else 0.79f,
        ) {
            fill(
                shirt,
                "M-14 1 Q-13 -8 -5 -10 Q11 -11 17 2 C20 17 14 26 16 39 L17 47 Q1 51 -17 46 Q-16 40 -16 37 L-16 24 Q-16 8 -14 1",
            )
            fill(
                fold,
                "M-13 13 Q-10 18 0 21 L-8 20 Q-4 25 7 26 Q-6 26 -12 23 Z",
            )
            fill(fold, "M-15 34 Q-4 41 14 38 Q4 42 -8 40 Q3 45 14 44 Q1 48 -16 44 Q-14 39 -16 37 Z")
            fill(0xfffff6e8.toInt(), "M6 -5 Q15 -3 16 10 Q13 3 6 -5")
            if (female) fill(fold, "M8 16 Q15 19 19 12 Q18 21 8 16")
        }

    private fun Canvas.arm(side: BodySide, distant: Boolean, mirror: Float = 1f) {
        val base = if (distant) 0xffeaa577.toInt() else skin
        val width = mirror * if (female) 0.75f else 0.86f
        segment(side.shoulder, side.elbow, 32f, width) {
            fill(base, "M-6 6 C-8 14 -6 23 -5 29 L-5 32 Q0 37 5 32 Q4 27 6 24 Q9 19 6 7 Z")
            fill(shade, "M-6 10 Q-7 20 -5 27 Q-4 21 -4 17 Q0 14 6 16 L7 10 Z")
            fill(if (distant) fold else shirt, "M-8 15 Q-11 -6 -2 -6 Q10 -7 8 15 Q0 13 -8 15")
            fill(fold, "M3 9 Q5 12 8 13 L8 15 Q4 13 -5 14 Q1 12 5 13 Z")
        }
        segment(side.elbow, side.wrist, 26f, width) {
            fill(base, "M-5 0 C-5 -7 4 -6 5 0 C8 7 4 14 3 27 L-3 27 C-3 18 -8 12 -5 0")
            fill(shade, "M-5 -1 Q-7 9 -3 24 Q-5 7 -3 3 Z M-3 -1 Q0 1 3 -1 L2 1 Z")
            if (!distant) fill(light, "M3 3 Q6 6 3 14 Z")
        }
        segment(side.wrist, side.grip, 6f, width) {
            fill(base, "M-3 -1 L3 -1 L5 6 Q0 10 -5 6 Z")
        }
    }

    private fun Canvas.fingers(grip: Joint, bar: Barbell) = withSave {
        translate(grip.x, grip.y)
        rotate(bar.angle())
        if (female) scale(0.9f, 0.9f)
        fill(shade, "M-5 -1 Q-5 -5 -1 -5 L3 -4 Q6 -3 5 2 L3 4 L-3 4 Q-5 4 -5 -1")
        fill(
            skin,
            "M-5 -1 Q-5 -5 -1 -5 L3 -4 Q6 -3 4 2 L4 0 Q3 6 2 3 L2 0 Q1 6 0 3 L0 0 Q-1 6 -2 3 L-2 0 Q-4 5 -5 -1",
        )
        fill(light, "M-4 -2 Q-1 -5 3 -3 L4 -1 L1 -2 L-1 -1 Z")
    }

    private fun Canvas.ponytail(head: Joint, neck: Joint) = withSave {
        val tilt = Math.toDegrees(atan2(head.x - neck.x, neck.y - head.y).toDouble()).toFloat()
        translate(head.x, head.y)
        rotate(tilt)
        translate(-8f, -6f)
        rotate(-tilt * 0.32f)
        fill(brown, "M3 0 Q-9 -6 -9 5 C-9 12 -18 20 -8 28 Q-9 24 -5 19 C0 12 -6 3 3 2 Z")
        fill(hair, "M1 0 Q-8 -4 -8 6 C-8 13 -15 17 -10 25 Q-11 20 -7 16 C-3 10 -7 2 1 0")
    }

    private fun Canvas.face() {
        fill(skin, "M-8 1 L-5 -9 L8 -9 Q11 -7 10 0 L12 3 L10 4 L9 8 Q9 11 5 10.5 L-2 7 Z")
        fill(shade, "M-6 -1 L-2 2 Q-1 7 7 10.5 L5 10.5 L-4 7 Z M9 2 L12 3 L9 4 Z")
        fill(brown, "M5 6 L10 5.5 Q9 7 5 6 M4 -1 Q6 -2 9 -1 L8 0 Q6 -1 4 -1 M4 -3 Q6 -5 9 -3 Z")
        oval(brown, 7.5f, -0.5f, 0.85f, 1.2f)
        fill(brown, "M-7 6 C-19 -5 -7 -16 4 -12 Q13 -11 11 -5 L8 -7 Q4 -4 0 -4 L-3 2 Z")
        fill(
            hair,
            if (female) "M-9 3 Q-16 -9 -4 -13 Q6 -16 11 -7 L7 -9 Q2 -4 -5 -4 Z"
            else
                "M-9 4 Q-15 0 -11 -7 L-13 -6 Q-11 -12 -5 -12 Q0 -16 7 -13 L6 -15 Q14 -12 11 -5 L8 -8 Q4 -6 -2 -6 L0 -8 Q-6 -6 -5 1 Z",
        )
        oval(skin, -4f, 1f, 2.5f, 3.5f)
        fill(shade, "M-6 1 Q-5 -3 -3 1 Q-5 0 -4 3 Z")
    }

    private fun Barbell.angle() = Math.toDegrees(atan2(axis.y, axis.x).toDouble()).toFloat()

    private fun Canvas.shaft(bar: Barbell) {
        val a = bar.at(-0.74f)
        val b = bar.at(0.74f)
        paint.color = 0xff827c7a.toInt()
        paint.strokeWidth = 3.5f
        drawLine(a.x, a.y, b.x, b.y, paint)
        paint.color = 0xffded8d2.toInt()
        paint.strokeWidth = 1.5f
        drawLine(a.x, a.y - 0.5f, b.x, b.y - 0.5f, paint)
    }

    private fun Canvas.barEnd(bar: Barbell, far: Boolean) = withSave {
        val centre = bar.at(if (far) 0.74f else -0.74f)
        translate(centre.x, centre.y)
        rotate(bar.angle())
        scale(hypot(bar.axis.x, bar.axis.y) / 71f, 1f)
        if (far)
            withSave {
                translate(4f, 0f)
                scale(-1f, 1f)
                sleeve()
            }
        val rim = 0xffaa4336.toInt()
        val face = 0xffe56c55.toInt()
        for (i in 1 downTo 0) {
            val offset = 4f * i
            oval(rim, offset + 2f, 0f, 15.5f, 21f)
            oval(0xfff88b6b.toInt(), offset, -0.3f, 15.6f, 21f)
            oval(face, offset, 0f, 15.4f, 20.8f)
        }
        oval(rim, 0f, 0f, 12f, 16f)
        oval(face, 0.6f, 0.5f, 11.6f, 15.5f)
        oval(rim, 0f, 0f, 5f, 6f)
        oval(0xffb0aba7.toInt(), 0f, 0f, 3.8f, 4.8f)
        if (!far) sleeve()
    }

    private fun Canvas.sleeve() {
        fill(0xff88827f.toInt(), "M0 -3 L-18 -3 L-18 3 L0 3 Z")
        fill(0xffd8d1c9.toInt(), "M0 -3 L-18 -3 L-18 -1 L0 -1 Z")
        oval(0xffb0aba7.toInt(), -18f, 0f, 2.4f, 3f)
        oval(0xff646160.toInt(), -18f, 0f, 1.6f, 2.2f)
    }
}
