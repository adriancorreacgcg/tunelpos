package mx.venice.tunelpos

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import io.ustun.ccid.CcidReaders
import io.ustun.ccid.UsbCcidTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

class TunelServicio : Service() {

    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var cliente: ClienteTunel? = null
    private var trabajo: Job? = null
    private var despierto: PowerManager.WakeLock? = null

    private val candado = Mutex()
    @Volatile private var transporte: UsbCcidTransport? = null
    @Volatile private var ultimoUso = 0L
    @Volatile private var ultimoChequeo = 0L
    @Volatile private var fallos = 0

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (trabajo == null) arrancar()
        return START_STICKY
    }

    private fun arrancar() {
        notificacion()
        val pm = getSystemService(PowerManager::class.java)
        despierto = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tunelpos:cpu").also { it.acquire() }
        trabajo = alcance.launch {
            launch { hiloLector() }
            tunel()
        }
    }

    private suspend fun tunel() {
        val prefs = Preferencias(this)
        while (alcance.isActive) {
            val cli = ClienteTunel(prefs.host, prefs.puerto, prefs.clave, prefs.token) { apdu ->
                atender(apdu)
            }
            cliente = cli
            try {
                cli.correr()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Estado.log("cliente: ${e.message}")
            }
            cliente = null
            if (alcance.isActive) delay(300)
        }
    }

    private suspend fun atender(apdu: ByteArray): ByteArray {
        val t = esperarTransporte(4000) ?: throw IllegalStateException("sin tarjeta")
        val ins = if (apdu.size >= 2) apdu[1].toInt() and 0xFF else 0
        return candado.withLock {
            if (transporte !== t) throw IllegalStateException("tarjeta fuera")
            if (ins == 0xA4 && System.currentTimeMillis() - ultimoUso > 2000) {
                try { t.end() } catch (_: Exception) {}
                try { t.begin() } catch (_: Exception) {}
                delay(20)
                Estado.log("tarjeta reiniciada")
            }
            ultimoUso = System.currentTimeMillis()
            delay(2)
            val r = transmitirProtocolo(t, apdu)
            revisar(apdu, r)
            r
        }
    }

    private suspend fun mantenerDespierta(t: UsbCcidTransport) {
        candado.withLock {
            if (transporte !== t) return@withLock
            if (System.currentTimeMillis() - ultimoUso < 1200) return@withLock
            val r = try {
                t.transmit(byteArrayOf(0x00, 0xB0.toByte(), 0x00, 0x00, 0x00))
            } catch (_: Exception) {
                byteArrayOf(0x6F, 0x00)
            }
            val sw1 = if (r.size >= 2) r[r.size - 2].toInt() and 0xFF else 0x6F
            if (sw1 == 0x6A) {
                try { t.end() } catch (_: Exception) {}
                try { t.begin() } catch (_: Exception) {}
                delay(20)
                Estado.log("tarjeta despertada")
            }
            ultimoUso = System.currentTimeMillis()
        }
    }

    private fun revisar(apdu: ByteArray, resp: ByteArray) {
        if (apdu.size < 3 || resp.size < 2) return
        val ins = apdu[1].toInt() and 0xFF
        val sw1 = resp[resp.size - 2].toInt() and 0xFF
        val sw2 = resp[resp.size - 1].toInt() and 0xFF
        if (ins == 0xAE && (apdu[2].toInt() and 0xFF) == 0x90) {
            when (leerTag(resp, 0x9F27)) {
                0x00 -> Estado.resultado(true, "Aprobada")
                0x40 -> Estado.resultado(false, "Requiere autorización en línea")
                0x80 -> Estado.resultado(false, "La tarjeta denegó")
                else -> Estado.resultado(false, "Sin respuesta del emisor")
            }
        }
        if ((ins == 0x84 || ins == 0x20) && sw1 == 0x63) {
            Estado.resultado(false, "PIN incorrecto, quedan $sw2")
        }
        if (sw1 == 0x69 && sw2 == 0x83) {
            Estado.resultado(false, "Tarjeta bloqueada")
        }
    }

    private fun leerTag(resp: ByteArray, tag: Int): Int? {
        val alto = (tag shr 8) and 0xFF
        val bajo = tag and 0xFF
        val fin = resp.size - 2
        var i = 0
        while (i + 3 < fin) {
            if ((resp[i].toInt() and 0xFF) == alto &&
                (resp[i + 1].toInt() and 0xFF) == bajo &&
                (resp[i + 2].toInt() and 0xFF) == 1) {
                return resp[i + 3].toInt() and 0xFF
            }
            i++
        }
        return null
    }

    private suspend fun transmitirProtocolo(t: UsbCcidTransport, original: ByteArray): ByteArray {
        var cmd = original
        if (cmd.size >= 5 && cmd[4].toInt() > 0 && cmd.size == 5 + cmd[4].toInt()) {
            cmd = cmd + byteArrayOf(0x00)
        }
        var datos = ByteArray(0)
        var vueltas = 0
        while (true) {
            if (++vueltas > 10) return datos + byteArrayOf(0x6F, 0x00)
            val r = try {
                t.transmit(cmd)
            } catch (e: Exception) {
                delay(20)
                t.transmit(cmd)
            }
            if (r.size < 2) return r
            val sw1 = r[r.size - 2].toInt() and 0xFF
            val sw2 = r[r.size - 1].toInt() and 0xFF
            val cuerpo = r.copyOfRange(0, r.size - 2)
            when (sw1) {
                0x6C -> {
                    val corregido = if (cmd.isEmpty()) cmd else cmd.copyOf()
                    if (corregido.isNotEmpty()) corregido[corregido.size - 1] = sw2.toByte()
                    cmd = corregido
                    delay(5)
                    Estado.log("  le corregido $sw2")
                }
                0x61, 0x68 -> {
                    datos = datos + cuerpo
                    cmd = byteArrayOf(0x00, 0xC0.toByte(), 0x00, 0x00, sw2.toByte())
                    delay(5)
                    Estado.log("  get response $sw2")
                }
                else -> return datos + r
            }
        }
    }

    private suspend fun esperarTransporte(ms: Long): UsbCcidTransport? {
        val fin = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < fin) {
            transporte?.let { return it }
            delay(40)
        }
        return null
    }

    private fun siguePuesta(t: UsbCcidTransport): Boolean = try {
        t.cardPresent()
    } catch (_: Exception) {
        false
    }

    private fun cerrarInstancia(t: UsbCcidTransport) {
        try { t.end() } catch (_: Exception) {}
        try { t.close() } catch (_: Exception) {}
    }

    private suspend fun cerrar() {
        val habia = candado.withLock {
            val t = transporte ?: return@withLock false
            transporte = null
            cerrarInstancia(t)
            true
        }
        if (habia) {
            Estado.log("tarjeta fuera")
            Estado.estado("", "Esperando tarjeta", Estado.GRIS)
        }
    }

    private suspend fun abrir(readers: CcidReaders, dev: UsbDevice) {
        var nuevo: UsbCcidTransport? = null
        var adentro = false
        try {
            nuevo = readers.open(dev)
            if (siguePuesta(nuevo)) {
                candado.withLock {
                    nuevo.begin()
                    transporte = nuevo
                    ultimoUso = 0L
                    ultimoChequeo = System.currentTimeMillis()
                }
                adentro = true
                Estado.log("tarjeta lista")
                Estado.estado("", "Tarjeta lista", Estado.NEGRO)
            } else {
                delay(350)
            }
        } finally {
            if (!adentro) {
                nuevo?.let { cerrarInstancia(it) }
            }
        }
    }

    private suspend fun hiloLector() {
        val readers = CcidReaders(this)
        while (alcance.isActive) {
            try {
                val actual = transporte
                if (actual != null) {
                    val ahora = System.currentTimeMillis()
                    if (ahora - ultimoChequeo > 2000) {
                        ultimoChequeo = ahora
                        if (!siguePuesta(actual)) {
                            cerrar()
                            continue
                        }
                    }
                    if (ahora - ultimoUso > 1200) mantenerDespierta(actual) else delay(120)
                    continue
                }
                val dev = elegir(readers.attached())
                if (dev == null) {
                    fallos = 0
                    delay(700)
                    continue
                }
                if (!readers.hasPermission(dev)) {
                    if (!readers.requestPermission(dev)) {
                        delay(1500)
                        continue
                    }
                }
                abrir(readers, dev)
                fallos = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fallos++
                if (fallos <= 3 || fallos % 10 == 0) Estado.log("lector: ${e.message}")
                cerrar()
                delay((300L * fallos.coerceAtMost(6)).coerceAtMost(2000))
            }
        }
    }

    private fun elegir(lista: List<UsbDevice>): UsbDevice? {
        val vids = setOf(0x076B, 0x072F, 0x04E6, 0x08E6, 0x1050, 0x0CAC)
        return lista.firstOrNull { d ->
            (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == 0x0B }
        } ?: lista.firstOrNull { it.vendorId in vids }
    }

    private fun notificacion() {
        val canal = "tunel"
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(canal, "Túnel", NotificationManager.IMPORTANCE_LOW))
        }
        val n = NotificationCompat.Builder(this, canal)
            .setContentTitle("Túnel activo")
            .setContentText("Puenteando la tarjeta al POS")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .build()
        startForeground(1, n)
    }

    override fun onDestroy() {
        cliente?.detener()
        trabajo?.cancel()
        runBlocking { withTimeoutOrNull(2000) { cerrar() } }
        alcance.cancel()
        try { despierto?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}
