package cl.inacap.pestilloiot

import android.content.Context
import cl.inacap.pestilloiot.datos.FirestoreService
import cl.inacap.pestilloiot.enlace.BluetoothEnlace
import cl.inacap.pestilloiot.enlace.Enlace
import cl.inacap.pestilloiot.enlace.EnlaceHttp
import cl.inacap.pestilloiot.enlace.EstadoEnlace
import cl.inacap.pestilloiot.enlace.Mensaje
import cl.inacap.pestilloiot.enlace.TipoMensaje
import cl.inacap.pestilloiot.enlace.WifiEnlace
import cl.inacap.pestilloiot.seguridad.Cripto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.crypto.SecretKey

enum class ModoOperacion {
    NINGUNO,
    NODO,
    PANEL
}

enum class MedioConexion {
    BLUETOOTH,
    WIFI,
    WIFI_HTTP
}

object Sesion {

    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private var jobLectura: Job? = null
    private var jobTemporizadorAutoLock: Job? = null
    private var jobPollingHttp: Job? = null

    private var appContext: Context? = null
    var enlaceActivo: Enlace? = null
        private set

    val modo = MutableStateFlow(ModoOperacion.NINGUNO)
    val medio = MutableStateFlow(MedioConexion.BLUETOOTH)
    val rolUsuario = MutableStateFlow("OBSERVADOR") // "OPERADOR" o "OBSERVADOR"
    val urlHttpNodo = MutableStateFlow("http://192.168.4.11/")

    private val _estadoEnlace = MutableStateFlow(EstadoEnlace.DESCONECTADO)
    val estadoEnlace: StateFlow<EstadoEnlace> = _estadoEnlace.asStateFlow()

    private val _distancia = MutableStateFlow(50.0) // cm
    val distancia: StateFlow<Double> = _distancia.asStateFlow()

    private val _latchState = MutableStateFlow("LOCKED") // "LOCKED" o "UNLOCKED"
    val latchState: StateFlow<String> = _latchState.asStateFlow()

    private val _ultimoLog = MutableStateFlow("Sistema inicializado.")
    val ultimoLog: StateFlow<String> = _ultimoLog.asStateFlow()

    private var claveCifrado: SecretKey? = null

    fun inicializar(context: Context) {
        this.appContext = context.applicationContext
        Notificaciones.inicializarCanal(context)
    }

    fun configurarCifrado(codigo6Digitos: String): Boolean {
        return if (codigo6Digitos.trim().length >= 6) {
            claveCifrado = Cripto.claveDesdeCodigo(codigo6Digitos.trim())
            true
        } else {
            claveCifrado = null
            false
        }
    }

    fun iniciarNodo(medioSel: MedioConexion, codigoPin: String): Boolean {
        if (!configurarCifrado(codigoPin)) {
            _ultimoLog.value = "ERROR DE SEGURIDAD: Cifrado obligatorio. Ingrese un PIN de al menos 6 dígitos."
            return false
        }
        modo.value = ModoOperacion.NODO
        medio.value = medioSel

        cerrarEnlace()
        val nuevoEnlace: Enlace = if (medioSel == MedioConexion.BLUETOOTH) {
            val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
            BluetoothEnlace(adapter)
        } else {
            WifiEnlace(5050)
        }
        enlaceActivo = nuevoEnlace
        vincularObservadores(nuevoEnlace)
        nuevoEnlace.iniciarServidor(claveCifrado)
        _ultimoLog.value = "Nodo iniciado en modo Servidor ($medioSel) con AES-256-GCM"
        return true
    }

    fun conectarPanel(medioSel: MedioConexion, destino: String, codigoPin: String): Boolean {
        if (!configurarCifrado(codigoPin)) {
            _ultimoLog.value = "ERROR DE SEGURIDAD: Cifrado obligatorio. Ingrese un PIN de al menos 6 dígitos."
            return false
        }
        modo.value = ModoOperacion.PANEL
        medio.value = medioSel

        cerrarEnlace()
        val nuevoEnlace: Enlace = if (medioSel == MedioConexion.BLUETOOTH) {
            val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
            BluetoothEnlace(adapter)
        } else {
            WifiEnlace(5050)
        }
        enlaceActivo = nuevoEnlace
        vincularObservadores(nuevoEnlace)
        nuevoEnlace.conectar(destino, claveCifrado)
        _ultimoLog.value = "Panel conectando a $destino vía $medioSel con AES-256-GCM..."
        return true
    }

