package cl.inacap.pestilloiot.enlace

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Enlace HTTP seguro sobre Wi-Fi para comunicación bidireccional App Android <-> ESP32 (Unidad 3).
 *
 * Seguridad implementada (ISO/IEC 27000 / 27400):
 * - Firma criptográfica HMAC-SHA256 sobre cada comando: "CMD;<ACCION>;<CONTADOR>"
 * - Contador monotónico estrictamente creciente (protección Anti-Replay).
 * - Verificación de integridad HMAC en respuestas recibidas desde el ESP32 (/cmd, /lectura, /status).
 * - Enrutamiento explícito por transporte Wi-Fi (NetworkCapabilities.TRANSPORT_WIFI) para operar
 *   correctamente en redes locales sin salida a Internet (Hertzbench / Soft-AP ESP32).
 * - Auditoría en Logcat bajo tag "HZB" sin exponer jamás la clave compartida.
 */
object EnlaceHttp {

    const val TAG_HZB = "HZB"
    private const val TIMEOUT_MS = 4000

    // Clave compartida HMAC-SHA256 (misma que firmware/firmware.ino; nunca se registra en logs)
    private var claveBytes: ByteArray = "pestillo-inacap-2026-hmac".toByteArray(Charsets.UTF_8)

    @Volatile
    private var contador: Long = 1000L

    data class RespuestaHttp(
        val codigoHttp: Int,
        val cuerpo: String,
        val firmaValida: Boolean,
        val estadoLatch: String? = null,
        val distanciaCm: Double? = null
    )

    fun configurarClave(nuevaClave: String) {
        if (nuevaClave.isNotBlank()) {
            claveBytes = nuevaClave.toByteArray(Charsets.UTF_8)
        }
    }

    fun siguienteContador(): Long {
        val ahora = System.currentTimeMillis() / 1000L
        contador = maxOf(contador + 1L, ahora)
        return contador
    }

    fun ultimoContadorEnviado(): Long = contador

