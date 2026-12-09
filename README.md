# Pestillo Inteligente IoT

![Platform](https://img.shields.io/badge/Android-Kotlin%20%2F%20Jetpack%20Compose-3DDC84?style=flat-square&logo=android&logoColor=white)
![Hardware](https://img.shields.io/badge/MCU-ESP32%20DevKit%20v4-E7352C?style=flat-square&logo=espressif&logoColor=white)
![Security](https://img.shields.io/badge/Security-HMAC--SHA256%20%7C%20AES--256--GCM-00C853?style=flat-square)
![Cloud](https://img.shields.io/badge/Cloud-Firebase%20Auth%20%26%20Firestore-FFCA28?style=flat-square&logo=firebase&logoColor=black)
![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)

Sistema de control de acceso perimetral IoT de arquitectura distribuida que integra **microcontroladores ESP32** (sensor ultrasónico HC-SR04 + actuador servomotor SG90 en modo *Fail-Secure*) con una **aplicación móvil Android nativa en Kotlin / Jetpack Compose**, seguridad criptográfica de extremo a extremo (**HMAC-SHA256** con protección *anti-replay*, **AES-256-GCM** y **RBAC**), auditoría en tiempo real sobre **Cloud Firestore** y verificación automatizada en **Hertzbench** (ESP32 QEMU + Android Emulator).

> **Demo en vivo (Hertzbench ESP32 + Android):** https://youtu.be/5PC7-aBsHIA

---

## Arquitectura General

A diferencia de las cerraduras inteligentes convencionales que concentran el lector exterior y el actuador en un solo gabinete vulnerable al puenteo físico, este proyecto desacopla la capa de sensado, la actuación mecánica y el control administrativo:

- **Firmware ESP32 (`firmware/`, `hardware_dual_esp32/`, `hardware_single_esp32/`):**
  - Sensado de proximidad ultrasónico (**HC-SR04**, umbral < 8 cm) y accionamiento mecánico (**SG90**, `0° LOCKED` / `90° UNLOCKED` con auto-cierre *Fail-Secure* a los 3 s).
  - Servidor HTTP embebido con verificación **HMAC-SHA256 en tiempo constante**, contador monotónico **anti-replay** (`HTTP 409`) y control de roles **RBAC** en el propio nodo (`HTTP 403` para `OBSERVADOR`).
  - Variantes disponibles para despliegue **Single-ESP32** (con soporte Wokwi) y **Dual-ESP32 vía ESP-NOW** (nodo sensor exterior + nodo actuador interior).
- **Aplicación Móvil Android (`app/`):**
  - Desarrollada en **Kotlin 2.0+** y **Jetpack Compose (Material 3)** con `StateFlow` (`minSdk 26`, `targetSdk 35`).
  - Dos modos de operación: **Panel de Control (Operador / Observador)** y **Modo Nodo IoT**.
  - Enlaces soportados: **Wi-Fi HTTP firmado (HMAC-SHA256)**, **Wi-Fi TCP (`:5050`)** y **Bluetooth clásico RFCOMM/SPP** con cifrado **AES-256-GCM** (derivación PBKDF2-HMAC-SHA256).
  - Autenticación *Fail-Closed* mediante **Firebase Authentication**, auditoría en vivo en **Cloud Firestore** (`/accesos_log`) y notificaciones locales de alta prioridad (`alertas_pestillo`).
- **Simulación y QA (`virtual_esp32_gateway.py`, `eva6-anrique.yaml`, `tests/`):**
  - Gateway virtual en Python para pruebas sin hardware físico.
  - Escenario reproducible en **Hertzbench** (ESP32 QEMU + emulador Android) con **10/10 aserciones aprobadas** (`0.0%` pérdida de paquetes, latencia p50 `0.30 ms`).

---

## Flujo de Pantallas y Prototipo

![Mockup de Pantallas Android](docs/mockup.png)

<details>
<summary>Ver diagrama de flujo y prototipo físico</summary>

![Diagrama de Flujo del Sistema](docs/assets/diagrama_flujo_pestillo.png)

![Prototipo Físico ESP32](docs/assets/pestillo_prototipo_fisico.jpg)

</details>

---

## Protocolo y Seguridad (ISO/IEC 27400 · IEC 62443)

| Endpoint ESP32 (`:80`) | Parámetros | Respuesta |
| :--- | :--- | :--- |
| `GET /status` | — | `200`: `pestillo-iot state=<LOCKED\|UNLOCKED> dist=<cm> uptime_ms=<ms> requests=<n> sig=<hmac64>` |
| `GET /lectura` | — | `200`: `LECTURA;dist=<cm>;latch=<LOCKED\|UNLOCKED>;uptime_ms=<ms>;n=<seq>;sig=<hmac64>` |
| `GET /cmd` | `?accion=<OPEN\|LOCK>&n=<seq>&sig=<hmac64>&rol=<OPERADOR\|ADMIN\|OBSERVADOR>` | `200 ACK` · `401` firma inválida · `409` replay · `403` rol no autorizado · `400` formato inválido |

**Controles implementados:**
- **Integridad bidireccional:** comandos (`CMD;<ACCION>;<CONTADOR>`) y respuestas firmados con `HMAC-SHA256` verificados en tiempo constante (`comparacionConstante` en ESP32 / `MessageDigest.isEqual` en Kotlin).
- **Anti-Replay:** rechazo determinista (`HTTP 409`) ante cualquier secuencia `n <= ultimoContador`.
- **RBAC en cliente y nodo:** `OPERADOR`/`ADMIN` habilitados para comandar apertura/cierre; `OBSERVADOR` restringido a solo lectura en UI y rechazado con `HTTP 403` por el firmware.
- **Fail-Secure OT:** ante pérdida de enlace o vencimiento del temporizador de 3 s, el actuador retorna automáticamente a `LOCKED (0°)`.
- **Hardening Android:** `allowBackup="false"`, `cleartextTrafficPermitted="false"` global (excepción acotada a la IP local del nodo emulado en `network_security_config.xml`) y cero credenciales en logs seriales.

---

## Estructura del Repositorio

```text
.
├── app/                     # Aplicación Android nativa (Kotlin + Jetpack Compose + Firebase)
├── firmware/                # Firmware ESP32 Wi-Fi HTTP + HMAC-SHA256 + Anti-Replay (Hertzbench)
├── hardware_dual_esp32/     # Firmware y guía para despliegue Dual-ESP32 vía ESP-NOW
├── hardware_single_esp32/   # Firmware y esquema Wokwi para despliegue Single-ESP32
├── docs/                    # Mockups, pantallas SVG, guías de conexión y evidencias de QA
│   ├── assets/              # Diagramas de flujo, Wokwi y foto del prototipo físico
│   ├── evidencias/          # Logs de pruebas E2E y corrida Hertzbench (10/10 PASS)
│   └── screens/             # Pantallas SVG del flujo móvil
├── tests/                   # Suite de pruebas E2E en Python (fases 0–5)
├── virtual_esp32_gateway.py # Simulador TCP/AES-GCM de nodo ESP32 en host
├── eva6-anrique.yaml        # Escenario de pruebas inalámbricas Hertzbench
├── run_eva6.sh              # Runner automatizado para Hertzbench
└── LICENSE                  # Licencia MIT
```

---

## Inicio Rápido

### 1. Pruebas Unitarias y Compilación Android
```bash
./gradlew testDebugUnitTest assembleDebug
```

### 2. Simulador Virtual ESP32 (sin hardware físico)
```bash
# Inicia el nodo virtual en el puerto TCP 5050 con PIN 123456
python3 virtual_esp32_gateway.py 5050 123456
```
Comandos interactivos disponibles: `dist <cm>`, `open`, `lock`, `status`.

### 3. Verificación Completa en Hertzbench (ESP32 QEMU + Android Emulator)
```bash
./run_eva6.sh
# Salida esperada: RESULT: PASS (10/10 aserciones)
```

---

## Autores y Licencia

Desarrollado por **Nicolás Anrique**, **Camilo Núñez** y **Diego Ibeas**.  
Distribuido bajo licencia **MIT** — ver [LICENSE](LICENSE) para más detalles.