    private fun vincularObservadores(enlace: Enlace) {
        jobLectura?.cancel()
        jobLectura = scope.launch {
            launch {
                enlace.estado.collectLatest { est ->
                    _estadoEnlace.value = est
                    if (est == EstadoEnlace.DESCONECTADO || est == EstadoEnlace.ERROR) {
                        // OT Fail-Secure: Retorno inmediato a bloqueo si se corta el enlace
                        if (modo.value == ModoOperacion.NODO && _latchState.value != "LOCKED") {
                            forzarBloqueoSeguro("Enlace interrumpido - Fail-Secure activado")
                        }
                    }
                }
            }

            launch {
                enlace.mensajesEntrantes.collectLatest { msg ->
                    procesarMensajeEntrante(msg)
                }
            }
        }
    }

    private fun procesarMensajeEntrante(msg: Mensaje) {
        when (modo.value) {
            ModoOperacion.NODO -> {
                when (msg.tipo) {
                    TipoMensaje.CMD -> {
                        if (msg.clave == "latch") {
                            val validacion = Cripto.validarAntiReplay(msg.valor)
                            if (validacion != null) {
                                if (validacion.comando == "OPEN") {
                                    // RBAC en el Nodo: Solo OPERADOR o ADMIN pueden ordenar apertura
                                    if (validacion.rol == "OPERADOR" || validacion.rol == "ADMIN") {
                                        accionarAperturaNodo(fuente = "REMOTO_${validacion.rol}_NONCE_${validacion.nonce.take(4)}")
                                    } else {
                                        _ultimoLog.value = "INTENTO DENEGADO: Rol '${validacion.rol}' no tiene permisos en este Nodo (RBAC)"
                                        enlaceActivo?.enviar(Mensaje(TipoMensaje.ACK, "latch", "REJECTED_UNAUTHORIZED"))
                                    }
                                } else if (validacion.comando == "LOCK") {
                                    forzarBloqueoSeguro("Bloqueo remoto solicitado por ${validacion.rol}")
                                }
                            } else if (msg.valor == "LOCK") {
                                forzarBloqueoSeguro("Bloqueo de emergencia solicitado")
                            } else {
                                _ultimoLog.value = "VIOLACIÓN DE SEGURIDAD: Trama rechazada por fallo Anti-Replay o integridad"
                                enlaceActivo?.enviar(Mensaje(TipoMensaje.ACK, "latch", "REJECTED_SECURITY_VIOLATION"))
                            }
                        }
                    }
                    else -> {}
                }
            }
            ModoOperacion.PANEL -> {
                when (msg.tipo) {
                    TipoMensaje.LECTURA -> {
                        if (msg.clave == "dist") {
                            val d = msg.valor.toDoubleOrNull() ?: 50.0
                            _distancia.value = d
                        } else if (msg.clave == "latch") {
                            _latchState.value = msg.valor
                        }
                    }
                    TipoMensaje.ACK -> {
                        if (msg.clave == "latch") {
                            _latchState.value = msg.valor
                            _ultimoLog.value = "Confirmación de actuador: ${msg.valor}"
                            appContext?.let { ctx ->
                                if (msg.valor == "OPEN") {
                                    Notificaciones.mostrarNotificacion(
                                        ctx,
                                        "Pestillo Abierto",
                                        "El pasador se ha retraído exitosamente."
                                    )
                                    FirestoreService.registrarEventoAcceso(
                                        accion = "CONFIRMACION_ACTUADOR_OPEN",
                                        estado = "UNLOCKED",
                                        distancia = _distancia.value,
                                        rol = rolUsuario.value
                                    )
                                } else {
                                    FirestoreService.registrarEventoAcceso(
                                        accion = "CONFIRMACION_ACTUADOR_LOCKED",
                                        estado = "LOCKED",
                                        distancia = _distancia.value,
                                        rol = "SISTEMA"
                                    )
                                }
                            }
                        }
                    }
                    else -> {}
                }
            }
            ModoOperacion.NINGUNO -> {}
        }
    }

