package mx.venice.tunelpos

fun String.aBytes(): ByteArray {
    val limpio = replace(" ", "").trim()
    val out = ByteArray(limpio.length / 2)
    for (i in out.indices) {
        out[i] = ((limpio[i * 2].digitToInt(16) shl 4) or limpio[i * 2 + 1].digitToInt(16)).toByte()
    }
    return out
}

fun ByteArray.aHex(): String = buildString {
    for (b in this@aHex) append("%02X".format(b))
}
