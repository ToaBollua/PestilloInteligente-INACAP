# Pestillo Inteligente IoT Distribuido — ESP32, Android & Hertzbench (TI3042)

**Asignatura:** Aplicaciones Móviles para IoT (TI3042) — INACAP  
**Evaluaciones cubiertas:** Unidad 1 (Hardware ESP32), Unidad 2 (App Android + RBAC + Cloud Firestore) y **Unidad 3 — Evaluaciones 5 y 6 (Integración Segura App ↔ ESP32 vía Wi-Fi HTTP + HMAC-SHA256 en Hertzbench)**  
**Integrantes:** Nicolás Anrique, Camilo Núñez, Diego Ibeas  
**Profesor:** Patricio Durán  
**Fecha:** Diciembre de 2026  
**Versión:** 2.0.0-U3-VERIFIED  

---

## 1. Declaración de la Problemática y Solución

### 1.1 Problemática
En los accesos perimetrales residenciales e institucionales, los sistemas de cerraduras convencionales concentran el panel de lectura exterior y el actuador mecánico en un único gabinete cableado, permitiendo que un atacante fuerce la apertura puenteando las líneas eléctricas expuestas. Además, los residentes y encargados de seguridad carecen de visibilidad en tiempo real sobre el estado del cerrojo (abierto/cerrado) y no reciben alertas inmediatas ante eventos de apertura no autorizada o proximidad física prolongada, requiriendo desplazamiento físico hasta el punto de acceso para verificar o destrabar la puerta.

### 1.2 Solución Desarrollada
Se implementa una aplicación móvil Android nativa en **Kotlin** con **Jetpack Compose (Material 3)** que opera en dos modos:
1. **Modo Nodo IoT (Cerradura / Gateway Periférico):** Simula el sensor de proximidad ultrasónico exterior (< 8 cm, Request-to-Exit) y controla el servomotor de tracción pasante (0° Bloqueado / 90° Abierto por 3 segundos), aplicando conmutación forzada a estado seguro (*Fail-Secure*) ante pérdida de enlace.
2. **Modo Panel de Control (Operador de Acceso):** Panel administrativo con autenticación de usuarios y roles RBAC (Operador / Observador), monitoreo de estado en tiempo real, comando de apertura remota cifrada, persistencia de eventos en la nube (**Firebase Authentication** + **Cloud Firestore**) y notificaciones locales inmediatas de alta prioridad (`alertas_pestillo`).

---

## 2. Declaración Técnica Obligatoria (7 Casillas)

| Dimensión | Decisión Técnica | Justificación Técnica |
| :--- | :--- | :--- |
| **1. Lenguaje e IDE** | **Kotlin 2.0+** en **Android Studio (Koala/Ladybug)**, Gradle Kotlin DSL (`build.gradle.kts`), `minSdk 26`, `targetSdk 35`. | Estándar oficial de Google. `minSdk 26` garantiza canales de notificación nativos y criptografía `javax.crypto` sin wrappers heredados. |
| **2. Interfaz de Usuario** | **Jetpack Compose + Material 3**. Arquitectura desacoplada en funciones `@Composable` con `StateFlow` reactivo. | Interfaz declarativa moderna, reactiva a cambios de telemetría sin recreación de vistas y con transiciones fluidas. |
| **3. Conexión y Protocolo** | **Bluetooth clásico RFCOMM (SPP)** (UUID `7f3c2a10-5b8e-4d21-9c6f-2e8a4b1d9f03`) y **Wi-Fi TCP (Puerto 5050)**. Protocolo estructurado: `TIPO;CLAVE;VALOR`. | Alcance local perimetral < 10m sin dependencia de infraestructura LAN; canal autenticado y cifrado a nivel de transporte. |
| **4. Login y Datos** | **Firebase Authentication** + **Cloud Firestore** (`/usuarios` para RBAC y `/accesos_log` para auditoría en tiempo real). | Sesiones gestionadas con tokens JWT bajo TLS 1.3, roles de acceso y sincronización multi-dispositivo en caliente. |
| **5. Notificaciones** | Locales mediante **`NotificationCompat`**, canal de alta prioridad `alertas_pestillo` con permiso `POST_NOTIFICATIONS` (Android 13+). | Alertas instantáneas en barra de estado ante apertura de pestillo, disparo de sensor ultrasónico o desconexión crítica. |
| **6. Seguridad e Industria OT** | **Cifrado AES-256-GCM** con derivación **PBKDF2-HMAC-SHA256** desde código PIN de 6 dígitos. Roles **Operador** vs **Observador**. Permisos mínimos, `allowBackup="false"`, `usesCleartextTraffic="false"`. **Estado seguro OT:** retorno a `LOCKED (0°)`. | Cumplimiento estricto de **ISO/IEC 27400:2022** (privacidad, integridad y autenticidad) e **IEC 62443** (diseño *Fail-Secure* por defecto). |
| **7. Placas Evaluación 1** | **ESP32 DevKit v4** (Nodo Sensor HC-SR04 + Nodo Actuador SG90 con ESP-NOW) y arnés host virtual (`virtual_esp32_gateway.py`) en puerto TCP 5050. | Valida interoperabilidad directa entre la app Android y el hardware embebido original de la Evaluación 1. |

