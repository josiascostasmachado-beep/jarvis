import json
import os
import queue
import re
import sys
import threading
import time
from datetime import datetime
from pathlib import Path

import android_bridge
import camada_acoes
import clima
import conversa
import llm_client
import loop_trabalho
import mapas
import memoria
import prioridade
import provedor
import router
import tarefas
import voz

LOG_BOLHA = Path(__file__).resolve().parent.parent / "logs" / "bolha.log"


def _registrar_erro_bolha(onde, erro):
    """A bolha nunca derruba a voz, mas o erro fica em logs/bolha.log."""
    try:
        LOG_BOLHA.parent.mkdir(parents=True, exist_ok=True)
        with open(LOG_BOLHA, "a", encoding="utf-8") as arquivo:
            arquivo.write(f"{datetime.now():%Y-%m-%d %H:%M:%S} ERRO em {onde}: {type(erro).__name__}: {erro}\n")
    except OSError:
        pass


try:
    import bolha
except Exception as erro:  # a bolha é opcional
    bolha = None
    _registrar_erro_bolha("import bolha", erro)

LOG_VOZ = Path(__file__).resolve().parent.parent / "logs" / "voz.jsonl"
PORTAS = {"modelo:1_5b": 8081}
NOME_APP = re.compile(r"\babr(?:e|i|a|ir)\b\s+(?:(?:o|a)\s+)?(.+)", re.IGNORECASE)
CORTESIA = re.compile(
    r"(?:[\s,.!?]+(?:por favor|por gentileza|pra mim|para mim|pfv|aí))+$",
    re.IGNORECASE,
)


# o Whisper escreve o nome de várias formas ("Jarvis", "Jarves", "puxarvis")
CHAMADA = re.compile(r"^\W*(?:\w+\s+)?\w*arv[ie]s\b[\s,.!?:;-]*", re.IGNORECASE)


def limpar_nome(nome):
    nome = nome.strip(" ,.!?")
    return CORTESIA.sub("", nome).strip(" ,.!?")


def _bolha(funcao, *args):
    """Ganchos da bolha: qualquer falha é ignorada, o loop de voz nunca quebra."""
    if bolha is None:
        return
    try:
        getattr(bolha, funcao)(*args)
    except Exception as erro:
        _registrar_erro_bolha(funcao, erro)


def _ok(mensagem):
    """Se a ação foi confirmada, a bolha mostra o aviso de execução. Devolve a mensagem intacta."""
    if isinstance(mensagem, str) and not re.match(r"(Erro|Não|O celular|App não)", mensagem) \
            and re.search(r"confirmad|^Pronto|^Agora são", mensagem):
        _bolha("executado", mensagem)
    return mensagem


def dizer(mensagem):
    """Imprime a resposta e a devolve, para o modo de voz poder falar."""
    print(mensagem)
    return mensagem


