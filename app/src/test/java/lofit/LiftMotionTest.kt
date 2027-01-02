package lofit

import lofit.LiftMotion.*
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
                    palm,
                    kettlebell,
                    pullBar,
                    step,
                    trapBar,
                    dipBars,
                    parallettes,
                    wheel,
                    anklePad,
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
        val planted =
            setOf(
                ROMANIAN_DEADLIFT,
                BARBELL_SQUAT,
                BENCH_PRESS,
                BULGARIAN_SPLIT_SQUAT,
                DEADLIFT,
                SUMO_DEADLIFT,
                TRAP_BAR_DEADLIFT,
                OVERHEAD_PRESS,
                BARBELL_ROW,
                FRONT_SQUAT,
                GOOD_MORNING,
                GOBLET_SQUAT,
                DUMBBELL_BENCH,
                HIP_THRUST,
                SWING,
                CLEAN,
                KETTLEBELL_CLEAN,
            )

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
                    if (lift in planted) {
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
    fun eachDemoHasCatalogEntryCuesAndDistinctMotion() {
        val catalog = ExerciseCatalog.exercises().associateBy { it.id }
        val lifts = LiftMotion.entries
        assertEquals(lifts.size, lifts.map { it.exerciseId }.distinct().size)
        for (lift in lifts) {
            assertTrue(lift.name, lift.exerciseId in catalog)
            assertTrue(
                lift.name,
                lift.cues().size >= 3 &&
                    lift.cues().all { it.first.isNotBlank() && it.second.isNotBlank() },
            )
            val start = lift.pose(0, athlete)
            assertTrue(
                lift.name,
                (1..8).any { lift.pose(it * lift.durationMs / 8, athlete) != start },
            )
        }
    }

    @Test
    fun elbowsAndKneesMoveContinuouslyEvenWhenSwitchingSides() {
        for (lift in LiftMotion.entries) {
            var previous = lift.pose(0, athlete)
            for (time in 5..lift.durationMs step 5) {
                val next = lift.pose(time, athlete)
                val label = "$lift at $time ms"
                fun checkSide(before: BodySide, after: BodySide) {
                    // A change of bend direction can flip the joint to the opposite side.
                    assertTrue(label, (before.knee - after.knee).length() < 3f)
                    assertTrue(label, (before.elbow - after.elbow).length() < 3f)
                }
                checkSide(previous.near, next.near)
                checkSide(previous.far, next.far)
                previous = next
            }
        }
    }

    @Test
    fun handAndFootContactsStayPlantedThroughTheRep() {
        for (lift in
            listOf(
                PUSH_UP,
                SERRATUS_PUSH_UP,
                ARCHER_PUSH_UP,
                PLANK,
                HANDSTAND_PUSH_UP,
                PULL_UP,
                SCAPULAR_PULL_UP,
                HANGING_LEG_RAISE,
                MUSCLE_UP,
                DIPS,
                L_SIT,
            )) {
            val start = lift.pose(0, athlete)
            for (time in 0..lift.durationMs step 40) {
                val pose = lift.pose(time, athlete)
                assertEquals(lift.name, start.near.grip, pose.near.grip)
                assertEquals(lift.name, start.far.grip, pose.far.grip)
                if (lift == SERRATUS_PUSH_UP || lift == SCAPULAR_PULL_UP) {
                    assertEquals(
                        athlete.reach,
                        (pose.near.shoulder - pose.near.grip).length(),
                        0.002f,
                    )
                }
            }
        }
        for (lift in listOf(DEADLIFT, SUMO_DEADLIFT, TRAP_BAR_DEADLIFT, CLEAN)) {
            val start = lift.pose(0, athlete)
            assertEquals(-21f, requireNotNull(start.bar).centre.y, 0.001f)
            assertTrue(requireNotNull(lift.pose(lift.durationMs / 2, athlete).bar).centre.y < -70f)
        }
    }

    @Test
    fun cleanKeepsGripWidthAndDrivesBothElbowsForwardInTheRack() {
        val start = CLEAN.pose(0, athlete)
        for (time in 0..CLEAN.durationMs step 10) {
            val pose = CLEAN.pose(time, athlete)
            assertEquals(start.near.grip.across, pose.near.grip.across, 0.001f)
            assertEquals(start.far.grip.across, pose.far.grip.across, 0.001f)
            assertTrue(
                "Near elbow at $time ms",
                pose.near.elbow.across <= pose.near.shoulder.across,
            )
            assertTrue("Far elbow at $time ms", pose.far.elbow.across >= pose.far.shoulder.across)
            if (time in 2350..4050) {
                for (side in listOf(pose.near, pose.far)) {
                    assertTrue(side.elbow.x > side.grip.x + 24f)
                    assertEquals(side.shoulder.y, side.elbow.y, 3f)
                }
            }
        }
    }

    @Test
    fun muscleUpSwingsAndTucksBeforeLeaningOverTheBar() {
        fun side(time: Int) = MUSCLE_UP.pose(time, athlete).near
        val back = side(0)
        val front = side(825)
        assertTrue(back.shoulder.x < back.grip.x && back.ankle.x < back.grip.x - 30f)
        assertTrue(front.shoulder.x > front.grip.x && front.ankle.x > front.grip.x + 30f)
        var previous = back
        for (time in 25..825 step 25) {
            val pose = side(time)
            assertTrue(pose.hip.x > previous.hip.x)
            assertTrue(pose.ankle.x > previous.ankle.x)
            assertEquals(athlete.reach, (pose.shoulder - pose.grip).length(), 0.002f)
            assertEquals(athlete.thigh + athlete.shin, (pose.hip - pose.ankle).length(), 0.002f)
            previous = pose
        }
        val tuck = side(1540)
        assertTrue(tuck.knee.y < tuck.hip.y)
        assertTrue(tuck.ankle.y > tuck.knee.y + 40f)
        val turnover = side(2090)
        assertTrue(turnover.shoulder.x > turnover.grip.x + 10f)
        assertTrue(turnover.elbow.x < turnover.grip.x)
        for (time in 1540..3000 step 10) {
            val pose = side(time)
            assertTrue("Feet at $time ms", pose.ankle.x > pose.grip.x)
            assertTrue("Hips at $time ms", pose.hip.x < pose.grip.x)
        }
        val support = side(MUSCLE_UP.durationMs / 2)
        assertTrue(support.shoulder.y < support.grip.y - 55f)
        assertEquals(athlete.reach, (support.shoulder - support.grip).length(), 0.002f)
    }

    @Test
    fun complexLiftsReachTheirIntermediatePositions() {
        val rack = CLEAN.pose(2500, athlete)
        val standing = CLEAN.pose(4000, athlete)
        assertTrue(rack.near.hip.y > standing.near.hip.y + 35f)
        assertTrue(rack.near.elbow.x > rack.near.shoulder.x + 20f)
        val kneel = TURKISH_GET_UP.pose(5000, athlete)
        assertTrue(kneel.far.knee.y > kneel.near.knee.y + 20f)
        for (time in 0..TURKISH_GET_UP.durationMs step 50) {
            val side = TURKISH_GET_UP.pose(time, athlete).near
            assertEquals(side.shoulder.x, side.grip.x, 0.001f)
            assertEquals(side.shoulder.y - athlete.reach, side.grip.y, 0.001f)
        }
    }

    @Test
    fun legRaiseReachesHorizontal() {
        val start = HANGING_LEG_RAISE.pose(0, athlete).near
        val top = HANGING_LEG_RAISE.pose(2000, athlete).near
        assertTrue(start.ankle.y > start.hip.y + 80f)
        assertTrue(top.ankle.x > top.hip.x + 80f)
        assertEquals(top.hip.y, top.ankle.y, 6f)
    }

    @Test
    fun handstandBalancesStraightLegsBehindTheHandsAsTheHeadLowers() {
        val high = HANDSTAND_PUSH_UP.pose(0, athlete)
        val low = HANDSTAND_PUSH_UP.pose(2000, athlete)
        assertEquals(high.near.grip.x, high.near.ankle.x, 0.01f)
        assertTrue(low.head.y > high.head.y + 20f)
        assertTrue(low.head.y in -19f..-14f)
        assertTrue(low.head.x > low.near.grip.x + 15f)
        assertTrue(low.near.ankle.x < low.near.grip.x)
        for (time in 0..HANDSTAND_PUSH_UP.durationMs step 25) {
            val side = HANDSTAND_PUSH_UP.pose(time, athlete).near
            val back = side.hip - side.shoulder
            val leg = side.ankle - side.hip
            assertEquals(back.x / back.y, leg.x / leg.y, 0.001f)
            assertEquals(side.grip.x, side.elbow.x, 6f)
        }
    }

    @Test
    fun deadliftHingesBeforeTheKneesComeForwardOnDescent() {
        var previous = DEADLIFT.pose(2000, athlete).near
        for (time in 2025..3500 step 25) {
            val side = DEADLIFT.pose(time, athlete).near
            assertTrue(side.hip.x <= previous.hip.x)
            assertTrue(side.grip.y >= previous.grip.y)
            assertTrue(side.knee.x >= previous.knee.x - 0.05f)
            if (side.grip.y < side.knee.y) assertTrue(side.knee.x < 5f)
            previous = side
        }
    }

    @Test
    fun handstandElbowsFoldOnTheChestSideOfTheBody() {
        for (time in 0..HANDSTAND_PUSH_UP.durationMs step 25) {
            val pose = HANDSTAND_PUSH_UP.pose(time, athlete)
            val headAxis = pose.head - pose.neck
            // The face points down toward the hands, even at full extension.
            assertTrue(headAxis.x > 0.5f * headAxis.length())
            for (side in listOf(pose.near, pose.far)) {
                val spine = pose.neck - side.hip
                val forward = Joint(-spine.y, spine.x).unit()
                val arm = side.elbow - side.shoulder
                assertTrue("Elbow behind torso at $time ms", arm.dot(forward) >= -0.01f)
                if (time == 2000) {
                    assertTrue(arm.dot(forward) > 20f)
                    assertEquals(side.grip.x, side.elbow.x, 3f)
                    assertEquals(side.grip.across, side.elbow.across, 5f)
                }
            }
        }
    }

    @Test
    fun barbellRowTravelsVerticallyClearOfTheKnees() {
        val bottom = BARBELL_ROW.pose(0, athlete).near
        val top = BARBELL_ROW.pose(2000, athlete).near
        assertEquals(athlete.reach, (bottom.grip - bottom.shoulder).length(), 0.001f)
        assertTrue(bottom.hip.x < bottom.ankle.x - 30f)
        assertTrue(bottom.hip.y - bottom.shoulder.y < 17f)
        assertTrue(top.grip.y < bottom.grip.y - 40f)
        for (time in 0..BARBELL_ROW.durationMs step 25) {
            val pose = BARBELL_ROW.pose(time, athlete)
            val bar = requireNotNull(pose.bar).centre
            assertEquals(bottom.grip.x, bar.x, 0.001f)
            assertTrue(bar.x - pose.near.knee.x > 8f)
            assertEquals(bottom.hip, pose.near.hip)
            assertEquals(bottom.shoulder, pose.near.shoulder)
        }
    }

    @Test
    fun pullUpSetsShouldersThenDrawsElbowsTowardRibs() {
        val hang = PULL_UP.pose(0, athlete)
        val set = PULL_UP.pose(300, athlete)
        assertTrue(set.neck.y < hang.neck.y)
        assertEquals(hang.near.shoulder, set.near.shoulder)
        assertEquals(0f, hang.arch, 0f)
        val top = PULL_UP.pose(2000, athlete)
        assertTrue(top.arch > 0f)
        assertTrue(top.head.y + 11f < top.near.grip.y)
        assertTrue(top.near.elbow.y > top.near.shoulder.y + 24f)
        assertEquals(top.near.grip.across, top.near.elbow.across, 5f)
        for (time in 0..PULL_UP.durationMs step 25) {
            val side = PULL_UP.pose(time, athlete).far
            assertTrue(side.elbow.across < side.shoulder.across + 23f)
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
    fun lSitPressesShouldersDownAndShiftsHipsBehindTheHands() {
        val tuck = L_SIT.pose(0, athlete).near
        val hold = L_SIT.pose(2000, athlete).near
        assertTrue(hold.hip.x < tuck.hip.x)
        assertEquals(hold.hip.y, hold.ankle.y, 0.01f)
        for (time in 0..L_SIT.durationMs step 40) {
            val pose = L_SIT.pose(time, athlete)
            for (side in listOf(pose.near, pose.far)) {
                assertTrue(side.grip.x - side.hip.x in 8f..16f)
                assertTrue(side.grip.x > side.shoulder.x)
                assertTrue(side.shoulder.y - pose.neck.y > 12f)
                assertEquals(athlete.reach, (side.shoulder - side.grip).length(), 0.002f)
            }
        }
    }

    @Test
    fun lateralLungeStepsWideAndSitsToKneeHeightOnBothSides() {
        val start = LATERAL_LUNGE.pose(0, athlete)
        for (offset in listOf(0, 4000)) {
            val bottom = LATERAL_LUNGE.pose(offset + 2000, athlete)
            val lead = if (offset == 0) bottom.near else bottom.far
            val trail = if (offset == 0) bottom.far else bottom.near
            assertTrue(bottom.far.ankle.across - bottom.near.ankle.across > 105f)
            assertEquals(lead.knee.y, lead.hip.y, 1f)
            assertEquals(lead.ankle.across, lead.knee.across, 4f)
            assertEquals(athlete.thigh + athlete.shin, (trail.hip - trail.ankle).length(), 0.001f)
            assertEquals(if (offset == 0) start.far.ankle else start.near.ankle, trail.ankle)
            for (time in 1200..2600 step 50) {
                val pose = LATERAL_LUNGE.pose(offset + time, athlete)
                assertEquals(bottom.near.ankle, pose.near.ankle)
                assertEquals(bottom.far.ankle, pose.far.ankle)
            }
        }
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
