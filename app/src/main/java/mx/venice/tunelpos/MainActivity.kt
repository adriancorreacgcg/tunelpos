package mx.venice.tunelpos

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Preferencias
    private lateinit var log: TextView
    private lateinit var scroll: ScrollView
    private lateinit var adapter: ArrayAdapter<String>
    private val tokens = mutableListOf<String>()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        setContentView(R.layout.main)
        prefs = Preferencias(this)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.raiz)) { v, insets ->
            val barras = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(24, barras.top + 12, 24, barras.bottom + 12)
            insets
        }

        val lista = findViewById<ListView>(R.id.lista)
        log = findViewById(R.id.log)
        scroll = findViewById(R.id.scroll)

        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, ArrayList<String>())
        lista.adapter = adapter

        lista.setOnItemClickListener { _, _, pos, _ ->
            val token = tokens.getOrNull(pos) ?: return@setOnItemClickListener
            prefs.token = token
            Estado.log("elegida: ${prefs.nombreDe(token)}")
            reiniciar()
        }

        findViewById<Button>(R.id.arrancar).setOnClickListener {
            pedirPermiso()
            arrancar()
        }

        findViewById<Button>(R.id.parar).setOnClickListener {
            stopService(Intent(this, TunelServicio::class.java))
            Estado.log("detenido")
        }

        findViewById<Button>(R.id.servidor).setOnClickListener { dialogoServidor() }

        Estado.escucha = { linea ->
            runOnUiThread {
                log.append(linea + "\n")
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
        Estado.escuchaTokens = { nueva ->
            runOnUiThread {
                tokens.clear()
                tokens.addAll(nueva)
                adapter.clear()
                nueva.forEach { adapter.add(prefs.nombreDe(it)) }
                adapter.notifyDataSetChanged()
            }
        }
        Estado.historial().forEach { log.append(it + "\n") }
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun dialogoServidor() {
        val vista = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
        }
        val host = EditText(this).apply { setText(prefs.host); hint = "servidor" }
        val puerto = EditText(this).apply {
            setText(prefs.puerto.toString())
            hint = "puerto"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val clave = EditText(this).apply { setText(prefs.clave); hint = "clave" }
        vista.addView(host)
        vista.addView(puerto)
        vista.addView(clave)

        AlertDialog.Builder(this)
            .setTitle("Servidor")
            .setView(vista)
            .setPositiveButton("Guardar") { _, _ ->
                prefs.host = host.text.toString().trim()
                prefs.puerto = puerto.text.toString().trim().toIntOrNull() ?: 44301
                prefs.clave = clave.text.toString().trim()
                Estado.log("servidor: ${prefs.host}:${prefs.puerto}")
            }
            .setNegativeButton("Cancelar", null)
            .show()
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
