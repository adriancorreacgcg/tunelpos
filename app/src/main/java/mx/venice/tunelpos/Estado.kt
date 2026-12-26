package mx.venice.tunelpos

object Estado {
    private val lineas = ArrayList<String>()
    var escucha: ((String) -> Unit)? = null
    var escuchaTokens: ((List<String>) -> Unit)? = null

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
}
