"""Previsão do tempo pela Open-Meteo (sem chave). Só responde com dado que veio da API."""
import json
import re
import time
import unicodedata
import urllib.parse
import urllib.request
from datetime import date

GEOCODING = "https://geocoding-api.open-meteo.com/v1/search"
PREVISAO = "https://api.open-meteo.com/v1/forecast"
TIMEOUT_S = 6
CACHE_S = 15 * 60

CIDADE_PADRAO = {"nome": "Içara", "lat": -28.71333, "lon": -49.3}

SEM_CONEXAO = "Não consegui ver a previsão agora, estou sem conexão."
FORA_DO_ALCANCE = "Só consigo ver a previsão de hoje até os próximos sete dias, um dia de cada vez."


def _normalizar(texto):
    # a mesma do router; importada aqui dentro porque o router importa este módulo
    from router import normalizar
    return normalizar(texto)


# ---- é pergunta de clima? (texto já normalizado) ----
_MOMENTO = (r"(?:hoje|agora|amanha|depois de amanha|la fora|em|no|na|pro|pra|para|"
            r"segunda|terca|quarta|quinta|sexta|sabado|domingo|nesse|neste|nessa|nesta|esse|essa)")

# nunca é clima, mesmo com palavra de clima na frase
_NAO_CLIMA = re.compile(
    r"\bquanto tempo\b|\btempo todo\b"
    r"|\b(?:musica|faixa|video|serie|episodio|filme|playlist)\b"
    r"|\b(?:o que e|o que significa|explique|me explica|por que|como funciona)\b"
    r"|\bclima (?:organizacional|politico|economico|tenso|de (?:festa|natal|trabalho|tensao|romance))\b"
    r"|\bprevisao (?:\w+ ){0,2}?(?:entrega|chegada|pedido|pagamento|vendas?|termino|lancamento|estreia|orcamento|gastos?)\b"
    r"|\btemperatura (?:\w+ ){0,2}?(?:forno|corpo|corporal|agua|febre|cpu|processador|celular|bateria|geladeira|freezer|ideal)\b"
    r"|\b(?:assar|cozinhar|fritar|febre)\b"
    r"|\bcom (?:muito |muita )?(?:frio|calor|febre)\b"
)

_CLIMA = re.compile(
    r"\bprevisao do (?:tempo|clima)\b"
    rf"|\bprevisao\b(?= {_MOMENTO}\b|$)"
    r"|\bclima\b"
    r"|\bchov(?:e|er|endo|eu|a|era)\b|\bchuvas?\b|\bchuvisc|\bchuvos"
    r"|\btemperatura\b"
    # tempo: só nas formas que falam do céu
    r"|\bcomo (?:e que )?(?:ta|esta|vai estar|vai ficar|fica|estara|anda|vai ser) (?:o )?tempo\b"
    rf"|\b(?:como|qual|ver|saber|diz|fala)\b (?:\w+ ){{0,3}}?o tempo {_MOMENTO}\b"
    rf"|^(?:e )?(?:o )?tempo {_MOMENTO}\b"
    r"|\b(?:vai fazer|vai estar|ta|esta|tem) (?:um )?(?:tempo (?:bom|ruim|feio)|sol)\b"
    # frio / calor
    r"|\b(?:ta|esta|estara|vai estar|vai fazer|vai ficar|vai ser|faz|fazendo|fara) (?:\w+ ){0,2}?(?:frio|calor)\b"
    rf"|\b(?:frio|calor) {_MOMENTO}\b"
    r"|^(?:ta|esta|vai ficar) (?:muito )?quente\b"
    # inglês
    r"|\bweather\b|\bforecast\b|\b(?:will it|is it going to|is it) (?:rain|raining|cold|hot)\b"
)

# para conferir o palpite do 0.6B: a frase precisa ao menos falar de algo do céu
_VOCABULARIO = re.compile(
    r"\b(?:tempo|clima|previsao|temperatura|frio|calor|quente|sol|nublado|vento|ventando|garoa|"
    r"casaco|agasalho|molhar|weather|rain|umbrella)\b|chov|chuv")


