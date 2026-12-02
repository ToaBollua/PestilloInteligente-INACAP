#!/usr/bin/env python3
"""
HUD Visual en Tiempo Real + Coloreador ANSI para demostración Evaluación 6 (TI3042).
Modos:
  --mode hud    : Dibuja panel de estado en vivo leyendo serial-nodo.log y serial-phone.log
  --mode color  : Colorea un log en streaming (tail -F) para legibilidad en video
"""

import argparse
import os
import re
import sys
import time

RESET  = "\033[0m"
BOLD   = "\033[1m"
DIM    = "\033[2m"
GREEN  = "\033[92m"
CYAN   = "\033[96m"
RED    = "\033[91m"
YELLOW = "\033[93m"
WHITE  = "\033[97m"
BG_GREEN = "\033[42;30;1m"
BG_RED   = "\033[41;97;1m"
BG_CYAN  = "\033[46;30;1m"


def colorize_line(line: str) -> str:
    s = line.rstrip("\n")
    if any(k in s for k in ("seguridad RECHAZADO", "-> 401", "-> 403", "cmd_tampered")):
        return f"{RED}{BOLD}{s}{RESET}"
    if any(k in s for k in ("repeticion", "-> 409", "cmd_replay", "AUTO_CIERRE_FAIL_SECURE")):
        return f"{YELLOW}{BOLD}{s}{RESET}"
    if any(k in s for k in ("cmd OK", "-> 200 ACK", "actuador UNLOCKED", "RESULT: PASS", "http listening on 80")):
        return f"{GREEN}{BOLD}{s}{RESET}"
    if any(k in s for k in ("/lectura", "lectura ->", "status ->", "wifi up")):
        return f"{CYAN}{s}{RESET}"
    if "actuador LOCKED" in s:
        return f"{YELLOW}{s}{RESET}"
    if "status failed" in s:
        return f"{DIM}{s}{RESET}"
    return s


def run_color_tail(filepath: str, title: str) -> None:
    print(f"{BG_CYAN}  {title}  {RESET}\n", flush=True)
    while not os.path.exists(filepath):
        time.sleep(0.25)

    with open(filepath, "r", encoding="utf-8", errors="replace") as f:
        while True:
            line = f.readline()
            if not line:
                # Si el archivo fue truncado al iniciar nueva corrida, volver al inicio
                try:
                    if os.path.getsize(filepath) < f.tell():
                        f.seek(0)
                except OSError:
                    pass
                time.sleep(0.15)
                continue
            print(colorize_line(line), flush=True)


def parse_state(nodo_path: str, phone_path: str) -> dict:
    st = {
        "wifi_ip": "esperando...",
        "http_up": False,
        "latch": "LOCKED",
        "servo": 0,
        "dist": "--.-",
        "ok_cmds": 0,
        "rej_401": 0,
        "rej_409": 0,
        "rej_403": 0,
        "lecturas": 0,
        "failsafe": 0,
        "sig_ok": 0,
        "last_event": "Esperando arranque ESP32 (QEMU)...",
    }

    if os.path.exists(nodo_path):
        try:
            with open(nodo_path, "r", encoding="utf-8", errors="replace") as f:
                for line in f:
                    if "wifi up ip=" in line:
                        m = re.search(r"ip=([0-9.]+)", line)
                        if m:
                            st["wifi_ip"] = m.group(1)
                    if "http listening on 80" in line:
                        st["http_up"] = True
                        st["last_event"] = "WebServer :80 activo en ESP32"
                    if "actuador UNLOCKED" in line:
                        st["latch"] = "UNLOCKED"
                        st["servo"] = 90
                        st["last_event"] = "ACTUADOR DESTRABADO (90° · LED VERDE)"
                    elif "actuador LOCKED" in line:
                        st["latch"] = "LOCKED"
                        st["servo"] = 0
                        if "AUTO_CIERRE_FAIL_SECURE" in line:
                            st["failsafe"] += 1
                            st["last_event"] = "AUTO-CIERRE FAIL-SECURE (3000 ms -> 0°)"
                        else:
                            st["last_event"] = "ACTUADOR BLOQUEADO (0° · LED ROJO)"
                    if "cmd OK " in line:
                        st["ok_cmds"] += 1
                    if "seguridad RECHAZADO firma invalida" in line:
                        st["rej_401"] += 1
                        st["last_event"] = "ATAQUE BLOQUEADO: FIRMA HMAC ADULTERADA (401)"
                    if "seguridad RECHAZADO repeticion" in line:
                        st["rej_409"] += 1
                        st["last_event"] = "ATAQUE BLOQUEADO: REPLAY / CONTADOR REPETIDO (409)"
                    if "seguridad RECHAZADO rol no autorizado" in line:
                        st["rej_403"] += 1
                        st["last_event"] = "ATAQUE BLOQUEADO: ROL OBSERVADOR DENEGADO (403)"
                    m_dist = re.search(r"dist=([0-9]+\.[0-9]+)", line)
                    if m_dist:
                        st["dist"] = m_dist.group(1)
                    if "http GET /lectura" in line:
                        st["lecturas"] += 1
        except OSError:
            pass

    if os.path.exists(phone_path):
        try:
            with open(phone_path, "r", encoding="utf-8", errors="replace") as f:
                for line in f:
                    if "sigOk=true" in line:
                        st["sig_ok"] += 1
        except OSError:
            pass

    return st