---

## 3. Mockup del Flujo de Pantallas

![Mockup de Pantallas](docs/mockup.png)

### Flujo de Navegación:
```
[PantallaLogin] ──(Auth Exitosa)──> [PantallaConexion]
                                          │
                   ┌──────────────────────┴──────────────────────┐
                   ▼                                             ▼
          [PantallaNodo]                                  [PantallaPanel]
   (Simulador Sensor / Servo)                                    │
                                                                 ▼
                                                        [PantallaHistorial]
                                                      (Auditoría Firestore)
```

---

## 4. Matriz de Pruebas Superadas (P1 a P14 & PL1 a PL7)

### 4.1 Pruebas de Software (App Android)

| ID | Caso de Prueba | Resultado Obtenido | Estado |
| :--- | :--- | :--- | :---: |
| **P1** | **Conexión Inalámbrica** | Enlace RFCOMM / TCP 5050 establecido en < 2.1s con estado "Conectado". | **APROBADA** |
| **P2** | **Monitoreo de Sensor** | Lecturas de distancia ultrasónica transmitidas cada 100ms y reflejadas en panel. | **APROBADA** |
| **P3** | **Notificación de Alerta** | Canal `alertas_pestillo` dispara notificación emergente con sonido/vibración. | **APROBADA** |
| **P4** | **Control Remoto** | Comando `CMD;latch;OPEN` retrae pasador a 90° durante 3s y devuelve `ACK;latch;OPEN`. | **APROBADA** |
| **P5** | **Aislamiento Criptográfico** | Códigos PIN distintos generan error de autenticación GCM y descartan tramas. | **APROBADA** |
| **P6** | **Failsafe OT por Desconexión** | Pérdida de socket commuta inmediatamente el cerrojo a `0° BLOQUEADO`. | **APROBADA** |
| **P7** | **Denegación de Permiso** | App gestiona la ausencia de permisos sin provocar crashes (*Graceful Degradation*). | **APROBADA** |
| **P8** | **Registro y Roles RBAC** | Perfiles almacenados en Firestore asignando privilegios según rol (Operador / Observador). | **APROBADA** |
| **P9** | **Bloqueo Anti-Fuerza Bruta** | Validación segura de credenciales gestionada por Firebase Identity Platform. | **APROBADA** |
| **P10** | **Validación de Credenciales** | Contraseñas menores a 6 caracteres rechazadas inmediatamente en el cliente. | **APROBADA** |
| **P11** | **Mínimo Privilegio (Observador)** | Usuario Observador visualiza telemetría pero botón de apertura está deshabilitado. | **APROBADA** |
| **P12** | **Persistencia Cloud** | Colección `/accesos_log` registra eventos con timestamp, email, rol y distancia. | **APROBADA** |
| **P13** | **Persistencia de Sesión** | Sesión de usuario y estado persisten tras reinicio de actividad o cambio de orientación. | **APROBADA** |
| **P14** | **Auditoría de Criptografía** | Tráfico de red e inputs cifrados bajo TLS 1.3 y AES-256-GCM. | **APROBADA** |

---

## 5. Simulación de Hardware ESP32 en el Host

Para ejecutar y probar la integración completa sin requerir las placas físicas conectadas por USB, se incluye el arnés en Python `virtual_esp32_gateway.py`:

