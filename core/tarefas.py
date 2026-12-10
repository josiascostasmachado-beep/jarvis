"""Lista de tarefas do Jarvis: roteiros passo a passo (com retomada) e recorrências.

Roteiro: o usuário diz o que quer ("cria uma tarefa: abre o Spotify, toca música e me diz a previsão"),
o 1.5B quebra o pedido em passos curtos e cada passo roda pelo mesmo caminho de um comando falado.
O estado de cada passo fica em memory/tarefas.json; se um passo falha, a tarefa pausa e
"continua a tarefa" retoma do passo que parou (inclusive depois de reiniciar o Jarvis).

Recorrência: um comando ou uma coleta que roda sozinho a cada intervalo ("a cada 30 minutos verifica o
WhatsApp", "todo dia às 8 me diz a previsão do tempo"). O agendador roda em segundo plano e só executa
um comando quando o Jarvis não está atendendo nada.

Uso no terminal:
    python3 core/tarefas.py lista
    python3 core/tarefas.py nova "abre o spotify e depois me diz que horas são"
    python3 core/tarefas.py recorrencia "a cada 15 minutos verifica o whatsapp"
    python3 core/tarefas.py cancelar 3
    python3 core/tarefas.py coletar whatsapp
"""
import json
import os
import re
import subprocess
import sys
import threading
import time
import unicodedata
from datetime import datetime, timedelta
from pathlib import Path

DIR_MEMORIA = Path(__file__).resolve().parent.parent / "memory"
ARQUIVO = DIR_MEMORIA / "tarefas.json"
DIR_COLETAS = DIR_MEMORIA / "coletas"

MAX_PASSOS = 8
INTERVALO_MINIMO_S = 5 * 60
ADIAR_SE_OCUPADO_S = 60
CHECAR_A_CADA_S = 30
FALHAS_PARA_PAUSAR = 5        # recorrência que falha tantas vezes seguidas é pausada
GUARDAR_POR_COLETA = 200      # itens mantidos por arquivo de coleta

_trava = threading.RLock()     # protege o arquivo (voz e agendador escrevem)


# ---------------------------------------------------------------- persistência

def _vazio():
    return {"proximo_id": 1, "tarefas": []}


