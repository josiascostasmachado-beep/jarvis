"""Camada 0.6B: reconhece ações em linguagem natural com o qwen2.5-0.5b."""
import hashlib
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
from android_bridge import MAPA_APPS

PORTA = 8001
TIMEOUT_CLASSIFICAR = 4.0   # segundos; estourou, o fluxo segue sem a ação do 0.6B
PRESO_S = 30                # slot com is_processing por mais de isso = preso
FALHAS_SEGUIDAS = 3         # falhas seguidas reiniciam o servidor da porta 8001
LOG_CLASSIFICADOR = Path(__file__).resolve().parent.parent / "logs" / "classificador.jsonl"

# o modelo responde só um destes códigos; os parâmetros saem do texto, por regra
CODIGOS = {
    "abrir": "abrir_app",
    "wifi": "toggle_wifi",
    "midia": "controle_midia",
    "hora": "hora_atual",
    "netflix": "continuar_netflix",
    "clima": "clima",
}
GRAMATICA = "root ::= " + " | ".join(f'"{c}"' for c in [*CODIGOS, "nenhuma"])

SISTEMA = """Classifique a frase em uma ação do celular. Responda só o código.
Códigos:
abrir - abrir um aplicativo
wifi - ligar ou desligar wifi ou internet sem fio
midia - tocar, pausar, passar ou voltar música ou vídeo
hora - saber a hora
netflix - voltar a ver a série de onde parou
clima - previsão do tempo, chuva, frio, calor ou temperatura
nenhuma - conversa, pergunta ou pedido de ajuda"""

# exemplos como turnos de conversa: o modelo pequeno segue melhor (a ordem importa: terminar em ações)
EXEMPLOS = [
    ("quero entrar no spotify", "abrir"),
    ("qual a capital da França?", "nenhuma"),
    ("ativa a rede sem fio", "wifi"),
    ("pode parar o som um instante", "midia"),
    ("sabe me informar o horário?", "hora"),
    ("bora seguir vendo meu seriado", "netflix"),
    ("estou meio cansado hoje", "nenhuma"),
    ("mostra o facebook", "abrir"),
    ("me fala o horário", "hora"),
    ("tem previsão de sol no domingo?", "clima"),
    ("avança a música", "midia"),
    ("será que esfria hoje à noite?", "clima"),
    ("o que acha de viajar?", "nenhuma"),
    ("já é tarde? que horas?", "hora"),
    ("gostei do seu jeito", "nenhuma"),
    ("vai para a faixa de depois", "midia"),
    ("hoje vai dar praia?", "clima"),
    ("como vão ficar as nuvens em Curitiba?", "clima"),
    ("quanto tempo leva pra cozinhar feijão?", "nenhuma"),
    ("corta o wifi", "wifi"),
    ("pula essa canção", "midia"),
    ("que hora é essa?", "hora"),
    ("retomar o capítulo que parei", "netflix"),
    ("me dá uma dica de receita", "nenhuma"),
    ("quero usar o chrome", "abrir"),
    ("não quero mais o wifi", "wifi"),
    ("continua o som", "midia"),
    ("tem as horas aí?", "hora"),
    ("volta a faixa", "midia"),
    ("quero assistir o resto da minha série", "netflix"),
]

# o modelo pende para "nenhuma": um pequeno desconto no primeiro token ("nen", id 12495 no Qwen2.5).
# A conferência contra o texto, em interpretar(), segura o que sobrar de ação indevida.
VIES = [[12495, -1.0]]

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
    for frase, codigo in EXEMPLOS:
        mensagens.append({"role": "user", "content": frase})
        mensagens.append({"role": "assistant", "content": codigo})
    mensagens.append({"role": "user", "content": texto})
    payload = json.dumps({
        "messages": mensagens,
        "max_tokens": 6,
        "temperature": 0,
        "cache_prompt": True,
        "grammar": GRAMATICA,
        "logit_bias": VIES,
    }).encode("utf-8")
    req = urllib.request.Request(
        f"http://127.0.0.1:{PORTA}/v1/chat/completions",
        data=payload, headers={"Content-Type": "application/json"}, method="POST",
    )
    # 60s só no aquecimento (a 1ª chamada processa o prompt inteiro); na classificação, TIMEOUT_CLASSIFICAR
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))["choices"][0]["message"]["content"]


# palavra antes do nome do app, quando ele não é um dos conhecidos
VERBO_APP = re.compile(
    r"\b(?:abr\w+|entrar (?:no|na|em)|acessar|usar|mostra(?:r)?|inicia(?:r)?)\s+(?:(?:o|a)\s+)?(.+)", re.IGNORECASE)


