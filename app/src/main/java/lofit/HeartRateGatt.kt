package lofit

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.UUID

private fun bluetoothUuid(id: String) = UUID.fromString("0000$id-0000-1000-8000-00805f9b34fb")

internal val HEART_RATE_SERVICE = bluetoothUuid("180d")
private val measurement = bluetoothUuid("2a37")
private val notifications = bluetoothUuid("2902")

/** One subscription. Ignore callbacks from closed connections, including after a retry. */
@SuppressLint(
    "MissingPermission"
) // Callers check Nearby devices. Access may be revoked mid-session.
internal class HeartRateGatt(private val context: Context) : HeartRateConnection {
    private val handler = Handler(Looper.getMainLooper())
    private var client: BluetoothGatt? = null

    override fun connect(
        sensor: HeartRateSensor,
        onReady: (HeartRateSensor) -> Unit,
        onReading: (Int?) -> Unit,
        onFailure: () -> Unit,
    ) {
        close()
        fun fail() {
            close()
            onFailure()
        }
        val timeout = Runnable { fail() }
        fun dispatch(gatt: BluetoothGatt, action: () -> Unit) {
            handler.post {
                if (client !== gatt) return@post
                try {
                    action()
                } catch (_: RuntimeException) {
                    fail()
                }
            }
        }
        val callback =
            object : BluetoothGattCallback() {
                override fun onConnectionStateChange(
                    gatt: BluetoothGatt,
                    status: Int,
                    newState: Int,
                ) =
                    dispatch(gatt) {
                        if (
                            status != BluetoothGatt.GATT_SUCCESS ||
                                newState != BluetoothProfile.STATE_CONNECTED ||
                                !gatt.discoverServices()
                        )
                            fail()
                    }

                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) =
                    dispatch(gatt) {
                        if (status != BluetoothGatt.GATT_SUCCESS) return@dispatch fail()
                        val characteristic =
                            gatt.getService(HEART_RATE_SERVICE)?.getCharacteristic(measurement)
                                ?: return@dispatch fail()
                        val descriptor =
                            characteristic.getDescriptor(notifications) ?: return@dispatch fail()
                        if (
                            !gatt.setCharacteristicNotification(characteristic, true) ||
                                gatt.writeDescriptor(
                                    descriptor,
                                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE,
                                ) != BluetoothStatusCodes.SUCCESS
                        )
                            fail()
                    }

                override fun onDescriptorWrite(
                    gatt: BluetoothGatt,
                    descriptor: BluetoothGattDescriptor,
                    status: Int,
                ) =
                    dispatch(gatt) {
                        if (status != BluetoothGatt.GATT_SUCCESS) return@dispatch fail()
                        handler.removeCallbacks(timeout)
                        // Android handles bonding when a protected CCCD is written. Open HRS
                        // devices can subscribe without ever creating an OS bond.
                        onReady(
                            sensor.copy(
                                bonded = gatt.device.bondState == BluetoothDevice.BOND_BONDED
                            )
                        )
                    }

                override fun onCharacteristicChanged(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray,
                ) =
                    dispatch(gatt) {
                        if (characteristic.uuid == measurement) onReading(heartRateBpm(value))
                    }
            }
        try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter?.isEnabled != true) return fail()
            val device = adapter.getRemoteDevice(sensor.address)
            // A removed bond needs a fresh selection in Settings.
            if (sensor.bonded && device.bondState != BluetoothDevice.BOND_BONDED) return fail()
            client = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            if (client == null) return fail()
            handler.postDelayed(timeout, 30_000)
        } catch (_: RuntimeException) {
            fail()
        }
    }

    override fun close() {
        handler.removeCallbacksAndMessages(null)
        val old = client
        client = null
        runCatching { old?.disconnect() }
        runCatching { old?.close() }
    }
}
