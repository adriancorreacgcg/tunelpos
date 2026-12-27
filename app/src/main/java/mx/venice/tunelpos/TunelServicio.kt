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

class TunelServicio : Service() {

    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var cliente: ClienteTunel? = null
    private var trabajo: Job? = null
    private var despierto: PowerManager.WakeLock? = null

    @Volatile private var transporte: UsbCcidTransport? = null
    @Volatile private var ultimoUso = 0L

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
                val t = esperarTransporte(4000) ?: throw IllegalStateException("sin tarjeta")
                val ins = if (apdu.size >= 2) apdu[1].toInt() and 0xFF else 0
                val pausa = System.currentTimeMillis() - ultimoUso
                if (ins == 0xA4 && pausa > 2000) {
                    try { t.end() } catch (_: Exception) {}
                    try { t.begin() } catch (_: Exception) {}
                    delay(60)
                    Estado.log("tarjeta reiniciada")
                }
                ultimoUso = System.currentTimeMillis()
                delay(10)
                val r = transmitirProtocolo(t, apdu)
                revisar(apdu, r)
                r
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

    private fun revisar(apdu: ByteArray, resp: ByteArray) {
        if (apdu.size < 2 || resp.size < 2) return
        val ins = apdu[1].toInt() and 0xFF
        val sw1 = resp[resp.size - 2].toInt() and 0xFF
        val sw2 = resp[resp.size - 1].toInt() and 0xFF
        if (ins == 0xAE) {
            val hex = resp.aHex()
            when {
                hex.contains("9F270100") -> Estado.resultado(true, "Aprobada")
                hex.contains("9F270140") -> Estado.resultado(false, "Requiere autorización en línea")
                hex.contains("9F270180") -> Estado.resultado(false, "La tarjeta denegó")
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
                delay(60)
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
                    delay(12)
                    Estado.log("  le corregido $sw2")
                }
                0x61, 0x68 -> {
                    datos = datos + cuerpo
                    cmd = byteArrayOf(0x00, 0xC0.toByte(), 0x00, 0x00, sw2.toByte())
                    delay(12)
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

    private suspend fun hiloLector() {
        val readers = CcidReaders(this)
        while (alcance.isActive) {
            try {
                val actual = transporte
                if (actual != null) {
                    if (System.currentTimeMillis() - ultimoUso < 2500) {
                        delay(200)
                    } else if (!actual.cardPresent()) {
                        cerrar()
                    } else {
                        delay(250)
                    }
                    continue
                }
                val dev = elegir(readers.attached())
                if (dev == null) {
                    delay(700)
                    continue
                }
                if (!readers.hasPermission(dev)) {
                    if (!readers.requestPermission(dev)) {
                        delay(1500)
                        continue
                    }
                }
                val nuevo = readers.open(dev)
                if (!nuevo.cardPresent()) {
                    try { nuevo.close() } catch (_: Exception) {}
                    delay(350)
                    continue
                }
                nuevo.begin()
                transporte = nuevo
                ultimoUso = 0L
                Estado.log("tarjeta lista")
                Estado.estado("", "Tarjeta lista", Estado.NEGRO)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Estado.log("lector: ${e.message}")
                if (System.currentTimeMillis() - ultimoUso > 1500) cerrar()
                delay(400)
            }
        }
    }

    private fun cerrar() {
        val t = transporte ?: return
        transporte = null
        try { t.end() } catch (_: Exception) {}
        try { t.close() } catch (_: Exception) {}
        Estado.log("tarjeta fuera")
        Estado.estado("", "Esperando tarjeta", Estado.GRIS)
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
        cerrar()
        trabajo?.cancel()
        alcance.cancel()
        try { despierto?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}
