package cl.inacap.pestilloiot

import cl.inacap.pestilloiot.enlace.EnlaceHttp
import org.junit.Assert.*
import org.junit.Test

/**
 * Pruebas unitarias del enlace HTTP seguro (Unidad 3 - HMAC-SHA256 + Anti-Replay + Integridad Bidireccional).
 */
class EnlaceHttpUnitTest {

    @Test
    fun hmacSha256Produce64CaracteresHexDeterministas() {
        val sig1 = EnlaceHttp.firmar("CMD;OPEN;1001")
        val sig2 = EnlaceHttp.firmar("CMD;OPEN;1001")
        assertEquals(64, sig1.length)
        assertTrue(sig1.matches(Regex("^[0-9a-f]{64}$")))
        assertEquals(sig1, sig2)
    }

    @Test
    fun hmacSha256CambiaAlAlterarUnCaracterDelMensaje() {
        val sigOriginal = EnlaceHttp.firmar("CMD;OPEN;1001")
        val sigAlterado = EnlaceHttp.firmar("CMD;OPEN;1002")
        assertNotEquals(sigOriginal, sigAlterado)
    }

    @Test
    fun verificarIntegridadRespuestaAceptaTramaFirmadaPorEsp32() {
        val payloadAck = "ACK;OPEN;OK;state=UNLOCKED;dist=12.0"
        val sig = EnlaceHttp.firmar(payloadAck)
        assertTrue(EnlaceHttp.verificarIntegridadRespuesta("$payloadAck;sig=$sig"))

        val payloadStatus = "pestillo-iot state=LOCKED dist=42.5 uptime_ms=1234 requests=1"
        val sigStatus = EnlaceHttp.firmar(payloadStatus)
        assertTrue(EnlaceHttp.verificarIntegridadRespuesta("$payloadStatus sig=$sigStatus"))
    }

    @Test
    fun verificarIntegridadRespuestaRechazaAlteracionEnTramaOFirma() {
        val payload = "LECTURA;dist=42.5;latch=LOCKED;uptime_ms=5000;n=2"
        val sig = EnlaceHttp.firmar(payload)
        // Adulterar payload (ej. cambiar LOCKED por UNLOCKED)
        val adulterado = "LECTURA;dist=42.5;latch=UNLOCKED;uptime_ms=5000;n=2;sig=$sig"
        assertFalse(EnlaceHttp.verificarIntegridadRespuesta(adulterado))

        // Adulterar firma
        val sigMala = sig.dropLast(1) + if (sig.endsWith("0")) "1" else "0"
        assertFalse(EnlaceHttp.verificarIntegridadRespuesta("$payload;sig=$sigMala"))
    }

    @Test
    fun contadorEsEstrictamenteCreciente() {
        val c1 = EnlaceHttp.siguienteContador()
        val c2 = EnlaceHttp.siguienteContador()
        val c3 = EnlaceHttp.siguienteContador()
        assertTrue(c2 > c1)
        assertTrue(c3 > c2)
    }

    @Test
    fun normalizarBaseUrlAseguraEsquemaYBarraFinal() {
        assertEquals("http://192.168.4.11/", EnlaceHttp.normalizarBaseUrl("192.168.4.11"))
        assertEquals("http://192.168.4.11/", EnlaceHttp.normalizarBaseUrl("http://192.168.4.11"))
        assertEquals("http://192.168.4.11/", EnlaceHttp.normalizarBaseUrl("http://192.168.4.11/"))
    }
}
