# Smart Latch IoT (Pestillo Inteligente)

![Platform](https://img.shields.io/badge/Android-Kotlin%20%2F%20Jetpack%20Compose-3DDC84?style=flat-square&logo=android&logoColor=white)
![Hardware](https://img.shields.io/badge/MCU-ESP32%20DevKit%20v4-E7352C?style=flat-square&logo=espressif&logoColor=white)
![Security](https://img.shields.io/badge/Security-HMAC--SHA256%20%7C%20AES--256--GCM-00C853?style=flat-square)
![Cloud](https://img.shields.io/badge/Cloud-Firebase%20Auth%20%26%20Firestore-FFCA28?style=flat-square&logo=firebase&logoColor=black)
![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)

Distributed Fail-Secure IoT perimeter access-control system combining **ESP32 microcontrollers** (HC-SR04 ultrasonic proximity sensor + SG90 servo actuator) with a **native Android app built in Kotlin / Jetpack Compose**, end-to-end cryptographic protection (**HMAC-SHA256** with anti-replay counters, **AES-256-GCM**, and **RBAC**), real-time audit logging in **Cloud Firestore**, and automated RF/protocol verification in **Hertzbench** (ESP32 QEMU + Android Emulator).

> **Live Wireless Verification Demo (Hertzbench ESP32 + Android):** https://youtu.be/5PC7-aBsHIA

---

## System Architecture

Unlike conventional smart locks that bundle the exterior reader and mechanical actuator inside a single vulnerable enclosure, this architecture decouples sensing, physical actuation, and administrative control:

- **ESP32 Firmware (`firmware/`, `hardware_dual_esp32/`, `hardware_single_esp32/`):**
  - Ultrasonic proximity detection (**HC-SR04**, `< 8 cm` Request-to-Exit threshold) and mechanical bolt actuation (**SG90**, `0° LOCKED` / `90° UNLOCKED` with automatic 3-second *Fail-Secure* relocking).
  - Embedded HTTP server enforcing **constant-time HMAC-SHA256** verification, monotonic **anti-replay** counters (`HTTP 409`), and on-device **RBAC** (`HTTP 403` for `OBSERVADOR`).
  - Supports both **Single-ESP32** (with Wokwi simulation) and **Dual-ESP32 over ESP-NOW** (isolated exterior sensor node + interior actuator node).
- **Native Android Application (`app/`):**
  - Built with **Kotlin 2.0+** and **Jetpack Compose (Material 3)** using reactive `StateFlow` (`minSdk 26`, `targetSdk 35`).
  - Dual operating modes: **Control Panel (Operator / Observer)** and **IoT Node Simulator**.
  - Supported transports: **Signed Wi-Fi HTTP (HMAC-SHA256)**, **Wi-Fi TCP (`:5050`)**, and **Classic Bluetooth RFCOMM/SPP** with **AES-256-GCM** encryption (PBKDF2-HMAC-SHA256 key derivation).
  - Fail-closed **Firebase Authentication**, real-time audit trail in **Cloud Firestore** (`/accesos_log`), and high-priority local alerts (`alertas_pestillo`).
- **Simulation & Automated QA (`virtual_esp32_gateway.py`, `eva6-anrique.yaml`, `tests/`):**
  - Python virtual gateway for host-side testing without physical boards.
  - Reproducible **Hertzbench** wireless testbed (ESP32 QEMU + Android Emulator) passing **10/10 assertions** (`0.0%` packet loss, `0.30 ms` p50 latency).

---

## Interface & Hardware Preview

![Android UI Screen Flow](docs/mockup.svg)

<details>
<summary>View system flowchart and physical prototype</summary>

![System Flowchart](docs/assets/diagrama_flujo_pestillo.png)

![ESP32 Physical Prototype](docs/assets/pestillo_prototipo_fisico.jpg)

</details>

---

## Protocol & Security Model (ISO/IEC 27400 · IEC 62443)

| ESP32 Endpoint (`:80`) | Parameters | Response |
| :--- | :--- | :--- |
| `GET /status` | — | `200`: `pestillo-iot state=<LOCKED\|UNLOCKED> dist=<cm> uptime_ms=<ms> requests=<n> sig=<hmac64>` |
| `GET /lectura` | — | `200`: `LECTURA;dist=<cm>;latch=<LOCKED\|UNLOCKED>;uptime_ms=<ms>;n=<seq>;sig=<hmac64>` |
| `GET /cmd` | `?accion=<OPEN\|LOCK>&n=<seq>&sig=<hmac64>&rol=<OPERADOR\|ADMIN\|OBSERVADOR>` | `200 ACK` · `401` invalid signature · `409` replay · `403` unauthorized role · `400` malformed |

**Implemented Controls:**
- **Bidirectional Integrity:** Commands (`CMD;<ACTION>;<COUNTER>`) and responses are signed with `HMAC-SHA256` and verified in constant time (`comparacionConstante` on ESP32 / `MessageDigest.isEqual` on Android).
- **Anti-Replay Protection:** Deterministic `HTTP 409` rejection for any sequence number `n <= lastCounter`.
- **Client & Edge RBAC:** `OPERADOR`/`ADMIN` can trigger lock/unlock commands; `OBSERVADOR` is restricted to read-only telemetry in the UI and rejected with `HTTP 403` on the microcontroller.
- **Fail-Secure OT State:** On link loss or 3-second timeout expiration, the actuator automatically reverts to `LOCKED (0°)`.
- **Android Hardening:** `allowBackup="false"`, global `cleartextTrafficPermitted="false"` (scoped local exception for the emulated node IP in `network_security_config.xml`), and zero credential leakage in serial logs.

---

## Repository Structure

```text
.
├── app/                     # Native Android app (Kotlin + Jetpack Compose + Firebase)
├── firmware/                # ESP32 Wi-Fi HTTP + HMAC-SHA256 + Anti-Replay firmware
├── hardware_dual_esp32/     # Dual-ESP32 ESP-NOW firmware & wiring guide
├── hardware_single_esp32/   # Single-ESP32 firmware & Wokwi schematic
├── docs/                    # UI mockups, SVG screens, wiring guides, and QA evidence
│   ├── assets/              # System flowchart, Wokwi diagram, and prototype photo
│   ├── evidencias/          # E2E and Hertzbench verification logs (10/10 PASS)
│   └── screens/             # Mobile UI flow SVGs
├── tests/                   # Python E2E integration test suite
├── virtual_esp32_gateway.py # Host-side TCP/AES-GCM ESP32 simulator
├── eva6-anrique.yaml        # Hertzbench wireless test scenario
├── run_eva6.sh              # Automated Hertzbench runner
└── LICENSE                  # MIT License
```

---

## Quick Start

### 1. Android Unit Tests & Debug APK Build
```bash
./gradlew testDebugUnitTest assembleDebug
```

### 2. Host-Side Virtual ESP32 Simulator (No Hardware Required)
```bash
# Start virtual gateway on TCP port 5050 with PIN 123456
python3 virtual_esp32_gateway.py 5050 123456
```
Interactive console commands: `dist <cm>`, `open`, `lock`, `status`.

### 3. Full Wireless Verification in Hertzbench (ESP32 QEMU + Android Emulator)
```bash
./run_eva6.sh
# Expected output: RESULT: PASS (10/10 assertions)
```

---

## Credits & License

Built by **GlitchPoint Studios Team**.  
Distributed under the **MIT License** — see [LICENSE](LICENSE) for details.
