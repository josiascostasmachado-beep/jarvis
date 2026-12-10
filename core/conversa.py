"""Conversa com o modelo local: prompt fixo primeiro (reaproveita o cache), memória depois."""
import hashlib
import json
import re
import urllib.request
from pathlib import Path

import llm_client
import memoria
import tarefas

PORTA = 8081
MODELO = Path(__file__).resolve().parent.parent / "models" / "qwen2.5-1.5b-instruct-q4_k_m.gguf"
DIR_CACHE = MODELO.parent / "cache_conversa"

# prefixo fixo: nada que mude de uma pergunta para outra entra aqui
SISTEMA = (
    "Você é o Jarvis, assistente pessoal de voz de Josias. Responda em português do Brasil, "
    "em 1 a 3 frases curtas, próprias para serem faladas: sem listas, sem marcação e sem emojis. "
    "Seja direto e prático. Se algo parecer arriscado ou mal pensado, diga isso. "
    "Se não souber, diga que não sabe."
)
LIMITE_MEMORIA = 1500  # caracteres, cerca de 500 tokens


def mensagens(pergunta, trocas=None, perfil=None):
    """Mensagens do chat: sistema fixo, depois o perfil e as últimas trocas (no máximo ~500 tokens)."""
    if trocas is None:
        trocas = memoria.ultimas_trocas(2)
    if perfil is None:
        perfil = _perfil()
    resto = LIMITE_MEMORIA - len(perfil)
    historico = []
    for troca in reversed(trocas):  # as mais recentes têm prioridade
        tamanho = len(troca["pergunta"]) + len(troca["resposta"])
        if tamanho > resto:
            break
        resto -= tamanho
        historico[:0] = [{"role": "user", "content": troca["pergunta"]},
                         {"role": "assistant", "content": troca["resposta"]}]
    atual = f"(Sobre Josias: {perfil})\n{pergunta}" if perfil else pergunta
    if FALA_DE_MENSAGENS.search(tarefas.normalizar(pergunta)):  # só quando a pergunta é sobre isso: cada token custa no 1.5B
        coletado = tarefas.resumo_coletas()
        if coletado:
            atual = f"(Últimas notificações coletadas: {coletado})\n{atual}"
    return [{"role": "system", "content": SISTEMA}, *historico, {"role": "user", "content": atual}]


FALA_DE_MENSAGENS = re.compile(r"\b(?:whatsapp|zap|email|mensage\w*|recado\w*|notificac\w*|me mandou|mandaram)\b")


def _perfil():
    """O perfil sem o título e os comentários; vazio enquanto não houver nada anotado."""
    arquivo = memoria.MEMORY_DIR / "perfil_usuario.md"
    if not arquivo.exists():
        return ""
    linhas = [x.strip() for x in arquivo.read_text(encoding="utf-8").splitlines()]
    return " ".join(x for x in linhas if x and not x.startswith(("#", "<!--")))[:600]


FIM_DE_FRASE = re.compile(r"[.!?…]+[\"')\]]*\s+|\n+")
PAUSA = re.compile(r"[,;:]\s+")  # só no primeiro trecho: começa a falar sem esperar o ponto
MINIMO_PRIMEIRO = 8  # caracteres


def _corte(texto, primeiro):
    """Posição onde o trecho já pode ser falado, ou None."""
    achados = [m.end() for m in FIM_DE_FRASE.finditer(texto) if m.end() > 3]
    if primeiro:
        achados += [m.end() for m in PAUSA.finditer(texto) if m.start() >= MINIMO_PRIMEIRO]
    return min(achados, default=None)


def trechos(pedacos):
    """Junta os pedaços do streaming e entrega cada trecho assim que fecha."""
    acumulado, primeiro = "", True
    for pedaco in pedacos:
        acumulado += pedaco
        while (fim := _corte(acumulado, primeiro)) is not None:
            trecho, acumulado = acumulado[:fim].strip(), acumulado[fim:]
            if trecho:
                primeiro = False
                yield trecho
    if acumulado.strip():
        yield acumulado.strip()


def _arquivo_cache():
    marca = f"{SISTEMA}{MODELO.name}{MODELO.stat().st_size if MODELO.exists() else 0}"
    return f"prompt-{hashlib.sha1(marca.encode()).hexdigest()[:12]}.bin"


def _slot(operacao, arquivo):
    req = urllib.request.Request(f"http://127.0.0.1:{PORTA}/slots/0?action={operacao}",
                                 json.dumps({"filename": arquivo}).encode(), {"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return resp.status == 200
    except OSError:
        return False


def aquecer():
    """Sobe o servidor de conversa (independente do Python) e deixa o prompt fixo processado,
    restaurando-o do disco quando já foi salvo. Retorna "" ou a mensagem de erro."""
    erro = llm_client._garantir_modelo(PORTA)
    if erro:
        return erro
    arquivo = _arquivo_cache()
    restaurado = (DIR_CACHE / arquivo).exists() and _slot("restore", arquivo)
    resposta = "".join(llm_client.stream(PORTA, mensagens("oi", trocas=[], perfil=""), max_tokens=1))
    if resposta.startswith("Erro"):
        return resposta
    if not restaurado and _slot("save", arquivo):
        for velho in DIR_CACHE.glob("prompt-*.bin"):
            if velho.name != arquivo:
                velho.unlink(missing_ok=True)
    return ""
