package lofit

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Local axes are right, up the bone, and forward. One mesh is reused for both limbs. */
internal class LiftModel(athlete: Athlete) {
    private val female = athlete == Athlete.FEMALE
    private val skin = 0xf8b586
    private val blush = 0xe3956a
    private val shirt = 0xf7ebdc
    private val trim = 0xe1d2c4
    private val shorts = 0x34534a
    private val dark = 0x203d37
    private val hair = 0x684638
    private val cocoa = 0x482e29
    private val coral = 0xe56c55
    private val steel = 0xb0aba7

    val shoe = mesh {
        loft(
            0x94897c,
            band(-8, 5.3, 13, 6),
            band(-7, 5.6, 14, 6),
            band(-6, 5.6, 14, 6),
        )
        loft(
            shirt,
            band(-6, 5.6, 14, 6),
            band(-4, 5.5, 14, 6),
            band(-2, 5.3, 12, 4),
            band(1, 4.7, 7, 0),
            band(2, 4.6, 6, 0),
        )
        oval(trim, 0, -1, 6, 3.6, 2.4, 5)
        for (i in 0..2) oval(shirt, 0, 1.4 - i * 0.45, 5 + i * 2, 3.5, 0.45, 0.55)
        oval(dark, 0, -2, -6, 3.1, 2.5, 1.1)
    }
    val shin = mesh {
        val scale = if (female) 0.91 else 1.0
        loft(
            skin,
            band(0, 3.7, 4.2),
            band(16, 5 * scale, 5.5, -0.5),
            band(27, 6.7 * scale, 7.4, -1.5),
            band(32, 6.5 * scale, 7, -1.1),
            band(40, 5.2, 5.6),
            band(45, 5.2, 5.6),
        )
        oval(skin, 0, 45, 0, 5.6, 6.4, 6.3)
        loft(shirt, band(-1, 4.1, 4.6), band(7, 4.4, 5.3), band(17, 5.4, 6.1, -0.5))
    }
    val thigh = mesh {
        val end = athlete.thigh.toDouble()
        val hem = if (female) 20 else 14
        loft(
            skin,
            band(0, 5.1, 5.4),
            band(6, 6, 6.9),
            band(14, 7.6, 8.7),
            band(23, 8.6, 10),
        )
        loft(
            shorts,
            band(hem, 9.3, 10.6),
            band(end - 8, 10.2, 11.3),
            band(end, 10, 11.2),
            band(end + 5, 8, 8.8),
        )
        loft(dark, band(hem, 9.4, 10.7), band(hem + 1.4, 9.5, 10.8))
    }
    val upperArm = mesh {
        val end = athlete.reach * 0.49
        val biceps = if (female) 4.9 else 5.8
        oval(skin, 0, 0, 0, 4.2, 4.4, 4.2)
        loft(
            skin,
            band(0, 3.8, 3.8),
            band(6, 4.5, 5),
            band(13, biceps, biceps + 0.6),
            band(20, biceps, biceps + 0.2),
            band(end, 4, 5),
        )
        loft(
            shirt,
            band(end - 14, 6.8, 7.1),
            band(end - 6, 7.2, 7.6),
            band(end, 7.1, 7.2),
            band(end + 4, 5.8, 6),
            band(end + 6, 3, 3),
        )
        loft(trim, band(end - 14, 6.9, 7.2), band(end - 13, 7, 7.3))
    }
    val forearm = mesh {
        val end = athlete.reach * 0.51
        val radius = if (female) 4.5 else 5.3
        loft(
            skin,
            band(0, 3.8, 3.8),
            band(6, radius, radius + 0.4),
            band(11, radius, radius),
            band(end - 7, 3.2, 3.2),
            band(end - 3, 3.4, 3.5),
            band(end, 3.7, 3.8),
        )
    }
    val hand = mesh {
        oval(skin, 0, 0.7, -1.7, 5.1, 4.2, 3.2)
        for (finger in 0..3) oval(skin, -3.45 + finger * 2.3, 1.3, 1.2, 1.22, 3.2, 2.1)
        oval(skin, 0, -2.1, 1.2, 3.8, 1.6, 1.6)
    }
    val torso = mesh {
        val h = athlete.spine.toDouble()
        val w = athlete.shoulder.toDouble()
        val waist = if (female) 12.5 else 14.5
        oval(shorts, 0, 0, -0.5, 17.5, 10.5, 11.6)
        loft(
            shirt,
            band(2, 17.5, 12.6),
            band(6, 17.8, 12.6),
            band(12, waist + 1.2, 11),
            band(20, waist, 10),
            band(30, w - 1, 11.5),
            band(h - 10, w + 1, 13, 1),
            band(h - 3, w + 1, 11.5),
            band(h + 2, w, 9.5),
            band(h + 5, w - 4, 8),
            band(h + 8, 7, 6),
        )
        loft(trim, band(2, 17.6, 12.7), band(3.2, 17.8, 12.8))
        loft(trim, band(h + 7, 9, 7), band(h + 8.1, 7, 6.5))
        oval(skin, 0, h + 10, 1, 6, 10, 5.6)
        // Angled creases across the hem.
        loft(
            trim,
            band(7, 11, 0.4, 10.1),
            band(8, 12, 1, 10.2),
            band(9, 8, 0.2, 10.4),
            slope = 0.14f,
        )
        loft(
            trim,
            band(10, 4, 0.5, 10.5),
            band(11, 8, 0.9, 10.5),
            band(12, 2, 0.1, 10.3),
            slope = -0.12f,
        )
    }
    val head = mesh {
        loft(
            skin,
            band(-11, 3.8, 5.2, 4),
            band(-9, 6.3, 7.4, 2),
            band(-4, 8.6, 9, 1),
            band(1, 9.2, 9.4),
            band(6, 9.3, 9.5),
            band(10, 7, 7),
            band(12, 3, 3),
        )
        for (side in listOf(-1, 1)) {
            oval(skin, side * 9, -1, 0, 1.8, 3.2, 1.9)
            oval(blush, side * 9.7, -1, 1, 0.8, 1.8, 0.8)
            val eyeX = side * 4.1f
            oval(shirt, eyeX, 0, 8.5, 2.1, 0.94, 0.65)
            oval(cocoa, eyeX, 0, 9.04, 0.86, 1, 0.45)
            loft(
                cocoa,
                band(0.1, 2.1, 0.52, 8.7),
                band(0.64, 2.3, 0.67, 8.6),
                band(1, 1.3, 0.39, 8.6),
                x = eyeX,
                slope = side * 0.1f,
            )
            loft(
                cocoa,
                band(2.1, 2.6, 0.55, 8.6),
                band(2.85, 2.8, 0.69, 8.5),
                band(3.2, 1.3, 0.4, 8.5),
                x = eyeX,
                slope = side * 0.16f,
            )
        }
        loft(skin, band(-3.7, 1, 1, 9.7), band(-2.8, 1.5, 1.95, 10), band(0.8, 0.6, 0.72, 9.1))
        loft(
            0x994f41,
            band(-6.5, 1.9, 0.5, 9.32),
            band(-5.95, 3.2, 0.55, 9.42),
            band(-5.7, 2.1, 0.32, 9.48),
        )

        // One tapered silhouette, close to the temples and swept across the forehead.
        loft(
            hair,
            band(-6, 5.6, 2.7, -5.3),
            band(-3, 8.5, 5.3, -4.8),
            band(0, 9.6, 6.5, -4.6),
            band(3.4, 10.15, 8.4, -3.1),
            band(6, 10.25, 10.8, -0.6),
            band(8, 9.95, 10.6, -0.2),
            band(11.6, 7.7, 8.1, 0.1),
            band(13.7, 4.2, 4.5, 0.4),
            band(14.1, 0.4, 0.4, 0.6),
            slope = if (female) 0f else 0.13f,
        )
        for (side in listOf(-1, 1)) {
            loft(
                hair,
                band(-0.2, 0.45, 0.4, 3.8),
                band(3.2, 1.3, 1.7, 3.6),
                band(6.8, 1.5, 3.2, 3.1),
                x = side * 8.6f,
            )
        }
        if (female) {
            oval(dark, 0, 6, -11.2, 3.2, 3.3, 2.5)
        } else {
            // Short side part with a diagonal fringe and a tapered lock at the temple.
            loft(
                0x57372e,
                band(3.4, 0.12, 0.2, 8.5),
                band(5.4, 4.2, 1.7, 8),
                band(8, 5.3, 2.4, 7.3),
                band(11, 2, 1.6, 5.5),
                x = -3.6f,
                slope = 0.36f,
            )
            loft(
                hair,
                band(4.5, 0.3, 0.2, 10.2),
                band(6.3, 4.5, 1.5, 9.3),
                band(8, 6.6, 2.5, 8.5),
                band(11, 5.5, 2.8, 6.3),
                band(13, 2.5, 1.6, 4),
                x = -1.4f,
                slope = 0.32f,
            )
        }
    }

