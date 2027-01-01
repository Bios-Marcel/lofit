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
    fun hingeKeepsBodySegmentsAtTheirRestLengths() {
        // The middle of each pair cancels the projected distance across the body.
        fun length(delta: Joint) = kotlin.math.hypot(delta.x / 0.79f, delta.y)
        for (time in 0..LiftMotion.DURATION_MS step 25) {
            val pose = LiftMotion.ROMANIAN_DEADLIFT.pose(time, athlete)
            val shoulder = pose.near.shoulder.towards(pose.far.shoulder, 0.5f)
            val hip = pose.near.hip.towards(pose.far.hip, 0.5f)
            val knee = pose.near.knee.towards(pose.far.knee, 0.5f)
            assertEquals(athlete.thigh, length(hip - knee), 0.001f)
            assertEquals(athlete.spine, length(shoulder - hip), 0.001f)
            assertEquals(14f, length(pose.head - pose.neck), 0.001f)
        }
    }

    @Test
    fun squatKeepsBothArmsClearOfTheHeadAndKneesAlignedWithFeet() {
        for (time in 0..LiftMotion.DURATION_MS step 25) {
            val pose = LiftMotion.BARBELL_SQUAT.pose(time, athlete)
            assertEquals(-pose.near.knee.x, pose.far.knee.x, 0.001f)
            for (side in listOf(pose.near, pose.far)) {
                assertTrue(kotlin.math.abs(side.knee.x - side.ankle.x) < 10f)
                assertTrue(kotlin.math.abs(side.grip.x - pose.head.x) > 25f)
                assertTrue(side.elbow.y > side.shoulder.y)
                assertTrue(side.wrist.y < side.elbow.y)
            }
        }
    }

    @Test
    fun feetStayPlantedAndHandsFollowTheBarThroughoutTheLoop() {
        for (lift in LiftMotion.entries) {
            val start = lift.pose(0, athlete)
            assertEquals(start, lift.pose(LiftMotion.DURATION_MS, athlete))
            for (time in 0..LiftMotion.DURATION_MS step 25) {
                val pose = lift.pose(time, athlete)
                assertEquals(start.near.ankle, pose.near.ankle)
                assertEquals(start.far.ankle, pose.far.ankle)
                assertEquals(start.near.toe, pose.near.toe)
                assertEquals(start.far.toe, pose.far.toe)
                for (side in listOf(pose.near, pose.far)) {
                    val offset = side.grip - pose.bar.centre
                    assertEquals(offset.y, offset.x * pose.bar.axis.y / pose.bar.axis.x, 0.001f)
                }
            }
        }
    }

    @Test
    fun hingeMovesHipsBackWhileSquatLowersThemToKneeHeight() {
        val hinge = LiftMotion.ROMANIAN_DEADLIFT
        val bottom = hinge.pose(2000, athlete)
        assertTrue(bottom.near.hip.x < hinge.pose(0, athlete).near.hip.x - 15f)
        assertTrue(bottom.near.hip.y < bottom.near.knee.y - 30f)
        assertTrue(bottom.bar.centre.y in bottom.near.knee.y..bottom.near.ankle.y)
        val squat = LiftMotion.BARBELL_SQUAT
        val deep = squat.pose(2000, athlete)
        assertTrue(deep.near.hip.y >= deep.near.knee.y)
        assertTrue(deep.bar.centre.y < deep.near.shoulder.y)
        for (lift in LiftMotion.entries) {
            val halfway = lift.pose(1000, athlete)
            assertEquals(halfway, lift.pose(2750, athlete))
            assertTrue(halfway.bar.centre.y > lift.pose(0, athlete).bar.centre.y)
            assertTrue(halfway.bar.centre.y < lift.pose(2000, athlete).bar.centre.y)
        }
    }
}
