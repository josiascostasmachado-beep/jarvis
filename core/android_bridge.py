import base64
import gzip
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET
import zlib
from datetime import datetime
from pathlib import Path

import mapas

RISH = Path.home() / "jarvis" / "rish2"

def executar(comando):
    if not RISH.exists():
        return "Erro: arquivo rish não encontrado."

    try:
        resultado = subprocess.run(
            [str(RISH), "-c", comando],
            capture_output=True,
            text=True,
            timeout=20
        )

        if resultado.returncode != 0:
            return resultado.stderr.strip()

        return resultado.stdout.strip()

    except subprocess.TimeoutExpired:
        return "Erro: tempo limite excedido."
    except Exception as erro:
        return f"Erro: {erro}"

def obter_modelo():
    return executar("getprop ro.product.model")

def obter_android():
    return executar("getprop ro.build.version.release")

MAPA_APPS = {
    "instagram": "com.instagram.android",
    "netflix": "com.netflix.mediaclient",
    "whatsapp": "com.whatsapp",
    "youtube": "com.google.android.youtube",
    "chrome": "com.android.chrome",
    "gmail": "com.google.android.gm",
    "maps": "com.google.android.apps.maps",
    "spotify": "com.spotify.music",
    "telegram": "org.telegram.messenger",
    "facebook": "com.facebook.katana",
    "tiktok": "com.zhiliaoapp.musically",
    "mercado livre": "com.mercadolibre",
    "shopee": "com.shopee.br",
}

def abrir_app(nome: str) -> str:
    chave = nome.lower().strip(" .!?")
    pacote = MAPA_APPS.get(chave)
    if not pacote:
        return f"App não mapeado: {nome}"
    # abrir um app aqui é para usar na tela; travado ele não vem para a frente
    aviso = recusa_por_bloqueio()
    if aviso:
        return aviso

    # a saída do monkey se perde no rish2, então quem decide é a tela em foco
    saida = executar(f"monkey -p {pacote} -c android.intent.category.LAUNCHER 1 2>&1")
    foco = ""
    for _ in range(5):
        lido = executar("dumpsys window 2>&1 | grep mCurrentFocus")
        if "mCurrentFocus" in lido:
            foco = lido
            if f" {pacote}/" in foco:
                return f"{chave} aberto e confirmado na tela ({pacote})."
        time.sleep(1)

    if foco:
        return f"Erro ao abrir {chave}: a tela em foco é outra: {foco.strip()}"
    return f"Não foi possível confirmar se {chave} abriu. Saída do comando: {saida or 'vazia'}"

SEP = "---SEP---"
TELA_CARREGANDO = "Inicializando o aplicativo Netflix"

