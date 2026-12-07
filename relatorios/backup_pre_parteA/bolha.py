"""Cliente Python do app Jarvis (com.josias.jarvis): bolha flutuante nativa.

API: iniciar(), mostrar(), esconder(), estado(nome), executado(texto), parar().
Fala com o serviço por HTTP em 127.0.0.1:8765, com token em todas as chamadas.
Se o app não responder, a bolha fica desligada e o Jarvis segue normalmente:
nenhuma função da API lança exceção nem bloqueia o loop de voz (as chamadas vão para uma fila).
"""
import json
import logging
import os
import queue
import secrets
import subprocess
import sys
import threading
import time
import urllib.parse
import urllib.request
from pathlib import Path

RAIZ = Path(__file__).resolve().parent.parent
RISH = RAIZ / "rish2"
ARQ_TOKEN = RAIZ / "app" / ".token"
LOG = RAIZ / "logs" / "bolha.log"
PACOTE = "com.josias.jarvis"
URL = "http://127.0.0.1:8765"
ESTADOS = ("espera", "ouvindo", "pensando", "falando", "executando")

log = logging.getLogger("bolha")


def _configurar_log():
    if log.handlers:
        return
    LOG.parent.mkdir(parents=True, exist_ok=True)
    h = logging.FileHandler(LOG, encoding="utf-8")
    h.setFormatter(logging.Formatter("%(asctime)s %(message)s", "%H:%M:%S"))
    log.addHandler(h)
    log.setLevel(logging.INFO)


