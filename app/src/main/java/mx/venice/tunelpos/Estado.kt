package mx.venice.tunelpos

object Estado {
    private val lineas = ArrayList<String>()
    var escucha: ((String) -> Unit)? = null
    var escuchaTokens: ((List<String>) -> Unit)? = null
    var escuchaEstado: ((String, String, Int) -> Unit)? = null

    val VERDE = 0xFF2E7D32.toInt()
    val ROJO = 0xFFC62828.toInt()
    val GRIS = 0xFF757575.toInt()
    val NEGRO = 0xFF212121.toInt()

    fun log(t: String) {
        val marca = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        val linea = "[$marca] $t"
        synchronized(lineas) {
            lineas.add(linea)
            while (lineas.size > 400) lineas.removeAt(0)
        }
        escucha?.invoke(linea)
    }

    fun historial(): List<String> = synchronized(lineas) { lineas.toList() }

    fun fijarTokens(t: List<String>) { escuchaTokens?.invoke(t) }

    fun estado(simbolo: String, motivo: String, color: Int) {
        escuchaEstado?.invoke(simbolo, motivo, color)
    }

    fun resultado(ok: Boolean, motivo: String) {
        estado(if (ok) "\u2705" else "\u274E", motivo, if (ok) VERDE else ROJO)
    }
}
