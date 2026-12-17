package br.com.paliodash.pro.data.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import br.com.paliodash.pro.data.obd.ElmLink
import br.com.paliodash.pro.domain.BluetoothKind
import java.io.EOFException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal class ClassicElmLink private constructor(private val socket: BluetoothSocket) : ElmLink {
    override val kind = BluetoothKind.SPP
    private val incoming = Channel<ByteArray>(64)
    private val closed = AtomicBoolean()
    private val reader = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun startReader() {
        reader.launch {
            try {
                val input = socket.inputStream
                val buffer = ByteArray(512)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) throw EOFException("O adaptador SPP encerrou a conexão.")
                    if (count > 0) incoming.send(buffer.copyOf(count))
                }
            } catch (error: IOException) {
                incoming.close(error)
            } catch (denied: SecurityException) {
                incoming.close(denied)
            } catch (_: ClosedSendChannelException) {
                // Link was closed concurrently while enqueueing a received chunk.
            } finally {
                close()
            }
        }
    }

    override suspend fun write(bytes: ByteArray) = socketIo(socket) {
        socket.outputStream.write(bytes)
        socket.outputStream.flush()
    }

    override suspend fun read(): ByteArray = incoming.receive()

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { socket.close() }
        incoming.close(IOException("Conexão SPP encerrada."))
        reader.cancel()
    }

    companion object {
        private val SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")

        @SuppressLint("MissingPermission")
        suspend fun open(context: Context, adapter: BluetoothAdapter, device: BluetoothDevice): ClassicElmLink {
            val socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
            val link = ClassicElmLink(socket)
            var ready = false
            try {
                if (Build.VERSION.SDK_INT < 31 || context.hasPermission(Manifest.permission.BLUETOOTH_SCAN)) {
                    adapter.cancelDiscovery()
                }
                withTimeoutOrNull(12_000) { socketIo(socket) { socket.connect() } }
                    ?: throw IOException("Tempo esgotado na conexão SPP. Confira o pareamento.")
                link.startReader()
                ready = true
                return link
            } finally {
                if (!ready) link.close()
            }
        }
    }
}

private suspend fun <T> socketIo(socket: BluetoothSocket, operation: () -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { runCatching { socket.close() } }
        Dispatchers.IO.dispatch(EmptyCoroutineContext, Runnable {
            if (!continuation.isActive) return@Runnable
            try {
                val result = operation()
                if (continuation.isActive) continuation.resumeWith(Result.success(result))
            } catch (error: Exception) {
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        })
    }
