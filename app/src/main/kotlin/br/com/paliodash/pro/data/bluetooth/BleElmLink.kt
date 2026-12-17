package br.com.paliodash.pro.data.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import br.com.paliodash.pro.data.obd.ElmLink
import br.com.paliodash.pro.domain.BluetoothKind
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

private fun bluetoothUuid(shortId: String) = UUID.fromString("0000$shortId-0000-1000-8000-00805f9b34fb")

internal data class SerialGattProfile(val service: UUID, val notify: UUID, val write: UUID)

internal object SerialGattProfiles {
    val profiles = listOf(
        SerialGattProfile(bluetoothUuid("18f0"), bluetoothUuid("2af0"), bluetoothUuid("2af1")),
        SerialGattProfile(bluetoothUuid("fff0"), bluetoothUuid("fff1"), bluetoothUuid("fff2")),
        SerialGattProfile(bluetoothUuid("ffe0"), bluetoothUuid("ffe1"), bluetoothUuid("ffe1")),
        SerialGattProfile(
            UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e"),
            UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e"),
            UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e"),
        ),
    )
    val serviceIds = profiles.mapTo(mutableSetOf()) { it.service }
}

@SuppressLint("MissingPermission")
internal class BleElmLink private constructor() : ElmLink {
    override val kind = BluetoothKind.BLE
    private val closed = AtomicBoolean()
    private val incoming = Channel<ByteArray>(64)
    private val connected = CompletableDeferred<Unit>()
    private val discovered = CompletableDeferred<Unit>()
    private val subscribed = CompletableDeferred<Unit>()

    private val stateLock = Any()
    private var writeResult: CompletableDeferred<Unit>? = null
    @Volatile private var receiveId: UUID? = null
    @Volatile private var disconnectError: IOException? = null
    private lateinit var gatt: BluetoothGatt
    private lateinit var transmit: BluetoothGattCharacteristic

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                val detail = if (status == 133) "BLE desconectado (GATT 133 · tente novamente ou use Bluetooth Clássico)."
                else "BLE desconectado (GATT $status)."
                fail(IOException(detail))
            } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                connected.complete(Unit)
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            complete(discovered, status, "descoberta GATT")
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid == CLIENT_CONFIGURATION && descriptor.characteristic.uuid == receiveId) {
                complete(subscribed, status, "assinatura BLE")
            }
        }

        @Deprecated("Compatibilidade com Android 12 e anteriores")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) characteristic.value?.let { onBytes(characteristic.uuid, it) }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            onBytes(characteristic.uuid, value)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            val waiter = synchronized(stateLock) { writeResult }
            if (waiter != null) {
                complete(waiter, status, "envio BLE")
            } else if (status != BluetoothGatt.GATT_SUCCESS) {
                fail(IOException("Falha no envio BLE (GATT $status)."))
            }
        }
    }

    private fun onBytes(uuid: UUID, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        if (uuid == receiveId && !closed.get() && disconnectError == null && incoming.trySend(bytes.copyOf()).isFailure) {
            fail(IOException("Fila BLE excedida; conectando novamente."))
        }
    }

    private fun complete(result: CompletableDeferred<Unit>, status: Int, action: String) {
        if (status == BluetoothGatt.GATT_SUCCESS) result.complete(Unit)
        else result.completeExceptionally(IOException("Falha na $action (GATT $status)."))
    }

    private suspend fun connect(context: Context, device: BluetoothDevice) {
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw IOException("Android não abriu uma conexão GATT.")
        connected.await()
        if (!gatt.discoverServices()) throw IOException("Não foi possível iniciar a descoberta GATT.")
        discovered.await()
        val pair = SerialGattProfiles.profiles.firstNotNullOfOrNull { profile ->
            val service = gatt.getService(profile.service) ?: return@firstNotNullOfOrNull null
            val rx = service.getCharacteristic(profile.notify) ?: return@firstNotNullOfOrNull null
            val tx = service.getCharacteristic(profile.write) ?: return@firstNotNullOfOrNull null
            when {
                rx.hasAny(RECEIVE_PROPERTIES) && tx.hasAny(WRITE_PROPERTIES) -> rx to tx
                tx.hasAny(RECEIVE_PROPERTIES) && rx.hasAny(WRITE_PROPERTIES) -> tx to rx
                else -> null
            }
        } ?: throw IOException("Ponte serial BLE não reconhecida no adaptador.")
        val (receive, send) = pair
        transmit = send
        receiveId = receive.uuid
        val cccd = receive.getDescriptor(CLIENT_CONFIGURATION)
            ?: throw IOException("Adaptador sem descritor de notificações BLE.")
        if (!gatt.setCharacteristicNotification(receive, true)) {
            throw IOException("Não foi possível ativar as notificações BLE.")
        }
        val subscription = if (receive.hasAny(BluetoothGattCharacteristic.PROPERTY_NOTIFY)) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        if (!writeDescriptor(cccd, subscription)) throw IOException("Android recusou a assinatura BLE.")
        subscribed.await()
    }

    private fun BluetoothGattCharacteristic.hasAny(mask: Int) = properties and mask != 0

    @Suppress("DEPRECATION")
    private fun writeDescriptor(descriptor: BluetoothGattDescriptor, value: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            descriptor.value = value
            gatt.writeDescriptor(descriptor)
        }

    override suspend fun write(bytes: ByteArray) {
        val response = transmit.hasAny(BluetoothGattCharacteristic.PROPERTY_WRITE)
        val type = if (response) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        val waiter = if (response) CompletableDeferred<Unit>() else null
        synchronized(stateLock) {
            disconnectError?.let { throw it }
            if (closed.get()) throw IOException("Sessão BLE encerrada.")
            writeResult = waiter
        }
        try {
            if (!startWrite(bytes, type)) throw IOException("Android recusou o envio BLE.")
            waiter?.await()
        } finally {
            synchronized(stateLock) {
                if (writeResult === waiter) writeResult = null
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun startWrite(bytes: ByteArray, type: Int): Boolean = if (Build.VERSION.SDK_INT >= 33) {
        gatt.writeCharacteristic(transmit, bytes, type) == BluetoothStatusCodes.SUCCESS
    } else {
        transmit.writeType = type
        transmit.value = bytes
        gatt.writeCharacteristic(transmit)
    }

    override suspend fun read(): ByteArray = incoming.receive()

    private fun fail(error: IOException) {
        val waiter = synchronized(stateLock) {
            if (disconnectError == null) disconnectError = error
            writeResult
        }
        val cause = disconnectError ?: error
        connected.completeExceptionally(cause)
        discovered.completeExceptionally(cause)
        subscribed.completeExceptionally(cause)
        waiter?.completeExceptionally(cause)
        incoming.close(cause)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        fail(IOException("Conexão BLE encerrada."))
        if (::gatt.isInitialized) {
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
    }

    companion object {
        private val CLIENT_CONFIGURATION = bluetoothUuid("2902")
        private const val RECEIVE_PROPERTIES =
            BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE
        private const val WRITE_PROPERTIES =
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE

        suspend fun open(context: Context, device: BluetoothDevice): BleElmLink {
            val link = BleElmLink()
            var ready = false
            try {
                withTimeoutOrNull(10_000) {
                    link.connect(context, device)
                } ?: throw IOException("Tempo esgotado na conexão BLE.")
                ready = true
                return link
            } finally {
                if (!ready) link.close()
            }
        }
    }
}
