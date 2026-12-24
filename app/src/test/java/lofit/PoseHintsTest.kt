package lofit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PoseHintsTest {
    private val front = BodyFrame(BodyPoint(.5f, .22f), BodyPoint(.5f, .48f), .23f, null)
    private val back = front.copy(shoulderSpan = -.23f)
    private val side = front.copy(shoulderSpan = .03f, noseOffset = .08f)

    private fun BodyFrame.shifted(dx: Float) =
        copy(
            shoulders = shoulders.copy(x = shoulders.x + dx),
            hips = hips?.copy(x = hips.x + dx),
        )

    @Test
    fun leftAndRightFollowThePersonAcrossLensesAndPoses() {
        for (pose in listOf(PhotoPose.FRONT, PhotoPose.BACK)) {
            val person = if (pose == PhotoPose.FRONT) front else back
            for (mirrored in listOf(true, false)) {
                val right =
                    when (pose) {
                        PhotoPose.FRONT -> if (mirrored) .03f else -.03f
                        else -> if (mirrored) -.03f else .03f
                    }
                assertEquals(
                    PoseFeedback.LEFT,
                    person.shifted(right).feedback(pose, null, mirrored),
                )
                assertEquals(
                    PoseFeedback.RIGHT,
                    person.shifted(-right).feedback(pose, null, mirrored),
                )
                assertEquals(
                    PoseFeedback.MATCH,
                    person.shifted(.012f).feedback(pose, null, mirrored),
                )
            }
        }
        // This reference is off-center. Moving toward the middle would make the error worse.
        assertEquals(
            PoseFeedback.LEFT,
            front.shifted(-.08f).feedback(PhotoPose.FRONT, front.shifted(-.12f), true),
        )
    }

    @Test
    fun sideHintsFollowTheDirectionOfTheNoseInPreviewCoordinates() {
        val leftFacing = side.copy(noseOffset = -.08f)
        for (mirrored in listOf(true, false)) {
            assertEquals(
                PoseFeedback.FORWARD,
                side.shifted(-.06f).feedback(PhotoPose.SIDE, side, mirrored),
            )
            assertEquals(
                PoseFeedback.BACKWARD,
                side.shifted(.06f).feedback(PhotoPose.SIDE, side, mirrored),
            )
            assertEquals(
                PoseFeedback.FORWARD,
                leftFacing.shifted(.06f).feedback(PhotoPose.SIDE, null, mirrored),
            )
            assertEquals(
                PoseFeedback.UNRESOLVED,
                leftFacing.shifted(.06f).feedback(PhotoPose.SIDE, side, mirrored),
            )
            assertEquals(
                PoseFeedback.UNRESOLVED,
                side.copy(noseOffset = null).shifted(.06f).feedback(PhotoPose.SIDE, null, mirrored),
            )
        }
    }

    @Test
    fun correctDistanceBeforeSidewaysOffsetAndIgnorePureVerticalTranslation() {
        val large = side.copy(hips = BodyPoint(.5f, .62f))
        val small = side.copy(hips = BodyPoint(.5f, .41f))
        assertEquals(PoseFeedback.AWAY, large.shifted(.1f).feedback(PhotoPose.SIDE, side, true))
        assertEquals(PoseFeedback.CLOSER, small.feedback(PhotoPose.SIDE, side, false))
        val lower = side.copy(shoulders = BodyPoint(.5f, .32f), hips = BodyPoint(.5f, .58f))
        assertEquals(PoseFeedback.UNRESOLVED, lower.feedback(PhotoPose.SIDE, side, true))
        assertEquals(PoseFeedback.MATCH, large.feedback(PhotoPose.SIDE, null, true))
        assertEquals(PoseFeedback.UNRESOLVED, back.feedback(PhotoPose.FRONT, front, true))
    }

    @Test
    fun croppedShotsUseShoulderWidthOrProfileEarHeightOnlyWhenReliable() {
        val wide = back.copy(hips = null, shoulderSpan = -.40f)
        assertEquals(PoseFeedback.AWAY, wide.feedback(PhotoPose.BACK, back, true))
        assertEquals(PoseFeedback.CLOSER, back.feedback(PhotoPose.BACK, wide, false))
        val close = side.copy(hips = null, shoulders = BodyPoint(.5f, .4f), earHeight = .23f)
        val far = side.copy(earHeight = .11f)
        assertEquals(PoseFeedback.AWAY, close.feedback(PhotoPose.SIDE, far, false))
        assertEquals(PoseFeedback.CLOSER, far.feedback(PhotoPose.SIDE, close, true))
        assertEquals(PoseFeedback.UNRESOLVED, close.feedback(PhotoPose.SIDE, side, true))
    }

    @Test
    fun waitsForConsistentFramesAndNeverQueuesStaleHints() {
        val hints = PoseHints()
        assertNull(hints.update(PoseFeedback.LEFT, 0))
        assertNull(hints.update(PoseFeedback.RIGHT, 250))
        assertNull(hints.update(PoseFeedback.RIGHT, 500))
        assertEquals(PoseFeedback.RIGHT, hints.update(PoseFeedback.RIGHT, 750))
        for (now in 1000L..3500L step 250) assertNull(hints.update(PoseFeedback.AWAY, now))
        assertEquals(PoseFeedback.AWAY, hints.update(PoseFeedback.AWAY, 3750))
        assertNull(hints.update(PoseFeedback.AWAY, 8000))
        assertNull(hints.update(null, 8250))
        assertNull(hints.update(PoseFeedback.AWAY, 8500))
        assertNull(hints.update(PoseFeedback.MATCH, 9000))
        assertNull(hints.update(PoseFeedback.MATCH, 9500))
        assertNull(hints.update(PoseFeedback.UNRESOLVED, 10000))
        assertNull(hints.update(PoseFeedback.UNRESOLVED, 10500))
    }
}
