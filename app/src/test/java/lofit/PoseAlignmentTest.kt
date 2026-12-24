package lofit

import lofit.PoseAlignment.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PoseAlignmentTest {
    private val back =
        BodyFrame(
            BodyPoint(.5f, .22f),
            BodyPoint(.5f, .48f),
            -.23f,
            null,
        )
    private val side = back.copy(shoulderSpan = .03f, noseOffset = .08f)

    @Test
    fun firstShotNeedsCenteredUprightBodyAndRightView() {
        assertTrue(back.matches(PhotoPose.BACK, null))
        assertTrue(side.matches(PhotoPose.SIDE, null))
        assertTrue(back.copy(shoulderSpan = .24f).matches(PhotoPose.FRONT, null))
        assertFalse(back.matches(PhotoPose.FRONT, null))
        assertFalse(side.matches(PhotoPose.BACK, null))
        assertFalse(back.matches(PhotoPose.SIDE, null))
        assertFalse(side.copy(hips = BodyPoint(.72f, .48f)).matches(PhotoPose.SIDE, null))
        assertFalse(back.copy(shoulders = BodyPoint(.5f, .05f)).matches(PhotoPose.BACK, null))
        assertFalse(back.copy(hips = back.shoulders).usableFor(PhotoPose.BACK))
    }

    @Test
    fun referenceAllowsSmallShiftsButRejectsWrongPoseOrLargeOffsets() {
        val reference =
            side.copy(
                shoulders = BodyPoint(.34f, .24f),
                hips = BodyPoint(.34f, .50f),
            )
        assertFalse(reference.matches(PhotoPose.SIDE, null))
        assertTrue(
            reference
                .copy(shoulders = BodyPoint(.36f, .26f), hips = BodyPoint(.33f, .52f))
                .matches(PhotoPose.SIDE, reference)
        )
        assertFalse(reference.copy(shoulders = side.shoulders).matches(PhotoPose.SIDE, reference))
        assertFalse(reference.copy(hips = side.hips).matches(PhotoPose.SIDE, reference))
        assertFalse(back.copy(shoulderSpan = -.14f).matches(PhotoPose.BACK, back))
        assertFalse(back.copy(shoulderSpan = -.48f).matches(PhotoPose.BACK, back))
        assertFalse(side.copy(noseOffset = -.08f).matches(PhotoPose.SIDE, side))
        assertTrue(side.copy(noseOffset = null).matches(PhotoPose.SIDE, side))
    }

    @Test
    fun upperBodyCropWorksWithOrWithoutHipsInEitherFrame() {
        val close =
            back.copy(
                shoulders = BodyPoint(.51f, .40f),
                hips = BodyPoint(.49f, .95f),
                shoulderSpan = -.5f,
            )
        val cropped = close.copy(hips = null)
        assertTrue(close.matches(PhotoPose.BACK, null))
        assertTrue(cropped.matches(PhotoPose.BACK, null))
        assertTrue(cropped.matches(PhotoPose.BACK, close))
        assertTrue(close.matches(PhotoPose.BACK, cropped))
        assertTrue(side.copy(hips = null).matches(PhotoPose.SIDE, side))
        assertFalse(cropped.matches(PhotoPose.FRONT, null))
        assertFalse(
            cropped.copy(shoulders = BodyPoint(.75f, .40f)).matches(PhotoPose.BACK, cropped)
        )
    }

    @Test
    fun lateralStepsOutsideOneAndAHalfPercentBlockChimeAndAutoCapture() {
        for (reference in listOf(back, back.copy(hips = null), side)) {
            val pose = if (reference == side) PhotoPose.SIDE else PhotoPose.BACK
            fun shifted(dx: Float) =
                reference.copy(
                    shoulders = reference.shoulders.copy(x = .5f + dx),
                    hips = reference.hips?.copy(x = .5f + dx),
                )
            for (target in listOf(null, reference)) {
                assertTrue(shifted(.012f).matches(pose, target))
                for (dx in listOf(-.03f, -.016f, .016f, .03f)) {
                    val moved = shifted(dx)
                    assertFalse(moved.matches(pose, target))
                    val alignment = PoseAlignment(autoCapture = true)
                    repeat(6) {
                        assertEquals(
                            Action.NONE,
                            alignment.update(moved.matches(pose, target), it * 125L),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun singleOffTargetFrameRestartsAutoCaptureHold() {
        val alignment = PoseAlignment(autoCapture = true)
        assertEquals(Action.NONE, alignment.update(true, 0))
        assertEquals(Action.NONE, alignment.update(true, 250))
        assertEquals(Action.NONE, alignment.update(false, 375))
        assertEquals(Action.NONE, alignment.update(true, 500))
        assertEquals(Action.CAPTURE, alignment.update(true, 1000))
    }

    @Test
    fun oneMissedDetectionDuringHoldStillChimes() {
        val alignment = PoseAlignment()
        assertEquals(Action.NONE, alignment.update(true, 0))
        assertEquals(Action.NONE, alignment.update(true, 125))
        assertEquals(Action.NONE, alignment.update(null, 250))
        assertEquals(Action.NONE, alignment.update(true, 375))
        assertEquals(Action.MATCH, alignment.update(true, 500))
    }

    @Test
    fun chimesOnceAfterHoldAndRearmsOnlyAfterSustainedLoss() {
        val alignment = PoseAlignment()
        assertEquals(Action.NONE, alignment.update(true, 0))
        assertEquals(Action.NONE, alignment.update(false, 300))
        assertEquals(Action.NONE, alignment.update(true, 400))
        assertEquals(Action.NONE, alignment.update(true, 800))
        assertEquals(Action.MATCH, alignment.update(true, 900))
        assertEquals(Action.NONE, alignment.update(true, 1000))
        assertEquals(Action.NONE, alignment.update(false, 1100))
        assertEquals(Action.NONE, alignment.update(true, 1300))
        assertTrue(alignment.aligned)
        assertEquals(Action.NONE, alignment.update(false, 1400))
        assertEquals(Action.NONE, alignment.update(false, 1900))
        assertFalse(alignment.aligned)
        assertEquals(Action.NONE, alignment.update(true, 2000))
        assertEquals(Action.MATCH, alignment.update(true, 2500))
    }

    @Test
    fun autoCaptureRequiresFreshHoldAndOnlyFiresOnce() {
        val alignment = PoseAlignment(autoCapture = true)
        assertEquals(Action.NONE, alignment.update(false, 0))
        assertEquals(Action.NONE, alignment.update(true, 100))
        assertEquals(Action.NONE, alignment.update(false, 225))
        assertEquals(Action.NONE, alignment.update(false, 350))
        assertEquals(Action.NONE, alignment.update(true, 600))
        assertTrue(alignment.armed)
        assertEquals(Action.CAPTURE, alignment.update(true, 1100))
        assertFalse(alignment.armed)
        assertEquals(Action.NONE, alignment.update(true, 1200))
        assertEquals(Action.NONE, alignment.update(false, 1400))
        assertEquals(Action.NONE, alignment.update(false, 1900))
        assertEquals(Action.NONE, alignment.update(true, 2200))
        assertEquals(Action.MATCH, alignment.update(true, 2700))
    }

    @Test
    fun longGapDoesNotCountTowardHold() {
        val alignment = PoseAlignment()
        assertEquals(Action.NONE, alignment.update(true, 0))
        assertEquals(Action.NONE, alignment.update(true, 1500))
        assertEquals(Action.MATCH, alignment.update(true, 2000))
    }
}