def abrir_e_ler(nome: str, verificar_bloqueio: bool = True):
    """
    Abre o app, confere o foco e lê a tela em uma única invocação do rish2.
    Retorna (mensagem, elementos); elementos é None se não der certo.
    """
    chave = nome.lower().strip(" .!?")
    pacote = MAPA_APPS.get(chave)
    if not pacote:
        return f"App não mapeado: {nome}", None
    if verificar_bloqueio:
        aviso = recusa_por_bloqueio()
        if aviso:
            return aviso, None

    cadeia = (
        f"monkey -p {pacote} -c android.intent.category.LAUNCHER 1 2>&1 && echo {SEP} && "
        # espera o app ganhar o foco (até 6 consultas) antes de seguir
        f"{{ for i in 1 2 3 4 5 6; do dumpsys window | grep mCurrentFocus | grep -qF ' {pacote}/' "
        f"&& break; sleep 0.5; done; }} && "
        f"dumpsys window | grep mCurrentFocus && echo {SEP} && "
        # repete o dump enquanto a tela estiver carregando ou sem nenhum texto (até ~8s)
        f"{{ fim=$(($(date +%s)+8)); while true; do rm -f {ARQUIVO_TELA}; "
        f"uiautomator dump {ARQUIVO_TELA} >/dev/null; "
        f"grep -qE '(text|content-desc)=\"[^\"]+\"' {ARQUIVO_TELA} "
        f"&& ! grep -q '{TELA_CARREGANDO}' {ARQUIVO_TELA} && break; "
        f"[ $(date +%s) -ge $fim ] && break; sleep 1; done; }} && "
        f"gzip -c {ARQUIVO_TELA} | base64 -w0 && rm {ARQUIVO_TELA}"
    )
    motivo = ""
    for tentativa in range(1, 4):
        # uma única escrita no final, porque o rish2 perde saídas separadas
        saida = _medir(f"abrir_e_ler tentativa {tentativa}", executar, f'out=$({cadeia}); echo "$out"')
        partes = saida.split(SEP)
        if len(partes) != 3:
            motivo = f"saída incompleta ({len(saida)} caracteres, {len(partes)} partes)"
        elif f" {pacote}/" not in partes[1]:
            motivo = f"foco em outra tela: {partes[1].strip()}"
        else:
            try:
                elementos = _extrair_elementos(_decodificar_xml(partes[2]))
                return f"{chave} aberto e confirmado na tela ({pacote}).", elementos
            except (ValueError, OSError, EOFError, zlib.error, ET.ParseError) as erro:
                motivo = f"XML ilegível ({type(erro).__name__})"
        print(f"[tempo]   tentativa {tentativa} falhou: {motivo}", flush=True)

    executar(f"rm -f {ARQUIVO_TELA}")
    return f"Não foi possível abrir e ler {chave}: {motivo}", None

def _rodar(comando):
    """Executa juntando stdout e stderr. Retorna (deu_certo, saída)."""
    # uma única escrita no final: o rish2 às vezes perde partes de saídas separadas
    saida = executar(f'out=$({comando} 2>&1); rc=$?; echo "$out rc=$rc"')
    texto, marca, codigo = saida.rpartition("rc=")
    if not marca:
        return False, saida or "sem saída do comando"
    return codigo.strip() == "0", texto.strip()

def esta_bloqueado():
    """True se o keyguard está na tela, False se não está, None se não deu para ler."""
    # primeiro o app (KeyguardManager, ~ms); o dumpsys via rish2 fica de reserva se o app não responder
    if os.environ.get("JARVIS_LAT") != "antigo":
        try:
            import bolha
            lido = bolha._b._chamar("/status").get("bloqueado")
            if isinstance(lido, bool):
                return lido
        except Exception:
            pass
    # isKeyguardShowing vale com a tela apagada ou acesa; só leitura, pode repetir
    for _ in range(4):
        lido = re.search(r"isKeyguardShowing=(true|false)",
                         executar('out=$(dumpsys window | grep -m1 isKeyguardShowing); echo "$out"'))
        if lido:
            return lido.group(1) == "true"
    return None

def recusa_por_bloqueio():
    """
    Chamar antes de qualquer ação que leia ou toque a tela.
    Retorna o aviso para o usuário, ou None se pode seguir.
    """
    bloqueado = esta_bloqueado()
    if bloqueado:
        return "O celular está bloqueado, desbloqueia pra eu continuar."
    if bloqueado is None:
        # na dúvida não mexe na tela
        return "Não consegui verificar se o celular está bloqueado; não mexi na tela. Tenta de novo."
    return None

def hora_atual() -> str:
    if os.environ.get("JARVIS_LAT") != "antigo":  # relógio do próprio Python (sem rish2)
        return f"Agora são {datetime.now().strftime('%H:%M')}."
    # só leitura, então pode repetir se a saída se perder no caminho
    for _ in range(3):
        ok, saida = _rodar("date +%H:%M")
        if ok and saida:
            break
    return f"Agora são {saida}." if ok and saida else f"Erro ao ler a hora: {saida}"

