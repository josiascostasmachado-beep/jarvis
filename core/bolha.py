"""Cliente Python do app Jarvis (com.josias.jarvis): bolha flutuante nativa.

API: iniciar(), mostrar(), esconder(), estado(nome), executado(texto), parar().
Fala com o serviço por HTTP em 127.0.0.1:8765, com token em todas as chamadas.
Se o app não responder, a bolha fica desligada e o Jarvis segue normalmente:
nenhuma função da API lança exceção nem bloqueia o loop de voz (as chamadas vão para uma fila).
"""
import collections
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
# JARVIS_LAT=antigo recria o comportamento anterior (consulta curta, fila única, sem espera longa) para medir "antes/depois"
MODO_LAT = os.environ.get("JARVIS_LAT", "novo")
ESPERA_LONGA = 10.0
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


# um "fala" ou "ativacao" que ninguém leu a tempo não pode virar comando mais tarde
VALIDADE_S = {"fala": 30.0, "ativacao": 30.0}


class Despachante:
    """Uma fila por tipo de evento: quem espera um tipo nunca consome (nem descarta) os dos outros."""

    def __init__(self, maximo=100):
        self._cond = threading.Condition()
        self._filas = collections.defaultdict(lambda: collections.deque(maxlen=maximo))  # tipo -> (ordem, chegada, evento)
        self._ordem = 0

    def put(self, ev):
        with self._cond:
            self._ordem += 1
            self._filas[ev.get("tipo")].append((self._ordem, time.monotonic(), ev))
            self._cond.notify_all()

    def _retirar(self, tipos, filtro):
        """Tira e devolve o evento mais antigo dos tipos pedidos que passe no filtro (None se não houver)."""
        agora, melhor = time.monotonic(), None
        for tipo in tipos:
            fila = self._filas.get(tipo)
            if not fila:
                continue
            validade = VALIDADE_S.get(tipo)
            while validade and fila and agora - fila[0][1] > validade:
                log.info("evento vencido, ignorado: %s", fila.popleft()[2])
            for item in fila:
                if (filtro is None or filtro(item[2])) and (melhor is None or item[0] < melhor[0][0]):
                    melhor = (item, fila)
                    break
        if melhor is None:
            return None
        melhor[1].remove(melhor[0])
        return melhor[0][2]

    def pegar(self, tipos, timeout=0.0, filtro=None):
        """Próximo evento dos tipos pedidos, esperando até 'timeout' segundos. None se não chegar."""
        fim = time.monotonic() + timeout
        with self._cond:
            while True:
                ev = self._retirar(tipos, filtro)
                resta = fim - time.monotonic()
                if ev is not None or resta <= 0:
                    return ev
                self._cond.wait(resta)

    def limpar(self, tipo):
        with self._cond:
            self._filas.pop(tipo, None)