def continuar_netflix():
    inicio = marca = time.time()

    def etapa(nome):
        nonlocal marca
        agora = time.time()
        print(f"[etapa] {nome}: {agora - marca:.2f}s (acumulado {agora - inicio:.2f}s)", flush=True)
        marca = agora

    # antes de qualquer leitura ou toque na tela
    aviso = android_bridge.recusa_por_bloqueio()
    etapa("verificar bloqueio")
    if aviso:
        return dizer(aviso)

    mensagem, elementos = android_bridge.abrir_e_ler("netflix", verificar_bloqueio=False)  # já verificado acima
    print(mensagem)
    etapa("abrir e ler")
    if elementos is None:
        return mensagem

    mapa = mapas.carregar_mapa("netflix") or {}
    perfil = mapa.get("perfil")
    novo_perfil = False
    receita = mapas.carregar_mapa(android_bridge.CHAVE_CONTINUAR)
    print(f"[mapa] perfil: {perfil}; receita: {receita or mapa or 'nenhuma salva'}")

    # uma única leitura decide o caminho
    textos = [e["texto"] for e in elementos]
    if any(t.startswith("Escolha o seu perfil") for t in textos):
        atual = next((e for e in elementos if "josias" in e["texto"].casefold()), None)
        if atual is None:
            return dizer("Perfil Josias não encontrado; nada foi tocado.")
        # só usa as coordenadas salvas se o perfil continua nelas (a lista já foi lida)
        if perfil and (atual["x"], atual["y"]) == (perfil["x"], perfil["y"]):
            print("[mapa] tocando no perfil pelas coordenadas salvas")
        else:
            perfil = {"x": atual["x"], "y": atual["y"]}
            novo_perfil = True
        resultado = android_bridge.tocar_perfil_e_esperar(perfil["x"], perfil["y"], "Josias", elementos)
        print(resultado)
        etapa("tocar no perfil e esperar a tela inicial")
        if not resultado.startswith("Toque confirmado"):
            return "Não consegui entrar no perfil da Netflix."
        if novo_perfil:
            mapas.salvar_mapa("netflix", {**mapa, "perfil": perfil})
    elif "Minha Netflix" in textos:
        print("[perfil já escolhido]")
    else:
        print(f"Não reconheci a tela da Netflix; nada foi tocado. Textos: {textos[:5]}")
        return "Não reconheci a tela da Netflix; nada foi tocado."

    resultado = dizer(android_bridge.continuar_assistindo_pelo_mapa())
    etapa("buscar a seção e tocar")
    print(f"[etapa] total: {time.time() - inicio:.2f}s")
    # falado, os detalhes do toque não ajudam
    if resultado.startswith("Toque confirmado"):
        return _ok("Pronto, continuando a sua série.")
    if resultado.startswith("Toque em"):
        return "Não consegui abrir o episódio."
    return resultado


TEMPOS = {}  # tempos da última chamada de processar(), lidos pelo registro de latência


def _quer_ligar(texto):
    """wifi: "desliga/desligue/desligar" desliga; o resto liga."""
    return not re.search(r"\bdeslig(?:a|ue|ar)\b", router.normalizar(texto))


def _acao_midia(texto):
    t = router.normalizar(texto)
    if re.search(r"\bproxim", t):
        return "proximo"
    if re.search(r"\banterior\b|\bvolta\b", t):
        return "anterior"
    return "play_pause"


OCUPADO = threading.RLock()  # um atendimento por vez; o agendador de recorrências só roda com ela livre


def processar(texto):
    """Classifica, executa e imprime. Retorna a resposta, para ser falada."""
    with OCUPADO:  # reentrante: os passos de uma tarefa voltam a passar por aqui
        return _processar(texto)


def _processar(texto):
    t0 = time.time()
    rota = router.classificar(texto)
    TEMPOS["classificacao_s"] = round(time.time() - t0, 3)
    TEMPOS["t_class_fim"] = time.time()
    parametros = getattr(rota, "parametros", {})  # preenchido quando vem do 0.6B

    if rota == "acao:abrir_app":
        achado = NOME_APP.search(texto)
        nome = parametros.get("nome_app") or (achado.group(1) if achado else "")
        if nome:
            mensagem, elementos = android_bridge.abrir_e_ler(limpar_nome(nome))
            print(mensagem)
            _ok(mensagem)
            if elementos is not None:
                textos = ", ".join(e["texto"][:40] for e in elementos[:10])
                print(f"[{len(elementos)} elementos na tela: {textos}]")
            return mensagem
        return dizer("Não entendi qual app abrir.")

    if rota == "acao:continuar_netflix":
        return continuar_netflix()

    if rota == "acao:tarefa":
        return dizer(tarefas.responder(texto, processar))

    if rota == "acao:trabalho":
        return dizer(loop_trabalho.responder(texto))

    if rota == "acao:hora_atual":
        return _ok(dizer(android_bridge.hora_atual()))

    if rota == "acao:clima":
        return dizer(clima.responder(texto, parametros))

    if rota == "acao:toggle_wifi":
        if "estado" in parametros:
            ligar = parametros["estado"] == "ligar"
        else:
            ligar = _quer_ligar(texto)
        return _ok(dizer(android_bridge.toggle_wifi(ligar)))

    if rota == "acao:controle_midia":
        if "acao" in parametros:
            acao = {"proxima": "proximo"}.get(parametros["acao"], parametros["acao"])
        else:
            acao = _acao_midia(texto)
        return _ok(dizer(android_bridge.controle_midia(acao)))

    if rota.startswith("acao:"):
        acao = rota.split(":", 1)[1]
        return dizer(f"[ação reconhecida: {acao}, execução ainda não implementada]")

    resposta = _conversar(PORTAS[rota], texto, parametros.get("complexa", False))
    if resposta is None:
        print(AVISO_DEMOROU)
        return AVISO_DEMOROU
    print(resposta)
    memoria.salvar_troca(texto, resposta, provedor.ultimo)
    return resposta