def toggle_wifi(ligar: bool) -> str:
    verbo = "ligar" if ligar else "desligar"
    esperado = "enabled" if ligar else "disabled"
    # a saída do comando não decide nada (o rish2 pode perdê-la): vale o estado real
    saida = executar(f"svc wifi {'enable' if ligar else 'disable'}")
    estado = ""
    for _ in range(5):
        time.sleep(1)
        lido = re.search(r"Wi-Fi is (enabled|disabled)\b",
                         executar('out=$(dumpsys wifi | grep -m1 "^Wi-Fi is"); echo "$out"'))
        if lido:
            estado = lido.group(1)
            if estado == esperado:
                return f"Wifi {'ligado' if ligar else 'desligado'} (confirmado)."
    if not estado:
        return f"Não consegui confirmar o estado do wifi depois de mandar {verbo}."
    atual = "ligado" if estado == "enabled" else "desligado"
    detalhe = f" Saída do comando: {saida}" if saida else ""
    return f"Erro ao {verbo} o wifi: ele continua {atual}.{detalhe}"

def _ler_midia():
    """
    Sessão que recebe as teclas de mídia: {"estado", "posicao", "atualizado", "faixa", "agora"}.
    {} se não há essa sessão, None se a leitura se perdeu.
    """
    # uma única escrita no final: o rish2 às vezes perde partes de saídas separadas
    saida = executar('out=$(dumpsys media_session | grep -E "Media button session is|package=|state=PlaybackState|description="; '
                     'echo "uptime=$(cut -d. -f1 /proc/uptime)"; echo FIM); echo "$out"')
    if not saida.endswith("FIM") or "Media button session is" not in saida:
        return None
    botao = re.search(r"Media button session is ([\w.]+)/", saida)
    if not botao:
        return {}
    for bloco in saida.split("package=")[1:]:
        if bloco.split()[0] != botao.group(1):
            continue
        estado = re.search(r"state=PlaybackState \{state=(\w+)(?:\(\d+\))?, position=(-?\d+).*?updated=(\d+)", bloco)
        if not estado:
            return {}
        faixa = re.search(r"description=(.*)", bloco)
        uptime = re.search(r"uptime=(\d+)", saida)
        faixa = faixa.group(1).strip() if faixa else ""
        return {"estado": estado.group(1), "posicao": int(estado.group(2)),
                "atualizado": int(estado.group(3)),
                "faixa": "" if faixa.startswith("null") else faixa,
                "agora": int(uptime.group(1)) * 1000 if uptime else None}
    return {}

def _ler_midia_com_tentativas():
    for _ in range(4):
        lido = _ler_midia()
        if lido is not None:
            return lido
    return None

INICIO_DE_FAIXA_MS = 5000  # posição até aqui, depois de "anterior", conta como reinício
LIMITE_REINICIO_MS = 3000  # passando disso, o primeiro "anterior" só reinicia a faixa

def _posicao_atual(midia):
    """Posição estimada no momento da leitura: a da sessão só muda quando o estado muda."""
    posicao = midia["posicao"]
    if midia["estado"] == "PLAYING" and midia["agora"]:
        posicao += max(0, midia["agora"] - midia["atualizado"])
    return posicao

REINICIOU = "A faixa só voltou ao começo (confirmado); não passou pra anterior."

def _resultado_midia(acao, antes, depois):
    """Mensagem de sucesso se o estado lido mostra que a ação aconteceu; senão None."""
    if not depois:
        return None
    estado = depois["estado"]
    parado = estado in ("PAUSED", "STOPPED")
    if acao == "tocar":
        return "Música tocando (confirmado)." if estado == "PLAYING" else None
    if acao == "pausar":
        return "Música pausada (confirmado)." if parado else None
    if not antes:
        return None  # as demais ações só se confirmam comparando com o estado anterior
    if acao == "play_pause":
        if antes["estado"] == "PLAYING":
            return "Música pausada (confirmado)." if parado else None
        return "Música tocando (confirmado)." if estado == "PLAYING" else None
    faixa = depois["faixa"]
    if faixa and antes["faixa"] and faixa != antes["faixa"]:
        qual = "a próxima faixa" if acao == "proximo" else "a faixa anterior"
        return f"Fui para {qual} (confirmado): {faixa.removesuffix(', null')}"
    if (acao == "anterior" and faixa == antes["faixa"]
            and depois["atualizado"] != antes["atualizado"]
            and 0 <= depois["posicao"] <= INICIO_DE_FAIXA_MS):
        return REINICIOU
    return None