    /**
     * Lógica de apertura del Nodo IoT (Física o Remota)
     */
    fun accionarAperturaNodo(fuente: String) {
        if (modo.value != ModoOperacion.NODO) return

        _latchState.value = "UNLOCKED"
        _ultimoLog.value = "Pestillo ABIERTO ($fuente)"

        // Notificar por enlace
        enlaceActivo?.enviar(Mensaje(TipoMensaje.ACK, "latch", "OPEN"))
        enlaceActivo?.enviar(Mensaje(TipoMensaje.LECTURA, "latch", "UNLOCKED"))

        // Alerta local
        appContext?.let { ctx ->
            Notificaciones.mostrarNotificacion(
                ctx,
                "Acceso Concedido",
                "Pestillo destrabado por $fuente. Cierre automático en 3s."
            )
        }

        // Registrar en Firestore
        FirestoreService.registrarEventoAcceso(
            accion = "APERTURA_$fuente",
            estado = "UNLOCKED",
            distancia = _distancia.value,
            rol = rolUsuario.value
        )

        // Temporizador de auto-cierre tras 3 segundos (IEC 62443 Fail-Secure)
        jobTemporizadorAutoLock?.cancel()
        jobTemporizadorAutoLock = scope.launch {
            delay(3000)
            forzarBloqueoSeguro("Auto-cierre tras 3s")
        }
    }

    /**
     * Simulación de lectura de distancia ultrasónica desde la UI del Nodo
     */
    fun simularLecturaDistanciaNodo(distanciaCm: Double) {
        _distancia.value = distanciaCm
        if (modo.value == ModoOperacion.NODO) {
            enlaceActivo?.enviar(Mensaje(TipoMensaje.LECTURA, "dist", String.format(java.util.Locale.US, "%.1f", distanciaCm)))

            // Si detecta objeto < 8 cm (proximidad / request-to-exit)
            if (distanciaCm < 8.0 && _latchState.value == "LOCKED") {
                accionarAperturaNodo("SENSOR_PROXIMIDAD")
            }
        }
    }

    /**
     * Conecta el Panel al ESP32 mediante HTTP sobre Wi-Fi con firma HMAC-SHA256 (Unidad 3 / Hertzbench).
     * Cuando ejecutarAutoPrueba=true (extra board_url en emulación), ejecuta la batería completa:
     * /status -> /lectura -> OPEN válido (200) -> firma alterada (401) -> replay (409) -> rol denegado (403) -> LOCK (200).
     */
    fun conectarPanelHttp(baseUrl: String, ejecutarAutoPrueba: Boolean = false) {
        cerrarEnlace()
        modo.value = ModoOperacion.PANEL
        medio.value = MedioConexion.WIFI_HTTP
        val urlNorm = EnlaceHttp.normalizarBaseUrl(baseUrl)
        urlHttpNodo.value = urlNorm
        _estadoEnlace.value = EstadoEnlace.CONECTANDO
        _ultimoLog.value = "Conectando vía Wi-Fi HTTP + HMAC-SHA256 a $urlNorm..."

        jobPollingHttp = scope.launch {
            // Esperar a que el ESP32 levante su WebServer en la red Wi-Fi simulada
            var conectado = false
            while (!conectado) {
                val st = EnlaceHttp.consultarStatus(appContext, urlNorm)
                if (st.codigoHttp == 200) {
                    conectado = true
                    _estadoEnlace.value = EstadoEnlace.CONECTADO
                    st.estadoLatch?.let { _latchState.value = it }
                    st.distanciaCm?.let { _distancia.value = it }
                    _ultimoLog.value = "Enlace Wi-Fi HTTP activo (HMAC OK=${st.firmaValida}): ${st.cuerpo.substringBefore(" sig=")}"
                } else {
                    _ultimoLog.value = "Esperando nodo ESP32 en $urlNorm (${st.cuerpo})..."
                    delay(1500)
                }
            }

            // Lectura inicial de telemetría firmada (/lectura)
            val lecInicial = EnlaceHttp.consultarLectura(appContext, urlNorm)
            if (lecInicial.codigoHttp == 200 && lecInicial.firmaValida) {
                lecInicial.estadoLatch?.let { _latchState.value = it }
                lecInicial.distanciaCm?.let { _distancia.value = it }
            }

            // Secuencia automática verificable por aserciones de Hertzbench
            if (ejecutarAutoPrueba) {
                delay(500)
                // 1. Comando válido firmado por OPERADOR -> 200 ACK
                val respOpen = EnlaceHttp.enviarComando(appContext, urlNorm, "OPEN", rol = "OPERADOR")
                if (respOpen.codigoHttp == 200) {
                    respOpen.estadoLatch?.let { _latchState.value = it }
                    respOpen.distanciaCm?.let { _distancia.value = it }
                    _ultimoLog.value = "CMD OPEN aceptado (200, firmaRespOK=${respOpen.firmaValida})"
                }
                val contadorValido = EnlaceHttp.ultimoContadorEnviado()

                delay(500)
                // 2. Telemetría tras apertura (/lectura)
                val lecAbierto = EnlaceHttp.consultarLectura(appContext, urlNorm)
                if (lecAbierto.codigoHttp == 200) {
                    lecAbierto.estadoLatch?.let { _latchState.value = it }
                    lecAbierto.distanciaCm?.let { _distancia.value = it }
                }

                delay(500)
                // 3. Prueba de firma adulterada -> 401 firma invalida
                val respTampered = EnlaceHttp.enviarComando(
                    appContext, urlNorm, "OPEN", rol = "OPERADOR", alterarFirma = true
                )
                _ultimoLog.value = "Prueba firma alterada -> HTTP ${respTampered.codigoHttp} (${respTampered.cuerpo})"

                delay(500)
                // 4. Prueba de repetición (Anti-Replay) -> 409 repetido
                val respReplay = EnlaceHttp.enviarComando(
                    appContext, urlNorm, "OPEN", rol = "OPERADOR", contadorForzado = contadorValido
                )
                _ultimoLog.value = "Prueba anti-replay -> HTTP ${respReplay.codigoHttp} (${respReplay.cuerpo})"

                delay(500)
                // 5. Prueba RBAC con rol OBSERVADOR -> 403 rol no autorizado
                val respRbac = EnlaceHttp.enviarComando(
                    appContext, urlNorm, "OPEN", rol = "OBSERVADOR"
                )
                _ultimoLog.value = "Prueba RBAC OBSERVADOR -> HTTP ${respRbac.codigoHttp} (${respRbac.cuerpo})"

                delay(500)
                // 6. Cierre controlado firmado -> 200 ACK
                val respLock = EnlaceHttp.enviarComando(appContext, urlNorm, "LOCK", rol = "OPERADOR")
                if (respLock.codigoHttp == 200) {
                    respLock.estadoLatch?.let { _latchState.value = it }
                    respLock.distanciaCm?.let { _distancia.value = it }
                    _ultimoLog.value = "CMD LOCK aceptado (200). Verificación bidireccional segura completa."
                }
            }

            // Polling continuo de /lectura para monitoreo bidireccional y evaluación de estabilidad
            while (medio.value == MedioConexion.WIFI_HTTP) {
                delay(2000)
                val lec = EnlaceHttp.consultarLectura(appContext, urlNorm)
                if (lec.codigoHttp == 200 && lec.firmaValida) {
                    _estadoEnlace.value = EstadoEnlace.CONECTADO
                    lec.estadoLatch?.let { _latchState.value = it }
                    lec.distanciaCm?.let { _distancia.value = it }
                } else {
                    _estadoEnlace.value = EstadoEnlace.ERROR
                    _ultimoLog.value = "Pérdida de enlace o firma inválida en /lectura (HTTP ${lec.codigoHttp})"
                }
            }
        }
    }