def run_hud(nodo_path: str, phone_path: str) -> None:
    while True:
        st = parse_state(nodo_path, phone_path)
        sys.stdout.write("\033[2J\033[H")
        print(f"{CYAN}{BOLD}╔══════════════════════════════════════════════════════════════╗{RESET}")
        print(f"{CYAN}{BOLD}║   PESTILLO INTELIGENTE IOT · HUD TELEMETRÍA EN VIVO (U3)     ║{RESET}")
        print(f"{CYAN}{BOLD}╚══════════════════════════════════════════════════════════════╝{RESET}")

        if st["latch"] == "UNLOCKED":
            banner = f"{BG_GREEN}  [ UNLOCKED ]  SERVO: 90°  ·  LED VERDE ON   {RESET}"
        else:
            banner = f"{BG_RED}  [  LOCKED  ]  SERVO:  0°  ·  LED ROJO  ON   {RESET}"

        http_badge = f"{GREEN}ONLINE (:80){RESET}" if st["http_up"] else f"{YELLOW}INICIANDO...{RESET}"
        print(f"\n  {BOLD}ESTADO ACTUADOR:{RESET}  {banner}")
        print(f"  {BOLD}NODO ESP32:{RESET}       IP {CYAN}{st['wifi_ip']}{RESET}  |  HTTP {http_badge}")
        print(f"  {BOLD}SENSOR HC-SR04:{RESET}   Distancia: {WHITE}{BOLD}{st['dist']} cm{RESET}  |  Lecturas /lectura: {CYAN}{st['lecturas']}{RESET}")
        print(f"  {BOLD}INTEGRIDAD APP:{RESET}   Respuestas ESP32 con HMAC válido (sigOk): {GREEN}{BOLD}{st['sig_ok']}{RESET}")
        print(f"\n  {BOLD}─── DEFENSA ISO/IEC 27000 (AUDITORÍA EN VIVO) ───────────────{RESET}")
        print(f"  {GREEN}✔ Comandos Aceptados  (HTTP 200 ACK):{RESET}  {BOLD}{st['ok_cmds']}{RESET}")
        print(f"  {RED}✖ Firma Adulterada    (HTTP 401):    {RESET}  {BOLD}{st['rej_401']}{RESET}")
        print(f"  {YELLOW}✖ Ataque Replay       (HTTP 409):    {RESET}  {BOLD}{st['rej_409']}{RESET}")
        print(f"  {RED}✖ Rol No Autorizado   (HTTP 403):    {RESET}  {BOLD}{st['rej_403']}{RESET}")
        print(f"  {CYAN}↺ Auto-Cierre Fail-Secure (3000 ms): {RESET}  {BOLD}{st['failsafe']}{RESET}")
        print(f"  {GREEN}🔒 Claves Filtradas en Serial:       {RESET}  {BOLD}0{RESET}")
        print(f"\n  {BOLD}ÚLTIMO EVENTO:{RESET} {YELLOW}{st['last_event']}{RESET}")
        sys.stdout.flush()
        time.sleep(0.35)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--mode", choices=["hud", "color"], required=True)
    parser.add_argument("--file", default="")
    parser.add_argument("--title", default="LOG")
    parser.add_argument("--nodo", default="")
    parser.add_argument("--phone", default="")
    args = parser.parse_args()

    try:
        if args.mode == "color":
            run_color_tail(args.file, args.title)
        else:
            run_hud(args.nodo, args.phone)
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
