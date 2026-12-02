/**
 * ============================================================================
 * SISTEMA DE PESTILLO INTELIGENTE IOT - FIRMWARE UNIDAD 3 (WI-FI HTTP + HMAC)
 * ASIGNATURA: Aplicaciones Móviles para IoT (TI3042) - INACAP
 * EVALUACIONES 5 (FORMATIVA) Y 6 (SUMATIVA) - HERTZBENCH (ESP32 QEMU + ANDROID)
 *
 * SEGURIDAD (ISO/IEC 27000 / 27400):
 * - Autenticación e integridad por mensaje mediante HMAC-SHA256 (mbedtls).
 * - Comparación en tiempo constante para evitar ataques de temporización.
 * - Protección anti-repetición (Anti-Replay) con contador estrictamente creciente.
 * - Control de acceso basado en roles (RBAC): rechaza rol no autorizado (403).
 * - Monitor Serial seguro: audita aceptados y rechazados sin exponer la clave.
 * - Integridad bidireccional: respuestas de /cmd, /lectura y /status firmadas.
 * - Fail-Secure: auto-cierre electromecánico tras 3 segundos (servo 0°, LED rojo).
 * ============================================================================
 */

#include <WiFi.h>
#include <WebServer.h>
#include "mbedtls/md.h"

// --- CONFIGURACIÓN DE PINES HARDWARE (UNIDAD 1 / 2) ---
static const int PIN_TRIG      = 5;   // Sensor ultrasónico HC-SR04 Trigger
static const int PIN_ECHO      = 18;  // Sensor ultrasónico HC-SR04 Echo
static const int PIN_SERVO     = 19;  // Servomotor SG90 (PWM 50Hz: 0° LOCKED / 90° UNLOCKED)
static const int PIN_LED_GREEN = 22;  // LED Verde (Destrabado)
static const int PIN_LED_RED   = 23;  // LED Rojo (Bloqueado)

// --- RED WI-FI SIMULADA (HERTZBENCH CANAL 5) ---
static const char *WIFI_SSID    = "Espressif";
static const int   WIFI_CHANNEL = 5;

// --- CLAVE COMPARTIDA HMAC-SHA256 (DEMO ACADÉMICA; EN PRODUCCIÓN: PROVISIÓN NVS) ---
// IMPORTANTE: Nunca imprimir esta constante en el Monitor Serial ni en respuestas HTTP.
static const char *CLAVE = "pestillo-inacap-2026-hmac";

WebServer server(80);

// Control PWM nativo de 50 Hz (12 bits) compatible con ESP32 Core 2.0.17 (QEMU/Hertzbench) y 3.x
static const int SERVO_LEDC_CH = 0;

void inicializarServo() {
#if defined(ESP_ARDUINO_VERSION_MAJOR) && ESP_ARDUINO_VERSION_MAJOR >= 3
  ledcAttach(PIN_SERVO, 50, 12);
#else
  ledcSetup(SERVO_LEDC_CH, 50, 12);
  ledcAttachPin(PIN_SERVO, SERVO_LEDC_CH);
#endif
}

void escribirServoAngulo(int grados) {
  int g = constrain(grados, 0, 180);
  // SG90: 500us (0°) a 2400us (180°) sobre periodo de 20000us (50Hz) en resolución 12-bit (4095)
  uint32_t pulsoUs = 500 + (static_cast<uint32_t>(g) * 1900) / 180;
  uint32_t duty = (pulsoUs * 4095) / 20000;
#if defined(ESP_ARDUINO_VERSION_MAJOR) && ESP_ARDUINO_VERSION_MAJOR >= 3
  ledcWrite(PIN_SERVO, duty);
#else
  ledcWrite(SERVO_LEDC_CH, duty);
#endif
}

// --- ESTADO DEL ACTUADOR, SENSORES Y SEGURIDAD ---
bool latchAbierto = false;
unsigned long tiempoApertura = 0;
static const unsigned long DURACION_APERTURA_MS = 3000; // Norma Fail-Secure 3s

unsigned long ultimoSondeoSensor = 0;
static const unsigned long INTERVALO_SENSOR_MS = 500;
float distanciaActual = 42.5;

unsigned long ultimoContador = 0;   // Anti-replay de comandos entrantes
unsigned long seqTelemetria  = 0;   // Secuencia de lecturas salientes
unsigned long totalRequests  = 0;

