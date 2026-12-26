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
import io.ustun.ccid.use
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

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (trabajo == null) arrancar()
        return START_STICKY
    }

    private fun arrancar() {
        notificacion()
        val pm = getSystemService(PowerManager::class.java)
        despierto = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tunelpos:cpu").also { it.acquire() }
        trabajo = alcance.launch { ciclo() }
    }

    private suspend fun ciclo() {
        val prefs = Preferencias(this)
        val readers = CcidReaders(this)
        while (alcance.isActive) {
            var transporte: UsbCcidTransport? = null
            try {
                val dev = elegir(readers.attached())
                if (dev == null) {
                    Estado.log("sin lector CCID")
                    delay(2000)
                    continue
                }
                if (!readers.requestPermission(dev)) {
                    Estado.log("permiso USB denegado")
                    delay(3000)
                    continue
                }
                transporte = readers.open(dev)
                Estado.log("lector abierto")
                if (!transporte.cardPresent()) {
                    Estado.log("sin tarjeta en el lector")
                    delay(1500)
                    continue
                }
                transporte.use { tarjeta ->
                    val atr = try { tarjeta.atr().aHex() } catch (e: Exception) { "sin ATR" }
                    Estado.log("ATR $atr")
                    val cli = ClienteTunel(prefs.host, prefs.puerto, prefs.clave, prefs.token) { apdu ->
                        tarjeta.transmit(apdu)
                    }
                    cliente = cli
                    cli.correr()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Estado.log("servicio: ${e.message}")
                delay(2000)
            } finally {
                cliente = null
                try { transporte?.close() } catch (_: Exception) {}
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
        alcance.cancel()
        try { despierto?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}
