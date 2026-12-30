import com.mochyy.mochymusic.together.local.LocalConn
import com.mochyy.mochymusic.together.local.LocalRoom
import com.mochyy.mochymusic.songedit.PlayitId3
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream

private class Phone : LocalConn {
    var rows = JsonArray(emptyList())
    override fun send(message: JsonObject) {
        if (message["t"]?.jsonPrimitive?.content == "suggestions") rows = message.getValue("items").jsonArray
        check(message["t"]?.jsonPrimitive?.content != "error") { message }
    }
    override fun close(code: Int, reason: String) = error(reason)
}

fun main() {
    val room = LocalRoom("192345", "host", 4, false, now = { 100L }, onEnd = {})
    val a = Phone()
    val b = Phone()
    room.open(a)
    room.open(b)
    room.receive(a, """{"t":"hello","v":1,"hostKey":"host","name":"first"}""")
    room.receive(b, """{"t":"hello","v":1,"name":"second"}""")
    for (name in listOf("One","Two")) room.receive(b, """{"t":"suggest","track":{"yt":"abcdefghijk","title":"$name"}}""")
    check(a.rows.size == 2 && a.rows == b.rows)
    val id = b.rows[1].jsonObject.getValue("id")
    fun edit(user: Phone, cmd: String) = room.receive(user, """{"t":"$cmd","id":$id}""")
    edit(b, "vote")
    check(a.rows.first().jsonObject.getValue("id") == id)
    edit(a, "vote")
    check(a.rows.first().jsonObject.getValue("voters").jsonArray.size == 2)
    edit(b, "vote")
    check(a.rows.first().jsonObject.getValue("voters").jsonArray.size == 1)
    edit(b, "lower")
    check(a.rows == b.rows && a.rows.last().jsonObject.getValue("id") == id)
    edit(a, "unsuggest")
    check(a.rows.size == 1 && a.rows == b.rows)
    println("Jam add, two votes, undo, move, host removal and guest sync passed")

    val raw = byteArrayOf(-1, -5, -112, 0) + ByteArray(16000) { (it % 247).toByte() }
    fun tag(bytes: ByteArray, name: String, pic: ByteArray?) = ByteArrayOutputStream().also {
        PlayitId3.write(bytes.inputStream(), it, mapOf("TIT2" to name, "TCON" to "Pop", "TALB" to "Album"), pic)
    }.toByteArray()
    val cover = ByteArray(600) { ((it + 9) % 211).toByte() }
    val tagged = tag(raw, "One", cover)
    val replaced = tag(tagged, "Two", null)
    check(replaced.size == tagged.size)
    check(replaced.takeLast(raw.size).toByteArray().contentEquals(raw))
    check(String(replaced, Charsets.ISO_8859_1).contains(String(cover, Charsets.ISO_8859_1)))
    check(String(replaced, Charsets.ISO_8859_1).contains(String("Two".toByteArray(Charsets.UTF_16), Charsets.ISO_8859_1)))
    check(runCatching { tag(ByteArray(100), "Bad", null) }.isFailure)
    println("ID3 label replacement, cover preservation, audio equality and invalid input checks passed")
}
