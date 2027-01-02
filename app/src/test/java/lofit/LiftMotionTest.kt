package lofit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
internal class LiftMotionTest(private val athlete: Athlete) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}") fun athletes() = Athlete.entries
    }

    @Test
    fun liftMeshesHaveValidTrianglesAndUnitNormals() {
        val meshes =
            with(LiftModel(athlete)) {
                listOfNotNull(
                    shadow,
                    shoe,
                    shin,
                    thigh,
                    upperArm,
                    forearm,
                    hand,
                    torso,
                    head,
                    ponytail,
                    bar,
                    plates,
                    bench,
                    support,
                    dumbbell,
                )
            }
        for (mesh in meshes) {
            val vertices = mesh.vertices
            assertEquals(0, vertices.limit() % 9)
            for (i in 0 until vertices.limit() step 9) {
                for (j in 0..8) assertTrue(vertices[i + j].isFinite())
                val normal = Joint(vertices[i + 3], vertices[i + 4], vertices[i + 5])
                assertEquals(1f, normal.dot(normal), 0.001f)
            }
            assertTrue(mesh.indices.limit() > 0)
            assertEquals(0, mesh.indices.limit() % 3)
            for (i in 0 until mesh.indices.limit()) {
                assertTrue((mesh.indices[i].toInt() and 0xffff) < vertices.limit() / 9)
            }
        }
    }

    @Test
    fun hingeKeepsBodySegmentsAtTheirRestLengths() {
        fun length(delta: Joint) = kotlin.math.hypot(delta.x, delta.y)
        for (time in 0..LiftMotion.DURATION_MS step 25) {
            val pose = LiftMotion.ROMANIAN_DEADLIFT.pose(time, athlete)
            val shoulder = pose.near.shoulder.towards(pose.far.shoulder, 0.5f)
            val hip = pose.near.hip.towards(pose.far.hip, 0.5f)
            for (side in listOf(pose.near, pose.far)) {
                val thigh = side.hip - side.knee
                assertEquals(athlete.thigh, kotlin.math.sqrt(thigh.dot(thigh)), 0.001f)
                val arm = side.grip - side.shoulder
                assertEquals(athlete.reach, kotlin.math.sqrt(arm.dot(arm)), 0.001f)
                assertEquals(side.shoulder.towards(side.grip, 0.49f), side.elbow)
            }
            assertEquals(athlete.spine, length(shoulder - hip), 0.001f)
            assertEquals(14f, length(pose.head - pose.neck), 0.001f)
        }
    }

    @Test
    fun squatKeepsTheBarOverTheFeetAndLimbsAtTheirRestLengths() {
        fun length(delta: Joint) = kotlin.math.sqrt(delta.dot(delta))
        for (time in 0..LiftMotion.DURATION_MS step 25) {
            val pose = LiftMotion.BARBELL_SQUAT.pose(time, athlete)
            assertEquals(-pose.near.knee.across, pose.far.knee.across, 0.001f)
            for (side in listOf(pose.near, pose.far)) {
                assertTrue(requireNotNull(pose.bar).centre.x in side.ankle.x..side.toe.x)
                assertTrue(kotlin.math.abs(side.knee.across - side.ankle.across) < 10f)
                assertTrue(kotlin.math.abs(side.grip.across - pose.head.across) > 25f)
                assertEquals(athlete.shin, length(side.knee - side.ankle), 0.001f)
                assertEquals(athlete.thigh, length(side.hip - side.knee), 0.001f)
                assertEquals(athlete.reach * 0.49f, length(side.elbow - side.shoulder), 0.001f)
                assertEquals(athlete.reach * 0.51f, length(side.grip - side.elbow), 0.001f)
                assertTrue(side.elbow.y > side.shoulder.y)
                assertTrue(side.grip.y < side.elbow.y)
            }
        }
    }

    @Test
    fun limbLengthsAndEquipmentContactsHoldThroughoutEachLoop() {
        fun length(delta: Joint) = kotlin.math.sqrt(delta.dot(delta))
        for (lift in LiftMotion.entries) {
            val start = lift.pose(0, athlete)
            assertEquals(start, lift.pose(lift.durationMs, athlete))
            for (time in 0..lift.durationMs step 25) {
                val pose = lift.pose(time, athlete)
                val label = "$lift at $time ms"
                for ((side, initial) in listOf(pose.near to start.near, pose.far to start.far)) {
                    assertEquals(label, athlete.shin, length(side.ankle - side.knee), 0.002f)
                    assertEquals(label, athlete.thigh, length(side.hip - side.knee), 0.002f)
                    assertEquals(
                        label,
                        athlete.reach * 0.49f,
                        length(side.shoulder - side.elbow),
                        0.002f,
                    )
                    assertEquals(
                        label,
                        athlete.reach * 0.51f,
                        length(side.grip - side.elbow),
                        0.002f,
                    )
                    if (lift != LiftMotion.COSSACK_SQUAT) {
                        assertEquals(initial.ankle, side.ankle)
                        assertEquals(initial.toe, side.toe)
                    }
                    pose.bar?.let { bar ->
                        val offset = side.grip - bar.centre
                        assertEquals(0f, offset.y, 0.001f)
                        assertEquals(0f, offset.x, 0.001f)
                    }
                }
            }
        }
    }

    @Test
    fun benchPressMovesTheBarFromOverTheShouldersToTheChest() {
        val lift = LiftMotion.BENCH_PRESS
        val top = lift.pose(0, athlete)
        val bottom = lift.pose(2000, athlete)
        assertEquals(top.near.shoulder.x, requireNotNull(top.bar).centre.x, 0.001f)
        assertEquals(top.near.shoulder, bottom.near.shoulder)
        assertEquals(top.near.hip, bottom.near.hip)
        assertTrue(bottom.near.grip.y > top.near.grip.y + 35f)
        assertTrue(bottom.near.grip.y < bottom.near.shoulder.y)
        assertTrue(bottom.near.elbow.y > bottom.near.shoulder.y)
        assertTrue(kotlin.math.abs(bottom.near.grip.x - bottom.near.elbow.x) < 3f)
    }

    @Test
    fun bulgarianSquatKeepsRearFootElevatedAndLowersBothWeights() {
        val lift = LiftMotion.BULGARIAN_SPLIT_SQUAT
        val top = lift.pose(0, athlete)
        val bottom = lift.pose(2000, athlete)
        assertTrue(bottom.far.ankle.y < -REAR_SUPPORT_HEIGHT)
        val angle = Math.toRadians(bottom.far.footPitch.toDouble())
        val toeHeight =
            -bottom.far.ankle.y - 20 * kotlin.math.sin(angle) - 4 * kotlin.math.cos(angle)
        assertEquals(REAR_SUPPORT_HEIGHT.toDouble(), toeHeight, 0.001)
        assertEquals(-8f, bottom.near.ankle.y, 0.001f)
        assertTrue(bottom.far.knee.y > top.far.knee.y)
        assertTrue(bottom.near.grip.y > top.near.grip.y + 25f)
        assertEquals(bottom.near.grip.y, bottom.far.grip.y, 0.001f)
    }

    @Test
    fun cossackAlternatesStraightLegAndLiftsItsToes() {
        val lift = LiftMotion.COSSACK_SQUAT
        val left = lift.pose(2000, athlete)
        val right = lift.pose(6000, athlete)
        assertTrue(left.near.hip.across < -32f)
        assertEquals(left.near.hip.across, -right.far.hip.across, 0.001f)
        assertEquals(0f, left.near.footPitch, 0.001f)
        assertTrue(left.far.footPitch < -45f)
        assertEquals(left.far.footPitch, right.near.footPitch, 0.001f)
        assertEquals(lift.pose(0, athlete), lift.pose(4000, athlete))
        for (time in 0..lift.durationMs step 25) {
            val pose = lift.pose(time, athlete)
            for (foot in listOf(pose.near, pose.far)) {
                val angle = Math.toRadians(foot.footPitch.toDouble())
                val heelHeight =
                    -foot.ankle.y - 8 * kotlin.math.cos(angle) + 7 * kotlin.math.sin(angle)
                assertEquals(0.0, heelHeight, 0.001)
            }
        }
    }

    @Test
    fun hingeMovesHipsBackWhileSquatLowersThemToKneeHeight() {
        val hinge = LiftMotion.ROMANIAN_DEADLIFT
        val bottom = hinge.pose(2000, athlete)
        assertTrue(bottom.near.hip.x < hinge.pose(0, athlete).near.hip.x - 15f)
        assertTrue(bottom.near.hip.y < bottom.near.knee.y - 30f)
        assertTrue(requireNotNull(bottom.bar).centre.y in bottom.near.knee.y..bottom.near.ankle.y)
        val squat = LiftMotion.BARBELL_SQUAT
        val deep = squat.pose(2000, athlete)
        assertTrue(deep.near.hip.y >= deep.near.knee.y)
        assertTrue(requireNotNull(deep.bar).centre.y < deep.near.shoulder.y)
        for (lift in listOf(hinge, squat, LiftMotion.BENCH_PRESS)) {
            val halfway = lift.pose(1000, athlete)
            assertEquals(halfway, lift.pose(2750, athlete))
            assertTrue(
                requireNotNull(halfway.bar).centre.y >
                    requireNotNull(lift.pose(0, athlete).bar).centre.y
            )
            assertTrue(
                requireNotNull(halfway.bar).centre.y <
                    requireNotNull(lift.pose(2000, athlete).bar).centre.y
            )
        }
    }
}