AVISO_PENSANDO = "Deixa eu pensar..."
AVISO_DEMOROU = "Demorei demais, tenta de novo daqui a pouco."
LIMITE_AVISO_S = 3     # sem resposta do modelo de conversa em tanto tempo, fala o aviso
LIMITE_TOTAL_S = 45    # passou disso, desiste (o modelo segue subindo em segundo plano)
_por_voz = False       # só o atendimento por voz fala os avisos
_falado_em = None      # instante em que a conversa começou a ser falada aos trechos


def _conversar(porta, texto, complexa=False):
    """Gera em streaming; na voz, fala cada trecho assim que ele fecha, enquanto o resto é gerado.
    Sem nada em 3 s, fala "Deixa eu pensar..."; em 45 s desiste e devolve None."""
    global _falado_em
    fila = queue.Queue()

    def gerar():
        try:
            # a API escolhida no app ou o modelo local da porta (ver provedor.py)
            for trecho in conversa.trechos(provedor.stream_conversa(conversa.mensagens(texto), complexa, porta)):
                fila.put(trecho)
        finally:
            fila.put(None)

    t0 = time.time()
    threading.Thread(target=gerar, daemon=True, name="conversa").start()
    try:
        try:
            trecho = fila.get(timeout=LIMITE_AVISO_S)
        except queue.Empty:
            if _por_voz:
                print(f"[modelo {porta}] demorando; avisando por voz", flush=True)
                _bolha("estado", "pensando")
                voz.falar(AVISO_PENSANDO)
                _bolha("estado", "pensando")
            trecho = fila.get(timeout=max(0.0, LIMITE_TOTAL_S - (time.time() - t0)))
        partes = []
        while trecho is not None:
            partes.append(trecho)
            if _por_voz:  # a bolha fica "pensando" até aqui e "falando" daqui em diante
                _falado_em = _falado_em or time.time()
                _bolha("estado", "falando")
                voz.falar(trecho)
            trecho = fila.get(timeout=LIMITE_TOTAL_S)
    except queue.Empty:
        return None
    return " ".join(partes) or None