    fun firmar(mensaje: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(claveBytes, "HmacSHA256"))
        return mac.doFinal(mensaje.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /**
     * Verifica la integridad de una respuesta firmada por el ESP32.
     * Soporta formatos terminados en ";sig=<64hex>" o " sig=<64hex>".
     */
    fun verificarIntegridadRespuesta(cuerpoCrudo: String): Boolean {
        val limpio = cuerpoCrudo.trim()
        val separador = when {
            limpio.contains(";sig=") -> ";sig="
            limpio.contains(" sig=") -> " sig="
            else -> return false
        }
        val idx = limpio.lastIndexOf(separador)
        if (idx <= 0) return false
        val payload = limpio.substring(0, idx)
        val sigRecibida = limpio.substring(idx + separador.length).trim().lowercase()
        if (sigRecibida.length != 64) return false
        val sigEsperada = firmar(payload)
        return MessageDigest.isEqual(
            sigRecibida.toByteArray(Charsets.UTF_8),
            sigEsperada.toByteArray(Charsets.UTF_8)
        )
    }

    fun normalizarBaseUrl(base: String): String {
        val limpio = base.trim()
        val conEsquema = if (limpio.startsWith("http://") || limpio.startsWith("https://")) {
            limpio
        } else {
            "http://$limpio"
        }
        return conEsquema.trimEnd('/') + "/"
    }

    @Suppress("DEPRECATION")
    private fun redWifi(context: Context?): Network? {
        val ctx = context ?: return null
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
        return cm.allNetworks.firstOrNull { net ->
            cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    private fun ejecutarGet(context: Context?, urlStr: String): Pair<Int, String> {
        val url = URL(urlStr)
        val wifi = redWifi(context)
        val con = (if (wifi != null) wifi.openConnection(url) else url.openConnection()) as HttpURLConnection
        return try {
            con.requestMethod = "GET"
            con.connectTimeout = TIMEOUT_MS
            con.readTimeout = TIMEOUT_MS
            val code = con.responseCode
            val stream = if (code < 400) con.inputStream else con.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.readText()?.trim().orEmpty()
            code to body
        } finally {
            con.disconnect()
        }
    }

    private fun parsearTelemetria(cuerpo: String): Pair<String?, Double?> {
        val estadoRegex = Regex("(?:state|latch)=(UNLOCKED|LOCKED)")
        val distRegex = Regex("dist=([0-9]+(?:\\.[0-9]+)?)")
        val estado = estadoRegex.find(cuerpo)?.groupValues?.getOrNull(1)
        val dist = distRegex.find(cuerpo)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        return estado to dist
    }

    suspend fun consultarStatus(context: Context?, baseUrl: String): RespuestaHttp = withContext(Dispatchers.IO) {
        val url = "${normalizarBaseUrl(baseUrl)}status"
        try {
            val (code, body) = ejecutarGet(context, url)
            val valida = code == 200 && verificarIntegridadRespuesta(body)
            val (estado, dist) = parsearTelemetria(body)
            Log.i(TAG_HZB, "status -> $code sigOk=$valida $body")
            RespuestaHttp(code, body, valida, estado, dist)
        } catch (e: IOException) {
            val err = "status failed: ${e.javaClass.simpleName} ${e.message.orEmpty().replace('\n', ' ')}"
            Log.i(TAG_HZB, err)
            RespuestaHttp(-1, err, false)
        }
    }

    suspend fun consultarLectura(context: Context?, baseUrl: String): RespuestaHttp = withContext(Dispatchers.IO) {
        val url = "${normalizarBaseUrl(baseUrl)}lectura"
        try {
            val (code, body) = ejecutarGet(context, url)
            val valida = code == 200 && verificarIntegridadRespuesta(body)
            val (estado, dist) = parsearTelemetria(body)
            Log.i(TAG_HZB, "lectura -> $code sigOk=$valida $body")
            RespuestaHttp(code, body, valida, estado, dist)
        } catch (e: IOException) {
            val err = "lectura failed: ${e.javaClass.simpleName} ${e.message.orEmpty().replace('\n', ' ')}"
            Log.i(TAG_HZB, err)
            RespuestaHttp(-1, err, false)
        }
    }

    /**
     * Envía un comando autenticado con HMAC-SHA256 y contador anti-replay.
     * Permite simular firma adulterada (alterarFirma=true -> 401) o ataque replay (contadorForzado -> 409).
     */
    suspend fun enviarComando(
        context: Context?,
        baseUrl: String,
        accion: String,
        rol: String = "OPERADOR",
        alterarFirma: Boolean = false,
        contadorForzado: Long? = null
    ): RespuestaHttp = withContext(Dispatchers.IO) {
        val accionNorm = accion.trim().uppercase()
        val n = contadorForzado ?: siguienteContador()
        val msg = "CMD;$accionNorm;$n"
        val sigBase = firmar(msg)
        val sig = if (alterarFirma) {
            // Altera el último dígito hexadecimal para forzar rechazo 401 en el ESP32
            val reemplazo = if (sigBase.endsWith("0")) "f" else "0"
            sigBase.dropLast(1) + reemplazo
        } else {
            sigBase
        }

        val qAccion = URLEncoder.encode(accionNorm, "UTF-8")
        val qRol = URLEncoder.encode(rol.trim().uppercase(), "UTF-8")
        val url = "${normalizarBaseUrl(baseUrl)}cmd?accion=$qAccion&n=$n&sig=$sig&rol=$qRol"

        try {
            val (code, body) = ejecutarGet(context, url)
            val valida = code == 200 && verificarIntegridadRespuesta(body)
            val (estado, dist) = parsearTelemetria(body)
            val etiqueta = when {
                alterarFirma -> "cmd_tampered"
                contadorForzado != null -> "cmd_replay"
                else -> "cmd"
            }
            Log.i(TAG_HZB, "$etiqueta $accionNorm -> $code $body")
            RespuestaHttp(code, body, valida, estado, dist)
        } catch (e: IOException) {
            val err = "cmd $accionNorm failed: ${e.javaClass.simpleName} ${e.message.orEmpty().replace('\n', ' ')}"
            Log.i(TAG_HZB, err)
            RespuestaHttp(-1, err, false)
        }
    }
}
