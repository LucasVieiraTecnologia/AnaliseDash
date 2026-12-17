package br.com.paliodash.pro.data.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Context
import br.com.paliodash.pro.data.obd.ElmLink
import br.com.paliodash.pro.data.obd.ElmConnector
import br.com.paliodash.pro.domain.AdapterTarget
import br.com.paliodash.pro.domain.BluetoothKind
import java.io.IOException

internal class ElmBluetoothConnector(private val context: Context, private val access: BluetoothAccess) : ElmConnector {
    @SuppressLint("MissingPermission")
    override fun options(target: AdapterTarget): List<BluetoothKind> {
        val adapter = access.enabledAdapter()
        val ble = target.bleAddress?.let(adapter::getRemoteDevice)
        return buildList {
            if (ble != null) add(BluetoothKind.BLE)
            if (target.classicAddress != null || ble?.isClassicCapable() == true) add(BluetoothKind.SPP)
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun open(target: AdapterTarget, kind: BluetoothKind): ElmLink {
        val adapter = access.enabledAdapter()
        return when (kind) {
            BluetoothKind.BLE -> {
                val address = target.bleAddress ?: throw IOException("Nenhum endereço BLE selecionado.")
                BleElmLink.open(context, adapter.getRemoteDevice(address))
            }
            BluetoothKind.SPP -> {
                val address = target.classicAddress ?: target.bleAddress
                    ?: throw IOException("Nenhum endereço SPP selecionado.")
                ClassicElmLink.open(context, adapter, adapter.getRemoteDevice(address))
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun BluetoothDevice.isClassicCapable(): Boolean =
        type == BluetoothDevice.DEVICE_TYPE_DUAL ||
            (bondState == BluetoothDevice.BOND_BONDED && type != BluetoothDevice.DEVICE_TYPE_LE)
}