def atender_por_voz(texto_inicial=None, ouvidor=None, executor=None, estado_final="espera"):
    """Uma fala: ouve, executa pelo mesmo caminho do texto e responde falando.
    texto_inicial: o que já foi dito junto com a chamada ("Jarvis, abre o Netflix"), sem ouvir de novo.
    estado_final: estado da bolha no fim ("ouvindo" quando a conversa segue sem a palavra de ativação)."""
    global _por_voz, _falado_em
    _por_voz = True
    _falado_em = None
    print("[voz] fale agora...", flush=True)
    inicio = time.time()
    _bolha("estado", "ouvindo")
    texto = texto_inicial or (ouvidor or voz.ouvir)()
    t_texto = time.time()
    _bolha("estado", "pensando")
    registro = {"ts": datetime.now().isoformat(timespec="seconds"), "transcrito": texto,
                "ouvir_s": round(time.time() - inicio, 2)}
    if texto is None:
        _por_voz = False
        resposta = "Não entendi. Pode repetir?"
        print(resposta)
    else:
        print(f"[voz] entendi: {texto}", flush=True)
        texto = CHAMADA.sub("", texto).strip() or texto  # "Jarvis, abre..." -> "abre..."
        inicio = time.time()
        try:
            resposta = (executor or processar)(texto)
        except Exception as erro:  # no modo de voz o erro também precisa ser ouvido
            print(f"Erro: {erro}")
            resposta = "Deu um erro ao executar o comando."
        finally:
            _por_voz = False
        registro["executar_s"] = round(time.time() - inicio, 2)
        registro["t_exec_fim"] = time.time()
    registro["resposta"] = resposta
    registro["t_texto"] = t_texto
    try:
        if _falado_em and resposta != AVISO_DEMOROU:  # a conversa já foi falada enquanto era gerada
            registro["t_resposta_ini"], registro["falou"] = _falado_em, True
        else:
            _bolha("estado", "falando")
            registro["t_resposta_ini"] = time.time()  # a fala começa logo a seguir
            registro["falou"] = voz.falar(resposta)
    finally:
        registro["t_tts_fim"] = time.time()
        _bolha("estado", estado_final)
    LOG_VOZ.parent.mkdir(parents=True, exist_ok=True)
    with open(LOG_VOZ, "a", encoding="utf-8") as arquivo:
        arquivo.write(json.dumps(registro, ensure_ascii=False) + "\n")
    return registro


# ---- palavra de ativação (openWakeWord/embeddings no app) ----
LOG_ATIVACAO = Path(__file__).resolve().parent.parent / "logs" / "ativacao.jsonl"
PERMITIDAS_BLOQUEADO = ("acao:hora_atual", "acao:toggle_wifi", "acao:controle_midia", "acao:clima")  # não precisam da tela
PARAR_DE_OUVIR = re.compile(r"\bpara de (me )?ouvir\b|\bpausa a escuta\b|\bdesliga a escuta\b", re.IGNORECASE)
DESBLOQUEAR = re.compile(r"desbloque|destranc|libera (o )?(celular|aparelho|tela)|abre o celular", re.IGNORECASE)
RECUSA_DESBLOQUEIO = "Não desbloqueio por voz. O desbloqueio é só pelo código, digitado no terminal."


def _registrar_ativacao(dado):
    LOG_ATIVACAO.parent.mkdir(parents=True, exist_ok=True)
    with open(LOG_ATIVACAO, "a", encoding="utf-8") as arquivo:
        arquivo.write(json.dumps(dado, ensure_ascii=False) + "\n")


def executor_ativacao(bloqueado_fn):
    """Executor do comando dito depois de "Jarvis". Voz nunca desbloqueia; bloqueado só vale o que dispensa a tela."""
    def executar(texto):
        if PARAR_DE_OUVIR.search(texto):
            _bolha("pausar_escuta")
            return "Pronto, parei de ouvir. Para voltar, toque e segure a bolha."
        if DESBLOQUEAR.search(texto):
            return RECUSA_DESBLOQUEIO
        if bloqueado_fn() is not False:  # lido só depois de ouvir (não atrasa o microfone); na dúvida, bloqueado
            rota = str(router.classificar(texto))
            if rota not in PERMITIDAS_BLOQUEADO:
                return "O celular está bloqueado. Desbloqueia pelo terminal e me pede de novo."
        return processar(texto)
    return executar


EXTRA_LAT = {}    # campos extras do registro de latência (o script de latência preenche)
ULTIMA_FALA = {}  # último evento "fala" do app (motor pedido/efetivo, instante do fim da fala)


def ouvir_do_app(t_det=None):
    """O app já está ouvindo o comando (reconhecimento do Google); espera o texto. Sem Whisper.
    t_det: instante da ativação; só vale a fala dela (o "erro" não tem t_det)."""
    def desta_ativacao(e):
        return not t_det or e.get("tipo") != "fala" or e.get("t_det") in (t_det, None)
    ev = bolha.aguardar(("fala",), timeout=20, filtro=desta_ativacao)
    ULTIMA_FALA.clear()
    if not ev or ev.get("tipo") != "fala":
        return None
    ULTIMA_FALA.update(ev)
    ULTIMA_FALA["_t_python"] = time.time()  # quando o texto chegou aqui (a chave "_t_recebido" é de quando a consulta o trouxe)
    print(f"[voz] app ouviu (motor {ev.get('motor_efetivo') or ev.get('motor')}, erro {ev.get('erro')}): {ev.get('texto')!r}", flush=True)
    return ev.get("texto") or None


