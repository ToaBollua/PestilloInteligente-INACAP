#!/usr/bin/env bash
# =============================================================================
# Dashboard Multi-Panel 2x2 (Kitty + tmux) para Video Demostrativo Evaluación 6
# Usa imagen firmware.bin precompilada si está actualizada para arrancar en ~15s
# sin perder 2 minutos recompilando Arduino mientras OBS graba.
# =============================================================================
set -euo pipefail

REPO_DIR="$(cd "$(dirname "$0")" && pwd)"
OUT_DIR="$REPO_DIR/out-eva6"
SESSION="eva6_demo"
MODE="run"
INSIDE=0

for arg in "$@"; do
  case "$arg" in
    --view)   MODE="view" ;;
    --inside) INSIDE=1 ;;
  esac
done

if [[ "$INSIDE" -eq 0 && "${TERM:-}" != "xterm-kitty" ]]; then
  EXTRA=""
  [[ "$MODE" == "view" ]] && EXTRA="--view"
  exec kitty --title "PESTILLO IOT · DEMO EVA6 (HERTZBENCH)" \
    -o font_size=10 \
    -o window_padding_width=5 \
    bash -lc "'$REPO_DIR/demo_video_eva6.sh' --inside $EXTRA"
fi

mkdir -p "$OUT_DIR"
rm -f "$OUT_DIR/serial-nodo.log" "$OUT_DIR/serial-phone.log"

tmux kill-session -t "$SESSION" 2>/dev/null || true

# Si existe el binario precompilado reciente de firmware.ino, usar escenario instantáneo
YAML_TO_RUN="$REPO_DIR/eva6-anrique.yaml"
PREBUILT_BIN="$OUT_DIR/firmware_prebuilt.bin"
if [[ -f "$PREBUILT_BIN" && "$PREBUILT_BIN" -nt "$REPO_DIR/firmware/firmware.ino" ]]; then
  sed -e "s|firmware: ./firmware|firmware: $PREBUILT_BIN|" \
      -e "s|apk: ./app/|apk: $REPO_DIR/app/|" \
      "$REPO_DIR/eva6-anrique.yaml" > "$OUT_DIR/eva6-fast.yaml"
  YAML_TO_RUN="$OUT_DIR/eva6-fast.yaml"
fi

ENV_EXPORT="export ANDROID_HOME=/home/bollua/Android/Sdk; \
  export PATH=/home/bollua/.local/opt/velxio-venv/bin:/home/bollua/.local/bin:\$ANDROID_HOME/emulator:\$ANDROID_HOME/platform-tools:\$PATH; \
  export QEMU_ESP32_LIB=/home/bollua/.local/opt/velxio-qemu/libqemu-xtensa.so; \
  export HERTZBENCH_PYTHON=/home/bollua/.local/opt/velxio-venv/bin/python; \
  export LD_LIBRARY_PATH=/home/bollua/.local/opt/libslirp/lib:\${LD_LIBRARY_PATH:-}; \
  adb start-server >/dev/null 2>&1 || true"

if [[ "$MODE" == "view" ]]; then
  # Abrir ventana limpia de Vivaldi (modo app) en cuanto Hertzbench View levante el puerto 7480
  (
    for _ in $(seq 1 60); do
      if curl -fsS http://127.0.0.1:7480/ >/dev/null 2>&1; then
        WAYLAND_DISPLAY="${WAYLAND_DISPLAY:-wayland-1}" \
        XDG_RUNTIME_DIR="${XDG_RUNTIME_DIR:-/run/user/1000}" \
          vivaldi-stable --app="http://127.0.0.1:7480/" >/dev/null 2>&1 &
        break
      fi
      sleep 0.5
    done
  ) &

  RUN_CMD="$ENV_EXPORT; cd /home/bollua/homework/IoT/hertzbench/hertzbench; \
    echo '[EVA6 VIEW] Iniciando visualizador web en http://127.0.0.1:7480/ (Ctrl-C para cerrar al terminar)...'; \
    deno task hertzbench view '$YAML_TO_RUN' --port 7480 --no-open --out '$OUT_DIR'; \
    echo ''; echo '[FIN] Presiona ENTER para cerrar...'; read"
else
  RUN_CMD="$ENV_EXPORT; cd /home/bollua/homework/IoT/hertzbench/hertzbench; \
    echo '[EVA6] Escenario: eva6-anrique.yaml (firmware ESP32 verificado + Android pixel8)'; \
    deno task hertzbench run '$YAML_TO_RUN' --out '$OUT_DIR'; \
    echo ''; echo '[FIN] Corrida completada. Presiona ENTER para salir...'; read"
fi

# Crear los 4 cuadrantes 2x2 usando IDs de panel explícitos (nunca se desordenan)
P_TL=$(tmux new-session -d -P -F "#{pane_id}" -s "$SESSION" -n "EVA6-HERTZBENCH" "$RUN_CMD")

tmux set-option -t "$SESSION" status-style "bg=#0D111A,fg=#00E676"
tmux set-option -t "$SESSION" status-left "#[bold] PESTILLO IOT · TI3042 EVA6 "
tmux set-option -t "$SESSION" status-right " HMAC-SHA256 | ISO 27000 | %H:%M:%S "
tmux set-option -t "$SESSION" pane-border-style "fg=#334155"
tmux set-option -t "$SESSION" pane-active-border-style "fg=#00E676"

# Derecha arriba: Monitor Serial ESP32
P_TR=$(tmux split-window -h -P -F "#{pane_id}" -t "$P_TL" \
  "python3 '$REPO_DIR/demo_hud_live.py' --mode color --file '$OUT_DIR/serial-nodo.log' --title 'MONITOR SERIAL ESP32 (192.168.4.11 · QEMU)'")

# Izquierda abajo: HUD Visual en tiempo real
P_BL=$(tmux split-window -v -P -F "#{pane_id}" -t "$P_TL" -p 46 \
  "python3 '$REPO_DIR/demo_hud_live.py' --mode hud --nodo '$OUT_DIR/serial-nodo.log' --phone '$OUT_DIR/serial-phone.log'")

# Derecha abajo: Logcat HZB App Android
P_BR=$(tmux split-window -v -P -F "#{pane_id}" -t "$P_TR" -p 48 \
  "python3 '$REPO_DIR/demo_hud_live.py' --mode color --file '$OUT_DIR/serial-phone.log' --title 'APP ANDROID LOGCAT TAG HZB (192.168.4.12 · pixel8)'")

tmux select-pane -t "$P_TL"
exec tmux attach-session -t "$SESSION"
