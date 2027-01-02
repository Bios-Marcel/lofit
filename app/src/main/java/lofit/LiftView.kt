package lofit

import android.content.Context
import android.opengl.GLES20.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ViewConfiguration
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import lofit.LiftMotion.*

internal class LiftView(
    context: Context,
    lift: LiftMotion,
    athlete: Athlete,
    private val rotate: (Float) -> Unit,
) : GLSurfaceView(context) {
    private val scene = LiftRenderer(lift, athlete)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var start = 0f
    private var initialAngle = 0f
    private var dragging = false

    init {
        setEGLContextClientVersion(2)
        setRenderer(scene)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun showFrame(time: Int, angle: Float) {
        scene.time = time
        scene.angle = angle
        requestRender()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                start = event.x
                initialAngle = scene.angle
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - start
                if (!dragging && abs(dx) > slop) {
                    parent.requestDisallowInterceptTouchEvent(true)
                    dragging = true
                }
                if (dragging) rotate((initialAngle + dx * 240f / width + 360f) % 360f)
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                parent.requestDisallowInterceptTouchEvent(false)
                dragging = false
            }
        }
        return true
    }
}

private class LiftRenderer(private val lift: LiftMotion, private val athlete: Athlete) :
    GLSurfaceView.Renderer {
    @Volatile var time = 0
    @Volatile var angle = lift.defaultAngle
    private val model by lazy { LiftModel(athlete) }
    private val camera = lift.camera()
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val bone = FloatArray(16)
    private val transform = FloatArray(16)
    private var matrixLocation = 0
    private var shadeLocation = 0
    private var archLocation = 0
    private var projectionLocation = 0
    private val buffers = mutableMapOf<LiftMesh, IntArray>()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // The GL context owns the buffers and releases them when the view is detached.
        buffers.clear()
        val program = glCreateProgram()
        fun shader(type: Int, source: String) {
            val id = glCreateShader(type)
            glShaderSource(id, source)
            glCompileShader(id)
            val ok = IntArray(1)
            glGetShaderiv(id, GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { glGetShaderInfoLog(id) }
            glAttachShader(program, id)
            glDeleteShader(id)
        }
        shader(
            GL_VERTEX_SHADER,
            """
            uniform mat4 projection;
            uniform mat4 transform;
            uniform float shade;
            uniform vec2 arch;
            attribute vec3 position;
            attribute vec3 normal;
            attribute vec3 color;
            varying mediump vec3 surface;
            varying mediump vec3 base;
            void main() {
                vec3 p = position;
                vec3 n = normal;
                if (arch.x > 0.0) {
                    // Bow the upper torso forward, keeping the waist and neck fixed.
                    float t = clamp((p.y - 10.0) / arch.y, 0.0, 1.0);
                    p.z += 4.0 * arch.x * t * (1.0 - t);
                    if (t > 0.0 && t < 1.0)
                        n.y -= 4.0 * arch.x * (1.0 - 2.0 * t) / arch.y * n.z;
                }
                surface = mat3(transform) * n;
                base = color * (vec3(1.0) - shade * vec3(0.08,0.13,0.16));
                gl_Position = projection * transform * vec4(p,1.0);
            }
        """,
        )
        shader(
            GL_FRAGMENT_SHADER,
            """
            precision mediump float;
            varying mediump vec3 surface;
            varying mediump vec3 base;
            void main() {
                // Flat swatches with a narrow transition at the edge of each shadow.
                vec3 n = normalize(surface);
                float key = dot(n, vec3(0.39, 0.62, 0.68));
                float light = smoothstep(0.22, 0.27, key);
                float highlight = smoothstep(0.95, 0.98, key) * smoothstep(0.5, 0.8, base.r);
                vec3 shadow = base * vec3(0.89, 0.82, 0.80);
                vec3 paint = mix(shadow, base, light);
                paint += (1.0 - base) * 0.20 * highlight;
                paint *= mix(vec3(0.85,0.77,0.72),vec3(1.0),smoothstep(0.12,0.24,abs(n.z)));
                gl_FragColor = vec4(paint, 1.0);
            }
        """,
        )
        for ((i, name) in listOf("position", "normal", "color").withIndex()) {
            glBindAttribLocation(program, i, name)
            glEnableVertexAttribArray(i)
        }
        glLinkProgram(program)
        val linked = IntArray(1)
        glGetProgramiv(program, GL_LINK_STATUS, linked, 0)
        check(linked[0] != 0) { glGetProgramInfoLog(program) }
        glUseProgram(program)
        shadeLocation = glGetUniformLocation(program, "shade")
        archLocation = glGetUniformLocation(program, "arch")
        matrixLocation = glGetUniformLocation(program, "transform")
        projectionLocation = glGetUniformLocation(program, "projection")
        glClearColor(23f / 255, 26f / 255, 26f / 255, 1f)
        glEnable(GL_DEPTH_TEST)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        glViewport(0, 0, width, height)
        val scale = minOf(width / camera.width, height / camera.height)
        val x = width / (2 * scale)
        val y = height / (2 * scale)
        Matrix.orthoM(projection, 0, -x, x, -y, y, -180f, 180f)
        glUniformMatrix4fv(projectionLocation, 1, false, projection, 0)
    }

    override fun onDrawFrame(gl: GL10?) {
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        val yaw = angle
        val fromSide = abs(yaw % 180f - 90f)
        val visibility = ((fromSide - 6f) / 25f).coerceIn(0f, 1f)
        Matrix.setRotateM(view, 0, camera.elevation * visibility, 1f, 0f, 0f)
        Matrix.rotateM(view, 0, yaw, 0f, 1f, 0f)
        Matrix.translateM(view, 0, 0f, -camera.centerHeight, -camera.centerX)
        drawSupport()
        val (left, right, neck, head, bar, twist, arch) = lift.pose(time, athlete)
        val hip = left.hip.towards(right.hip, 0.5f)
        if (arch > 0f) glUniform2f(archLocation, arch, athlete.spine)
        draw(model.torso, hip, neck - hip, yaw = twist)
        if (arch > 0f) glUniform2f(archLocation, 0f, athlete.spine)
        val headAxis = head - neck
        draw(model.head, head, headAxis, yaw = twist)
        model.ponytail?.let { tail ->
            // Lay the ponytail along the pad when the athlete is lying down.
            val back = Joint(headAxis.y, -headAxis.x)
            val offset = up(11.2f, twist)
            val tie = (head + headAxis * (6f / 14f) + back * (-offset.y / 14f)).lateral(-offset.x)
            draw(
                tail,
                tie,
                if (lift == TURKISH_GET_UP) Joint(1f, -0.1f)
                else if (lift == HANDSTAND_PUSH_UP)
                    Joint(-1f, 0.1f - 0.9f * (-tie.y).during(12f, 34f))
                else if (headAxis.x < -11f) Joint(1f, 0.1f)
                else if (headAxis.y > 0) Joint(-1f, -0.65f) else headAxis + Joint(0f, -12f),
            )
        }
        for (side in listOf(left, right)) {
            val distance = if (side === left) view[2] else -view[2]
            glUniform1f(shadeLocation, distance.coerceAtLeast(0f))
            val foot = side.toe - side.ankle
            draw(model.shoe, side.ankle, yaw = degrees(foot.across, foot.x), pitch = side.footPitch)
            draw(model.shin, side.ankle, side.knee - side.ankle)
            draw(model.thigh, side.knee, side.hip - side.knee)
            draw(model.upperArm, side.elbow, side.shoulder - side.elbow)
            draw(model.forearm, side.elbow, side.grip - side.elbow)
            drawHand(side, side === left)
        }
        glUniform1f(shadeLocation, 0f)
        val grip = left.grip.towards(right.grip, 0.5f)
        when (lift) {
            COSSACK_SQUAT,
            GOBLET_SQUAT -> draw(model.dumbbell, grip + Joint(0f, 9f))
            SWING ->
                draw(model.kettlebell, grip, left.shoulder.towards(right.shoulder, 0.5f) - grip)
            AB_ROLLER -> draw(model.wheel, grip, Joint(0f, 0f, 1f), yaw = grip.x * 5.73f)
            else -> Unit
        }
        if (bar == null) return
        if (lift == TRAP_BAR_DEADLIFT) draw(model.trapBar, bar.centre)
        else draw(model.bar, bar.centre, bar.axis)
        if (visibility < 1f) {
            // Fade only the outer surface so the stacked plates don't obscure the shoulders.
            glColorMask(false, false, false, false)
            draw(model.plates, bar.centre, bar.axis)
            glColorMask(true, true, true, true)
            glDepthFunc(GL_EQUAL)
            glEnable(GL_BLEND)
            glBlendColor(0f, 0f, 0f, 0.18f + 0.82f * visibility)
            glBlendFunc(GL_CONSTANT_ALPHA, GL_ONE_MINUS_CONSTANT_ALPHA)
        }
        draw(model.plates, bar.centre, bar.axis)
        glDisable(GL_BLEND)
        glDepthFunc(GL_LESS)
    }

    private fun drawSupport() {
        val origin = Joint(0f, 0f)
        when (lift) {
            BENCH_PRESS,
            DUMBBELL_BENCH -> draw(model.bench, Joint(-30f, 0f))
            DUMBBELL_ROW -> draw(model.bench, origin)
            BULGARIAN_SPLIT_SQUAT -> draw(model.support, Joint(REAR_SUPPORT_X, 0f), yaw = 90f)
            HIP_THRUST -> draw(model.bench, Joint(-54f, 0f), yaw = 90f)
            STEP_UP -> draw(model.step, Joint(STEP_CENTER, 0f))
            PULL_UP,
            SCAPULAR_PULL_UP,
            HANGING_LEG_RAISE,
            MUSCLE_UP -> draw(model.pullBar, Joint(0f, -HIGH_BAR))
            DIPS -> draw(model.dipBars, origin)
            L_SIT -> draw(model.parallettes, origin)
            NORDIC_CURL -> draw(model.anklePad, Joint(-45f, 0f))
            else -> Unit
        }
    }

    private fun drawHand(side: BodySide, near: Boolean) {
        val palm =
            when (lift) {
                PUSH_UP,
                SERRATUS_PUSH_UP,
                ARCHER_PUSH_UP,
                PLANK,
                HANDSTAND_PUSH_UP,
                DEAD_BUG -> true
                DUMBBELL_ROW -> !near
                TURKISH_GET_UP -> !near && side.grip.y > -10f
                else -> false
            }
        val yaw =
            when (lift) {
                ROMANIAN_DEADLIFT,
                BARBELL_ROW,
                DEADLIFT,
                SUMO_DEADLIFT,
                CLEAN -> 180f
                BULGARIAN_SPLIT_SQUAT,
                COSSACK_SQUAT,
                GOBLET_SQUAT,
                TRAP_BAR_DEADLIFT,
                FARMER_CARRY,
                REVERSE_LUNGE,
                STEP_UP,
                DIPS,
                L_SIT,
                RENEGADE_ROW -> if (near) 90f else -90f
                DUMBBELL_ROW -> if (near) 90f else 0f
                else -> 0f
            }
        if (lift == DEAD_BUG)
            draw(
                model.palm,
                side.grip,
                pitch = degrees(side.grip.y - side.elbow.y, side.grip.x - side.elbow.x),
            )
        else draw(if (palm) model.palm else model.hand, side.grip, yaw = yaw)
        when (lift) {
            BULGARIAN_SPLIT_SQUAT,
            FARMER_CARRY,
            REVERSE_LUNGE,
            STEP_UP,
            RENEGADE_ROW -> draw(model.dumbbell, side.grip, Joint(1f, 0f))
            DUMBBELL_ROW -> if (near) draw(model.dumbbell, side.grip, Joint(1f, 0f))
            DUMBBELL_BENCH -> draw(model.dumbbell, side.grip, Joint(0f, 0f, 1f))
            SINGLE_LEG_DEADLIFT -> if (!near) draw(model.kettlebell, side.grip)
            TURKISH_GET_UP -> if (near) draw(model.kettlebell, side.grip, Joint(0f, -1f, 1f))
            KETTLEBELL_CLEAN ->
                if (near) {
                    val turn =
                        (1f - (side.grip - side.shoulder).length() / athlete.reach).during(0f, 0.8f)
                    draw(
                        model.kettlebell,
                        side.grip,
                        (side.shoulder - side.grip).unit().towards(Joint(0f, -1f, 1f), turn),
                    )
                }
            else -> Unit
        }
    }

    private fun degrees(y: Float, x: Float) = Math.toDegrees(atan2(y, x).toDouble()).toFloat()

    private fun draw(
        mesh: LiftMesh,
        origin: Joint,
        axis: Joint? = null,
        yaw: Float = 0f,
        pitch: Float = 0f,
    ) {
        Matrix.setIdentityM(bone, 0)
        Matrix.translateM(bone, 0, origin.across, -origin.y, origin.x)
        if (axis != null) {
            // Rotate the local up axis onto the bone without scaling the cross section.
            val horizontal = hypot(axis.across, axis.x)
            if (horizontal > 0.0001f)
                Matrix.rotateM(bone, 0, degrees(horizontal, -axis.y), axis.x, 0f, -axis.across)
            else if (axis.y > 0f) Matrix.rotateM(bone, 0, 180f, 1f, 0f, 0f)
        }
        if (yaw != 0f) Matrix.rotateM(bone, 0, yaw, 0f, 1f, 0f)
        if (pitch != 0f) Matrix.rotateM(bone, 0, pitch, 1f, 0f, 0f)
        Matrix.multiplyMM(transform, 0, view, 0, bone, 0)
        glUniformMatrix4fv(matrixLocation, 1, false, transform, 0)
        val ids =
            buffers.getOrPut(mesh) {
                val names = IntArray(2)
                glGenBuffers(2, names, 0)
                glBindBuffer(GL_ARRAY_BUFFER, names[0])
                glBufferData(
                    GL_ARRAY_BUFFER,
                    mesh.vertices.limit() * 4,
                    mesh.vertices,
                    GL_STATIC_DRAW,
                )
                glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, names[1])
                glBufferData(
                    GL_ELEMENT_ARRAY_BUFFER,
                    mesh.indices.limit() * 2,
                    mesh.indices,
                    GL_STATIC_DRAW,
                )
                names
            }
        glBindBuffer(GL_ARRAY_BUFFER, ids[0])
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ids[1])
        for (i in 0..2) glVertexAttribPointer(i, 3, GL_FLOAT, false, 9 * 4, i * 3 * 4)
        glDrawElements(GL_TRIANGLES, mesh.indices.limit(), GL_UNSIGNED_SHORT, 0)
    }
}