def _linha_latencia(ev, registro, t0):
    """Marcos de uma ativação, em segundos desde a detecção (None se não medido)."""
    det = (ev.get("ts") or 0) / 1000.0 or t0
    def d(x):
        return round(x - det, 3) if x else None
    fim_fala = (ULTIMA_FALA.get("fim_fala_ms") or 0) / 1000.0
    return {
        "ts": datetime.now().isoformat(timespec="seconds"),
        "deteccao_epoch": det,
        "fim_fala_s": d(fim_fala),
        "texto_s": d(registro.get("t_texto")),
        "texto": registro.get("transcrito"),
        "motor": ULTIMA_FALA.get("motor_efetivo"),
        "classificacao_s": TEMPOS.get("classificacao_s"),
        "execucao_s": registro.get("executar_s"),
        "inicio_resposta_s": d(registro.get("t_resposta_ini")),
        "total_s": round(time.time() - det, 3),
        **EXTRA_LAT,
    }


LOG_DETALHE = Path(__file__).resolve().parent.parent / "logs" / "latencia_detalhe.jsonl"


def _ms(t):
    return int(round(t * 1000)) if t else None


def _registrar_detalhe(ev, registro, t_ini):
    """Uma linha por atendimento, em ms (epoch): marcos do app, do Python e cada estado aplicado na bolha."""
    try:
        t_det = ev.get("ts") or 0
        envios = [e for e in (getattr(bolha._b, "envios", []) if bolha else []) if e["t_enfileirado"] >= t_ini - 0.5]
        pens = next((e for e in envios if e["nome"] == "pensando"), None)
        fim_espera = time.time() + 1.5  # o "espera" final sai pela fila: espera ele ser aplicado pra aparecer no registro do app
        while time.time() < fim_espera and not any(e["nome"] == "espera" for e in getattr(bolha._b, "envios", [])[-3:]):
            time.sleep(0.1)
        estados = bolha.estados_do_app(t_det - 100) if bolha else []
        linha = {
            "ts": datetime.now().isoformat(timespec="seconds"),
            "modo_lat": os.environ.get("JARVIS_LAT", "novo"),
            "texto": registro.get("transcrito"),
            "app": {k: ULTIMA_FALA.get(k) or ev.get(k) for k in ("t_det", "t_inicio_rec", "t_pronto", "t_inicio_fala", "t_fim_fala", "t_resultado")},
            "python": {
                "evento_recebido": _ms(ev.get("_t_recebido")),
                "texto_recebido": _ms(ULTIMA_FALA.get("_t_python")),
                "pensando_enfileirado": _ms(pens and pens["t_enfileirado"]),
                "pensando_enviado": _ms(pens and pens["t_enviado"]),
                "fim_classificacao": _ms(TEMPOS.get("t_class_fim")),
                "fim_execucao": _ms(registro.get("t_exec_fim")),
                "tts_inicio": _ms(registro.get("t_resposta_ini")),
                "tts_fim": _ms(registro.get("t_tts_fim")),
            },
            "envios_estado": [{"nome": e["nome"], "enfileirado": _ms(e["t_enfileirado"]), "http_ini": _ms(e["t_http_ini"]), "enviado": _ms(e["t_enviado"])} for e in envios],
            "estados_bolha": estados,
        }
        LOG_DETALHE.parent.mkdir(parents=True, exist_ok=True)
        with open(LOG_DETALHE, "a", encoding="utf-8") as arquivo:
            arquivo.write(json.dumps(linha, ensure_ascii=False) + "\n")
    except Exception as erro:
        print(f"[latência] não registrou o detalhe: {erro}", flush=True)


