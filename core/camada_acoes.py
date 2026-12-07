"""Camada 0.6B: reconhece ações em linguagem natural com o qwen2.5-0.5b."""
import json
import re
import subprocess
import threading
import time
import unicodedata
import urllib.request
from pathlib import Path

import clima
import llm_client

PORTA = 8001
TIMEOUT_CLASSIFICAR = 4.0   # segundos; estourou, o fluxo segue sem a ação do 0.6B
PRESO_S = 30                # slot com is_processing por mais de isso = preso
FALHAS_SEGUIDAS = 3         # falhas seguidas reiniciam o servidor da porta 8001
LOG_CLASSIFICADOR = Path(__file__).resolve().parent.parent / "logs" / "classificador.jsonl"

# ação -> (parâmetro, valores aceitos; None = texto livre)
ACOES = {
    "abrir_app": ("nome_app", None),
    "toggle_wifi": ("estado", ("ligar", "desligar")),
    "controle_midia": ("acao", ("tocar", "pausar", "proxima", "anterior")),
    "hora_atual": None,
    "continuar_netflix": None,
    "clima": (("quando", "cidade"), None),  # os dois conferidos contra o texto em clima.py
}

SISTEMA = """Classifique a frase em uma ação do celular. Responda só JSON {"acao": "...", "parametros": {...}}.
Ações:
abrir_app {"nome_app": "..."} - abrir um aplicativo
toggle_wifi {"estado": "ligar" ou "desligar"} - wifi ou internet sem fio
controle_midia {"acao": "tocar", "pausar", "proxima" ou "anterior"} - música ou vídeo
hora_atual {} - saber a hora
continuar_netflix {} - voltar a ver a série de onde parou
clima {"quando": "...", "cidade": "..."} - previsão do tempo, chuva ou temperatura
nenhuma {} - conversa, pergunta ou pedido de ajuda"""

# exemplos como turnos de conversa: o modelo pequeno segue melhor
EXEMPLOS = [
    ("quero entrar no spotify","abrir_app",{"nome_app":"spotify"}),("qual a capital da França?","nenhuma",{}),
    ("ativa a rede sem fio","toggle_wifi",{"estado":"ligar"}),("pode parar o som um instante","controle_midia",{"acao":"pausar"}),
    ("sabe me informar o horário?","hora_atual",{}),("bora seguir vendo meu seriado","continuar_netflix",{}),
    ("estou meio cansado hoje","nenhuma",{}),("mostra o facebook","abrir_app",{"nome_app":"facebook"}),
    ("como vão ficar as nuvens em Curitiba?","clima",{"quando":"","cidade":"Curitiba"}),
    ("quanto tempo leva pra cozinhar feijão?","nenhuma",{}),
    ("corta o wifi","toggle_wifi",{"estado":"desligar"}),("pula essa canção","controle_midia",{"acao":"proxima"}),
    ("que hora é essa?","hora_atual",{}),("retomar o capítulo que parei","continuar_netflix",{}),
    ("me dá uma dica de receita","nenhuma",{}),("quero usar o chrome","abrir_app",{"nome_app":"chrome"}),
    ("não quero mais o wifi","toggle_wifi",{"estado":"desligar"}),("continua o som","controle_midia",{"acao":"tocar"}),
    ("tem as horas aí?","hora_atual",{}),("volta a faixa","controle_midia",{"acao":"anterior"}),
    ("quero assistir o resto da minha série","continuar_netflix",{}),("o que acha de viajar?","nenhuma",{}),
]

# força um JSON com ação conhecida
ESQUEMA = {
    "type": "object",
    "properties": {
        "acao": {"type": "string", "enum": list(ACOES) + ["nenhuma"]},
        "parametros": {
            "type": "object",
            "properties": {
                "nome_app": {"type": "string", "maxLength": 30},
                "estado": {"type": "string", "enum": ["ligar", "desligar"]},
                "acao": {"type": "string", "enum": ["tocar", "pausar", "proxima", "anterior"]},
                "quando": {"type": "string", "maxLength": 20},
                "cidade": {"type": "string", "maxLength": 40},
            },
            "additionalProperties": False,
        },
    },
    "required": ["acao", "parametros"],
    "additionalProperties": False,
}


# o 0.5B decide SE é wifi ou mídia; o valor vem só destas palavras no texto original
# (já sem acentos, em minúsculas e com "wi-fi" escrito "wifi")
PALAVRAS = {
    "toggle_wifi": {
        "desligar": r"\bdeslig|\bdesativ|\bsem (o )?(wifi|internet)\b|\bcorta",
        "ligar": r"\blig|\bativ|\bconecta",
    },
    "controle_midia": {
        # "paus" cobre "pausa" e "pause"; "volta para a música" não é pausar
        "pausar": r"\bpaus|(?<!volta )(?<!voltar )\bpara a musica\b|\bpera\b|\bsegura\b",
        "tocar": r"\btoca\b|\bsolta o som\b|\bcontinua|\bdespaus",
        "proxima": r"\bproxim|\bpula|\bavanca|\bseguinte\b",
        "anterior": r"\banterior\b|\bvolta a musica\b",
    },
}


