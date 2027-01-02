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
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val bone = FloatArray(16)
    private val transform = FloatArray(16)
    private var matrixLocation = 0
    private var shadeLocation = 0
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
            attribute vec3 position;
            attribute vec3 normal;
            attribute vec3 color;
            varying mediump vec3 surface;
            varying mediump vec3 base;
            void main() {
                surface = mat3(transform) * normal;
                base = color * (vec3(1.0) - shade * vec3(0.08,0.13,0.16));
                gl_Position = projection * transform * vec4(position,1.0);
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
        matrixLocation = glGetUniformLocation(program, "transform")
        projectionLocation = glGetUniformLocation(program, "projection")
        glClearColor(23f / 255, 26f / 255, 26f / 255, 1f)
        glEnable(GL_DEPTH_TEST)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        glViewport(0, 0, width, height)
        val scale =
            if (lift == LiftMotion.BENCH_PRESS) minOf(width / 248f, height / 190f)
            else minOf(width / 230f, height / 206f)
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
        val benchPress = lift == LiftMotion.BENCH_PRESS
        Matrix.setRotateM(view, 0, (if (benchPress) 14f else 6f) * visibility, 1f, 0f, 0f)
        Matrix.rotateM(view, 0, yaw, 0f, 1f, 0f)
        if (benchPress) Matrix.translateM(view, 0, 0f, -70f, 16f)
        else Matrix.translateM(view, 0, 0f, -89f, -6f)
        draw(model.shadow, Joint(0f, 0f))
        when (lift) {
            LiftMotion.BENCH_PRESS -> draw(model.bench, Joint(-30f, 0f))
            LiftMotion.BULGARIAN_SPLIT_SQUAT ->
                draw(model.support, Joint(REAR_SUPPORT_X, 0f), yaw = 90f)
            else -> Unit
        }
        val (left, right, neck, head, bar) = lift.pose(time, athlete)
        val hip = left.hip.towards(right.hip, 0.5f)
        val shoulder = left.shoulder.towards(right.shoulder, 0.5f)
        draw(model.torso, hip, shoulder - hip)
        val headAxis = head - neck
        draw(model.head, head, headAxis)
        model.ponytail?.let { tail ->
            // Lay the ponytail along the pad when the athlete is lying down.
            val back = Joint(headAxis.y, -headAxis.x)
            val tie = head + headAxis * (6f / 14f) + back * (11.2f / 14f)
            draw(tail, tie, if (benchPress) Joint(1f, 0.1f) else headAxis + Joint(0f, -12f))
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
            val handYaw =
                when (lift) {
                    LiftMotion.ROMANIAN_DEADLIFT -> 180f
                    LiftMotion.BULGARIAN_SPLIT_SQUAT,
                    LiftMotion.COSSACK_SQUAT -> if (side === left) 90f else -90f
                    else -> 0f
                }
            draw(model.hand, side.grip, yaw = handYaw)
            if (lift == LiftMotion.BULGARIAN_SPLIT_SQUAT)
                draw(model.dumbbell, side.grip, Joint(1f, 0f))
        }
        glUniform1f(shadeLocation, 0f)
        if (lift == LiftMotion.COSSACK_SQUAT)
            draw(model.dumbbell, left.grip.towards(right.grip, 0.5f) + Joint(0f, 9f))
        if (bar == null) return
        draw(model.bar, bar.centre, bar.axis)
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