# ---- conversa seguida: depois da resposta, ouve de novo sem precisar dizer "Jarvis" ----
SEGUIR = os.environ.get("JARVIS_SEGUIR", "1") != "0" and "--sem-seguimento" not in sys.argv[1:]
SEGUIR_MAX = int(os.environ.get("JARVIS_SEGUIR_MAX", "5"))         # falas seguidas, no máximo, por ativação
SEGUIR_ESPERA_S = float(os.environ.get("JARVIS_SEGUIR_ESPERA", "15"))  # tempo para ouvir a próxima fala
ENCERRAR_CONVERSA = re.compile(
    r"^\s*(obrigad[oa]|valeu|(é |e )?s[oó] isso|tchau|at[eé] (mais|logo)|pode (parar|ir)|chega|era isso)\b",
    re.IGNORECASE)


def _seguir_conversa(executor, t_det=None):
    """Ouve as próximas falas sem a palavra de ativação. Para no silêncio, num "obrigado/tchau", no "para de ouvir"
    ou depois de SEGUIR_MAX falas. A bolha fica em "ouvindo" entre as falas e volta a "espera" no fim."""
    feitas = []
    try:
        for n in range(1, SEGUIR_MAX + 1):
            _bolha("estado", "ouvindo")
            print(f"[conversa] ouvindo sem a palavra ({n}/{SEGUIR_MAX})...", flush=True)
            texto = bolha.escutar(timeout=SEGUIR_ESPERA_S) if bolha is not None else None
            if not texto:
                print("[conversa] silêncio: volta a esperar 'Jarvis'", flush=True)
                break
            texto = CHAMADA.sub("", texto).strip() or texto
            if ENCERRAR_CONVERSA.search(texto):
                print(f"[conversa] encerrada: {texto!r}", flush=True)
                break
            ultima = n == SEGUIR_MAX
            registro = atender_por_voz(texto_inicial=texto, executor=executor,
                                       estado_final="espera" if ultima else "ouvindo") or {}
            feitas.append(registro)
            _registrar_ativacao({"ts": datetime.now().isoformat(timespec="seconds"), "seguimento": n, "t_det": t_det,
                                 "comando": registro.get("transcrito"), "resposta": registro.get("resposta")})
            if str(registro.get("resposta") or "").startswith("Pronto, parei de ouvir"):
                break
    finally:
        _bolha("estado", "espera")
    return feitas


def atender_ativacao(ev, latencia=False):
    """Uma ativação por "Jarvis": ouve o comando no app, executa, fala, registra em ativacao.jsonl (e em latencia.jsonl se pedido)."""
    t0 = time.time()
    print(f"[ativação] Jarvis (score {ev.get('score')})", flush=True)
    registro = {}
    estado_bloq = []
    ULTIMA_FALA.clear(); TEMPOS.clear()
    seguir = False
    def bloqueado_fn():
        if not estado_bloq:
            estado_bloq.append(android_bridge.esta_bloqueado())
        return estado_bloq[0]
    try:
        seguir = SEGUIR and not latencia and bolha is not None
        registro = atender_por_voz(ouvidor=(lambda: ouvir_do_app(ev.get('ts'))) if ev.get('auto') else None,
                                   executor=executor_ativacao(bloqueado_fn),
                                   estado_final="ouvindo" if seguir else "espera") or {}
    except KeyboardInterrupt:
        raise
    except Exception as erro:
        print(f"[ativação] erro ao atender: {erro}")
        _bolha("estado", "espera")
    _registrar_ativacao({"ts": datetime.now().isoformat(timespec="seconds"), "score": ev.get("score"),
                         "bloqueado": (estado_bloq[0] is not False) if estado_bloq else None, "virou_comando": bool(registro.get("transcrito")),
                         "comando": registro.get("transcrito"), "resposta": registro.get("resposta"),
                         "motor_pedido": ULTIMA_FALA.get("motor"), "motor_efetivo": ULTIMA_FALA.get("motor_efetivo"),
                         "ondevice_disponivel": ULTIMA_FALA.get("ondevice_disponivel"),
                         "total_s": round(time.time() - t0, 2)})
    _registrar_detalhe(ev, registro, t0)
    if seguir and not str(registro.get("resposta") or "").startswith("Pronto, parei de ouvir"):
        try:  # a cada fala o bloqueio é lido de novo (pode mudar no meio da conversa)
            _seguir_conversa(executor_ativacao(android_bridge.esta_bloqueado), ev.get("ts"))
        except KeyboardInterrupt:
            raise
        except Exception as erro:
            print(f"[conversa] erro ao seguir: {erro}")
            _bolha("estado", "espera")
    elif seguir:
        _bolha("estado", "espera")
    if latencia:
        linha = _linha_latencia(ev, registro, t0)
        _registrar_latencia(linha)
        return linha
    return registro