NEGACOES = {"nao", "nunca", "nem", "jamais"}


def _normalizar(texto: str) -> str:
    t = unicodedata.normalize("NFKD", texto.casefold())
    t = "".join(c for c in t if not unicodedata.combining(c))
    return re.sub(r"\bwi[- ]fi\b", "wifi", t)


def _negado(t: str, inicio: int) -> bool:
    """Há negação nas 3 palavras antes da posição, na mesma oração?"""
    oracao = re.split(r"[,.;:!?]", t[:inicio])[-1]
    return bool(NEGACOES & set(re.findall(r"\w+", oracao)[-3:]))


def comando_negado(texto: str, padrao: str) -> bool:
    """O trecho que casa com o padrão vem negado? ("não desliga o wifi")"""
    t = _normalizar(texto)
    padrao = _normalizar(padrao)
    return any(_negado(t, m.start()) for m in re.finditer(padrao, t))


def valor_por_palavras(acao: str, texto: str):
    """
    Valor do parâmetro pelas palavras-chave. None se nenhuma bater, se mais de um
    valor bater ou se alguma vier negada.
    """
    t = _normalizar(texto)
    achados = []
    for valor, padrao in PALAVRAS[acao].items():
        posicoes = [m.start() for m in re.finditer(padrao, t)]
        if any(_negado(t, p) for p in posicoes):
            return None
        if posicoes:
            achados.append(valor)
    return achados[0] if len(achados) == 1 else None


def _json(acao, parametros):
    return json.dumps({"acao": acao, "parametros": parametros}, ensure_ascii=False)


def garantir_classificador() -> str:
    """Sobe o 0.6B se não estiver no ar. Retorna "" ou a mensagem de erro."""
    return llm_client._garantir_modelo(PORTA)


_subindo = threading.Lock()


def subir_em_segundo_plano() -> bool:
    """Sobe e aquece o 0.6B numa thread, sem bloquear a voz. False se já houver uma subida em curso."""
    if not _subindo.acquire(blocking=False):
        return False

    def tarefa():
        try:
            erro = aquecer()
            _registrar("subida_segundo_plano", erro=erro or "ok")
        except Exception as erro:
            _registrar("subida_segundo_plano", erro=str(erro))
        finally:
            _subindo.release()

    threading.Thread(target=tarefa, daemon=True, name="sobe-0.6B").start()
    return True


def _perguntar(texto: str, timeout: float = 60) -> str:
    mensagens = [{"role": "system", "content": SISTEMA}]
    for frase, acao, parametros in EXEMPLOS:
        mensagens.append({"role": "user", "content": frase})
        mensagens.append({"role": "assistant", "content": _json(acao, parametros)})
    mensagens.append({"role": "user", "content": texto})
    payload = json.dumps({
        "messages": mensagens,
        "max_tokens": 60,
        "temperature": 0,
        "cache_prompt": True,
        "response_format": {"type": "json_object", "schema": ESQUEMA},
    }).encode("utf-8")
    req = urllib.request.Request(
        f"http://127.0.0.1:{PORTA}/v1/chat/completions",
        data=payload, headers={"Content-Type": "application/json"}, method="POST",
    )
    # 60s só no aquecimento (a 1ª chamada processa o prompt inteiro); na classificação, TIMEOUT_CLASSIFICAR
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))["choices"][0]["message"]["content"]


def interpretar(resposta: str, texto: str):
    """Valida a resposta do modelo. Retorna {"acao", "parametros"} ou None."""
    try:
        dados = json.loads(resposta)
        acao = dados["acao"]
        if acao not in ACOES:
            return None
        if ACOES[acao] is None:
            return {"acao": acao, "parametros": {}}
        if acao == "clima":  # o 0.5B erra fácil: a frase precisa falar de tempo/chuva/temperatura
            if not clima.plausivel(texto):
                return None
            return {"acao": acao, "parametros": clima.parametros_do_modelo(dados["parametros"], texto)}
        nome, aceitos = ACOES[acao]
        if acao in PALAVRAS:  # o parâmetro do modelo é ignorado
            valor = valor_por_palavras(acao, texto)
            return {"acao": acao, "parametros": {nome: valor}} if valor else None
        valor = str(dados["parametros"][nome]).strip()
    except (ValueError, KeyError, TypeError):
        return None
    if not valor or (aceitos and valor not in aceitos):
        return None
    return {"acao": acao, "parametros": {nome: valor}}