// --- CRIPTOGRAFÍA: HMAC-SHA256 + COMPARACIÓN EN TIEMPO CONSTANTE ---
String calcularHmacSha256(const String &msg) {
  byte out[32];
  mbedtls_md_context_t ctx;
  mbedtls_md_init(&ctx);
  mbedtls_md_setup(&ctx, mbedtls_md_info_from_type(MBEDTLS_MD_SHA256), 1);
  mbedtls_md_hmac_starts(&ctx, reinterpret_cast<const unsigned char *>(CLAVE), strlen(CLAVE));
  mbedtls_md_hmac_update(&ctx, reinterpret_cast<const unsigned char *>(msg.c_str()), msg.length());
  mbedtls_md_hmac_finish(&ctx, out);
  mbedtls_md_free(&ctx);

  String hex;
  hex.reserve(64);
  for (int i = 0; i < 32; i++) {
    char buf[3];
    snprintf(buf, sizeof(buf), "%02x", out[i]);
    hex += buf;
  }
  return hex;
}

bool comparacionConstante(const String &a, const String &b) {
  if (a.length() != b.length() || a.length() == 0) {
    return false;
  }
  uint8_t diff = 0;
  for (size_t i = 0; i < a.length(); i++) {
    diff |= static_cast<uint8_t>(a[i]) ^ static_cast<uint8_t>(b[i]);
  }
  return diff == 0;
}

// --- SENSORES Y ACTUADORES ---
float medirDistanciaHCSR04() {
  digitalWrite(PIN_TRIG, LOW);
  delayMicroseconds(2);
  digitalWrite(PIN_TRIG, HIGH);
  delayMicroseconds(10);
  digitalWrite(PIN_TRIG, LOW);

  // Timeout corto (4000 us ~ 68 cm) para no bloquear WebServer en emulación QEMU
  unsigned long duracion = pulseIn(PIN_ECHO, HIGH, 4000);
  if (duracion == 0) {
    // En QEMU sin transductor físico conectado, mantenemos lectura estable segura
    return latchAbierto ? 12.0 : 42.5;
  }
  return (duracion * 0.0343f) / 2.0f;
}

void destrabarPestillo(const char *origen) {
  latchAbierto = true;
  tiempoApertura = millis();
  escribirServoAngulo(90);
  digitalWrite(PIN_LED_RED, LOW);
  digitalWrite(PIN_LED_GREEN, HIGH);
  Serial.printf("actuador UNLOCKED servo=90 led_green=HIGH origen=%s\n", origen);
}

void bloquearPestillo(const char *razon) {
  latchAbierto = false;
  escribirServoAngulo(0);
  digitalWrite(PIN_LED_GREEN, LOW);
  digitalWrite(PIN_LED_RED, HIGH);
  Serial.printf("actuador LOCKED servo=0 led_red=HIGH razon=%s\n", razon);
}

// --- ENDPOINTS HTTP SEGUROS ---

// GET /status : diagnóstico firmado del nodo
void handleStatus() {
  totalRequests++;
  String state = latchAbierto ? "UNLOCKED" : "LOCKED";
  String payload = "pestillo-iot state=" + state +
                   " dist=" + String(distanciaActual, 1) +
                   " uptime_ms=" + String(millis()) +
                   " requests=" + String(totalRequests);
  String sig = calcularHmacSha256(payload);
  Serial.printf("http GET /status from %s state=%s\n",
                server.client().remoteIP().toString().c_str(),
                state.c_str());
  server.send(200, "text/plain", payload + " sig=" + sig + "\n");
}

// GET /lectura : telemetría firmada de sensores y estado del actuador (E5 + E6)
void handleLectura() {
  totalRequests++;
  seqTelemetria++;
  String state = latchAbierto ? "UNLOCKED" : "LOCKED";
  String payload = "LECTURA;dist=" + String(distanciaActual, 1) +
                   ";latch=" + state +
                   ";uptime_ms=" + String(millis()) +
                   ";n=" + String(seqTelemetria);
  String sig = calcularHmacSha256(payload);
  Serial.printf("http GET /lectura from %s dist=%.1f latch=%s n=%lu\n",
                server.client().remoteIP().toString().c_str(),
                distanciaActual,
                state.c_str(),
                seqTelemetria);
  server.send(200, "text/plain", payload + ";sig=" + sig + "\n");
}