def modo_ativacao():
    """--voz --bolha: o app escuta "Jarvis" (offline); ao detectar, o microfone vem para cá e o comando é ouvido.
    Não mexe na pausa: se o app está pausado (manual), continua pausado. Só toque longo ou comando explícito retomam."""
    import signal
    def _sair(*_):
        raise KeyboardInterrupt()
    signal.signal(signal.SIGTERM, _sair)
    print("[ativação] escutando 'Jarvis' no app (Ctrl+C sai)", flush=True)
    camada_acoes.iniciar_watchdog()
    try:
        while getattr(bolha._b, "ativa", False):
            ev = bolha.aguardar(("ativacao",), timeout=5)
            if not ev or ev.get("tipo") != "ativacao":
                continue
            atender_ativacao(ev)
    except KeyboardInterrupt:
        print("\n[interrompido]")
    finally:
        # saída limpa: bolha em espera e microfone solto (sem pausa manual: o app retoma quando o Python voltar)
        bolha.sair()


LOG_LATENCIA = Path(__file__).resolve().parent.parent / "logs" / "latencia.jsonl"


def _registrar_latencia(dado):
    LOG_LATENCIA.parent.mkdir(parents=True, exist_ok=True)
    with open(LOG_LATENCIA, "a", encoding="utf-8") as arquivo:
        arquivo.write(json.dumps(dado, ensure_ascii=False) + "\n")


def modo_chamada():
    """--chamar (Whisper): fica ouvindo; ao ouvir "Jarvis" aciona a bolha e atende por voz."""
    import ativacao
    escuta = ativacao.Escuta()
    import signal
    signal.signal(signal.SIGTERM, lambda *_: (_ for _ in ()).throw(KeyboardInterrupt()))  # encerrar solta o microfone
    print("[chamada] diga 'Jarvis' (Ctrl+C sai)", flush=True)
    try:
        while True:
            try:
                resto = escuta.esperar_chamada()
            except KeyboardInterrupt:
                break
            except Exception as erro:
                print(f"[chamada] erro: {erro}")
                time.sleep(2)
                continue
            if resto is None:
                continue
            print(f"[chamada] Jarvis chamado{': ' + resto if resto else ''}", flush=True)
            if bolha is not None:  # a chamada aciona o app: sobe o serviço se estiver parado e mostra a bolha
                _bolha("iniciar")
                _bolha("mostrar")
            escuta.pausar()  # o microfone é exclusivo
            try:
                atender_por_voz(resto or None)
            except KeyboardInterrupt:
                print("\n[interrompido]")
            except Exception as erro:
                print(f"[chamada] erro ao atender: {erro}")
            try:
                escuta.retomar()
            except Exception as erro:
                print(f"[chamada] não consegui voltar a escutar: {erro}")
    finally:
        escuta.pausar()