def aquecer() -> str:
    """Sobe o 0.6B e faz uma classificação descartável, para o prompt ficar em cache."""
    erro = garantir_classificador()
    if erro:
        return erro
    try:
        _perguntar("oi")
    except (OSError, ValueError, KeyError, IndexError, TypeError) as erro:
        return f"[0.6B] falha ao aquecer: {erro}"
    return ""


# estado compartilhado entre a voz, o watchdog e o reinício: todo acesso passa por _trava
_falhas = 0
_reinicio_em = 0.0
_desde = None
_trava = threading.Lock()


def _registrar(evento: str, **dados):
    try:
        LOG_CLASSIFICADOR.parent.mkdir(parents=True, exist_ok=True)
        with open(LOG_CLASSIFICADOR, "a", encoding="utf-8") as f:
            f.write(json.dumps({"ts": time.strftime("%Y-%m-%dT%H:%M:%S"), "evento": evento, **dados}, ensure_ascii=False) + "\n")
    except OSError:
        pass


def reiniciar_servidor(motivo: str) -> None:
    """Reinicia só o servidor da porta 8001 (nunca o 1.5B/3B). No máximo uma vez por minuto."""
    global _falhas, _reinicio_em
    with _trava:
        if time.time() - _reinicio_em < 60:
            return
        _reinicio_em = time.time()
        _falhas = 0
    print(f"[0.6B] reiniciando o servidor da porta {PORTA}: {motivo}", flush=True)
    _registrar("reinicio", motivo=motivo)
    subprocess.run(["pkill", "-f", f"^llama-server .*--port {PORTA}"], capture_output=True)
    time.sleep(2)
    erro = llm_client._garantir_modelo(PORTA)
    if not erro:
        erro = aquecer()  # cache do prompt frio estouraria os 4 s da próxima classificação
    _registrar("reinicio_resultado", erro=erro or "ok")


def slot_preso(url=None) -> bool:
    """O /slots do 0.6B mostra is_processing; True se estiver assim há mais de PRESO_S (medido entre chamadas)."""
    global _desde
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{PORTA}/slots", timeout=2) as r:
            slots = json.loads(r.read().decode())
        ocupado = any(sl.get("is_processing") for sl in slots)
    except (OSError, ValueError, TypeError, AttributeError):
        return False  # sem /slots ou servidor fora: a contagem de falhas cuida do resto
    with _trava:
        if not ocupado:
            _desde = None
            return False
        if _desde is None:
            _desde = time.time()
        return time.time() - _desde > PRESO_S


_watchdog = None


def _vigiar():
    while True:
        time.sleep(5)
        try:
            if not llm_client._pronto(PORTA, 2):  # caiu: sobe de novo, sem bloquear a voz
                subir_em_segundo_plano()
            elif slot_preso():
                reiniciar_servidor(f"slot preso (is_processing > {PRESO_S}s)")
        except Exception as erro:
            _registrar("watchdog_erro", erro=str(erro))


def iniciar_watchdog():
    """Thread que vigia o slot do 0.6B (chamada uma vez, pelo modo de ativação)."""
    global _watchdog
    if _watchdog is None:
        _watchdog = threading.Thread(target=_vigiar, daemon=True, name="watchdog-0.6B")
        _watchdog.start()


def _falhou(motivo: str, texto: str, t0: float):
    global _falhas
    with _trava:
        _falhas += 1
        seguidas = _falhas
    _registrar("falha", motivo=motivo, texto=texto, s=round(time.time() - t0, 2), seguidas=seguidas)
    if seguidas >= FALHAS_SEGUIDAS:  # em segundo plano: a voz não espera o reinício
        threading.Thread(target=reiniciar_servidor, args=(f"{seguidas} falhas seguidas ({motivo})",),
                         daemon=True, name="reinicia-0.6B").start()


def classificar_acao(texto: str):
    """Retorna {"acao", "parametros"}, ou None se for conversa, se algo falhar ou se passar de TIMEOUT_CLASSIFICAR."""
    global _falhas
    t0 = time.time()
    if not llm_client._pronto(PORTA, 1):
        # nunca espera o modelo subir: segue na hora para a regra fixa/heurística e prepara o 0.6B para a próxima
        print("[0.6B] fora do ar; seguindo sem ele e subindo em segundo plano", flush=True)
        _registrar("fora_do_ar", texto=texto, subida=subir_em_segundo_plano())
        return None
    try:
        r = interpretar(_perguntar(texto, TIMEOUT_CLASSIFICAR), texto)
        with _trava:
            _falhas = 0
        return r
    except (OSError, ValueError, KeyError, IndexError, TypeError) as erro:
        print(f"[0.6B] falha ao classificar (segue o fluxo): {erro}", flush=True)
        _falhou("timeout" if "timed out" in str(erro) else str(erro)[:80], texto, t0)
        return None