    val ponytail =
        if (!female) null
        else
            mesh {
                loft(
                    hair,
                    band(-23, 0.3, 0.4, -7),
                    band(-19, 2.5, 2.3, -9.5),
                    band(-15, 3.9, 3.5, -9),
                    band(-11, 4, 4, -6.5),
                    band(-4, 4.5, 4.2, -4.5),
                    band(1, 4.4, 4.6, -4.5),
                    band(4, 3.8, 3.6, -3.7),
                    band(5, 1, 1.3, -3),
                )
            }
    val bench by lazy { benchMesh(BENCH_HEIGHT) }
    val support by lazy { benchMesh(REAR_SUPPORT_HEIGHT) }

    private fun benchMesh(height: Float) = mesh {
        val frame = 0x586165
        val rubber = 0x303738
        for (z in listOf(-43, 43)) {
            box(frame, 0, 3, z, 48, 5, 7)
            for (x in listOf(-22, 22)) box(rubber, x, 3, z, 6, 6, 8)
            box(frame, 0, height / 2 - 2, z, 7, height - 9, 7)
        }
        box(frame, 0, height - 9, 0, 8, 6, 104)
        box(rubber, 0, height - 4, 0, 30, 7, 118)
        box(0x697478, 0, height - 2, 0, 30.5, 1.4, 118.5)
        box(0x424e50, 0, height - 0.8, 0, 29, 1.6, 117)
    }

