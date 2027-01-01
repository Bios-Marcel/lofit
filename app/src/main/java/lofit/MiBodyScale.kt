package lofit

internal object MiBodyScale {
    const val SERVICE = "0000181b-0000-1000-8000-00805f9b34fb"

    // XMTZC05HM service data, excluding the service UUID.
    // https://github.com/esphome/esphome/blob/dev/esphome/components/xiaomi_miscale/xiaomi_miscale.cpp
    fun decode(data: ByteArray?): BodyScaleReading? {
        if (data == null || data.size != 13) return null
        val flags = data[1].toInt()
        fun unsignedShort(offset: Int) =
            (data[offset].toInt() and 0xff) or ((data[offset + 1].toInt() and 0xff) shl 8)
        val raw = unsignedShort(11)
        val kg =
            when (data[0].toInt()) {
                0x02 -> raw / 200.0
                0x03 -> raw / 100.0 * 0.45359237
                else -> return null
            }
        // Unloaded advertisements can repeat the last person's weight.
        if (flags and 0x80 != 0 || raw == 0) return BodyScaleReading(0.0, false)
        if (kg > 150.01) return null
        val stable = flags and 0x20 != 0
        val ohms =
            if (stable && flags and 0x02 != 0)
                unsignedShort(9).takeIf { it in IMPEDANCE_OHMS_RANGE }
            else null
        return BodyScaleReading(roundBodyWeight(kg), stable, ohms)
    }
}
