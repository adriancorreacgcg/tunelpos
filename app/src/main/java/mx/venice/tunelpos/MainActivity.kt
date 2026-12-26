package mx.venice.tunelpos

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Preferencias
    private lateinit var log: TextView
    private lateinit var adapter: ArrayAdapter<String>

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        setContentView(R.layout.main)
        prefs = Preferencias(this)

        val host = findViewById<EditText>(R.id.host)
        val puerto = findViewById<EditText>(R.id.puerto)
        val clave = findViewById<EditText>(R.id.clave)
        val lista = findViewById<ListView>(R.id.lista)
        log = findViewById(R.id.log)

        host.setText(prefs.host)
        puerto.setText(prefs.puerto.toString())
        clave.setText(prefs.clave)

        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, ArrayList<String>())
        lista.adapter = adapter

        lista.setOnItemClickListener { _, _, pos, _ ->
            val texto = adapter.getItem(pos) ?: return@setOnItemClickListener
            val token = texto.substringBefore("  (")
            prefs.token = token
            Estado.log("elegida: ${prefs.nombreDe(token)}")
            reiniciar()
        }

        findViewById<Button>(R.id.arrancar).setOnClickListener {
            prefs.host = host.text.toString().trim()
            prefs.puerto = puerto.text.toString().trim().toIntOrNull() ?: 44301
            prefs.clave = clave.text.toString().trim()
            pedirPermiso()
            arrancar()
        }

        findViewById<Button>(R.id.parar).setOnClickListener {
            stopService(Intent(this, TunelServicio::class.java))
            Estado.log("detenido")
        }

        Estado.escucha = { linea -> runOnUiThread { log.append(linea + "\n") } }
        Estado.escuchaTokens = { tokens ->
            runOnUiThread {
                adapter.clear()
                tokens.forEach { adapter.add("${prefs.nombreDe(it)}  ($it)") }
                adapter.notifyDataSetChanged()
            }
        }
        Estado.historial().forEach { log.append(it + "\n") }
    }

    private fun arrancar() {
        ContextCompat.startForegroundService(this, Intent(this, TunelServicio::class.java))
    }

    private fun reiniciar() {
        stopService(Intent(this, TunelServicio::class.java))
        Handler(Looper.getMainLooper()).postDelayed({ arrancar() }, 300)
    }

    private fun pedirPermiso() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onDestroy() {
        Estado.escucha = null
        Estado.escuchaTokens = null
        super.onDestroy()
    }
}
