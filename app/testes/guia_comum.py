"""Apoio dos scripts guiados (latencia.sh, calibrar.sh): fala, bolha e rotas do app."""
import json, subprocess, sys, time, urllib.parse, urllib.request
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(RAIZ / "core"))
import bolha, voz  # noqa: E402

TOKEN = (RAIZ / "app" / ".token").read_text().strip()
URL = "http://127.0.0.1:8765"


def app(rota, timeout=60, **par):
    q = urllib.parse.urlencode(par)
    req = urllib.request.Request(f"{URL}{rota}" + (f"?{q}" if q else ""), headers={"X-Jarvis-Token": TOKEN})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read().decode())


def claude_aberto():
    r = subprocess.run(["pgrep", "-x", "claude"], capture_output=True, text=True)
    return bool(r.stdout.strip())


def conectar():
    """Liga a bolha (e o heartbeat). Devolve o estado de pausa manual para restaurar no fim."""
    if not bolha.iniciar():
        sys.exit("app Jarvis indisponível (serviço não responde)")
    st = app("/status")
    return st.get("motivo") == "manual"


def falar(texto):
    """Fala pela voz do Jarvis. A bolha fica em 'falando' (o app ignora a palavra) e volta a 'espera'."""
    print(f"[Jarvis] {texto}", flush=True)
    bolha.estado("falando"); time.sleep(0.3)
    try:
        voz.falar(texto)
    finally:
        bolha.estado("espera")
    time.sleep(0.8)


def aviso(texto, vibrar=True):
    """Pedido visual na bolha (toast) + vibração do celular; não usa o alto-falante (o microfone está armado)."""
    print(f"[bolha] {texto}", flush=True)
    try:
        app("/toast", texto=texto)
    except Exception:
        pass
    if vibrar:
        subprocess.run(["termux-vibrate", "-d", "150"], capture_output=True, timeout=5)
