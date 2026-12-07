"""Camada 0.6B: reconhece ações em linguagem natural com o qwen2.5-0.5b."""
import json
import re
import unicodedata
import urllib.request

import llm_client

PORTA = 8001

# ação -> (parâmetro, valores aceitos; None = texto livre)
ACOES = {
    "abrir_app": ("nome_app", None),
    "toggle_wifi": ("estado", ("ligar", "desligar")),
    "controle_midia": ("acao", ("tocar", "pausar", "proxima", "anterior")),
    "hora_atual": None,
    "continuar_netflix": None,
}

SISTEMA = """Classifique a frase em uma ação do celular. Responda só JSON {"acao": "...", "parametros": {...}}.
Ações:
abrir_app {"nome_app": "..."} - abrir um aplicativo
toggle_wifi {"estado": "ligar" ou "desligar"} - wifi ou internet sem fio
controle_midia {"acao": "tocar", "pausar", "proxima" ou "anterior"} - música ou vídeo
hora_atual {} - saber a hora
continuar_netflix {} - voltar a ver a série de onde parou
nenhuma {} - conversa, pergunta ou pedido de ajuda"""

# exemplos como turnos de conversa: o modelo pequeno segue melhor
EXEMPLOS = [
    ("quero entrar no spotify","abrir_app",{"nome_app":"spotify"}),("qual a capital da França?","nenhuma",{}),
    ("ativa a rede sem fio","toggle_wifi",{"estado":"ligar"}),("pode parar o som um instante","controle_midia",{"acao":"pausar"}),
    ("sabe me informar o horário?","hora_atual",{}),("bora seguir vendo meu seriado","continuar_netflix",{}),
    ("estou meio cansado hoje","nenhuma",{}),("mostra o facebook","abrir_app",{"nome_app":"facebook"}),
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


def _perguntar(texto: str) -> str:
    mensagens = [{"role": "system", "content": SISTEMA}]
    for frase, acao, parametros in EXEMPLOS:
        mensagens.append({"role": "user", "content": frase})
        mensagens.append({"role": "assistant", "content": _json(acao, parametros)})
    mensagens.append({"role": "user", "content": texto})
    payload = json.dumps({
        "messages": mensagens,
        "max_tokens": 40,
        "temperature": 0,
        "cache_prompt": True,
        "response_format": {"type": "json_object", "schema": ESQUEMA},
    }).encode("utf-8")
    req = urllib.request.Request(
        f"http://127.0.0.1:{PORTA}/v1/chat/completions",
        data=payload, headers={"Content-Type": "application/json"}, method="POST",
    )
    # 60s: a 1ª chamada processa o prompt inteiro
    with urllib.request.urlopen(req, timeout=60) as resp:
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


def classificar_acao(texto: str):
    """Retorna {"acao", "parametros"}, ou None se for conversa ou algo falhar."""
    erro = garantir_classificador()
    if erro:
        print(f"[0.6B] {erro}", flush=True)
        return None
    try:
        return interpretar(_perguntar(texto), texto)
    except (OSError, ValueError, KeyError, IndexError, TypeError) as erro:
        print(f"[0.6B] falha ao classificar: {erro}", flush=True)
        return None
