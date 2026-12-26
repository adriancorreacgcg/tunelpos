package mx.venice.tunelpos

import android.content.Context

class Preferencias(c: Context) {
    private val p = c.getSharedPreferences("tunel", Context.MODE_PRIVATE)

    var host: String
        get() = p.getString("host", "216.238.92.249")!!
        set(v) { p.edit().putString("host", v).apply() }

    var puerto: Int
        get() = p.getInt("puerto", 44301)
        set(v) { p.edit().putInt("puerto", v).apply() }

    var clave: String
        get() = p.getString("clave", "7f3ac91d54b2e8061a9c4f27b3d85e10")!!
        set(v) { p.edit().putString("clave", v).apply() }

    var token: String?
        get() = p.getString("token", null)
        set(v) { p.edit().putString("token", v).apply() }

    fun nombreDe(token: String): String = p.getString("n_$token", token) ?: token

    fun ponerNombre(token: String, nombre: String) { p.edit().putString("n_$token", nombre).apply() }
}
