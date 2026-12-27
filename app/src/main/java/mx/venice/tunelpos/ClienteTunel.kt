package mx.venice.tunelpos

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket

class ClienteTunel(
    private val host: String,
    private val puerto: Int,
    private val clave: String,
    private val tokenFijo: String?,
    private val transmitir: suspend (ByteArray) -> ByteArray,
) {
    @Volatile private var activo = true
    @Volatile private var socket: Socket? = null

    suspend fun correr() = withContext(Dispatchers.IO) {
        while (activo) {
            var s: Socket? = null
            try {
                s = Socket()
                s.tcpNoDelay = true
                s.keepAlive = true
                s.connect(InetSocketAddress(host, puerto), 8000)
                socket = s
                val salida = s.getOutputStream()
                val entrada = BufferedReader(InputStreamReader(s.getInputStream()))

                fun mandar(t: String) {
                    salida.write((t + "\n").toByteArray())
                    salida.flush()
                }

                mandar("HELLO card * $clave")
                val resp = entrada.readLine() ?: throw IllegalStateException("sin respuesta al HELLO")
                if (resp.startsWith("ERR")) throw IllegalStateException("servidor: $resp")
                if (!resp.startsWith("LIST")) throw IllegalStateException("respuesta: $resp")

                val tokens = resp.removePrefix("LIST").trim().split(" ").filter { it.isNotBlank() }
                Estado.fijarTokens(tokens)
                if (tokens.isEmpty()) throw IllegalStateException("ninguna Pico en línea")

                val objetivo = tokenFijo?.takeIf { it in tokens } ?: tokens.first()
                mandar("BIND $objetivo")
                Estado.log("enlazada a $objetivo")

                while (activo) {
                    val linea = entrada.readLine() ?: break
                    if (linea.startsWith("ERR")) {
                        Estado.log("servidor: $linea")
                        break
                    }
                    if (!linea.startsWith(">A")) continue
                    val hex = linea.substring(2).trim()
                    Estado.log(">> $hex")
                    val apdu = hex.aBytes()
                    val crudo = try {
                        transmitir(apdu)
                    } catch (e: Exception) {
                        Estado.log("tarjeta: ${e.message}")
                        Estado.resultado(false, "Tiempo de espera")
                        byteArrayOf(0x6F, 0x00)
                    }
                    val ordenado = if (crudo.size >= 2) {
                        crudo.copyOfRange(crudo.size - 2, crudo.size) +
                            crudo.copyOfRange(0, crudo.size - 2)
                    } else {
                        crudo
                    }
                    val texto = ordenado.aHex()
                    Estado.log("<< $texto")
                    mandar(texto)
                }
            } catch (e: Exception) {
                Estado.log("cliente: ${e.message}")
            } finally {
                try { s?.close() } catch (_: Exception) {}
                socket = null
            }
            if (activo) delay(400)
        }
    }

    fun detener() {
        activo = false
        try { socket?.close() } catch (_: Exception) {}
    }
}
