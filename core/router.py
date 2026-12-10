import json
import re
import time
import unicodedata
from pathlib import Path

import camada_acoes
import clima
import loop_trabalho
import tarefas


def normalizar(texto: str) -> str:
    """Minúsculas, sem acentos, "wi-fi"/"wi fi" -> "wifi", sem pontuação."""
    t = unicodedata.normalize("NFKD", texto.casefold())
    t = "".join(c for c in t if not unicodedata.combining(c))
    t = re.sub(r"\bwi[\s-]*fi\b", "wifi", t)
    t = re.sub(r"[^\w\s]", " ", t)
    return re.sub(r"\s+", " ", t).strip()


class Rota(str):
    """A rota como texto ("acao:<nome>"), com os parâmetros vindos do 0.6B."""

    def __new__(cls, texto, parametros=None):
        rota = super().__new__(cls, texto)
        rota.parametros = parametros or {}
        return rota


# aplicados ao texto já normalizado (sem acentos nem pontuação)
PADROES_ACAO = {
    r"\bcontinu[ae] (a )?(minha )?(serie|assistindo|de onde parei)": "continuar_netflix",
    r"\b(?:abre|abra|abri|abrir)\b (o |a )?(.+)": "abrir_app",
    r"\b(?:liga|ligue|ligar|desliga|desligue|desligar)\b (o |a )?wifi\b": "toggle_wifi",
    r"\b(?:toca|toque|tocar|pausa|pause|pausar)\b|\bproxim[oa]\b|\b(?:musica|faixa) anterior\b|\bvolta (?:a |para a |pra )?(?:musica|faixa)\b": "controle_midia",
    r"\bque horas sao\b": "hora_atual",
}

# com um destes verbos a frase é um comando, não uma pergunta sobre o tempo
COMANDO = re.compile(r"\b(?:abre|abra|abri|abrir|liga|ligue|ligar|desliga|desligue|desligar|toca|toque|tocar|pausa|pause|pausar|continua|continue)\b")

LOG_ROUTER = Path(__file__).resolve().parent.parent / "logs" / "router.jsonl"

PALAVRAS_COMPLEXIDADE = [  # comparadas ao texto normalizado
    "compare",
    "explique",
    "por que",
    "analis",
    "codigo",
    "planeje",
    "escreva um",
    "resuma",
    "calcule",
]


def classificar(query: str) -> str:
    q = normalizar(query)

    # lista de tarefas antes de tudo: "cria uma tarefa de abrir o Spotify" não é "abrir_app"
    if tarefas.eh_comando(query):
        return Rota("acao:tarefa")
    if loop_trabalho.eh_comando(query):
        return Rota("acao:trabalho")

    # Camada 0: regex de ação (prioridade máxima)
    # clima vem antes: "vai chover no próximo sábado" casaria com o "próximo" da mídia
    if not COMANDO.search(q) and clima.eh_pergunta(q):
        return Rota("acao:clima")

    negado = False
    for padrao, acao in PADROES_ACAO.items():
        if re.search(padrao, q):
            # "não desliga o wifi" casa com o regex, mas não é para executar
            if acao in camada_acoes.PALAVRAS and camada_acoes.comando_negado(query, padrao):
                negado = True
                break
            return Rota(f"acao:{acao}")

    # Camada 0.6B: ação em linguagem natural
    achado = None if negado else camada_acoes.classificar_acao(query.strip())
    if achado:
        return Rota(f"acao:{achado['acao']}", achado["parametros"])

    # Camada 1: conversa. A "complexidade" decide se vai para a API quando o app está em "API só nas perguntas difíceis"
    num_palavras = len(q.split())
    eh_complexa = num_palavras > 25 or any(
        palavra in q for palavra in PALAVRAS_COMPLEXIDADE
    )
    _registrar_conversa(query, eh_complexa, num_palavras)
    return Rota("modelo:1_5b", {"complexa": eh_complexa})  # complexa: a API do app pode responder (ver provedor.py)


def _registrar_conversa(texto: str, complexa: bool, palavras: int) -> None:
    try:
        LOG_ROUTER.parent.mkdir(parents=True, exist_ok=True)
        with open(LOG_ROUTER, "a", encoding="utf-8") as f:
            f.write(json.dumps({"ts": time.strftime("%Y-%m-%dT%H:%M:%S"), "complexa": complexa,
                                "palavras": palavras, "texto": texto}, ensure_ascii=False) + "\n")
    except OSError:
        pass
