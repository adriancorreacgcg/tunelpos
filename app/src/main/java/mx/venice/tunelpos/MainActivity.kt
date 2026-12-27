package mx.venice.tunelpos

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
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
    private lateinit var simbolo: TextView
    private lateinit var motivo: TextView
    private lateinit var centro: LinearLayout
    private lateinit var panel: LinearLayout
    private lateinit var titulo: TextView
    private lateinit var lista: ListView
    private val tokens = mutableListOf<String>()
    private var toques = 0
    private var ultimoToque = 0L

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        setContentView(R.layout.main)
        prefs = Preferencias(this)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.raiz)) { v, insets ->
            val barras = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(24, barras.top + 12, 24, barras.bottom + 12)
            insets
        }

        lista = findViewById(R.id.lista)
        log = findViewById(R.id.log)
        scroll = findViewById(R.id.scroll)
        simbolo = findViewById(R.id.simbolo)
        motivo = findViewById(R.id.motivo)
        centro = findViewById(R.id.centro)
        panel = findViewById(R.id.panel)
        titulo = findViewById(R.id.titulo)

        lista.choiceMode = ListView.CHOICE_MODE_SINGLE
        adapter = ArrayAdapter(this, R.layout.item, ArrayList<String>())
        lista.adapter = adapter

        lista.setOnItemClickListener { _, _, pos, _ ->
            val token = tokens.getOrNull(pos) ?: return@setOnItemClickListener
            prefs.token = token
            lista.setItemChecked(pos, true)
            Estado.log("elegida: Tarjeta Remota ${pos + 1}")
            Estado.estado("", "Tarjeta Remota ${pos + 1} seleccionada", Estado.NEGRO)
            reiniciar()
        }

        findViewById<Button>(R.id.arrancar).setOnClickListener {
            pedirPermiso()
            arrancar()
        }

        findViewById<Button>(R.id.parar).setOnClickListener {
            stopService(Intent(this, TunelServicio::class.java))
            Estado.estado("", "Detenido", Estado.GRIS)
        }

        findViewById<Button>(R.id.guardar).setOnClickListener { guardarServidor() }

        val toque = View.OnClickListener { toqueOculto() }
        centro.setOnClickListener(toque)
        simbolo.setOnClickListener(toque)
        motivo.setOnClickListener(toque)
        titulo.setOnClickListener(toque)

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
                nueva.indices.forEach { adapter.add("Tarjeta Remota ${it + 1}") }
                adapter.notifyDataSetChanged()
                val guardada = prefs.token
                if (guardada != null) {
                    val pos = nueva.indexOf(guardada)
                    if (pos >= 0) lista.setItemChecked(pos, true)
                }
            }
        }
        Estado.escuchaEstado = { sim, tex, color ->
            runOnUiThread {
                simbolo.text = sim
                simbolo.setTextColor(color)
                motivo.text = tex
                motivo.setTextColor(color)
            }
        }

        Estado.historial().forEach { log.append(it + "\n") }
        cargarServidor()
        Estado.estado("", "Esperando tarjeta", Estado.GRIS)
    }

    private fun toqueOculto() {
        val ahora = System.currentTimeMillis()
        if (ahora - ultimoToque > 4000) toques = 0
        ultimoToque = ahora
        toques++
        if (toques >= 10) {
            toques = 0
            titulo.text = "Tarjetas remotas en línea"
            alternarPanel()
            return
        }
        titulo.text = "Tarjetas remotas en línea ($toques)"
        titulo.postDelayed({
            if (System.currentTimeMillis() - ultimoToque >= 3900) {
                toques = 0
                titulo.text = "Tarjetas remotas en línea"
            }
        }, 4000)
    }

    private fun alternarPanel() {
        val visible = panel.visibility != View.VISIBLE
        panel.visibility = if (visible) View.VISIBLE else View.GONE
        val lp = centro.layoutParams as LinearLayout.LayoutParams
        lp.weight = if (visible) 0f else 1f
        centro.layoutParams = lp
        if (visible) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun cargarServidor() {
        findViewById<EditText>(R.id.host).setText(prefs.host)
        findViewById<EditText>(R.id.puerto).setText(prefs.puerto.toString())
        findViewById<EditText>(R.id.clave).setText(prefs.clave)
    }

    private fun guardarServidor() {
        prefs.host = findViewById<EditText>(R.id.host).text.toString().trim()
        prefs.puerto = findViewById<EditText>(R.id.puerto).text.toString().trim().toIntOrNull() ?: 44301
        prefs.clave = findViewById<EditText>(R.id.clave).text.toString().trim()
        Estado.log("servidor: ${prefs.host}:${prefs.puerto}")
        Estado.estado("", "Servidor guardado", Estado.GRIS)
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
        Estado.escuchaEstado = null
        super.onDestroy()
    }
}