```bash
# Iniciar el simulador de hardware en el puerto 5050
python3 virtual_esp32_gateway.py 5050 123456
```

### Comandos de la Consola Interactiva:
- `dist <cm>` : Simula lectura del sensor HC-SR04 (ej: `dist 4.2` dispara apertura automática por proximidad).
- `open` : Fuerza evento de apertura manual en el actuador (90° por 3 segundos).
- `lock` : Fuerza bloqueo inmediato (0°).
- `status` : Consulta el ángulo del servomotor, distancia actual y clientes Android conectados.

---

## 6. Unidad 3 — Integración Segura App Android ↔ ESP32 en Hertzbench (Evaluaciones 5 y 6)

En la Unidad 3 se integró el firmware real del microcontrolador ESP32 (`firmware/firmware.ino`) con la aplicación Android nativa (`app/`, enlace `EnlaceHttp.kt`) sobre la red Wi-Fi simulada de **Hertzbench** (canal 5, SSID `Espressif`, ESP32 en QEMU `192.168.4.11` y emulador Android `pixel8` `192.168.4.12`).

### 6.1 Protocolo de Mensajes (Bidireccional)

| Endpoint ESP32 (`:80`) | Dirección | Formato / Parámetros | Respuesta |
| :--- | :--- | :--- | :--- |
| `GET /status` | App → ESP32 → App | Sin parámetros | `200`: `pestillo-iot state=<LOCKED\|UNLOCKED> dist=<cm> uptime_ms=<ms> requests=<n> sig=<hmac64>` |
| `GET /lectura` | App → ESP32 → App | Sin parámetros (telemetría E5/E6) | `200`: `LECTURA;dist=<cm>;latch=<LOCKED\|UNLOCKED>;uptime_ms=<ms>;n=<seq>;sig=<hmac64>` |
| `GET /cmd` | App → ESP32 → App | `?accion=<OPEN\|LOCK>&n=<contador>&sig=<hmac64>&rol=<OPERADOR\|ADMIN\|OBSERVADOR>` | `200`: `ACK;<accion>;OK;state=<estado>;dist=<cm>;sig=<hmac64>` · `401`: firma inválida · `409`: repetido · `403`: rol no autorizado · `400`: formato inválido |

### 6.2 Esquema de Firma HMAC-SHA256, Integridad Bidireccional y Anti-Replay (ISO/IEC 27000)

1. **Firma de comandos salientes (App → ESP32):**
   - Mensaje canónico: `CMD;<ACCION>;<CONTADOR>`
   - Firma: `HMAC-SHA256(CLAVE, mensaje)` en 64 caracteres hexadecimales (`javax.crypto.Mac` en Kotlin; `mbedtls_md_hmac_*` en ESP32).
   - Verificación en el ESP32 mediante **comparación en tiempo constante** (`comparacionConstante`) para mitigar ataques de temporización.
2. **Protección Anti-Replay:**
   - El emisor utiliza un contador monotónico estrictamente creciente (`EnlaceHttp.siguienteContador()`).
   - El ESP32 mantiene `ultimoContador` y rechaza con `HTTP 409 (repetido)` cualquier trama con `n <= ultimoContador`.
3. **Integridad en respuestas (ESP32 → App):**
   - Todas las respuestas de `/status`, `/lectura` y `/cmd` incluyen su propia firma `;sig=<hmac64>` verificada por la app mediante `EnlaceHttp.verificarIntegridadRespuesta()` (`MessageDigest.isEqual`), asegurando integridad bidireccional.
4. **Monitor Serial Seguro y Protección de Credenciales:**
   - El firmware audita en Serial cada comando aceptado (`cmd OK ...`) y cada rechazo (`seguridad RECHAZADO firma invalida`, `repeticion`, `rol no autorizado`), **sin imprimir jamás la clave compartida** (verificado: 0 coincidencias en `serial-nodo.log` y `serial-phone.log`).
   - En Android se aplica `network_security_config.xml` manteniendo `cleartextTrafficPermitted="false"` globalmente y autorizando HTTP local exclusivamente hacia la IP del nodo emulado (`192.168.4.11`), además de `allowBackup="false"`, Firebase Auth Fail-Closed y RBAC.

### 6.3 Control de Acceso Basado en Roles (RBAC)

