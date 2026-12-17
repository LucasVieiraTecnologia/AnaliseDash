package br.com.paliodash.pro.data.mirror

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object MirrorWire {
    private val random = SecureRandom()
    fun reply(socket: Socket, key: ByteArray, message: () -> String) {
        socket.soTimeout = 700
        val challenge = ByteArray(16).also { DataInputStream(socket.getInputStream()).readFully(it) }
        val nonce = bytes(12)
        val snapshot = message().encodeToByteArray()
        val encrypted = transform(Cipher.ENCRYPT_MODE, key, nonce, challenge, snapshot)
        DataOutputStream(socket.getOutputStream()).apply {
            write(nonce)
            writeInt(encrypted.size)
            write(encrypted)
            flush()
        }
    }

    fun read(address: InetAddress, port: Int, key: ByteArray): String = Socket().use { socket ->
        socket.connect(InetSocketAddress(address, port), 700)
        socket.soTimeout = 700
        val challenge = bytes(16)
        socket.getOutputStream().apply { write(challenge); flush() }
        val input = DataInputStream(socket.getInputStream())
        val nonce = ByteArray(12).also(input::readFully)
        val size = input.readInt()
        if (size !in 16..16_384) throw IOException("Mensagem do espelho inválida")
        val encrypted = ByteArray(size).also(input::readFully)
        transform(Cipher.DECRYPT_MODE, key, nonce, challenge, encrypted).decodeToString()
    }

    private fun transform(mode: Int, key: ByteArray, nonce: ByteArray, challenge: ByteArray, data: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(challenge)
            doFinal(data)
        }

    private fun bytes(length: Int) = ByteArray(length).also(random::nextBytes)

}
