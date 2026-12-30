package com.mochyy.mochymusic.songedit

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream

/** Creates a tagged MP3 copy. Existing frames outside the edited fields remain byte-for-byte intact. */
internal object PlayitId3 {
    private fun size(bytes: ByteArray, offset: Int, sync: Boolean): Int {
        var n = 0
        for (i in offset until offset + 4) {
            val b = bytes[i].toInt() and 255
            require(!sync || b < 128)
            n = (n shl if (sync) 7 else 8) or b
        }
        return n
    }

    private fun length(n: Int, sync: Boolean): ByteArray {
        val bits = if (sync) 7 else 8
        return ByteArray(4) { ((n ushr ((3 - it) * bits)) and ((1 shl bits) - 1)).toByte() }
    }

    fun write(source: InputStream, target: OutputStream, fields: Map<String, String>, jpeg: ByteArray?) {
        val input = DataInputStream(source.buffered())
        val header = ByteArray(10).also { input.readFully(it) }
        val tagged = String(header, 0, 3, Charsets.US_ASCII) == "ID3"
        val version = if (tagged) header[3].toInt() else 3
        require(version in 3..4 && (!tagged || header[5].toInt() == 0))
        val body = ByteArrayOutputStream()
        val sync = version == 4
        if (tagged) {
            val total = size(header, 6, true)
            require(total in 0..16_777_216)
            val old = ByteArray(total).also { input.readFully(it) }
            var offset = 0
            while (offset + 10 <= total && old[offset].toInt() != 0) {
                val id = String(old, offset, 4, Charsets.US_ASCII)
                val len = size(old, offset + 4, sync)
                require(id.matches(Regex("[A-Z0-9]{4}")) && len in 0..(total - offset - 10))
                if (id !in fields && !(id == "APIC" && jpeg != null)) body.write(old, offset, len + 10)
                offset += len + 10
            }
        }
        val start = if (tagged) ByteArray(10).also { input.readFully(it) } else header
        require(start[0].toInt() == -1 && (start[1].toInt() and 0xE6) == 0xE2) { "Expected an MPEG Layer III stream" }
        fun frame(id: String, bytes: ByteArray) {
            body.write(id.toByteArray(Charsets.US_ASCII))
            body.write(length(bytes.size, sync))
            body.write(byteArrayOf(0, 0))
            body.write(bytes)
        }
        fields.forEach { (id, value) ->
            if (value.isNotBlank()) frame(id, byteArrayOf(1) + value.toByteArray(Charsets.UTF_16))
        }
        if (jpeg != null) frame("APIC", byteArrayOf(0) + "image/jpeg".toByteArray() + byteArrayOf(0, 3, 0) + jpeg)
        target.write("ID3".toByteArray())
        target.write(byteArrayOf(version.toByte(), 0, 0))
        target.write(length(body.size(), true))
        body.writeTo(target)
        target.write(start)
        input.copyTo(target)
    }
}