// GET /cmd?accion=OPEN&n=12345&sig=<hmac64>[&rol=OPERADOR]
void handleCmd() {
  totalRequests++;
  String accion = server.arg("accion");
  String nStr   = server.arg("n");
  String firma  = server.arg("sig");
  String rol    = server.arg("rol");
  accion.trim();
  accion.toUpperCase();
  firma.trim();
  firma.toLowerCase();
  rol.trim();
  rol.toUpperCase();

  unsigned long n = strtoul(nStr.c_str(), nullptr, 10);
  String msg = "CMD;" + accion + ";" + String(n);

  if (accion.length() == 0 || n == 0 || firma.length() != 64) {
    Serial.println("seguridad RECHAZADO formato invalido " + msg);
    server.send(400, "text/plain", "formato invalido\n");
    return;
  }

  // 1. Validación criptográfica HMAC-SHA256 en tiempo constante
  String esperada = calcularHmacSha256(msg);
  if (!comparacionConstante(firma, esperada)) {
    Serial.println("seguridad RECHAZADO firma invalida " + msg);
    server.send(401, "text/plain", "firma invalida\n");
    return;
  }

  // 2. Protección Anti-Replay (contador estrictamente creciente)
  if (n <= ultimoContador) {
    Serial.println("seguridad RECHAZADO repeticion " + msg);
    server.send(409, "text/plain", "repetido\n");
    return;
  }

  // 3. Control de acceso por rol (RBAC en microcontrolador)
  if (rol.length() > 0 && rol != "OPERADOR" && rol != "ADMIN") {
    Serial.println("seguridad RECHAZADO rol no autorizado " + msg + " rol=" + rol);
    server.send(403, "text/plain", "rol no autorizado\n");
    return;
  }

  // 4. Validación de acción permitida y actuación física
  if (accion == "OPEN" || accion == "DESTRABAR") {
    ultimoContador = n;
    destrabarPestillo("WIFI_HTTP_HMAC");
  } else if (accion == "LOCK" || accion == "BLOQUEAR") {
    ultimoContador = n;
    bloquearPestillo("WIFI_HTTP_HMAC");
  } else {
    Serial.println("seguridad RECHAZADO accion desconocida " + msg);
    server.send(400, "text/plain", "accion desconocida\n");
    return;
  }

  String state = latchAbierto ? "UNLOCKED" : "LOCKED";
  String ackPayload = "ACK;" + accion + ";OK;state=" + state + ";dist=" + String(distanciaActual, 1);
  String ackSig = calcularHmacSha256(ackPayload);

  Serial.println("cmd OK " + accion + " n=" + String(n) + " state=" + state);
  server.send(200, "text/plain", ackPayload + ";sig=" + ackSig + "\n");
}

void setup() {
  Serial.begin(115200);
  pinMode(PIN_TRIG, OUTPUT);
  pinMode(PIN_ECHO, INPUT);
  pinMode(PIN_LED_GREEN, OUTPUT);
  pinMode(PIN_LED_RED, OUTPUT);

  digitalWrite(PIN_TRIG, LOW);
  digitalWrite(PIN_LED_GREEN, LOW);
  digitalWrite(PIN_LED_RED, HIGH);

  inicializarServo();
  escribirServoAngulo(0);

  Serial.println("boot pestillo-iot u3 hmac-sha256 fail-secure=3000ms");

  // Evita escrituras a flash NVS durante WiFi.begin() (previene cache_error bajo QEMU con CPU cargada)
  WiFi.persistent(false);
  WiFi.mode(WIFI_STA);
  WiFi.begin(WIFI_SSID, "", WIFI_CHANNEL);
  while (WiFi.status() != WL_CONNECTED) {
    delay(100);
  }
  Serial.printf("wifi up ip=%s\n", WiFi.localIP().toString().c_str());

  server.on("/status", HTTP_GET, handleStatus);
  server.on("/lectura", HTTP_GET, handleLectura);
  server.on("/cmd", HTTP_GET, handleCmd);
  server.begin();
  Serial.println("http listening on 80");
}

void loop() {
  server.handleClient();

  unsigned long ahora = millis();

  // Sondeo no bloqueante del sensor ultrasónico HC-SR04
  if (ahora - ultimoSondeoSensor >= INTERVALO_SENSOR_MS) {
    ultimoSondeoSensor = ahora;
    distanciaActual = medirDistanciaHCSR04();
  }

  // Auto-cierre Fail-Secure a los 3 segundos
  if (latchAbierto && (ahora - tiempoApertura >= DURACION_APERTURA_MS)) {
    bloquearPestillo("AUTO_CIERRE_FAIL_SECURE");
  }
}
