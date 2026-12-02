# Guía Práctica de Grabación de Video Corto — Evaluación 6 (Unidad 3 TI3042)

**Requisito oficial de `Guia-Unidad-3-App-ESP32.pdf` (Sección 4):**
> *"Evidencia: La salida de `hertzbench run` terminando en `RESULT: PASS`, y un video corto: un comando aceptado y uno adulterado rechazado."*

**Duración ideal:** 45 a 75 segundos (directo al grano, sin silencios largos).  
**Herramienta instalada en tu equipo (Hyprland/Wayland):** **OBS Studio** (`/home/bollua/.local/bin/obs`) usando fuente **Screen Capture (PipeWire)**.

---

## 1. Preparación Rápida en OBS Studio (1 minuto)

1. Abre OBS Studio desde terminal o lanzador:
   ```bash
   obs
   ```
2. En **Fuentes (Sources)** -> clic en `+` -> **Captura de pantalla (PipeWire)** -> selecciona tu monitor principal.
3. En **Ajustes -> Salida -> Grabación**:
   - Formato: `mp4` o `mkv` (si grabas en `mkv`, luego en OBS -> *Archivo -> Remuxear grabaciones* lo pasas a `.mp4` en 2 segundos).
   - Calidad: 1080p @ 30 FPS (liviano para subir a AAI/YouTube oculto/Drive).
4. **Truco para que el video sea corto y sin tiempos muertos:**
   - Como `./run_eva6.sh` dura ~95 segundos en tiempo real, tienes **dos formas** de grabarlo:
     - **Opción A (Recomendada — Rápida y 100% limpia, 60 segundos):** Muestras la terminal con el escenario `eva6-anrique.yaml` + ejecutas `./run_eva6.sh` (puedes acelerar x2 los 60 segundos de espera de los 90s de simulación con `ffmpeg` después, o mostrar en vivo el resultado `RESULT: PASS` y luego `cat out-eva6/serial-nodo.log` y `cat out-eva6/serial-phone.log`).
     - **Opción B (En vivo sin editar, ~1 min 45 s):** Ejecutas `./run_eva6.sh` mientras narras brevemente qué hace cada pieza (firmware HMAC, app Android, anti-replay) hasta que aparezca `RESULT: PASS`, y cierras mostrando las líneas exactas de `200 ACK` y `401 firma invalida`.

---

## 2. Guión Exacto (Qué Mostrar y Qué Decir)

### Opción Principal (Recomendada): Dashboard Multi-Panel en Kitty + tmux

Se incluyó un lanzador automatizado (`demo_video_eva6.sh` + `demo_hud_live.py`) que abre **Kitty** con **4 paneles de tmux en tiempo real**:
- **Arriba-Izquierda:** Orquestador Hertzbench corriendo `./run_eva6.sh` hasta `RESULT: PASS` (10/10).
- **Abajo-Izquierda:** HUD visual en vivo del actuador (`LOCKED 0°` ➔ `UNLOCKED 90°` ➔ `AUTO_CIERRE_FAIL_SECURE`), distancia HC-SR04 y contadores de ataques bloqueados (`401` / `409` / `403`).
- **Arriba-Derecha:** Monitor Serial del ESP32 coloreado en tiempo real (`serial-nodo.log`).
- **Abajo-Derecha:** Logcat `HZB` de la App Android coloreado en tiempo real (`serial-phone.log`).

```bash
cd /home/bollua/homework/IoT/PestilloInteligente-INACAP
./demo_video_eva6.sh
```

**Bonus con vista gráfica web de Hertzbench (mapa interactivo de nodos, RSSI/SNR y timeline de paquetes):**
```bash
./demo_video_eva6.sh --view
```

---

### Alternativa Manual por Terminal Única

Abre una terminal en `/home/bollua/homework/IoT/PestilloInteligente-INACAP` con letra legible (`Ctrl + +`).

### Bloque 1 (0:00 – 0:15) — Contexto y Escenario
Muestra el archivo del escenario:
```bash
cat eva6-anrique.yaml
```
**Qué decir (si grabas audio):**
> *"Hola profesor, aquí presento la Evaluación 6 del proyecto Pestillo Inteligente IoT. Este es el escenario `eva6-anrique.yaml` de Hertzbench, que conecta nuestro firmware ESP32 en QEMU (`192.168.4.11`) con la aplicación Android en el emulador `pixel8` (`192.168.4.12`) sobre Wi-Fi canal 5."*

### Bloque 2 (0:15 – 0:45) — Ejecución de Hertzbench y `RESULT: PASS`
Ejecuta:
```bash
./run_eva6.sh
```
*(Si grabas sin cortar, mientras corre puedes mencionar que el firmware implementa HMAC-SHA256 con `mbedtls` en tiempo constante, contador anti-replay y auto-cierre Fail-Secure a 3 segundos, y que la app usa `EnlaceHttp.kt` sobre `TRANSPORT_WIFI` logueando bajo el tag `HZB`).*

Al terminar, señala en pantalla:
- `0.0%` de pérdida de paquetes (`nodo->phone` y `phone->nodo`).
- Las **10 aserciones en `PASS`**.
- La línea final **`RESULT: PASS`**.

### Bloque 3 (0:45 – 1:05) — Evidencia Exacta: Comando Aceptado vs. Adulterado Rechazado
Ejecuta este comando en la misma terminal para resaltar únicamente las líneas clave (aceptado `200`, adulterado `401`, replay `409`, RBAC `403` y cero fugas de clave):
```bash
echo "=== MONITOR SERIAL ESP32 ==="
grep -E "http listening|cmd OK|actuador|seguridad RECHAZADO|/lectura" out-eva6/serial-nodo.log | head -n 15

echo "=== LOGCAT APP ANDROID (HZB) ==="
grep -E "status ->|lectura ->|cmd OPEN|cmd_tampered|cmd_replay|cmd LOCK" out-eva6/serial-phone.log | head -n 12
```
**Qué señalar con el cursor antes de cortar:**
1. **Comando aceptado:**
   - ESP32: `actuador UNLOCKED servo=90 led_green=HIGH` y `cmd OK OPEN`
   - App: `cmd OPEN -> 200 ACK;OPEN;OK;state=UNLOCKED...`
   - Lectura bidireccional `/lectura`: `sigOk=true` (respuesta firmada por el ESP32).
2. **Comando adulterado rechazado:**
   - ESP32: `seguridad RECHAZADO firma invalida CMD;OPEN;...`
   - App: `cmd_tampered OPEN -> 401 firma invalida`
3. **Bonus de seguridad (ISO 27000):**
   - Ataque de repetición rechazado con `409 repetido`.
   - Rol `OBSERVADOR` rechazado con `403 rol no autorizado`.
   - Auto-cierre `AUTO_CIERRE_FAIL_SECURE` a los 3 segundos y **cero claves impresas** en Serial.

---

## 3. Comando Opcional de Compresión Rápida (`ffmpeg`)

Si el archivo `.mp4`/`.mkv` queda pesado para subir al portal AAI de INACAP, comprímelo sin perder nitidez de texto con:
```bash
ffmpeg -i video_original.mkv -c:v libx264 -crf 24 -preset fast -c:a aac -b:a 128k video_eva6_pestillo_iot.mp4
```