class Bolha:
    def __init__(self):
        self.ativa = False
        self.token = None
        self._fila = queue.Queue(maxsize=50)
        self._estado = "espera"
        self._thread = None
        self.eventos = queue.Queue()  # chamada / fala / erro vindos do reconhecimento do app

    # ---- HTTP
    def _chamar(self, rota, **params):
        """GET autenticado. Devolve o JSON; levanta exceção em falha (só chamado de dentro de try)."""
        q = urllib.parse.urlencode(params)
        req = urllib.request.Request(f"{URL}{rota}" + (f"?{q}" if q else ""),
                                     headers={"X-Jarvis-Token": self.token or ""})
        with urllib.request.urlopen(req, timeout=1.5) as r:
            return json.loads(r.read().decode())

    def _ping(self):
        try:
            return self._chamar("/ping").get("ok") is True
        except Exception:
            return False

    def _carregar_token(self):
        try:
            return ARQ_TOKEN.read_text().strip()
        except Exception:
            return None

    def _iniciar_servico(self):
        self.token = secrets.token_urlsafe(24)
        ARQ_TOKEN.write_text(self.token)
        os.chmod(ARQ_TOKEN, 0o600)
        cmd = (f"/system/bin/am start-foreground-service -n {PACOTE}/.JarvisService "
               f"--es token {self.token}")
        r = subprocess.run([str(RISH), "-c", cmd], capture_output=True, text=True, timeout=25)
        log.info("start-foreground-service: %s %s", r.stdout.strip()[:120], r.stderr.strip()[:120])

    # ---- API
    def iniciar(self, espera=8.0):
        if self.ativa:  # já em uso: não cria outro trabalhador
            return True
        try:
            _configurar_log()
            self.token = self._carregar_token()
            if not (self.token and self._ping()):  # serviço parado ou token perdido: (re)inicia
                self._iniciar_servico()
                fim = time.time() + espera
                while time.time() < fim and not self._ping():
                    time.sleep(0.3)
            self.ativa = self._ping()
            log.info("bolha %s", "ativa" if self.ativa else "indisponível")
            if self.ativa:
                self._thread = threading.Thread(target=self._trabalho, daemon=True, name="bolha")
                self._thread.start()
            return self.ativa
        except Exception as erro:
            log.info("iniciar falhou: %s", erro)
            self.ativa = False
            return False

    def _enviar(self, rota, **params):
        if not self.ativa:
            return
        try:
            self._fila.put_nowait((rota, params))
        except queue.Full:
            pass

    def _trabalho(self):
        """Envia a fila de comandos e, a cada ~1 s sem comandos, busca eventos de toque/arraste."""
        falhas = 0
        while self.ativa:
            try:
                rota, params = self._fila.get(timeout=1.0)
            except queue.Empty:
                rota, params = "/eventos", {}
            try:
                r = self._chamar(rota, **params)
                falhas = 0
                if rota == "/eventos":
                    for ev in r:
                        log.info("evento da bolha: %s", ev)  # toque rápido: só registra
                        if ev.get("tipo") in ("chamada", "fala", "erro", "ativacao"):
                            self.eventos.put(ev)
            except Exception as erro:
                falhas += 1
                log.info("falha em %s: %s", rota, erro)
                if falhas >= 5:
                    log.info("app não responde; bolha desligada")
                    self.ativa = False

    def mostrar(self):
        self._enviar("/mostrar")

    def esconder(self):
        self._enviar("/esconder")

    def estado(self, nome):
        if nome in ESTADOS:
            self._estado = nome
            self._enviar("/estado", nome=nome)

    def executado(self, texto):
        self.estado("executando")
        self._enviar("/toast", texto=str(texto))

        def volta():
            if self._estado == "executando":
                self.estado("espera")
        threading.Timer(2.0, volta).start()

    # ---- reconhecimento de fala do Google (dentro do app)
    def chamada(self, ligar=True):
        """Liga/desliga a escuta contínua pela palavra "Jarvis". False se o app não respondeu."""
        try:
            return bool(self.ativa and self._chamar("/chamada", ativar="1" if ligar else "0").get("ok"))
        except Exception:
            return False

    def aguardar(self, tipos=("chamada",), timeout=None):
        """Próximo evento de reconhecimento dos tipos pedidos, ou None se esgotar o tempo / app caiu."""
        fim = None if timeout is None else time.time() + timeout
        while self.ativa:
            restante = 1.0 if fim is None else min(1.0, fim - time.time())
            if restante <= 0:
                return None
            try:
                ev = self.eventos.get(timeout=restante)
            except queue.Empty:
                continue
            if ev.get("tipo") in tipos or ev.get("tipo") == "erro":
                return ev
        return None

    def escutar(self, timeout=20.0):
        """Um reconhecimento pelo Google: devolve o texto, ou None se não entendeu / falhou."""
        try:
            while not self.eventos.empty():
                self.eventos.get_nowait()
            self._chamar("/escutar")
        except Exception:
            return None
        ev = self.aguardar(("fala",), timeout)
        return (ev.get("texto") or None) if ev and ev.get("tipo") == "fala" else None

    # ---- palavra de ativação (dentro do app)
    def pausar_escuta(self):
        """Pausa a escuta da palavra de ativação (o microfone é liberado). True se o app confirmou."""
        try:
            return bool(self.ativa and self._chamar("/escuta", ativa="0").get("ok"))
        except Exception:
            return False

    def retomar_escuta(self):
        try:
            return bool(self.ativa and self._chamar("/escuta", ativa="1").get("ok"))
        except Exception:
            return False

    def parar(self):
        try:
            self._chamar("/parar")
        except Exception:
            pass
        self.ativa = False


_b = Bolha()


def iniciar():
    return _b.iniciar()


def mostrar():
    _b.mostrar()


def esconder():
    _b.esconder()


def estado(nome):
    _b.estado(nome)


def executado(texto):
    _b.executado(texto)


def parar():
    _b.parar()


def pausar_escuta():
    return _b.pausar_escuta()


def retomar_escuta():
    return _b.retomar_escuta()


def chamada(ligar=True):
    return _b.chamada(ligar)


def aguardar(tipos=("chamada",), timeout=None):
    return _b.aguardar(tipos, timeout)


def escutar(timeout=20.0):
    return _b.escutar(timeout)


def _demo():
    _configurar_log()
    log.addHandler(logging.StreamHandler(sys.stdout))
    if not iniciar():
        print("app Jarvis indisponível")
        return 1
    for nome in ESTADOS:
        print("estado:", nome)
        if nome == "executando":
            executado("Wifi ligado (confirmado).")
        else:
            estado(nome)
        time.sleep(3)
    estado("espera")
    time.sleep(0.5)
    return 0


if __name__ == "__main__":
    if "--demo" in sys.argv:
        sys.exit(_demo())
    print(__doc__)
