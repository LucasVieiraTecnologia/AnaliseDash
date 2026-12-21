package br.com.paliodash.pro.data.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class AdapterCandidate(
    val name: String,
    val address: String,
    val rssi: Int? = null,
    val looksLikeObd: Boolean = false,
)

internal fun Context.hasPermission(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

class BluetoothAccess(private val context: Context) {
    val connectPermissions: Array<String>
        get() = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT) else emptyArray()

    val discoveryPermissions: Array<String>
        get() = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun canConnect() = connectPermissions.all { context.hasPermission(it) }
    fun canScan() = discoveryPermissions.all { context.hasPermission(it) }

    @SuppressLint("MissingPermission")
    fun enabledAdapter(): BluetoothAdapter {
        if (!canConnect()) throw SecurityException("Permita o acesso a dispositivos próximos.")
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw IOException("Bluetooth indisponível no Android deste dispositivo.")
        if (!adapter.isEnabled) throw IOException("Ligue o Bluetooth para conectar ao adaptador.")
        return adapter
    }

    @SuppressLint("MissingPermission")
    fun bondedClassic(): List<AdapterCandidate> = enabledAdapter().bondedDevices.orEmpty()
        .filter { it.type != BluetoothDevice.DEVICE_TYPE_LE }
        .map { device ->
            val name = cleanDeviceName(device.name) ?: "Dispositivo pareado"
            AdapterCandidate(name, device.address, looksLikeObd = looksLikeObd(name))
        }
        .sortedWith(compareByDescending<AdapterCandidate> { it.looksLikeObd }.thenBy { it.name })

    @SuppressLint("MissingPermission")
    fun scanBle(): Flow<AdapterCandidate> = callbackFlow {
        if (!canScan()) throw SecurityException("Permita a busca de dispositivos Bluetooth.")
        val scanner = enabledAdapter().bluetoothLeScanner ?: throw IOException("Busca BLE indisponível.")
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val candidate = try {
                    val name = cleanDeviceName(result.scanRecord?.deviceName) ?: cleanDeviceName(result.device.name)
                    val knownService = result.scanRecord?.serviceUuids.orEmpty()
                        .any { it.uuid in SerialGattProfiles.serviceIds }
                    AdapterCandidate(
                        name = name ?: "BLE sem nome",
                        address = result.device.address,
                        rssi = result.rssi,
                        looksLikeObd = knownService || looksLikeObd(name.orEmpty()),
                    )
                } catch (denied: SecurityException) {
                    close(denied)
                    return
                }
                trySend(candidate)
            }

            override fun onScanFailed(errorCode: Int) {
                close(IOException("A busca BLE falhou (código $errorCode)."))
            }
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, callback)
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }

    private fun looksLikeObd(name: String): Boolean {
        val normalized = name.uppercase(Locale.ROOT)
        return listOf("VGATE", "VLINK", "V-LINK", "ICAR", "OBD", "ELM", "VLINKER", "KONNWEI", "VEEPEAK", "SCAN")
            .any { it in normalized }
    }

    private fun cleanDeviceName(raw: String?): String? =
        raw?.trim('\u0000', ' ', '\t', '\r', '\n')?.takeIf { it.isNotEmpty() }
}
