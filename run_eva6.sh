#!/usr/bin/env bash
# Ejecuta la verificación automatizada Unidad 3 / Evaluación 6 con Hertzbench
set -euo pipefail

REPO_DIR="$(cd "$(dirname "$0")" && pwd)"
HERTZBENCH_DIR="/home/bollua/homework/IoT/hertzbench/hertzbench"

export ANDROID_HOME="/home/bollua/Android/Sdk"
export PATH="/home/bollua/.local/opt/velxio-venv/bin:/home/bollua/.local/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
export QEMU_ESP32_LIB="/home/bollua/.local/opt/velxio-qemu/libqemu-xtensa.so"
export HERTZBENCH_PYTHON="/home/bollua/.local/opt/velxio-venv/bin/python"
export LD_LIBRARY_PATH="/home/bollua/.local/opt/libslirp/lib:${LD_LIBRARY_PATH:-}"

OUT_DIR="${1:-$REPO_DIR/out-eva6}"
mkdir -p "$OUT_DIR"

# Asegurar servidor adb activo antes de cargar snapshot del emulador (evita 'adb: device offline')
adb start-server >/dev/null 2>&1 || true

echo "[EVA6] Ejecutando escenario: $REPO_DIR/eva6-anrique.yaml"
echo "[EVA6] Evidencias en: $OUT_DIR"

cd "$HERTZBENCH_DIR"
# Reintento automático si Android Emulator 37.3.10 tropieza al restaurar wlan0 desde snapshot
for intento in 1 2; do
  rm -f "$OUT_DIR/serial-nodo.log" "$OUT_DIR/serial-phone.log"
  if deno task hertzbench run "$REPO_DIR/eva6-anrique.yaml" --out "$OUT_DIR"; then
    exit 0
  fi
  if [[ "$intento" -eq 1 ]]; then
    echo ""
    echo "[EVA6] Reintentando arranque limpio del enlace wlan0 del emulador (intento 2/2)..."
    adb kill-server >/dev/null 2>&1 || true
    sleep 2
    adb start-server >/dev/null 2>&1 || true
  fi
done
exit 1