    /**
     * Enviar orden de apertura desde el Panel Operador
     */
    fun solicitarAperturaRemota(): Boolean {
        if (rolUsuario.value != "OPERADOR" && rolUsuario.value != "ADMIN") {
            _ultimoLog.value = "ACCESO DENEGADO: Rol de Observador sin permiso de apertura."
            return false
        }
        if (_estadoEnlace.value != EstadoEnlace.CONECTADO) {
            _ultimoLog.value = "ERROR: Enlace no conectado."
            return false
        }

        if (medio.value == MedioConexion.WIFI_HTTP) {
            val urlNorm = urlHttpNodo.value
            val rolActual = rolUsuario.value
            scope.launch {
                val resp = EnlaceHttp.enviarComando(appContext, urlNorm, "OPEN", rol = rolActual)
                if (resp.codigoHttp == 200) {
                    resp.estadoLatch?.let { _latchState.value = it }
                    resp.distanciaCm?.let { _distancia.value = it }
                    _ultimoLog.value = "HTTP 200 ACK OPEN (HMAC OK=${resp.firmaValida})"
                    appContext?.let { ctx ->
                        Notificaciones.mostrarNotificacion(
                            ctx,
                            "Pestillo Abierto (Wi-Fi HMAC)",
                            "Comando OPEN autenticado y ejecutado en ESP32."
                        )
                    }
                    FirestoreService.registrarEventoAcceso(
                        accion = "APERTURA_WIFI_HMAC",
                        estado = "UNLOCKED",
                        distancia = _distancia.value,
                        rol = rolActual
                    )
                } else {
                    _ultimoLog.value = "RECHAZO ESP32 HTTP ${resp.codigoHttp}: ${resp.cuerpo}"
                }
            }
            return true
        }

        val payloadSeguro = Cripto.empaquetarComandoSeguro("OPEN", rolUsuario.value)
        enlaceActivo?.enviar(Mensaje(TipoMensaje.CMD, "latch", payloadSeguro))
        _ultimoLog.value = "Comando de apertura autenticado RBAC ($payloadSeguro) despachado..."

        // Registrar solicitud en Firestore
        FirestoreService.registrarEventoAcceso(
            accion = "SOLICITUD_APERTURA_PANEL",
            estado = "UNLOCKED",
            distancia = _distancia.value,
            rol = rolUsuario.value
        )
        return true
    }

