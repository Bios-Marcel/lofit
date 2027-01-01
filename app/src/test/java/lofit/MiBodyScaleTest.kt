package lofit

import org.junit.Assert.*
import org.junit.Test

class MiBodyScaleTest {
    private fun packet(flags: Int, raw: Int, unit: Int = 2) =
        byteArrayOf(
            unit.toByte(),
            flags.toByte(),
            0xe9.toByte(),
            7,
            9,
            3,
            10,
            5,
            6,
            0xca.toByte(),
            1,
            raw.toByte(),
            (raw shr 8).toByte(),
        )

    @Test
    fun decodesLiveAndStableWeightBeforeAndAfterImpedance() {
        assertEquals(BodyScaleReading(71.95, false), MiBodyScale.decode(packet(0, 14390)))
        assertEquals(BodyScaleReading(72.05, true), MiBodyScale.decode(packet(0x20, 14410)))
        assertEquals(BodyScaleReading(72.05, true, 458), MiBodyScale.decode(packet(0x22, 14410)))
        assertEquals(BodyScaleReading(72.05, false), MiBodyScale.decode(packet(0x02, 14410)))
        for (invalid in listOf(0, 3000, 65535)) {
            val packet = packet(0x22, 14410)
            packet[9] = invalid.toByte()
            packet[10] = (invalid shr 8).toByte()
            assertEquals(BodyScaleReading(72.05, true), MiBodyScale.decode(packet))
        }
        assertEquals(BodyScaleReading(68.04, true), MiBodyScale.decode(packet(0x20, 15000, 3)))
    }

    @Test
    fun neverReusesWeightFromRemovedLoadOrInvalidPacket() {
        assertEquals(BodyScaleReading(0.0, false), MiBodyScale.decode(packet(0xa2, 14410)))
        assertEquals(BodyScaleReading(0.0, false), MiBodyScale.decode(packet(0x20, 0)))
        assertNull(MiBodyScale.decode(null))
        assertNull(MiBodyScale.decode(ByteArray(12)))
        assertNull(MiBodyScale.decode(packet(0x20, 14410, 4)))
        assertNull(MiBodyScale.decode(packet(0x20, 65535)))
    }

    @Test
    fun healthWeightUsesHundredthsOfAKilogram() {
        assertEquals(7205, parseHealthWeight("72.05"))
        assertEquals(7205, parseHealthWeight("72,05"))
        assertEquals(7206, parseHealthWeight("72.055"))
        assertEquals(72.05, HealthMeasurement(HealthMetric.WEIGHT, 7205, 1).amount, 0.00001)
        listOf("", "abc", "-5", "0.001", "NaN", "1e20").forEach {
            assertNull(parseHealthWeight(it))
        }
    }
}