FALHAS_MIDIA = {
    "tocar": "tocar", "pausar": "pausar", "play_pause": "alternar play/pause",
    "proximo": "passar de faixa", "anterior": "voltar a faixa",
}

def controle_midia(acao: str) -> str:
    teclas = {
        "play_pause": "KEYCODE_MEDIA_PLAY_PAUSE",
        "proximo": "KEYCODE_MEDIA_NEXT",
        "anterior": "KEYCODE_MEDIA_PREVIOUS",
        "tocar": "KEYCODE_MEDIA_PLAY",
        "pausar": "KEYCODE_MEDIA_PAUSE",
    }
    if acao not in teclas:
        return f"Ação de mídia desconhecida: {acao}"
    # estas só se confirmam sabendo como estava antes
    antes = _ler_midia_com_tentativas() if acao in ("play_pause", "proximo", "anterior") else None
    # a saída do comando não decide nada (o rish2 pode perdê-la) e a tecla vai uma vez só
    comando = f"input keyevent {teclas[acao]}"
    # com a faixa andada são dois toques na mesma chamada (reinicia e volta); perto do
    # começo, ou sem saber a posição, um só, para não voltar duas músicas
    if acao == "anterior" and antes and _posicao_atual(antes) > LIMITE_REINICIO_MS:
        comando = f"{comando}; sleep 1; {comando}"
    saida = executar(comando)
    depois = None
    reinicios = 0
    for _ in range(5):
        time.sleep(1)
        lido = _ler_midia()
        if lido is None:
            continue
        depois = lido
        mensagem = _resultado_midia(acao, antes, depois)
        if mensagem == REINICIOU:
            # pode ser o intervalo entre os dois toques: só aceita se repetir
            reinicios += 1
            if reinicios < 2:
                continue
        if mensagem:
            return mensagem
    verbo = FALHAS_MIDIA[acao]
    detalhe = f" Saída do comando: {saida}" if saida else ""
    if depois is None:
        return f"Não consegui confirmar se deu pra {verbo}."
    if not depois:
        return f"Erro ao {verbo}: não há sessão de mídia ativa.{detalhe}"
    if acao in ("play_pause", "proximo", "anterior") and not antes:
        return f"Não consegui confirmar se deu pra {verbo}: sem leitura do estado anterior."
    return f"Erro ao {verbo}: a mídia não mudou como esperado (estado {depois['estado']}).{detalhe}"

ARQUIVO_TELA = "/sdcard/tela.xml"

def _medir(rotulo, funcao, comando):
    inicio = time.time()
    resultado = funcao(comando)
    print(f"[tempo] {rotulo}: {time.time() - inicio:.2f}s", flush=True)
    return resultado

def _decodificar_xml(saida):
    # antes do base64 pode vir outro texto; gzip em base64 começa com "H4sI"
    comprimido = base64.b64decode(saida[saida.index("H4sI"):].strip(), validate=True)
    xml = gzip.decompress(comprimido).decode("utf-8")
    return ET.fromstring(xml[xml.index("<hierarchy"):xml.rindex("</hierarchy>") + 12])