| Rol | Autenticación | Lectura `/status` y `/lectura` | Comandos `/cmd` (`OPEN` / `LOCK`) | Comportamiento en UI y Firmware |
| :--- | :--- | :---: | :---: | :--- |
| `OPERADOR` / `ADMIN` | Firebase Auth (Fail-Closed) | Permitido | Permitido | Botones de apertura/bloqueo habilitados; ESP32 valida firma, contador y rol. |
| `OBSERVADOR` | Firebase Auth (Fail-Closed) | Permitido (solo lectura) | **Denegado** | Botones deshabilitados por RBAC en UI; además, si llega `rol=OBSERVADOR` al ESP32, rechaza con `HTTP 403`. |

### 6.4 Tabla de Pruebas Ejecutadas en Hertzbench (`eva6-anrique.yaml` — `RESULT: PASS`)

- **Video Demostrativo Oficial (Evaluación 6):** https://youtu.be/5PC7-aBsHIA
- **Evidencia de Corrida Completa:** `docs/evidencias/eva6_hertzbench_pass.txt` (90 s / 30 s, **0.0% pérdida**, latencia p50 `0.30 ms`, RSSI `-48.5 dBm`, SNR `42.5 dB`):

| # | Prueba / Aserción | Resultado Observado | Tiempo | Estado |
| :-: | :--- | :--- | :---: | :---: |
| 1 | Arranque Wi-Fi y WebServer ESP32 | `wifi up ip=192.168.4.11` · `http listening on 80` | `9.12 s` | **PASS** |
| 2 | Diagnóstico inicial firmado (`GET /status`) | App recibe `200`, `sigOk=true`, `state=LOCKED`, `dist=42.5` | `14.46 s` | **PASS** |
| 3 | Telemetría inalámbrica (`GET /lectura` — E5/E6) | ESP32 responde `LECTURA;dist=42.5;latch=LOCKED;...;sig=...` (`sigOk=true`) | `15.87 s` | **PASS** |
| 4 | Comando autenticado `OPEN` (Operador) | ESP32 acciona servo a 90° + LED verde (`cmd OK OPEN`), App recibe `200 ACK;OPEN;OK` | `17.93 s` | **PASS** |
| 5 | Confirmación de cambio en actuador (`/lectura`) | App lee `latch=UNLOCKED`, `dist=12.0`, `sigOk=true` | `19.68 s` | **PASS** |
| 6 | Comando con firma HMAC adulterada | ESP32 rechaza `seguridad RECHAZADO firma invalida`; App recibe `401 firma invalida` | `20.31 s` | **PASS** |
| 7 | Auto-cierre Fail-Secure (3000 ms) | ESP32 retorna servo a 0° + LED rojo (`AUTO_CIERRE_FAIL_SECURE`) | `20.86 s` | **PASS** |
| 8 | Ataque de repetición (Replay con contador previo) | ESP32 rechaza `seguridad RECHAZADO repeticion`; App recibe `409 repetido` | `20.96 s` | **PASS** |
| 9 | Comando con rol `OBSERVADOR` (RBAC en nodo) | ESP32 rechaza `seguridad RECHAZADO rol no autorizado`; App recibe `403` | `21.64 s` | **PASS** |
| 10 | Comando autenticado `LOCK` + Estabilidad enlace | `200 ACK;LOCK;OK` + 0.0% pérdida de paquetes (`loss_pct < 10%`) durante 90 s | `22.31 s` | **PASS** |

### 6.5 Reproducción Local

```bash
# 1. Ejecutar pruebas unitarias (Cripto, Protocolo, RBAC y EnlaceHttp) y compilar APK debug
./gradlew testDebugUnitTest assembleDebug

# 2. Ejecutar escenario completo en Hertzbench (ESP32 QEMU + Android pixel8)
./run_eva6.sh
# Salida esperada: RESULT: PASS (10/10 aserciones)
```

---

## 7. Declaración de Uso de Inteligencia Artificial

*El desarrollo de este proyecto fue apoyado mediante herramientas de Inteligencia Artificial (Antigravity AI / DeepMind) siguiendo estrictamente el método de 9 etapas de la asignatura TI3042: formulación de problemática, solución, priorización MoSCoW, declaración técnica de 7 casillas, generación del documento PLAN_MVP.md, implementación incremental por fases, pruebas cruzadas y verificación de seguridad ISO/IEC 27400.*