    fun solicitarBloqueoRemotoHttp(): Boolean {
        if (rolUsuario.value != "OPERADOR" && rolUsuario.value != "ADMIN") {
            _ultimoLog.value = "ACCESO DENEGADO: Rol sin permiso de bloqueo."
            return false
        }
        if (medio.value != MedioConexion.WIFI_HTTP) return false
        val urlNorm = urlHttpNodo.value
        val rolActual = rolUsuario.value
        scope.launch {
            val resp = EnlaceHttp.enviarComando(appContext, urlNorm, "LOCK", rol = rolActual)
            if (resp.codigoHttp == 200) {
                resp.estadoLatch?.let { _latchState.value = it }
                resp.distanciaCm?.let { _distancia.value = it }
                _ultimoLog.value = "HTTP 200 ACK LOCK (HMAC OK=${resp.firmaValida})"
            } else {
                _ultimoLog.value = "Error LOCK HTTP ${resp.codigoHttp}: ${resp.cuerpo}"
            }
        }
        return true
    }

    /**
     * Botón de prueba exigido en Unidad 3: envía un comando con firma HMAC alterada.
     * El ESP32 debe responder HTTP 401 (firma invalida) y registrar el rechazo en Serial.
     */
    fun probarFirmaAdulteradaHttp() {
        if (medio.value != MedioConexion.WIFI_HTTP) {
            _ultimoLog.value = "Esta prueba requiere enlace Wi-Fi HTTP (HMAC)."
            return
        }
        val urlNorm = urlHttpNodo.value
        val rolActual = rolUsuario.value
        scope.launch {
            val resp = EnlaceHttp.enviarComando(
                context = appContext,
                baseUrl = urlNorm,
                accion = "OPEN",
                rol = rolActual,
                alterarFirma = true
            )
            _ultimoLog.value = "PRUEBA FIRMA ALTERADA -> HTTP ${resp.codigoHttp}: ${resp.cuerpo}"
        }
    }

    fun consultarLecturaHttpManual() {
        if (medio.value != MedioConexion.WIFI_HTTP) return
        val urlNorm = urlHttpNodo.value
        scope.launch {
            val lec = EnlaceHttp.consultarLectura(appContext, urlNorm)
            if (lec.codigoHttp == 200) {
                lec.estadoLatch?.let { _latchState.value = it }
                lec.distanciaCm?.let { _distancia.value = it }
                _ultimoLog.value = "LECTURA HTTP 200 (HMAC OK=${lec.firmaValida}): dist=${_distancia.value}cm latch=${_latchState.value}"
            } else {
                _ultimoLog.value = "Error /lectura HTTP ${lec.codigoHttp}: ${lec.cuerpo}"
            }
        }
    }

    fun forzarBloqueoSeguro(razon: String) {
        _latchState.value = "LOCKED"
        _ultimoLog.value = "Pestillo BLOQUEADO ($razon)"

        enlaceActivo?.enviar(Mensaje(TipoMensaje.ACK, "latch", "LOCKED"))
        enlaceActivo?.enviar(Mensaje(TipoMensaje.LECTURA, "latch", "LOCKED"))

        FirestoreService.registrarEventoAcceso(
            accion = "BLOQUEO_FAILSAFE",
            estado = "LOCKED",
            distancia = _distancia.value,
            rol = "SISTEMA"
        )
    }

    fun cerrarEnlace() {
        jobLectura?.cancel()
        jobTemporizadorAutoLock?.cancel()
        jobPollingHttp?.cancel()
        jobPollingHttp = null
        enlaceActivo?.cerrar()
        enlaceActivo = null
        _estadoEnlace.value = EstadoEnlace.DESCONECTADO
    }
}