def main():
    try:  # o Jarvis tem prioridade: os outros processos do Termux cedem CPU (sem root; ver core/prioridade.py)
        mudados = prioridade.rebaixar_outros()
        print(f"[prioridade] {len(mudados)} processos do Termux com nice {prioridade.NICE_ALVO}", flush=True)
    except Exception as erro:
        print(f"[prioridade] não consegui rebaixar: {erro}", flush=True)
    modo_voz = "--voz" in sys.argv[1:]
    if "--chamar" in sys.argv[1:]:
        sys.argv.append("--bolha")  # chamar o Jarvis aciona o app da bolha
    if "--bolha" in sys.argv[1:] and bolha is not None:
        try:
            print("[bolha] ativa" if bolha.iniciar() else "[bolha] app indisponível; seguindo sem a bolha", flush=True)
        except Exception as erro:
            print(f"[bolha] falhou: {erro}; seguindo sem a bolha")
    print("[preparando o classificador de ações...]", flush=True)
    inicio = time.time()
    # o servidor do 0.6B é independente do Python: aqui só se confere. Se estiver fora, sobe em segundo plano
    if llm_client._pronto(camada_acoes.PORTA, 2):
        erro = camada_acoes.aquecer()
        print(f"[0.6B] pronto em {time.time() - inicio:.2f}s", flush=True)
        if erro:
            print(erro)
    else:
        camada_acoes.subir_em_segundo_plano()
        print("[0.6B] fora do ar; subindo em segundo plano (a voz segue sem ele até ficar pronto)", flush=True)
    camada_acoes.iniciar_watchdog()
    threading.Thread(target=conversa.aquecer, daemon=True, name="aquecer-conversa").start()
    try:  # lista de tarefas: avisa o que ficou pela metade e liga as recorrências
        for tarefa in tarefas.pendentes():
            feitos = sum(p["estado"] == "feito" for p in tarefa["passos"])
            print(f"[tarefas] {tarefa['id']} pela metade ({feitos}/{len(tarefa['passos'])}): {tarefa['titulo']}", flush=True)
        tarefas.iniciar_agendador(processar, OCUPADO)
        print(f"[tarefas] {len(tarefas.recorrencias())} recorrências ativas", flush=True)
        loop_trabalho.iniciar(OCUPADO)  # avisos: notificação do Termux:API + log
        print(f"[trabalho] loop {'ligado' if loop_trabalho.config()['ligado'] else 'desligado (diga: liga o modo trabalho)'}", flush=True)
    except Exception as erro:
        print(f"[tarefas] agendador não iniciou: {erro}", flush=True)
    if "--chamar" in sys.argv[1:]:
        modo_chamada()
        return
    if modo_voz and bolha is not None and getattr(bolha._b, "ativa", False) and "--sem-ativacao" not in sys.argv[1:]:
        modo_ativacao()
        return
    ouvidor = None
    restaurar_escuta = False
    if modo_voz and bolha is not None and getattr(bolha._b, "ativa", False):
        # sem a palavra de ativação: o Enter abre o reconhecimento do Google no app (o mesmo que funciona no modo
        # ativação). O termux-speech-to-text volta vazio neste aparelho e o Whisper é lento.
        try:
            restaurar_escuta = bolha._b._chamar("/status").get("motivo") != "manual"
        except Exception:
            restaurar_escuta = False
        bolha.pausar_escuta()  # a escuta da palavra solta o microfone para o reconhecimento
        ouvidor = lambda: bolha.escutar(timeout=20)
        print("[voz] modo sem palavra de ativação: Enter para falar (reconhecimento do app)", flush=True)
    try:
        _loop_teclado(modo_voz, ouvidor)
    finally:
        if restaurar_escuta:
            bolha.retomar_escuta()


def _loop_teclado(modo_voz, ouvidor=None):
    while True:
        try:
            texto = input("[Enter para falar] > " if modo_voz else "> ").strip()
        except (EOFError, KeyboardInterrupt):
            print()
            break

        if texto.lower() == "sair":
            break
        if not texto and not modo_voz:
            continue

        try:
            if texto:  # digitar continua valendo no modo de voz
                processar(texto)
            else:
                atender_por_voz(ouvidor=ouvidor)
        except KeyboardInterrupt:
            print("\n[interrompido]")


if __name__ == "__main__":
    main()
