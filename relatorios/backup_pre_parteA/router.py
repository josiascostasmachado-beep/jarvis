import re

import camada_acoes


class Rota(str):
    """A rota como texto ("acao:<nome>"), com os parâmetros vindos do 0.6B."""

    def __new__(cls, texto, parametros=None):
        rota = super().__new__(cls, texto)
        rota.parametros = parametros or {}
        return rota


PADROES_ACAO = {
    r"\bcontinu[ae] (a )?(minha )?(série|s[ée]rie|assistindo|de onde parei)": "continuar_netflix",
    r"\babr(?:e|i|a|ir)\b (o |a )?(.+)": "abrir_app",
    r"\b(liga|desliga)\b (o |a )?\bwi[- ]?fi\b": "toggle_wifi",
    r"\btoca[r]?\b|\bpausa[r]?\b|\bpróxim[oa] (música|faixa|episódio|vídeo)\b": "controle_midia",
    r"\bque horas são\b": "hora_atual",
}

PALAVRAS_COMPLEXIDADE = [
    "compare",
    "explique",
    "por que",
    "analis",
    "código",
    "planeje",
    "escreva um",
    "resuma",
    "calcule",
]


def classificar(query: str) -> str:
    q = query.lower().strip()

    # Camada 0: regex de ação (prioridade máxima)
    negado = False
    for padrao, acao in PADROES_ACAO.items():
        if re.search(padrao, q):
            # "não desliga o wifi" casa com o regex, mas não é para executar
            if acao in camada_acoes.PALAVRAS and camada_acoes.comando_negado(q, padrao):
                negado = True
                break
            return Rota(f"acao:{acao}")

    # Camada 0.6B: ação em linguagem natural
    achado = None if negado else camada_acoes.classificar_acao(query.strip())
    if achado:
        return Rota(f"acao:{achado['acao']}", achado["parametros"])

    # Camada 1: heurística de complexidade
    num_palavras = len(q.split())
    eh_complexa = num_palavras > 25 or any(
        palavra in q for palavra in PALAVRAS_COMPLEXIDADE
    )
    if eh_complexa:
        return "modelo:3b"

    # Camada 2: fallback padrão
    return "modelo:1_5b"