def _extrair_elementos(raiz):
    elementos = []
    for no in raiz.iter("node"):
        texto = no.get("text", "").strip() or no.get("content-desc", "").strip()
        limites = re.fullmatch(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", no.get("bounds", ""))
        if not texto or not limites:
            continue
        x1, y1, x2, y2 = map(int, limites.groups())
        if x2 > x1 and y2 > y1:
            origem = "text" if no.get("text", "").strip() else "content-desc"
            elementos.append({"texto": texto, "x": (x1 + x2) // 2, "y": (y1 + y2) // 2, "origem": origem})

    return elementos

def ler_tela() -> list:
    """Retorna [{"texto", "x", "y"}] dos elementos com texto ou content-desc na tela."""
    # o rish2 às vezes devolve o XML vazio ou cortado, por isso as tentativas
    for tentativa in range(1, 4):
        # dump, leitura e remoção em uma única invocação do rish2
        xml = _medir(
            f"ler_tela tentativa {tentativa} (dump && gzip | base64 && rm)",
            executar,
            f"uiautomator dump {ARQUIVO_TELA} >/dev/null && gzip -c {ARQUIVO_TELA} | base64 -w0 && rm {ARQUIVO_TELA}",
        )
        print(f"[tempo]   resposta com {len(xml)} caracteres", flush=True)
        try:
            raiz = _decodificar_xml(xml)
            break
        except (ValueError, OSError, EOFError, zlib.error, ET.ParseError):
            continue
    else:
        _medir("ler_tela limpeza após falha (rm)", executar, f"rm -f {ARQUIVO_TELA}")
        raise RuntimeError("Não foi possível ler a tela")

    return _extrair_elementos(raiz)

def _foco_na_saida(saida):
    return next((l.strip() for l in saida.splitlines() if "mCurrentFocus" in l), "")

def _ler_foco():
    for _ in range(3):
        foco = _foco_na_saida(executar("dumpsys window 2>&1 | grep mCurrentFocus"))
        if foco:
            return foco
    return ""

def _tela_mudou(antes, depois):
    resumo = lambda lista: [(e["texto"], e["x"], e["y"]) for e in lista]
    return resumo(antes) != resumo(depois)

def _tocar_e_confirmar(elemento, antes) -> str:
    """Toca uma única vez e confirma pelo efeito: foco ou conteúdo da tela mudou."""
    nome, x, y = elemento["texto"], elemento["x"], elemento["y"]
    # o foco anterior vai na mesma chamada do toque; a saída do toque é ignorada
    saida = _medir(
        "toque (foco anterior + input tap)", executar,
        f'out=$(dumpsys window | grep mCurrentFocus; input tap {x} {y}); echo "$out"',
    )
    foco_antes = _foco_na_saida(saida)
    for _ in range(2):
        time.sleep(1)
        foco_depois = _ler_foco()
        if foco_antes and foco_depois and foco_depois != foco_antes:
            return f"Toque confirmado em '{nome}' ({x}, {y}): o foco mudou."
        try:
            if _tela_mudou(antes, ler_tela()):
                return f"Toque confirmado em '{nome}' ({x}, {y}): a tela mudou."
        except RuntimeError:
            pass
    return f"Toque em '{nome}' ({x}, {y}) sem efeito confirmado."

def tocar_perfil_e_esperar(x: int, y: int, rotulo: str, elementos: list) -> str:
    """Toca no perfil e espera, no mesmo comando, o foco sair da tela atual (máx. 2s)."""
    espera = ("while true; do B=$(dumpsys window | grep mCurrentFocus); "
              'case "$B" in *com.netflix.mediaclient/*) [ "$B" != "$A" ] && break;; esac; '
              "sleep 0.2; done")
    saida = _medir(
        "toque no perfil + espera da tela inicial (máx. 2s)", executar,
        f"export A=\"$(dumpsys window | grep mCurrentFocus)\"; input tap {x} {y}; "
        f"timeout 2 sh -c '{espera}'; B=$(dumpsys window | grep mCurrentFocus); echo \"$A|$B\"",
    )
    antes, _, depois = saida.partition("|")
    antes, depois = _foco_na_saida(antes), _foco_na_saida(depois)
    if not (antes and depois):
        depois = _ler_foco()
    if antes and depois and antes != depois:
        return f"Toque confirmado em '{rotulo}' ({x}, {y}): o foco mudou."
    try:
        if _tela_mudou(elementos, ler_tela()):
            return f"Toque confirmado em '{rotulo}' ({x}, {y}): a tela mudou."
    except RuntimeError:
        pass
    return f"Toque em '{rotulo}' ({x}, {y}) sem efeito confirmado."

def tocar_e_esperar_foco(elemento, antes, valor, limite, sucesso, falha):
    """Toca uma vez e confirma pelo foco passar a conter "valor", sem ler a tela.
    "antes" são comandos executados antes do toque, na mesma chamada.
    Retorna (deu_certo, mensagem, foco)."""
    nome, x, y = elemento["texto"], elemento["x"], elemento["y"]
    espera = f"until dumpsys window | grep mCurrentFocus | grep -q {valor}; do sleep 0.3; done"
    prefixo = "".join(f"{passo}; " for passo in antes)
    rotulo = "rolagens + toque no item" if antes else "toque no item"
    saida = _medir(
        f"{rotulo} + espera do {valor}", executar,
        f"{prefixo}input tap {x} {y}; timeout {limite} sh -c '{espera}'; "
        f"out=$(dumpsys window | grep mCurrentFocus); echo \"$out\"",
    )
    foco = _foco_na_saida(saida) or _ler_foco()  # só relê se a saída veio sem o foco
    if valor in foco:
        return True, f"Toque confirmado em '{nome}' ({x}, {y}): {sucesso}.", foco
    return False, f"Toque em '{nome}' ({x}, {y}) {falha}. Foco: {foco or 'não lido'}.", foco

# confirmação da Netflix: o foco vira o player
CONFIRMA_PLAYER = {"tipo": "foco_contem", "valor": "PlayerActivity", "limite": 4,
                   "sucesso": "player aberto", "falha": "sem player confirmado"}

def _tocar_e_esperar_player(elemento) -> str:
    c = CONFIRMA_PLAYER
    return tocar_e_esperar_foco(elemento, (), c["valor"], c["limite"], c["sucesso"], c["falha"])[1]

def tocar_elemento(texto_busca: str, elementos=None) -> str:
    if not texto_busca.strip():
        return "Texto de busca vazio."
    if elementos is None:
        try:
            elementos = ler_tela()
        except RuntimeError as erro:
            return f"Erro: {erro}"

    for e in elementos:
        if texto_busca.casefold() in e["texto"].casefold():
            return _tocar_e_confirmar(e, elementos)
    return f"Elemento não encontrado: {texto_busca}"

def esperar_e_tocar(texto_busca: str, max_tentativas: int = 6, intervalo: float = 0.5) -> str:
    """Relê a tela até o texto aparecer e então toca nele."""
    if not texto_busca.strip():
        return "Texto de busca vazio."
    for tentativa in range(1, max_tentativas + 1):
        try:
            elementos = ler_tela()
        except RuntimeError as erro:
            print(f"[espera] leitura {tentativa} falhou: {erro}", flush=True)
            elementos = []
        if any(texto_busca.casefold() in e["texto"].casefold() for e in elementos):
            return tocar_elemento(texto_busca, elementos=elementos)
        print(f"[espera] '{texto_busca}' não apareceu na leitura {tentativa}", flush=True)
        if tentativa < max_tentativas:
            time.sleep(intervalo)
    return f"Elemento não encontrado: {texto_busca}"

BARRA_INFERIOR_Y = 2219  # daqui para baixo fica a navegação da Netflix
ALTURA_FILEIRA = 500     # distância máxima entre o título e o centro das capas

GESTOS = {"baixo": "540 1800 540 600 300", "cima": "540 600 540 1800 300"}

def _rolar_varias_e_ler(direcao, vezes, espera_inicial=0):
    """Rola e lê a tela em uma única chamada ao rish2. Retorna a lista ou None."""
    passos = [f"sleep {espera_inicial}"] if espera_inicial else []
    passos += [f"input swipe {GESTOS[direcao]}; sleep 1"] * vezes
    passos.append(f"uiautomator dump {ARQUIVO_TELA} >/dev/null && "
                  f"gzip -c {ARQUIVO_TELA} | base64 -w0 && rm {ARQUIVO_TELA}")
    saida = _medir(f"{vezes} rolagem(ns) para {direcao} + leitura", executar,
                   f'out=$({"; ".join(passos)}); echo "$out"')
    try:
        return _extrair_elementos(_decodificar_xml(saida))
    except (ValueError, OSError, EOFError, zlib.error, ET.ParseError):
        pass
    # a saída se perdeu: repete só a leitura, nunca as rolagens
    try:
        return ler_tela()
    except RuntimeError:
        return None

def _rolar_e_ler(direcao, antes):
    """Rola uma vez e relê. Retorna (mudou, elementos depois)."""
    depois = _rolar_varias_e_ler(direcao, 1)
    if depois is None:
        return False, []
    return _tela_mudou(antes, depois), depois

def rolar(direcao: str = "baixo") -> str:
    if direcao not in ("baixo", "cima"):
        return f"Direção desconhecida: {direcao}"
    try:
        antes = ler_tela()
    except RuntimeError as erro:
        return f"Erro: {erro}"
    mudou, _ = _rolar_e_ler(direcao, antes)
    if mudou:
        return f"Rolagem para {direcao} confirmada."
    return f"Rolagem para {direcao} sem efeito confirmado."

def _primeiro_item_da_fileira(elementos, titulo):
    abaixo = [e for e in elementos
              if titulo["y"] < e["y"] <= titulo["y"] + ALTURA_FILEIRA]
    # o próximo título de fileira encerra a faixa: texto na margem esquerda, bem abaixo
    capas = []
    for e in sorted(abaixo, key=lambda e: e["y"]):
        if capas and e["origem"] == "text" and e["y"] > capas[0]["y"] + 100:
            break
        if e["origem"] == "content-desc" and e["y"] < BARRA_INFERIOR_Y:
            capas.append(e)
    if not capas:
        return None
    # a linha mais alta são as capas (botões abaixo delas ficam de fora)
    linha = [e for e in capas if e["y"] - capas[0]["y"] <= 60]
    return min(linha, key=lambda e: e["x"])

def buscar_continuar_assistindo(max_rolagens: int = 5) -> str:
    """Rola até a fileira "Continuar assistindo" e toca no primeiro item dela."""
    time.sleep(1)
    try:
        elementos = ler_tela()
    except RuntimeError as erro:
        return f"Erro: {erro}"

    for rolagens in range(max_rolagens + 1):
        titulo = next((e for e in elementos if e["origem"] == "text"
                       and e["texto"].casefold().startswith("continuar assistindo")), None)
        if titulo:
            print(f"[busca] título após {rolagens} rolagens: {titulo}", flush=True)
            for e in elementos:
                if titulo["y"] - 5 <= e["y"] <= titulo["y"] + ALTURA_FILEIRA:
                    print(f"[busca]   faixa: {e}", flush=True)
            item = _primeiro_item_da_fileira(elementos, titulo)
            if item:
                resultado = _tocar_e_esperar_player(item)
                return f"{resultado} Rolagens: {rolagens}."
            print("[busca] capas ainda não estão acima da barra inferior", flush=True)
        else:
            print(f"[busca] sem o título após {rolagens} rolagens; textos: "
                  f"{[e['texto'][:30] for e in elementos if e['origem'] == 'text'][:12]}", flush=True)
        if rolagens < max_rolagens:
            mudou, elementos = _rolar_e_ler("baixo", elementos)
            print(f"[busca] rolagem {'confirmada' if mudou else 'sem efeito confirmado'}", flush=True)
    return f"Fileira 'Continuar assistindo' não encontrada após {max_rolagens} rolagens."

def tocar_coordenadas(x: int, y: int, rotulo: str, elementos: list) -> str:
    """Toca em coordenadas já conhecidas e confirma pelo efeito."""
    return _tocar_e_confirmar({"texto": rotulo, "x": x, "y": y}, elementos)

def rolar_varias(direcao: str, vezes: int) -> None:
    """Várias rolagens em uma única chamada, sem ler a tela entre elas."""
    if vezes > 0:
        comando = "; ".join([f"input swipe {GESTOS[direcao]}; sleep 1"] * vezes)
        _medir(f"{vezes} rolagens para {direcao}", executar, comando)

# o cabeçalho e os filtros ficam no alto; a aba "Início" de baixo não serve,
# porque continua selecionada nas páginas de detalhes
TOPO_Y = 500

def _eh_tela_inicial(elementos) -> bool:
    """Reconhece a tela inicial da Netflix por algo que só ela tem."""
    if any(e["texto"] == "Para cima" for e in elementos):
        return False  # botão de voltar: é uma página aberta por cima do início
    alto = {e["texto"] for e in elementos if e["y"] < TOPO_Y}
    return "Início" in alto or {"Séries", "Filmes"} <= alto

def _item_continuar_assistindo(elementos):
    """Primeiro item da fileira "Continuar assistindo" nesta leitura, ou None."""
    titulo = next((e for e in elementos if e["origem"] == "text"
                   and e["texto"].casefold().startswith("continuar assistindo")), None)
    return _primeiro_item_da_fileira(elementos, titulo) if titulo else None

CHAVE_CONTINUAR = "netflix:continuar"

def _receita_continuar(rolagens, x, y):
    # 0,5s entre rolagens para o gesto não se perder; 1s no fim para a lista parar,
    # senão o toque só interrompe a inércia
    return {"passos": [{"acao": "esperar", "segundos": 1},
                       {"acao": "rolar", "direcao": "baixo", "vezes": rolagens, "pausa": 0.5},
                       {"acao": "esperar", "segundos": 0.5},
                       {"acao": "tocar", "x": x, "y": y}],
            "confirmacao": dict(CONFIRMA_PLAYER)}

def busca_normal_netflix():
    """Busca lendo a tela. Retorna (mensagem, receita aprendida ou None)."""
    resultado = buscar_continuar_assistindo()
    achado = re.search(r"\((\d+), (\d+)\): player aberto\. Rolagens: (\d+)", resultado)
    if not (resultado.startswith("Toque confirmado") and achado):
        return resultado, None
    x, y, rolagens = map(int, achado.groups())
    return resultado, _receita_continuar(rolagens, x, y)

def _converter_mapa_antigo():
    """Passa o formato antigo ({"netflix": {rolagens, item, perfil}}) para receita."""
    antigo = mapas.carregar_mapa("netflix") or {}
    if mapas.carregar_mapa(CHAVE_CONTINUAR) or "rolagens" not in antigo or "item" not in antigo:
        return
    mapas.salvar_mapa(CHAVE_CONTINUAR, _receita_continuar(
        antigo["rolagens"], antigo["item"]["x"], antigo["item"]["y"]))
    mapas.salvar_mapa("netflix", {k: v for k, v in antigo.items() if k not in ("rolagens", "item")})
    print("[mapa] formato antigo convertido para receita", flush=True)

def continuar_assistindo_pelo_mapa() -> str:
    """Toca no primeiro item de "Continuar assistindo" pela receita, aprendendo se preciso."""
    import aprendizado  # importado aqui porque o motor usa as primitivas deste módulo

    _converter_mapa_antigo()
    base = aprendizado.TelaBase(
        MAPA_APPS["netflix"], _eh_tela_inicial, atalho=_item_continuar_assistindo,
        mensagem_cancelado="Não consegui voltar à tela inicial da Netflix; busca cancelada.")
    ok, mensagem = aprendizado.executar_receita(CHAVE_CONTINUAR, busca_normal_netflix, tela_base=base)
    if ok and "Rolagens:" not in mensagem:  # a busca normal já informa
        passos = mapas.carregar_mapa(CHAVE_CONTINUAR)["passos"]
        mensagem += f" Rolagens: {sum(p['vezes'] for p in passos if p['acao'] == 'rolar')}."
    return mensagem

def digitar_texto(texto: str) -> str:
    # fecha a aspa, insere uma aspa escapada e reabre; o "input" lê %s como espaço
    seguro = texto.replace("'", "'\\''").replace(" ", "%s")
    ok, saida = _rodar(f"input text '{seguro}'")
    if not ok:
        return f"Erro ou sem confirmação ao digitar: {saida}"
    return "Texto enviado."

if __name__ == "__main__":
    print("JARVIS ANDROID BRIDGE")
    print("Modelo:", obter_modelo())
    print("Android:", obter_android())
