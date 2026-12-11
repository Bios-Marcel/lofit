package lofit

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneAngleTest {
    @Test
    fun uprightPhoneAndIndependentTiltAndRoll() {
        assertEquals(PhoneAngle(0, 0), PhoneAngle.fromGravity(0f, 9.81f, 0f))
        assertEquals(PhoneAngle(45, 0), PhoneAngle.fromGravity(0f, 1f, 1f))
        assertEquals(PhoneAngle(0, -45), PhoneAngle.fromGravity(-1f, 1f, 0f))
    }
}
