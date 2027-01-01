package lofit

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid

internal interface ScaleScanner<T> {
    fun start(
        address: String?,
        onReading: (ScaleDevice, T) -> Unit,
        onError: (String) -> Unit,
    )

    fun stop()
}

data class ScaleDevice(val address: String, val name: String)

internal data class BodyScaleReading(
    val kilograms: Double,
    val stable: Boolean,
    val impedanceOhms: Int? = null,
)

enum class BodyScaleModel(val label: String) {
    XMTZC05HM("Mi Body Composition Scale 2")
}

data class PairedBodyScale(val model: BodyScaleModel, val device: ScaleDevice)

internal typealias CraneScaleScanner = ScaleScanner<Double>

internal fun bluetoothCraneScaleScanner(context: Context): CraneScaleScanner =
    BluetoothScaleScanner(
        context,
        "WH-C06",
        { setManufacturerData(WhC06.MANUFACTURER_ID, byteArrayOf()) },
        { WhC06.kilograms(it.getManufacturerSpecificData(WhC06.MANUFACTURER_ID)) },
    )

internal fun BodyScaleModel.scanner(context: Context): ScaleScanner<BodyScaleReading> =
    when (this) {
        BodyScaleModel.XMTZC05HM -> {
            val service = ParcelUuid.fromString(MiBodyScale.SERVICE)
            BluetoothScaleScanner(
                context,
                label,
                { setServiceData(service, byteArrayOf()) },
                { MiBodyScale.decode(it.getServiceData(service)) },
            )
        }
    }

/** Reads advertisements without opening a GATT connection or bonding. */
@SuppressLint("MissingPermission") // Activity grants Nearby devices before starting.
private class BluetoothScaleScanner<T : Any>(
    context: Context,
    private val model: String,
    private val filterData: ScanFilter.Builder.() -> Unit,
    private val decode: (ScanRecord) -> T?,
) : ScaleScanner<T> {
    private val context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var scanner: BluetoothLeScanner? = null
    private var callback: ScanCallback? = null
    private var generation = 0

    override fun start(
        address: String?,
        onReading: (ScaleDevice, T) -> Unit,
        onError: (String) -> Unit,
    ) {
        stop()
        val token = generation
        fun fail(message: String) {
            if (token != generation) return
            stop()
            onError(message)
        }
        try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter?.isEnabled != true) return fail("Turn on Bluetooth")
            scanner = adapter.bluetoothLeScanner
            if (scanner == null) return fail("Bluetooth scanning unavailable")
            val listener =
                object : ScanCallback() {
                    override fun onScanResult(callbackType: Int, result: ScanResult) {
                        handler.post {
                            if (token != generation) return@post
                            val record = result.scanRecord ?: return@post
                            val reading = decode(record) ?: return@post
                            val deviceAddress = result.device.address
                            if (address != null && deviceAddress != address) return@post
                            onReading(
                                ScaleDevice(deviceAddress, record.deviceName ?: model),
                                reading,
                            )
                        }
                    }

                    override fun onBatchScanResults(results: MutableList<ScanResult>) {
                        results.forEach { onScanResult(0, it) }
                    }

                    override fun onScanFailed(errorCode: Int) {
                        handler.post { fail("Could not scan for scales ($errorCode). Try again.") }
                    }
                }
            callback = listener
            val filter =
                ScanFilter.Builder()
                    .apply(filterData)
                    .apply { if (address != null) setDeviceAddress(address) }
                    .build()
            scanner?.startScan(
                listOf(filter),
                ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                    .setReportDelay(0)
                    .build(),
                listener,
            )
        } catch (_: RuntimeException) {
            fail("Could not scan for scales. Check Nearby devices access and Bluetooth.")
        }
    }

    override fun stop() {
        generation++
        runCatching { callback?.let { scanner?.stopScan(it) } }
        callback = null
        scanner = null
    }
}