def carregar():
    with _trava:
        if not ARQUIVO.exists():
            dados = _vazio()
            _criar_coletas_padrao(dados)
            salvar(dados)
            return dados
        try:
            return json.loads(ARQUIVO.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            # arquivo corrompido: guarda uma cópia e recomeça, sem derrubar a voz
            try:
                ARQUIVO.replace(ARQUIVO.with_suffix(f".corrompido-{int(time.time())}.json"))
            except OSError:
                pass
            return _vazio()


def salvar(dados):
    """Escrita atômica: grava num temporário e troca, para não perder a lista se o processo cair no meio."""
    with _trava:
        ARQUIVO.parent.mkdir(parents=True, exist_ok=True)
        temp = ARQUIVO.with_suffix(".tmp")
        temp.write_text(json.dumps(dados, ensure_ascii=False, indent=1), encoding="utf-8")
        os.replace(temp, ARQUIVO)


def _agora():
    return datetime.now().isoformat(timespec="seconds")


def _nova(dados, **campos):
    tarefa = {"id": dados["proximo_id"], "criada": _agora(), "atualizada": _agora(), **campos}
    dados["proximo_id"] += 1
    dados["tarefas"].append(tarefa)
    return tarefa


def _achar(dados, id_):
    return next((t for t in dados["tarefas"] if t["id"] == id_), None)


# ---------------------------------------------------------------- texto

NUMEROS = {"um": 1, "uma": 1, "dois": 2, "duas": 2, "tres": 3, "quatro": 4, "cinco": 5, "seis": 6,
           "sete": 7, "oito": 8, "nove": 9, "dez": 10, "quinze": 15, "vinte": 20, "trinta": 30,
           "quarenta": 40, "cinquenta": 50, "meia": 30}


def normalizar(texto):
    """Mesmo critério do router: minúsculas, sem acentos, "e-mail" -> "email", sem pontuação."""
    t = unicodedata.normalize("NFKD", texto.casefold())
    t = "".join(c for c in t if not unicodedata.combining(c))
    t = re.sub(r"\bwi[\s-]*fi\b", "wifi", t)
    t = re.sub(r"\be[\s-]*mails?\b", "email", t)
    t = re.sub(r"[^\w\s]", " ", t)
    return re.sub(r"\s+", " ", t).strip()


def _numero(palavra):
    if palavra is None:
        return None
    if palavra.isdigit():
        return int(palavra)
    return NUMEROS.get(palavra)


def _resto_original(original, normalizado, inicio):
    """O trecho do texto original que corresponde a normalizado[inicio:] (conta palavras)."""
    pular = len(normalizado[:inicio].split())
    palavras = original.split()
    return " ".join(palavras[pular:]).strip(" ,.:;!?") if pular < len(palavras) else ""


# ---------------------------------------------------------------- roteiros

SISTEMA_ROTEIRO = (
    "Você monta roteiros para o Jarvis, um assistente de voz no celular. Divida o pedido em passos curtos, "
    "na ordem em que devem ser feitos. Cada passo é UMA ordem simples, escrita como o usuário falaria, por exemplo: "
    "\"abre o Spotify\", \"liga o wifi\", \"pausa a música\", \"que horas são\", \"qual a previsão do tempo\", "
    "\"continua a minha série\", ou uma pergunta curta. "
    f"No máximo {MAX_PASSOS} passos. Responda só com a lista numerada, um passo por linha, sem comentários."
)
LINHA_NUMERADA = re.compile(r"^\s*(?:\d+\s*[.)\-:]|[-*•])\s*(.+?)\s*$")
SEPARADORES = re.compile(r"\s*(?:[;,]\s*(?:e\s+)?(?:depois\s+|em seguida\s+|então\s+)?|\s+e depois\s+|\s+depois\s+|\s+em seguida\s+|\s+e então\s+|\s+e\s+(?=(?:abre|abra|liga|ligue|desliga|desligue|toca|toque|pausa|pause|me diz|diz|fala|continua|verifica|olha)\b))", re.IGNORECASE)


def dividir_simples(pedido):
    """Sem modelo: corta nas vírgulas e nos "e depois"/"em seguida"."""
    partes = [p.strip(" .!?") for p in SEPARADORES.split(pedido)]
    return [p for p in partes if p][:MAX_PASSOS]


def gerar_roteiro(pedido, chamar=None):
    """Passos para o pedido. chamar(prompt, contexto) -> texto; padrão: o 1.5B local.
    Se o modelo falhar ou devolver lixo, cai na divisão simples."""
    if chamar is None:
        import llm_client
        chamar = lambda prompt, contexto: llm_client.chamar_modelo(8081, prompt, contexto)  # noqa: E731
    try:
        resposta = chamar(f"Pedido: {pedido}", SISTEMA_ROTEIRO) or ""
    except Exception:
        resposta = ""
    passos = []
    if not resposta.startswith("Erro"):
        for linha in resposta.splitlines():
            achado = LINHA_NUMERADA.match(linha)
            if achado:
                passo = achado.group(1).strip(" \"'.")
                if passo:
                    passos.append(passo)
    return passos[:MAX_PASSOS] or dividir_simples(pedido) or [pedido.strip()]


def criar_roteiro(pedido, passos):
    with _trava:
        dados = carregar()
        tarefa = _nova(dados, tipo="roteiro", titulo=pedido[:80], pedido=pedido, estado="ativa",
                       passos=[{"texto": p, "estado": "pendente", "resultado": None, "ts": None} for p in passos])
        salvar(dados)
        return tarefa


FALHOU = re.compile(r"^(Erro|Não |Nao |O celular está bloqueado|Demorei|App não|\[ação reconhecida)")


def passo_falhou(resposta):
    return not resposta or bool(FALHOU.match(str(resposta)))


def executar(id_, executor):
    """Roda os passos pendentes em ordem. Para no primeiro que falhar (a tarefa fica pausada).
    executor(texto) -> resposta: o mesmo caminho de um comando falado. Devolve o resumo para falar."""
    with _trava:
        dados = carregar()
        tarefa = _achar(dados, id_)
        if not tarefa or tarefa.get("tipo") != "roteiro":
            return f"Não achei a tarefa {id_}."
        if tarefa["estado"] in ("concluida", "cancelada"):
            return f"A tarefa {id_} já está {tarefa['estado'].replace('concluida', 'concluída')}."
        tarefa["estado"] = "ativa"
        salvar(dados)

    feitos = 0
    for indice, passo in enumerate(tarefa["passos"]):
        if passo["estado"] == "feito":
            continue
        print(f"[tarefa {id_}] passo {indice + 1}/{len(tarefa['passos'])}: {passo['texto']}", flush=True)
        if eh_comando(passo["texto"]):  # um passo não cria nem mexe em outra tarefa
            resposta = "Não executo comando de tarefa dentro de uma tarefa."
        else:
            try:
                resposta = executor(passo["texto"])
            except Exception as erro:
                resposta = f"Erro: {erro}"
        with _trava:
            dados = carregar()
            tarefa = _achar(dados, id_)
            if tarefa is None or tarefa["estado"] == "cancelada":
                return f"A tarefa {id_} foi cancelada no meio."
            atual = tarefa["passos"][indice]
            atual.update(resultado=str(resposta)[:300], ts=_agora(),
                         estado="falhou" if passo_falhou(resposta) else "feito")
            tarefa["atualizada"] = _agora()
            if atual["estado"] == "falhou":
                tarefa["estado"] = "pausada"
                salvar(dados)
                return (f"Parei no passo {indice + 1} da tarefa {id_}, {passo['texto']}: {resposta} "
                        f"Quando quiser, diga continua a tarefa {id_}.")
            salvar(dados)
        feitos += 1

    with _trava:
        dados = carregar()
        tarefa = _achar(dados, id_)
        if tarefa:
            tarefa["estado"] = "concluida"
            tarefa["atualizada"] = _agora()
            salvar(dados)
    return f"Tarefa {id_} concluída, {feitos} passo{'s' if feitos != 1 else ''} feito{'s' if feitos != 1 else ''}."


def pendentes():
    """Roteiros ativos ou pausados, com passos por fazer (para retomar)."""
    return [t for t in carregar()["tarefas"] if t.get("tipo") == "roteiro" and t["estado"] in ("ativa", "pausada")]


# ---------------------------------------------------------------- recorrências

UNIDADES = {"minuto": 60, "minutos": 60, "min": 60, "hora": 3600, "horas": 3600, "h": 3600, "dia": 86400, "dias": 86400}
A_CADA = re.compile(r"\ba cada (?:(\w+) )?(minutos?|min|horas?|h|dias?)\b")
DE_HORA = re.compile(r"\b(?:de hora em hora|toda hora|todas as horas)\b")
DIARIO = re.compile(r"\b(?:todo dia|todos os dias|diariamente|toda manha|toda noite)\b")
HORARIO = re.compile(r"\b(?:as|a) (\d{1,2})(?: ?h| horas?)?(?: e)?(?: (\d{2}))?\b")
QUANDO = re.compile(r"(?:%s|%s|%s)(?: (?:as|a) \d{1,2}(?: ?h| horas?)?(?: e)?(?: \d{2})?\b)?" % (A_CADA.pattern, DE_HORA.pattern, DIARIO.pattern))
COLETA = re.compile(r"\b(?:colet|verific|chec|olh|le|ler|ve|ver|busc|pega)\w*\b.*\b(whatsapp|zap|email|notificac\w*)\b"
                    r"|\b(?:mensagens|novidades) do (whatsapp|zap|email)\b")


def interpretar_recorrencia(texto):
    """Do texto falado: {"intervalo_s", "horario", "acao"} ou None se não houver quando."""
    q = normalizar(texto)
    intervalo, horario = None, None
    if (m := A_CADA.search(q)):
        n = _numero(m.group(1)) if m.group(1) else 1
        if n is None:
            return None
        intervalo = n * UNIDADES[m.group(2)]
    elif DE_HORA.search(q):
        intervalo = 3600
    elif DIARIO.search(q):
        intervalo = 86400
        if (h := HORARIO.search(q)):
            hora, minuto = int(h.group(1)), int(h.group(2) or 0)
            if hora < 24 and minuto < 60:
                horario = f"{hora:02d}:{minuto:02d}"
    if intervalo is None:
        return None
    intervalo = max(intervalo, INTERVALO_MINIMO_S)

    # o comando é o texto sem o "quando" e sem o "cria uma recorrência"
    sem_quando = QUANDO.sub(" ", q)
    sem_quando = re.sub(r"^\s*(?:cri\w*|nov\w*|adiciona\w*|coloca\w*|agenda\w*)?\s*(?:uma )?(?:recorrencia|tarefa recorrente|rotina)?\s*(?:de |pra |para )?", "", sem_quando)
    comando = re.sub(r"\s+", " ", sem_quando).strip()
    if not comando:
        return None
    if (c := COLETA.search(comando)):
        alvo = (c.group(1) or c.group(2)).replace("zap", "whatsapp")
        acao = {"coletor": "notificacoes" if alvo.startswith("notificac") else alvo}
    else:
        acao = {"comando": comando}
    return {"intervalo_s": intervalo, "horario": horario, "acao": acao}


def _proxima(intervalo_s, horario, depois_de=None):
    base = datetime.fromtimestamp(depois_de or time.time())
    if horario:
        hora, minuto = map(int, horario.split(":"))
        alvo = base.replace(hour=hora, minute=minuto, second=0, microsecond=0)
        if alvo <= base:
            alvo += timedelta(days=1)
        return alvo.timestamp()
    return base.timestamp() + intervalo_s


def criar_recorrencia(titulo, intervalo_s, acao, horario=None, dados=None, imediata=False):
    with _trava:
        salvar_no_fim = dados is None
        dados = dados if dados is not None else carregar()
        tarefa = _nova(dados, tipo="recorrente", titulo=titulo[:80], estado="ativa", acao=acao,
                       intervalo_s=intervalo_s, horario=horario,
                       proxima=time.time() + 60 if imediata else _proxima(intervalo_s, horario),
                       ultima=None, ultima_resposta=None, falhas=0)
        if salvar_no_fim:
            salvar(dados)
        return tarefa


def _criar_coletas_padrao(dados):
    """Na primeira vez: coleta das notificações de WhatsApp e e-mail a cada 15 min (só lê; pode cancelar)."""
    for alvo in ("whatsapp", "email"):
        criar_recorrencia(f"coletar {alvo}", 15 * 60, {"coletor": alvo}, dados=dados, imediata=True)


def recorrencias():
    return [t for t in carregar()["tarefas"] if t.get("tipo") == "recorrente" and t["estado"] == "ativa"]


def _descrever_intervalo(t):
    if t.get("horario"):
        return f"todo dia às {t['horario']}"
    s = t["intervalo_s"]
    if s % 86400 == 0:
        n, u = s // 86400, "dia"
    elif s % 3600 == 0:
        n, u = s // 3600, "hora"
    else:
        n, u = s // 60, "minuto"
    return f"a cada {u}" if n == 1 else f"a cada {n} {u}s"


# ---------------------------------------------------------------- coletores

# pacotes Android cujas notificações contam como cada fonte
PACOTES = {
    "whatsapp": ("com.whatsapp", "com.whatsapp.w4b"),
    "email": ("com.google.android.gm", "com.microsoft.office.outlook", "com.samsung.android.email.provider",
              "com.android.email", "com.yahoo.mobile.client.android.mail", "ch.protonmail.android"),
}


def _ler_notificacoes():
    """termux-notification-list (pacote termux-api). Precisa do acesso a notificações liberado
    para o Termux:API em Configurações > Apps > Acesso especial > Acesso a notificações."""
    r = subprocess.run(["termux-notification-list"], capture_output=True, text=True, timeout=20)
    if r.returncode != 0:
        raise RuntimeError((r.stderr or r.stdout).strip() or f"código {r.returncode}")
    lista = json.loads(r.stdout or "[]")
    if not isinstance(lista, list):
        raise RuntimeError(f"resposta inesperada: {str(lista)[:120]}")
    return lista


def coletar(fonte, ler=_ler_notificacoes):
    """Lê as notificações da fonte e guarda as novas em memory/coletas/<fonte>.jsonl. Devolve quantas novas."""
    pacotes = PACOTES.get(fonte)
    itens = [n for n in ler() if pacotes is None or n.get("packageName") in pacotes]
    arquivo = DIR_COLETAS / f"{fonte}.jsonl"
    DIR_COLETAS.mkdir(parents=True, exist_ok=True)
    antigos = []
    if arquivo.exists():
        for linha in arquivo.read_text(encoding="utf-8").splitlines():
            try:
                antigos.append(json.loads(linha))
            except ValueError:
                continue
    vistos = {(a.get("key"), a.get("when"), a.get("content")) for a in antigos}
    novos = []
    for n in itens:
        item = {"key": n.get("key"), "when": n.get("when"), "app": n.get("packageName"),
                "titulo": n.get("title"), "content": n.get("content"), "coletado": _agora()}
        if (item["key"], item["when"], item["content"]) not in vistos:
            vistos.add((item["key"], item["when"], item["content"]))
            novos.append(item)
    if novos:
        todos = (antigos + novos)[-GUARDAR_POR_COLETA:]
        temp = arquivo.with_suffix(".tmp")
        temp.write_text("".join(json.dumps(a, ensure_ascii=False) + "\n" for a in todos), encoding="utf-8")
        os.replace(temp, arquivo)
    return len(novos)


def ultimos_coletados(fonte, n=5):
    arquivo = DIR_COLETAS / f"{fonte}.jsonl"
    if not arquivo.exists():
        return []
    itens = []
    for linha in arquivo.read_text(encoding="utf-8").splitlines()[-n:]:
        try:
            itens.append(json.loads(linha))
        except ValueError:
            continue
    return itens


def resumo_coletas(fontes=("whatsapp", "email"), n=3, limite=400):
    """Texto curto com as últimas mensagens coletadas, para dar contexto à conversa."""
    partes = []
    for fonte in fontes:
        itens = ultimos_coletados(fonte, n)
        if itens:
            linhas = "; ".join(f"{i.get('titulo') or '?'}: {(i.get('content') or '')[:80]}" for i in itens)
            partes.append(f"{fonte}: {linhas}")
    return " | ".join(partes)[:limite]


def _falar_coleta(fonte):
    itens = ultimos_coletados(fonte, 3)
    nome = "e-mail" if fonte == "email" else fonte
    if not itens:
        return f"Ainda não coletei nada do {nome}."
    return f"Últimas do {nome}: " + "; ".join(f"{i.get('titulo') or 'sem título'}, {(i.get('content') or '')[:80]}" for i in itens)


# ---------------------------------------------------------------- agendador

def _rodar_recorrencia(tarefa, executor, ocupado):
    """Roda uma recorrência vencida. Devolve (resposta, rodou). Comando só roda se o Jarvis está livre."""
    acao = tarefa["acao"]
    if "coletor" in acao:
        novos = coletar(acao["coletor"])
        return f"{novos} novas", True
    if ocupado is not None and not ocupado.acquire(blocking=False):
        return None, False
    try:
        return executor(acao["comando"]), True
    finally:
        if ocupado is not None:
            ocupado.release()


def checar_agora(executor, ocupado=None, agora=None):
    """Uma passada do agendador: roda o que venceu e reagenda. Devolve a lista de (id, resposta)."""
    agora = agora or time.time()
    feitas = []
    for tarefa in recorrencias():
        if tarefa["proxima"] > agora:
            continue
        try:
            resposta, rodou = _rodar_recorrencia(tarefa, executor, ocupado)
            erro = None
        except Exception as e:
            resposta, rodou, erro = f"Erro: {e}", True, e
        with _trava:
            dados = carregar()
            atual = _achar(dados, tarefa["id"])
            if atual is None or atual["estado"] != "ativa":
                continue
            if not rodou:
                atual["proxima"] = agora + ADIAR_SE_OCUPADO_S
            else:
                atual["ultima"] = _agora()
                atual["ultima_resposta"] = str(resposta)[:300]
                atual["falhas"] = atual.get("falhas", 0) + 1 if (erro or passo_falhou(resposta)) else 0
                if atual["falhas"] >= FALHAS_PARA_PAUSAR:
                    atual["estado"] = "pausada"
                atual["proxima"] = _proxima(atual["intervalo_s"], atual.get("horario"), agora)
                feitas.append((atual["id"], resposta))
            atual["atualizada"] = _agora()
            salvar(dados)
    return feitas


def iniciar_agendador(executor, ocupado=None):
    """Thread que checa as recorrências a cada 30 s. ocupado: trava do atendimento (comando só roda com ela livre)."""
    def laco():
        while True:
            try:
                for id_, resposta in checar_agora(executor, ocupado):
                    print(f"[recorrência {id_}] {resposta}", flush=True)
            except Exception as erro:
                print(f"[recorrência] erro no agendador: {erro}", flush=True)
            time.sleep(CHECAR_A_CADA_S)
    thread = threading.Thread(target=laco, daemon=True, name="agendador-tarefas")
    thread.start()
    return thread


# ---------------------------------------------------------------- comandos falados

CRIAR = re.compile(r"\b(?:cri[ae]r?|nova|novo|mont[ae]r?|fa[cz]a?|prepar[ae]r?)\b (?:uma |um )?(?:nova )?(?:tarefa|roteiro|lista de tarefas)\b(?: (?:pra|para|de|que))?")
LISTAR = re.compile(r"\b(?:lista|listar|liste|quais (?:sao )?(?:as |os )?|mostr[ae]r?|le|ler|minhas|meus)\b.*\b(tarefas|roteiros|recorrencias|rotinas)\b")
CONTINUAR = re.compile(r"\b(?:continu\w*|retom\w*|segue|seguir)\b (?:a |o )?(?:tarefa|roteiro)\b(?: (?:numero )?(\w+))?")
CANCELAR = re.compile(r"\b(?:cancel\w*|apag\w*|remov\w*|exclu\w*|tir\w*|par\w*)\b (?:a |o )?(tarefa|roteiro|recorrencia|rotina)\b(?: (?:numero )?(\w+))?")
CRIAR_RECORRENCIA = re.compile(r"\b(?:recorrencia|rotina|tarefa recorrente)\b|^(?:%s|%s|%s)" % (A_CADA.pattern, DE_HORA.pattern, DIARIO.pattern))
PERGUNTA_COLETA = re.compile(r"\b(?:o que (?:chegou|tem)|novidades|mensagens|ultim\w*)\b.*\b(whatsapp|zap|email)\b")


def eh_comando(texto):
    """O texto é um comando da lista de tarefas? (o router consulta antes das outras ações)"""
    return interpretar(texto) is not None


def interpretar(texto):
    """(comando, argumento) ou None. Comandos: nova, recorrencia, listar, continuar, cancelar, coleta."""
    q = normalizar(texto)
    if (m := CANCELAR.search(q)):
        return ("cancelar", (m.group(1), _numero(m.group(2)) if m.group(2) else None))
    if (m := CONTINUAR.search(q)):
        return ("continuar", _numero(m.group(1)) if m.group(1) else None)
    if (m := LISTAR.search(q)):
        return ("listar", "recorrencias" if m.group(1) in ("recorrencias", "rotinas") else "tarefas")
    if CRIAR_RECORRENCIA.search(q) and interpretar_recorrencia(texto):
        return ("recorrencia", texto)
    if (m := CRIAR.search(q)):
        return ("nova", _resto_original(texto, q, m.end()))
    if (m := PERGUNTA_COLETA.search(q)):
        return ("coleta", m.group(1).replace("zap", "whatsapp"))
    return None


def _listar(tipo):
    dados = carregar()
    if tipo == "recorrencias":
        itens = [t for t in dados["tarefas"] if t.get("tipo") == "recorrente" and t["estado"] in ("ativa", "pausada")]
        if not itens:
            return "Nenhuma recorrência ativa."
        return "Recorrências: " + "; ".join(
            f"{t['id']}, {t['titulo']}, {_descrever_intervalo(t)}{' (pausada)' if t['estado'] == 'pausada' else ''}"
            for t in itens) + "."
    itens = [t for t in dados["tarefas"] if t.get("tipo") == "roteiro" and t["estado"] in ("ativa", "pausada")]
    if not itens:
        return "Nenhuma tarefa em andamento."
    partes = []
    for t in itens:
        feitos = sum(p["estado"] == "feito" for p in t["passos"])
        partes.append(f"{t['id']}, {t['titulo']}, {feitos} de {len(t['passos'])} passos"
                      f"{', pausada' if t['estado'] == 'pausada' else ''}")
    return "Tarefas: " + "; ".join(partes) + "."


def _cancelar(tipo, id_):
    tipos = ("recorrente",) if tipo in ("recorrencia", "rotina") else ("roteiro",)
    with _trava:
        dados = carregar()
        candidatos = [t for t in dados["tarefas"] if t.get("tipo") in tipos and t["estado"] in ("ativa", "pausada")]
        if id_ is None:
            if len(candidatos) != 1:
                return f"Qual número? {_listar('recorrencias' if 'recorrente' in tipos else 'tarefas')}"
            tarefa = candidatos[0]
        else:
            tarefa = next((t for t in candidatos if t["id"] == id_), None)
            if tarefa is None:
                return f"Não achei {'a recorrência' if 'recorrente' in tipos else 'a tarefa'} {id_}."
        tarefa["estado"] = "cancelada"
        tarefa["atualizada"] = _agora()
        salvar(dados)
    return f"Cancelei {'a recorrência' if 'recorrente' in tipos else 'a tarefa'} {tarefa['id']}, {tarefa['titulo']}."


def responder(texto, executor, chamar=None):
    """Atende um comando da lista de tarefas. executor roda cada passo (o processar do main)."""
    achado = interpretar(texto)
    if achado is None:
        return "Não entendi o comando de tarefa."
    comando, arg = achado

    if comando == "listar":
        return _listar(arg)
    if comando == "cancelar":
        return _cancelar(*arg)
    if comando == "coleta":
        return _falar_coleta(arg)
    if comando == "continuar":
        abertas = pendentes()
        if arg is None:
            if not abertas:
                return "Nenhuma tarefa para continuar."
            arg = abertas[-1]["id"]
        return executar(arg, executor)
    if comando == "recorrencia":
        r = interpretar_recorrencia(arg)
        titulo = f"coletar {r['acao']['coletor']}" if "coletor" in r["acao"] else r["acao"]["comando"]
        tarefa = criar_recorrencia(titulo, r["intervalo_s"], r["acao"], r["horario"])
        return f"Recorrência {tarefa['id']} criada: {titulo}, {_descrever_intervalo(tarefa)}."
    # nova
    if not arg:
        return "Me diga o que a tarefa deve fazer, por exemplo: cria uma tarefa de abrir o Spotify e tocar música."
    passos = gerar_roteiro(arg, chamar)
    tarefa = criar_roteiro(arg, passos)
    print(f"[tarefa {tarefa['id']}] roteiro: " + " | ".join(passos), flush=True)
    inicio = f"Montei a tarefa {tarefa['id']} com {len(passos)} passo{'s' if len(passos) != 1 else ''}. "
    return inicio + executar(tarefa["id"], executor)


# ---------------------------------------------------------------- terminal

def _cli(args):
    if not args or args[0] in ("lista", "listar"):
        print(_listar("tarefas"))
        print(_listar("recorrencias"))
        return
    cmd, resto = args[0], " ".join(args[1:])
    if cmd == "nova":
        passos = gerar_roteiro(resto)
        tarefa = criar_roteiro(resto, passos)
        print(f"Tarefa {tarefa['id']} criada (rode pelo Jarvis com 'continua a tarefa {tarefa['id']}'):")
        for i, p in enumerate(passos, 1):
            print(f"  {i}. {p}")
    elif cmd == "recorrencia":
        print(responder(resto, executor=lambda t: t))
    elif cmd == "cancelar" and resto.isdigit():
        tarefa = _achar(carregar(), int(resto))
        tipo = "recorrencia" if tarefa and tarefa.get("tipo") == "recorrente" else "tarefa"
        print(_cancelar(tipo, int(resto)))
    elif cmd == "coletar" and resto:
        print(f"{coletar(resto)} novas em {DIR_COLETAS / (resto + '.jsonl')}")
    else:
        print(__doc__)


if __name__ == "__main__":
    _cli(sys.argv[1:])