def eh_pergunta(q):
    """Regra fixa do router. q: texto já normalizado."""
    return bool(_CLIMA.search(q)) and not _NAO_CLIMA.search(q)


def plausivel(texto):
    """O 0.6B disse "clima": só vale se a frase falar disso e não for um dos casos excluídos."""
    q = _normalizar(texto)
    return bool(_VOCABULARIO.search(q)) and not _NAO_CLIMA.search(q)


# ---- quando ----
_DIAS = {"segunda": 0, "terca": 1, "quarta": 2, "quinta": 3, "sexta": 4, "sabado": 5, "domingo": 6,
         "monday": 0, "tuesday": 1, "wednesday": 2, "thursday": 3, "friday": 4, "saturday": 5, "sunday": 6}
_NOMES_DIAS = ["segunda", "terça", "quarta", "quinta", "sexta", "sábado", "domingo"]
_NAO_ATENDIDO = re.compile(
    r"\b(?:ontem|anteontem|fim de semana|final de semana|semana que vem|proxima semana|"
    r"mes que vem|daqui|dia \d+|yesterday|weekend|next week)\b")


def extrair_quando(q):
    """"agora", "hoje", "amanha", "depois_de_amanha", um dia ("sabado"), "fora" (não atendido) ou "" (não disse)."""
    if _NAO_ATENDIDO.search(q):
        return "fora"
    if re.search(r"\bdepois de amanha\b|\bday after tomorrow\b", q):
        return "depois_de_amanha"
    if re.search(r"\bamanha\b|\btomorrow\b", q):
        return "amanha"
    for dia in _DIAS:
        if re.search(rf"\b{dia}\b", q):
            return dia
    if re.search(r"\bagora\b|\bneste momento\b|\bnesse momento\b|\bright now\b|\bnow\b", q):
        return "agora"
    if re.search(r"\bhoje\b|\btoday\b|\btonight\b", q):
        return "hoje"
    return ""


def _periodo(q):
    """Parte do dia citada na pergunta ("" se nenhuma)."""
    for nome, padrao in (("de madrugada", r"\bmadrugada\b"), ("de manhã", r"\b(?:de|pela|a) manha\b|\bmorning\b"),
                         ("à tarde", r"\b(?:a|de|na|pela) tarde\b|\bafternoon\b"),
                         ("à noite", r"\b(?:a|de|na|pela|esta|essa) noite\b|\btonight\b|\bevening\b")):
        if re.search(padrao, q):
            return nome
    return ""


def _graus(n):
    return f"{n} grau" if abs(n) == 1 else f"{n} graus"


def _indice(quando, hoje, q=""):
    """Posição do dia na previsão (0 = hoje)."""
    if quando == "amanha":
        return 1
    if quando == "depois_de_amanha":
        return 2
    if quando in _DIAS:
        falta = (_DIAS[quando] - hoje.weekday()) % 7
        if falta == 0 and re.search(r"\bque vem\b|\bproxim[oa]\b|\bnext\b", q):
            return 7
        return falta
    return 0