    val dumbbell by lazy {
        mesh {
            loft(steel, band(-15, 1.6, 1.6), band(15, 1.6, 1.6))
            for (sign in listOf(-1, 1)) {
                val centre = sign * 11
                loft(
                    0x4c5356,
                    band(centre - 4.5, 6.8, 6.8),
                    band(centre - 3.5, 8, 8),
                    band(centre + 3.5, 8, 8),
                    band(centre + 4.5, 6.8, 6.8),
                )
                loft(0x2b3134, band(centre - 2.4, 8.1, 8.1), band(centre + 2.4, 8.1, 8.1))
                loft(coral, band(centre - 4.6, 3, 3), band(centre + 4.6, 3, 3))
            }
        }
    }

    val palm by lazy {
        mesh {
            oval(skin, 0, 0, 2, 4.7, 2.7, 5.5)
            for (i in 0..3) oval(skin, (i - 1.5) * 2.3, -1.2, 9, 1.18, 1.45, 5.3 - abs(i - 1) * 0.7)
        }
    }

    val kettlebell by lazy {
        mesh {
            loft(
                0x42494b,
                band(-26, 6, 6),
                band(-24, 9, 9),
                band(-17, 11, 11),
                band(-11, 9, 9),
                band(-8, 6, 6),
            )
            for (x in listOf(-10, 10)) {
                loft(0x697478, band(-15, 2, 2), band(-1, 2, 2), x = x.toFloat())
                oval(0x697478, x, -1, 0, 2, 2, 2)
            }
            box(0x697478, 0, -0.5, 0, 21, 3.8, 3.8)
            oval(coral, 0, -17, 10.6, 3, 3, 0.7)
        }
    }

    val pullBar by lazy {
        mesh {
            box(steel, 0, 0, 0, 136, 3.5, 3.5)
            for (x in listOf(-68, 68)) box(0x586165, x, 0, 0, 4, 13, 12)
        }
    }