def nome_do_app(texto: str) -> str:
    """Nome do app citado na frase ("" se não der para saber)."""
    t = _normalizar(texto)
    for nome in MAPA_APPS:
        if re.search(rf"\b{nome}\b", t):
            return nome
    achado = VERBO_APP.search(texto)
    nome = achado.group(1).strip(" ,.!?") if achado else ""
    nome = re.sub(r"(?:[\s,]+(?:por favor|pra mim|para mim|aí))+$", "", nome, flags=re.IGNORECASE)
    return nome if len(nome.split()) <= 3 else ""


# palavras que o texto precisa ter para as ações sem parâmetro (texto sem acentos)
CONFERIR = {
    "hora_atual": r"\bhoras?\b|\bhorario\b|\brelogio\b|\btime\b",
    "continuar_netflix": r"serie|seriado|assist|\bver\b|\bvendo\b|episodio|capitulo|continu|retom|\bparei\b|netflix",
}


def interpretar(resposta: str, texto: str):
    """Confere o código do modelo contra o texto. Retorna {"acao", "parametros"} ou None."""
    acao = CODIGOS.get(str(resposta).strip().lower())
    if acao is None:
        return None
    if acao in PALAVRAS:
        valor = valor_por_palavras(acao, texto)
        nome = "estado" if acao == "toggle_wifi" else "acao"
        return {"acao": acao, "parametros": {nome: valor}} if valor else None
    if acao == "abrir_app":
        nome = nome_do_app(texto)
        return {"acao": acao, "parametros": {"nome_app": nome}} if nome else None
    if acao == "clima":  # o 0.5B erra fácil: a frase precisa falar de tempo/chuva/temperatura
        if not clima.plausivel(texto):
            return None
        return {"acao": acao, "parametros": clima.parametros_do_modelo({}, texto)}
    t = _normalizar(texto)
    if acao == "continuar_netflix" and re.search(r"\babr(?:e|a|i|ir)\b", t):  # "abre a netflix" é só abrir
        return interpretar("abrir", texto)
    if not re.search(CONFERIR[acao], t):  # ação sem parâmetro: o texto precisa falar dela
        return None
    return {"acao": acao, "parametros": {}}


# ---- cache do prompt fixo em disco (--slot-save-path no start_model.sh): o aquecimento não reprocessa os exemplos
MODELO = Path(__file__).resolve().parent.parent / "models" / "qwen2.5-0.5b-instruct-q4_k_m.gguf"
DIR_CACHE = Path(__file__).resolve().parent.parent / "models" / "cache_05b"


def _arquivo_cache() -> str:
    """Nome que muda junto com o prompt ou o modelo: cache velho nunca é reaproveitado."""
    try:
        tamanho = MODELO.stat().st_size
    except OSError:
        tamanho = 0
    base = json.dumps([SISTEMA, EXEMPLOS, tamanho], ensure_ascii=False)
    return f"prompt-{hashlib.sha1(base.encode()).hexdigest()[:12]}.bin"


def _slot(operacao: str, arquivo: str) -> dict:
    req = urllib.request.Request(f"http://127.0.0.1:{PORTA}/slots/0?action={operacao}",
                                 data=json.dumps({"filename": arquivo}).encode(),
                                 headers={"Content-Type": "application/json"}, method="POST")
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8"))


def restaurar_cache() -> bool:
    try:
        return _slot("restore", _arquivo_cache()).get("n_restored", 0) > 0
    except (OSError, ValueError, AttributeError):
        return False  # sem arquivo, servidor sem suporte ou arquivo estragado: processa o prompt


def salvar_cache() -> None:
    arquivo = _arquivo_cache()
    try:
        _slot("save", arquivo)
        for velho in DIR_CACHE.glob("prompt-*.bin"):
            if velho.name != arquivo:
                velho.unlink()
    except (OSError, ValueError) as erro:
        _registrar("cache_nao_salvo", erro=str(erro))


def aquecer() -> str:
    """Sobe o 0.6B e deixa o prompt fixo em cache (do disco, se houver; senão processa e salva)."""
    erro = garantir_classificador()
    if erro:
        return erro
    restaurado = restaurar_cache()
    try:
        _perguntar("oi")
    except (OSError, ValueError, KeyError, IndexError, TypeError) as erro:
        return f"[0.6B] falha ao aquecer: {erro}"
    if not restaurado:
        salvar_cache()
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
    """Reinicia só o servidor da porta 8001 (nunca o de conversa). No máximo uma vez por minuto."""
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