# ---- cidade ----
# onde o nome da cidade termina
_FIM_CIDADE = {
    "hoje", "agora", "amanha", "depois", "ontem", "segunda", "terca", "quarta", "quinta", "sexta",
    "sabado", "domingo", "feira", "fim", "final", "semana", "dia", "daqui", "que", "vem", "vai", "ta",
    "esta", "estara", "sera", "tem", "como", "qual", "chove", "chover", "chovendo", "faz", "fazer",
    "fica", "ficar", "por", "favor", "ai", "hein", "ne", "e", "ou", "mais", "tarde", "noite", "manha",
    "madrugada", "frio", "calor", "chuva", "quente", "today", "tomorrow", "now", "right", "tonight",
    "please", "next", "this", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"}
# palavra depois da preposição que não é cidade
_NAO_CIDADE = _FIM_CIDADE | {
    "o", "a", "os", "as", "um", "uma", "de", "do", "da", "tempo", "clima", "previsao", "temperatura",
    "casa", "rua", "geral", "momento", "hora", "proximo", "proxima", "esse", "essa", "este", "esta",
    "nesse", "neste", "nessa", "nesta", "mim", "gente", "nos", "trabalho", "praia", "cidade", "aqui",
    "the", "morning", "afternoon", "evening", "night", "week", "day"}
_UFS = {"ac": "Acre", "al": "Alagoas", "ap": "Amapá", "am": "Amazonas", "ba": "Bahia", "ce": "Ceará",
        "df": "Distrito Federal", "es": "Espírito Santo", "go": "Goiás", "ma": "Maranhão",
        "mt": "Mato Grosso", "ms": "Mato Grosso do Sul", "mg": "Minas Gerais", "pa": "Pará",
        "pb": "Paraíba", "pr": "Paraná", "pe": "Pernambuco", "pi": "Piauí", "rj": "Rio de Janeiro",
        "rn": "Rio Grande do Norte", "rs": "Rio Grande do Sul", "ro": "Rondônia", "rr": "Roraima",
        "sc": "Santa Catarina", "sp": "São Paulo", "se": "Sergipe", "to": "Tocantins"}
_PREPOSICAO = re.compile(
    r"\b(?:em|in|no|na|pro|pra|para|(?:previsao|clima|temperatura) (?:de|do|da)|tempo (?:de|do|da))\b"
    r"(?: (?:a |o )?cidade de)?")


def extrair_cidade(texto):
    """Cidade citada na frase ("em Florianópolis"), com os acentos originais; "" se não citou."""
    palavras = re.findall(r"\w+", texto)
    normais = [_normalizar(p) for p in palavras]
    q = " ".join(normais)
    for achado in _PREPOSICAO.finditer(q):
        i = len(q[:achado.end()].split())
        if i >= len(normais) or normais[i] in _NAO_CIDADE:
            continue
        j = i
        while j < len(normais) and j - i < 6 and normais[j] not in _FIM_CIDADE:
            j += 1
        return " ".join(palavras[i:j])
    return ""


# ---- API ----
_cache = {}  # (cidade normalizada, dia da consulta) -> (instante, local, dados)


def _baixar(url, parametros):
    with urllib.request.urlopen(f"{url}?{urllib.parse.urlencode(parametros)}", timeout=TIMEOUT_S) as resp:
        return json.loads(resp.read().decode("utf-8"))


def _sem_acento(texto):
    t = unicodedata.normalize("NFKD", texto.casefold())
    return "".join(c for c in t if not unicodedata.combining(c))


def geocodificar(cidade):
    """{"nome", "lat", "lon"} ou None se a cidade não existe. Falha de rede sobe como OSError."""
    estado = None
    partes = cidade.split()
    if len(partes) > 1 and partes[-1].casefold() in _UFS:
        estado, cidade = _UFS[partes[-1].casefold()], " ".join(partes[:-1])
    achados = _baixar(GEOCODING, {"name": cidade, "count": 10, "language": "pt"}).get("results") or []
    if estado:
        achados = [r for r in achados if r.get("admin1") == estado]
    if not achados:
        return None
    # cidade brasileira de mesmo nome vence, desde que não seja um povoado ("Paris" continua na França)
    nome = _sem_acento(cidade)
    brasileiras = [r for r in achados if r.get("country_code") == "BR"
                   and _sem_acento(r["name"]) == nome and r.get("population", 0) >= 5000]
    r = (brasileiras or achados)[0]
    return {"nome": r["name"], "lat": r["latitude"], "lon": r["longitude"]}


def _obter(cidade):
    """(local, dados) da cidade ("" = padrão), com cache de 15 minutos. local None = cidade não achada."""
    chave = (_normalizar(cidade or CIDADE_PADRAO["nome"]), date.today().isoformat())
    guardado = _cache.get(chave)
    if guardado and time.monotonic() - guardado[0] < CACHE_S:
        return guardado[1], guardado[2]
    local = geocodificar(cidade) if cidade else CIDADE_PADRAO
    if local is None:
        return None, None
    # uma consulta traz os 8 dias: qualquer dia da mesma cidade sai do cache
    dados = _baixar(PREVISAO, {
        "latitude": local["lat"], "longitude": local["lon"], "timezone": "auto", "forecast_days": 8,
        "current": "temperature_2m,apparent_temperature,precipitation,weather_code",
        "hourly": "precipitation_probability",
        "daily": "temperature_2m_max,temperature_2m_min,precipitation_probability_max,weather_code",
    })
    _cache[chave] = (time.monotonic(), local, dados)
    return local, dados


# ---- resposta ----
_PERIODOS = (("de madrugada", 0, 6), ("de manhã", 6, 12), ("à tarde", 12, 18), ("à noite", 18, 24))


def _ceu(codigo):
    if codigo == 0:
        return "céu limpo"
    if codigo in (1, 2):
        return "sol entre nuvens"
    if codigo == 3:
        return "céu nublado"
    if codigo in (45, 48):
        return "neblina"
    if 51 <= codigo <= 57:
        return "garoa"
    if 61 <= codigo <= 67 or 80 <= codigo <= 82:
        return "chuva"
    if 71 <= codigo <= 77 or codigo in (85, 86):
        return "neve"
    if codigo >= 95:
        return "temporal"
    return ""


def _chuva_do_dia(dados, i, pedido=""):
    """(chance em %, período mais provável) do dia i; hoje conta só as horas que faltam.
    Com um período pedido, só as horas dele contam; chance None se ele já passou."""
    dia = dados["daily"]["time"][i]
    desde = dados["current"]["time"][:13] if i == 0 else dia
    horas = [(int(t[11:13]), p) for t, p in zip(dados["hourly"]["time"], dados["hourly"]["precipitation_probability"])
             if t.startswith(dia) and t[:13] >= desde and p is not None]
    if pedido:
        de, ate = next((de, ate) for nome, de, ate in _PERIODOS if nome == pedido)
        do_periodo = [p for h, p in horas if de <= h < ate]
        return (round(max(do_periodo)) if do_periodo else None), pedido
    if i == 0 and horas:
        chance = max(p for _, p in horas)
    else:
        chance = dados["daily"]["precipitation_probability_max"][i]
    if chance is None:
        raise ValueError("sem chance de chuva na resposta")
    if not horas:
        return round(chance), ""
    pico = max(horas, key=lambda h: h[1])[0]
    return round(chance), next(nome for nome, de, ate in _PERIODOS if de <= pico < ate)


def _rotulo(i, dia):
    if i < 3:
        return ("Hoje", "Amanhã", "Depois de amanhã")[i]
    semana = date.fromisoformat(dia).weekday()
    return ("No " if semana >= 5 else "Na ") + _NOMES_DIAS[semana]


def _assunto(q):
    if re.search(r"\bchov|\bchuv|\bguarda chuva\b|\bmolhar\b|\brain|\bumbrella\b", q):
        return "chuva"
    if re.search(r"\bfrio\b|\bcasaco\b|\bagasalho\b|\bcold\b", q):
        return "frio"
    if re.search(r"\bcalor\b|\bquente\b|\bhot\b", q):
        return "calor"
    if re.search(r"\btemperatura\b|\bgraus\b|\btemperature\b", q):
        return "temperatura"
    return "geral"


def montar(dados, cidade, quando, q):
    """Frase falada a partir da resposta da API. q: pergunta normalizada."""
    assunto = _assunto(q)
    atual = dados["current"]
    hoje = date.fromisoformat(dados["daily"]["time"][0])
    i = _indice(quando, hoje, q)
    pedido = _periodo(q)
    if pedido and quando in ("", "agora"):
        quando = "hoje"

    # sem dia na frase: "tá ...?" e temperatura são sobre agora; o resto, sobre o dia
    if not quando and (re.search(r"\b(?:ta|esta|fazendo|faz|is it)\b", q) or assunto == "temperatura"):
        if not re.search(r"\bvai\b|\bwill\b|\bgoing to\b", q):
            quando = "agora"

    if quando == "agora":
        graus = round(atual["temperature_2m"])
        sensacao = round(atual["apparent_temperature"])
        detalhe = _graus(graus) + (f", com sensação de {sensacao}" if sensacao != graus else "")
        ceu = _ceu(atual["weather_code"])
        if assunto == "chuva":
            chance, periodo = _chuva_do_dia(dados, 0)
            if atual["precipitation"] > 0:
                return f"Sim, está {'garoando' if ceu == 'garoa' else 'chovendo'} agora em {cidade}."
            return f"Não está chovendo agora em {cidade}. No resto do dia a chance é de {chance}%."
        if assunto == "frio":
            inicio = "Sim, está frio" if sensacao <= 16 else "Mais ou menos, está fresco" if sensacao <= 20 else "Não está frio"
            return f"{inicio} em {cidade}: {detalhe}."
        if assunto == "calor":
            inicio = "Sim, está calor" if sensacao >= 27 else "Mais ou menos, está agradável" if sensacao >= 23 else "Não está calor"
            return f"{inicio} em {cidade}: {detalhe}."
        if assunto == "temperatura" or not ceu:
            return f"Agora em {cidade} faz {detalhe}."
        diario = dados["daily"]
        chance, periodo = _chuva_do_dia(dados, 0)
        return (f"Agora em {cidade}: {detalhe}, {ceu}. Hoje a máxima é de {round(diario['temperature_2m_max'][0])} "
                f"e a chance de chuva é de {chance}%.")

    diario = dados["daily"]
    maxima = round(diario["temperature_2m_max"][i])
    minima = round(diario["temperature_2m_min"][i])
    chance, periodo = _chuva_do_dia(dados, i, pedido)
    if chance is None:
        return f"Esse período de hoje já passou em {cidade}."
    rotulo = _rotulo(i, diario["time"][i])
    if pedido:
        rotulo += f" {pedido}"
    quando_falado = rotulo[0].lower() + rotulo[1:]
    quando_chove = f" {periodo}" if periodo and chance >= 30 and not pedido else ""
    temperaturas = f"máxima de {maxima}, mínima de {minima}"

    if assunto == "chuva":
        mais = f", principalmente {periodo}" if periodo and not pedido else ""
        if chance >= 60:
            return f"Sim, deve chover {quando_falado} em {cidade}: {chance}% de chance{mais}."
        if chance >= 40:
            return f"Talvez. {rotulo} em {cidade} a chance de chuva é de {chance}%{mais}."
        return f"Não deve chover {quando_falado} em {cidade}: a chance é de {chance}%."
    if assunto == "frio":
        inicio = "Sim, vai fazer frio" if maxima <= 19 else "Só nas horas mais frias" if minima <= 15 else "Não deve fazer frio"
        return f"{inicio} {quando_falado} em {cidade}: {temperaturas}."
    if assunto == "calor":
        inicio = "Sim, vai fazer calor" if maxima >= 27 else "Não muito" if maxima >= 23 else "Não deve fazer calor"
        return f"{inicio} {quando_falado} em {cidade}: {temperaturas}."
    if assunto == "temperatura":
        return f"{rotulo} em {cidade}: {temperaturas}."
    return f"{rotulo} em {cidade}: {temperaturas}, com {chance}% de chance de chuva{quando_chove}."


def responder(texto, parametros=None):
    """Resposta falada para a pergunta. parametros: {"quando", "cidade"} do 0.6B (o texto manda)."""
    parametros = parametros or {}
    q = _normalizar(texto)
    quando = extrair_quando(q) or parametros.get("quando", "")
    if quando == "fora":
        return FORA_DO_ALCANCE
    cidade = extrair_cidade(texto) or parametros.get("cidade", "")
    try:
        local, dados = _obter(cidade)
        if local is None:
            return f"Não encontrei a cidade {cidade}."
        return montar(dados, local["nome"], quando, q)
    except (OSError, ValueError, KeyError, IndexError, TypeError) as erro:
        print(f"[clima] falha: {erro}", flush=True)
        return SEM_CONEXAO


def parametros_do_modelo(parametros, texto):
    """Filtra o que o 0.6B devolveu: cidade só se estiver mesmo na frase, quando só se o texto disser."""
    q = _normalizar(texto)
    cidade = extrair_cidade(texto)
    if not cidade:
        palpite = _normalizar(str(parametros.get("cidade", "")))
        if palpite and re.search(rf"\b{re.escape(palpite)}\b", q) and palpite not in _NAO_CIDADE:
            cidade = str(parametros["cidade"]).strip()
    return {"quando": extrair_quando(q), "cidade": cidade}