    val step by lazy {
        mesh {
            val h = STEP_HEIGHT
            box(0x4a5355, 0, h / 2, 0, 62, h - 3, 45)
            box(0x303738, 0, h - 2, 0, 64, 4, 47)
            box(0x858d89, 0, h - 4, 0, 63, 1.5, 46)
            for (x in listOf(-31, 31)) box(0x303738, x, h * 0.68f, 0, 1.2, 5, 12)
        }
    }

    val trapBar by lazy {
        mesh {
            for (s in listOf(-1, 1)) {
                box(steel, s * 57, 0, 0, 28, 3.6, 3.6)
                box(steel, s * 43, 0, 0, 3.6, 3.6, 54)
                box(steel, s * 32, 0, 0, 3.4, 3.4, 54)
                box(steel, 0, 0, s * 27, 89, 3.6, 3.6)
            }
        }
    }

    val dipBars by lazy { parallelBars(DIP_HEIGHT) }
    val parallettes by lazy { parallelBars(PARALLETTE_HEIGHT) }

    private fun parallelBars(height: Float) = mesh {
        for (x in listOf(-29, 29)) {
            val end = if (height > 50) 34 else 22
            for (z in listOf(-end, end)) {
                box(0x424e50, x, height / 2, z, 4, height, 4)
                box(0x303738, x, 2, z, 21, 4, 6)
            }
            box(steel, x, height, 0, 4, 4, end * 2 + 4)
            box(0x586165, x, height, 0, 4.4, 4.4, 27)
        }
    }

    val wheel by lazy {
        mesh {
            loft(0x303738, band(-5, 9, 9), band(-4, 10, 10), band(4, 10, 10), band(5, 9, 9))
            loft(coral, band(-5.3, 7, 7), band(5.3, 7, 7))
            loft(steel, band(-19, 1.8, 1.8), band(19, 1.8, 1.8))
            for (s in listOf(-1, 1)) box(0x80362c, 0, s * 5.5, 4, 2, 0.4, 4)
        }
    }

    val anklePad by lazy {
        mesh {
            box(0x303738, 0, 2, 0, 45, 4, 74)
            for (s in listOf(-1, 1)) {
                box(0x596568, s * 21, 14, -23, 4, 28, 5)
                box(0x303738, s * 22, 2, -23, 12, 4, 8)
            }
            box(0x424e50, 0, 27, -23, 44, 10, 11)
        }
    }

    val bar = mesh {
        loft(steel, band(-71, 1.65, 1.65), band(71, 1.65, 1.65))
    }
    val plates = mesh {
        for (sign in listOf(-1, 1)) {
            fun disc(color: Int, distance: Double, thickness: Double, radius: Double) {
                val centre = sign * distance
                loft(
                    color,
                    band(centre - thickness / 2, radius, radius),
                    band(centre + thickness / 2, radius, radius),
                )
            }
            disc(0x737674, 71.0, 4.0, 4.4)
            for (p in listOf(76.5, 84.0)) {
                disc(0xa4392e, p, 7.5, 20.4)
                disc(coral, p, 6.7, 21.0)
                for (face in listOf(p - 3.85, p + 3.85)) {
                    disc(coral, face, 0.4, 18.2)
                    disc(0xbe4737, face, 0.6, 15.2)
                    disc(coral, face, 0.8, 14.4)
                    disc(0x95382c, face, 1.1, 6.2)
                }
            }
            disc(steel, 92.0, 32.0, 3.6)
            disc(0x636260, 108.1, 0.4, 2.5)
        }
    }
}

internal class LiftMesh(val vertices: FloatBuffer, val indices: ShortBuffer)

private class Band(val height: Float, val width: Float, val depth: Float, val offset: Float)

private fun band(y: Number, w: Number, d: Number, z: Number = 0) =
    Band(y.toFloat(), w.toFloat(), d.toFloat(), z.toFloat())

private fun mesh(build: MeshBuilder.() -> Unit) = MeshBuilder().apply(build).finish()

/** Join elliptical cross sections. Surface normals follow the changing profile of each limb. */
private class MeshBuilder {
    private var vertices = FloatArray(4096)
    private var indices = ShortArray(2048)
    private var vertexSize = 0
    private var indexSize = 0
    private val sides = 28