class Bolha:
    def __init__(self):
        self.ativa = False
        self.token = None
        self._fila = queue.PriorityQueue(maxsize=50)  # (prioridade, seq, rota, params): /estado = 0, o resto = 1
        self._seq = 0
        self.envios = []  # /estado enviados: instantes de enfileirar, de iniciar o HTTP e de terminar (epoch s)
        self._estado = "espera"
        self._thread = None
        self.eventos = Despachante()  # eventos do app, uma fila por tipo

    # ---- HTTP
    def _chamar(self, rota, _timeout=1.5, **params):
        """GET autenticado. Devolve o JSON; levanta exceção em falha (só chamado de dentro de try)."""
        q = urllib.parse.urlencode(params)
        req = urllib.request.Request(f"{URL}{rota}" + (f"?{q}" if q else ""),
                                     headers={"X-Jarvis-Token": self.token or ""})
        with urllib.request.urlopen(req, timeout=_timeout) as r:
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
            # token novo a cada início do Python: o serviço (parado ou já no ar) recebe o novo pelo intent
            # e o anterior deixa de valer; o ping autenticado confirma que o app aceitou
            self._iniciar_servico()
            fim = time.time() + espera
            while time.time() < fim and not self._ping():
                time.sleep(0.3)
            self.ativa = self._ping()
            log.info("bolha %s", "ativa" if self.ativa else "indisponível")
            if self.ativa:
                if MODO_LAT == "antigo":
                    self._thread = threading.Thread(target=self._trabalho_antigo, daemon=True, name="bolha")
                    self._thread.start()
                else:  # duas threads: o envio de comandos nunca espera pela consulta de eventos
                    self._thread = threading.Thread(target=self._trabalho, daemon=True, name="bolha")
                    self._thread.start()
                    threading.Thread(target=self._consultar, daemon=True, name="bolha-eventos").start()
            return self.ativa
        except Exception as erro:
            log.info("iniciar falhou: %s", erro)
            self.ativa = False
            return False

    def _enviar(self, rota, **params):
        if not self.ativa:
            return
        prio = 0 if (rota == "/estado" and MODO_LAT != "antigo") else 1
        self._seq += 1
        if rota == "/estado":
            params = dict(params, _t_enf=time.time())
        try:
            self._fila.put_nowait((prio, self._seq, rota, params))
        except queue.Full:
            pass

    def _despachar(self, rota, params):
        """Envia um comando da fila (registra os instantes dos /estado)."""
        t_enf = params.pop("_t_enf", None)
        t_ini = time.time()
        r = self._chamar(rota, **params)
        if t_enf is not None:
            self.envios.append({"nome": params.get("nome"), "t_enfileirado": t_enf, "t_http_ini": t_ini, "t_enviado": time.time()})
            del self.envios[:-300]
        return r

    def _trabalho(self):
        """Só envia comandos (/estado antes de tudo). Os eventos vêm de _consultar."""
        falhas = 0
        while self.ativa:
            try:
                _, _, rota, params = self._fila.get(timeout=1.0)
            except queue.Empty:
                continue
            try:
                self._despachar(rota, params)
                falhas = 0
            except Exception as erro:
                falhas += 1
                log.info("falha em %s: %s", rota, erro)
                if falhas >= 5:
                    log.info("app não responde; bolha desligada")
                    self.ativa = False
                time.sleep(0.3)

    def _consultar(self):
        """Espera longa: o app só responde quando há evento (ou após 10 s). Também é o heartbeat do Python."""
        falhas = 0
        while self.ativa:
            try:
                r = self._chamar("/eventos", _timeout=ESPERA_LONGA + 3, espera="1")
                falhas = 0
                for ev in r:
                    log.info("evento da bolha: %s", ev)
                    ev["_t_recebido"] = time.time()  # instante em que o Python recebeu o evento
                    self.eventos.put(ev)
            except Exception as erro:
                falhas += 1
                log.info("falha na espera de eventos: %s", erro)
                if falhas >= 5:
                    log.info("app não responde; bolha desligada")
                    self.ativa = False
                time.sleep(0.5)

    def falar_app(self, texto):
        """Fala pelo TextToSpeech do app. True = falou até o fim; False = falhou depois de começar a falar (não repetir);
        None = o app não respondeu / não conseguiu começar (quem chama usa o termux-tts-speak)."""
        if not self.ativa or os.environ.get("JARVIS_FALA") == "termux":
            return None
        try:
            r = self._chamar("/falar", texto=texto)
        except Exception:
            return None
        if not r.get("ok"):
            return None
        fala_id = r.get("id")
        self.ultima_fala = {"id": fala_id, "t_chamada": time.time(), "voz": r.get("voz")}
        limite_ini = time.time() + 6.0  # o app aceitou: o áudio deve começar logo
        limite_fim = time.time() + 15 + len(texto) / 6.0  # proporcional ao texto
        comecou = False
        while True:
            restante = (limite_fim if comecou else limite_ini) - time.time()
            if restante <= 0:
                if not comecou:  # nunca começou: para e deixa o termux falar
                    try: self._chamar("/falar", parar="1")
                    except Exception: pass
                    return None
                try: self._chamar("/falar", parar="1")
                except Exception: pass
                return False
            ev = self.eventos.pegar(("inicio_fala", "fim_fala"), min(restante, 0.5),
                                    lambda e: e.get("id") == fala_id)
            if ev is None:
                if not self.ativa:
                    return None if not comecou else False
                continue
            if ev.get("tipo") == "inicio_fala":
                comecou = True
                self.ultima_fala["t_inicio_app"] = ev.get("t")
            elif ev.get("tipo") == "fim_fala":
                self.ultima_fala["t_fim_app"] = ev.get("t")
                if ev.get("erro") in (0, None):
                    return True
                return False if comecou else None

    def estados_do_app(self, desde_ms):
        """Estados aplicados na bolha (instantes do app, epoch ms) desde 'desde_ms'. [] se o app não responder."""
        try:
            return self._chamar("/estados", desde=str(int(desde_ms)))
        except Exception:
            return []

    def _trabalho_antigo(self):
        """Envia a fila de comandos e, a cada ~1 s sem comandos, busca eventos de toque/arraste."""
        falhas = 0
        ultimo_hb = 0.0
        while self.ativa:
            try:
                _, _, rota, params = self._fila.get(timeout=1.0)
                if time.time() - ultimo_hb > 2.0:  # heartbeat: o app só age se /eventos foi chamado há menos de 5 s
                    self._seq += 1
                    self._fila.put_nowait((1, self._seq, rota, params))
                    rota, params = "/eventos", {}
            except queue.Empty:
                rota, params = "/eventos", {}
            except queue.Full:
                pass
            if rota == "/eventos":
                ultimo_hb = time.time()
            try:
                r = self._despachar(rota, params) if rota != "/eventos" else self._chamar(rota, **params)
                falhas = 0
                if rota == "/eventos":
                    for ev in r:
                        log.info("evento da bolha: %s", ev)  # toque rápido: só registra
                        ev["_t_recebido"] = time.time()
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
    def aguardar(self, tipos=("fala",), timeout=None, filtro=None):
        """Próximo evento dos tipos pedidos (ou "erro"), ou None se esgotar o tempo / app caiu."""
        fim = None if timeout is None else time.time() + timeout
        while self.ativa:
            restante = 1.0 if fim is None else min(1.0, fim - time.time())
            if restante <= 0:
                return None
            ev = self.eventos.pegar(tuple(tipos) + ("erro",), restante, filtro)
            if ev is not None:
                return ev
        return None

    def escutar(self, timeout=20.0):
        """Um reconhecimento pelo Google: devolve o texto, ou None se não entendeu / falhou."""
        try:
            self.eventos.limpar("fala")  # só o resultado deste pedido interessa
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

    def sair(self):
        """Saída limpa do Python: bolha em 'espera' e aviso ao app de que não há mais Python (solta o microfone na hora;
        sem o aviso, o app solta sozinho em 5 s sem /eventos). Não grava pausa manual."""
        self.ativa = False  # para o worker (e o heartbeat)
        for rota, params in (("/estado", {"nome": "espera"}), ("/python", {"vivo": "0"})):
            try:
                self._chamar(rota, **params)
            except Exception:
                pass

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


def sair():
    _b.sair()


def falar_app(texto):
    return _b.falar_app(texto)


def estados_do_app(desde_ms):
    return _b.estados_do_app(desde_ms)


def pausar_escuta():
    return _b.pausar_escuta()


def retomar_escuta():
    return _b.retomar_escuta()


def aguardar(tipos=("fala",), timeout=None, filtro=None):
    return _b.aguardar(tipos, timeout, filtro)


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