    fun oval(color: Int, x: Number, y: Number, z: Number, w: Number, h: Number, d: Number) {
        val rings =
            Array(13) { i ->
                val t = (i - 6) * PI / 12
                band(
                    y.toDouble() + h.toDouble() * sin(t),
                    w.toDouble() * cos(t),
                    d.toDouble() * cos(t),
                    z,
                )
            }
        loft(color, *rings, x = x.toFloat())
    }

    fun box(
        color: Int,
        x: Number,
        y: Number,
        z: Number,
        width: Number,
        height: Number,
        depth: Number,
    ) {
        val halfHeight = height.toFloat() / 2
        loft(
            color,
            band(y.toFloat() - halfHeight, width.toFloat() / 2, depth.toFloat() / 2, z),
            band(y.toFloat() + halfHeight, width.toFloat() / 2, depth.toFloat() / 2, z),
            x = x.toFloat(),
            rectangular = true,
        )
    }

    fun loft(
        color: Int,
        vararg rings: Band,
        x: Float = 0f,
        slope: Float = 0f,
        rectangular: Boolean = false,
    ) {
        val start = vertexSize / 9
        val required = vertexSize + (rings.size + 2) * sides * 9
        if (required > vertices.size) vertices = vertices.copyOf(maxOf(required, vertices.size * 2))
        val triangles = 2 * ((rings.size - 1) * sides + sides - 2)
        val count = indexSize + triangles * 3
        if (count > indices.size) indices = indices.copyOf(maxOf(count, indices.size * 2))
        val r = (color shr 16) / 255f
        val g = ((color shr 8) and 255) / 255f
        val b = (color and 255) / 255f
        fun vertex(i: Int, j: Int, cap: Int) {
            val ring = rings[i]
            val a = 2 * PI * j / sides
            val cosine = cos(a).toFloat()
            val sine = sin(a).toFloat()
            val c = if (rectangular) (cosine * 3f).coerceIn(-1f, 1f) else cosine
            val s = if (rectangular) (sine * 3f).coerceIn(-1f, 1f) else sine
            val prev = rings[maxOf(i - 1, 0)]
            val next = rings[minOf(i + 1, rings.lastIndex)]
            val dy = next.height - prev.height
            val radialX = c * ring.depth.coerceAtLeast(0.01f) * dy
            val nz = s * ring.width.coerceAtLeast(0.01f) * dy
            val ny =
                -radialX * c * (next.width - prev.width) / dy -
                    nz * (s * (next.depth - prev.depth) + next.offset - prev.offset) / dy
            val nx = radialX - slope * ny
            val length = sqrt(nx * nx + ny * ny + nz * nz)
            vertices[vertexSize++] = x + ring.width * c
            vertices[vertexSize++] = ring.height + slope * ring.width * c
            vertices[vertexSize++] = ring.offset + ring.depth * s
            vertices[vertexSize++] = if (cap == 0) nx / length else 0f
            vertices[vertexSize++] = if (cap == 0) ny / length else cap.toFloat()
            vertices[vertexSize++] = if (cap == 0) nz / length else 0f
            vertices[vertexSize++] = r
            vertices[vertexSize++] = g
            vertices[vertexSize++] = b
        }
        fun triangle(a: Int, b: Int, c: Int) {
            indices[indexSize++] = a.toShort()
            indices[indexSize++] = b.toShort()
            indices[indexSize++] = c.toShort()
        }
        for (i in rings.indices) for (j in 0 until sides) {
            vertex(i, j, 0)
            if (i == 0) continue
            val a = start + (i - 1) * sides + j
            val b = start + (i - 1) * sides + (j + 1) % sides
            triangle(a, a + sides, b)
            triangle(b, a + sides, b + sides)
        }
        for (i in listOf(0, rings.lastIndex)) {
            val base = vertexSize / 9
            for (j in 0 until sides) vertex(i, j, if (i == 0) -1 else 1)
            for (j in 1 until sides - 1) triangle(base, base + j, base + j + 1)
        }
    }

    fun finish(): LiftMesh {
        fun buffer(bytes: Int) = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
        return LiftMesh(
            buffer(vertexSize * 4).asFloatBuffer().apply { put(vertices, 0, vertexSize).rewind() },
            buffer(indexSize * 2).asShortBuffer().apply { put(indices, 0, indexSize).rewind() },
        )
    }
}
