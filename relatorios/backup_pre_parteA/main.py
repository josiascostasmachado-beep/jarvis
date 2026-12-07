import json
import re
import sys
import time
from datetime import datetime
from pathlib import Path

import android_bridge
import camada_acoes
import llm_client
import mapas
import memoria
import router
import voz

try:
    import bolha
except Exception:  # a bolha é opcional
    bolha = None

LOG_VOZ = Path(__file__).resolve().parent.parent / "logs" / "voz.jsonl"
PORTAS = {"modelo:1_5b": 8081, "modelo:3b": 8080}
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
    except Exception:
        pass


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


def processar(texto):
    """Classifica, executa e imprime. Retorna a resposta, para ser falada."""
    rota = router.classificar(texto)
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

    if rota == "acao:hora_atual":
        return _ok(dizer(android_bridge.hora_atual()))

    if rota == "acao:toggle_wifi":
        if "estado" in parametros:
            ligar = parametros["estado"] == "ligar"
        else:
            ligar = not re.search(r"\bdesliga\b", texto, re.IGNORECASE)
        return _ok(dizer(android_bridge.toggle_wifi(ligar)))

    if rota == "acao:controle_midia":
        if "acao" in parametros:
            acao = {"proxima": "proximo"}.get(parametros["acao"], parametros["acao"])
        else:
            acao = "proximo" if re.search(r"\bpróxim", texto, re.IGNORECASE) else "play_pause"
        return _ok(dizer(android_bridge.controle_midia(acao)))

    if rota.startswith("acao:"):
        acao = rota.split(":", 1)[1]
        return dizer(f"[ação reconhecida: {acao}, execução ainda não implementada]")

    contexto = memoria.carregar_contexto()
    print("[carregando modelo, pode levar alguns segundos...]", flush=True)
    resposta = llm_client.chamar_modelo(PORTAS[rota], texto, contexto)
    print(resposta)
    memoria.salvar_troca(texto, resposta, rota.split(":", 1)[1])
    return resposta


def atender_por_voz(texto_inicial=None, ouvidor=None, executor=None):
    """Uma fala: ouve, executa pelo mesmo caminho do texto e responde falando.
    texto_inicial: o que já foi dito junto com a chamada ("Jarvis, abre o Netflix"), sem ouvir de novo."""
    print("[voz] fale agora...", flush=True)
    inicio = time.time()
    _bolha("estado", "ouvindo")
    texto = texto_inicial or (ouvidor or voz.ouvir)()
    _bolha("estado", "pensando")
    registro = {"ts": datetime.now().isoformat(timespec="seconds"), "transcrito": texto,
                "ouvir_s": round(time.time() - inicio, 2)}
    if texto is None:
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
        registro["executar_s"] = round(time.time() - inicio, 2)
    registro["resposta"] = resposta
    _bolha("estado", "falando")
    try:
        registro["falou"] = voz.falar(resposta)
    finally:
        _bolha("estado", "espera")
    LOG_VOZ.parent.mkdir(parents=True, exist_ok=True)
    with open(LOG_VOZ, "a", encoding="utf-8") as arquivo:
        arquivo.write(json.dumps(registro, ensure_ascii=False) + "\n")
    return registro


# ---- palavra de ativação (openWakeWord/embeddings no app) ----
LOG_ATIVACAO = Path(__file__).resolve().parent.parent / "logs" / "ativacao.jsonl"
PERMITIDAS_BLOQUEADO = ("acao:hora_atual", "acao:toggle_wifi", "acao:controle_midia")  # não precisam da tela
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


def ouvir_do_app():
    """O app já está ouvindo o comando (reconhecimento do Google); espera o texto. Sem Whisper."""
    ev = bolha.aguardar(("fala",), timeout=20)
    if not ev or ev.get("tipo") != "fala":
        return None
    print(f"[voz] app ouviu (motor {ev.get('motor')}, erro {ev.get('erro')}): {ev.get('texto')!r}", flush=True)
    return ev.get("texto") or None


def modo_ativacao():
    """--voz --bolha: o app escuta "Jarvis" (offline); ao detectar, o microfone vem para cá e o comando é ouvido."""
    print("[ativação] escutando 'Jarvis' no app (Ctrl+C sai)", flush=True)
    _bolha("retomar_escuta")
    try:
        while getattr(bolha._b, "ativa", False):
            ev = bolha.aguardar(("ativacao",), timeout=5)
            if not ev or ev.get("tipo") != "ativacao":
                continue
            t0 = time.time()
            print(f"[ativação] Jarvis (score {ev.get('score')})", flush=True)
            registro = {}
            estado_bloq = []
            def bloqueado_fn():
                if not estado_bloq:
                    estado_bloq.append(android_bridge.esta_bloqueado())
                return estado_bloq[0]
            try:
                registro = atender_por_voz(ouvidor=ouvir_do_app if ev.get('auto') else None, executor=executor_ativacao(bloqueado_fn)) or {}
            except KeyboardInterrupt:
                print("\n[interrompido]")
                break
            except Exception as erro:
                print(f"[ativação] erro ao atender: {erro}")
                _bolha("estado", "espera")
            _registrar_ativacao({"ts": datetime.now().isoformat(timespec="seconds"), "score": ev.get("score"),
                                 "bloqueado": (estado_bloq[0] is not False) if estado_bloq else None, "virou_comando": bool(registro.get("transcrito")),
                                 "comando": registro.get("transcrito"), "resposta": registro.get("resposta"),
                                 "total_s": round(time.time() - t0, 2)})
    finally:
        pass


def modo_chamada_google():
    """--chamar com o reconhecimento do Google (dentro do app): rápido, sem Whisper. O áudio vai ao Google."""
    print("[chamada] escutando pelo Google (pt-BR); diga 'Jarvis' (Ctrl+C sai)", flush=True)
    try:
        while True:
            if not bolha.chamada(True):
                return False  # app sem resposta: usa o Whisper
            ev = bolha.aguardar(("chamada",))
            if ev is None:
                return False
            if ev.get("tipo") == "erro":
                print(f"[chamada] o app informou: {ev.get('msg')}")
                return False
            resto = ev.get("resto", "")
            print(f"[chamada] Jarvis chamado{': ' + resto if resto else ''}", flush=True)
            _bolha("mostrar")
            try:
                atender_por_voz(resto or None, ouvidor=lambda: bolha.escutar(20.0))
            except Exception as erro:
                print(f"[chamada] erro ao atender: {erro}")
    except KeyboardInterrupt:
        bolha.chamada(False)
        return True


def modo_chamada():
    """--chamar: fica ouvindo; ao ouvir "Jarvis" aciona a bolha e atende por voz."""
    if bolha is not None and "--whisper" not in sys.argv[1:] and getattr(bolha._b, "ativa", False):
        if modo_chamada_google():
            return
        print("[chamada] Google indisponível; usando o Whisper", flush=True)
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
    erro = camada_acoes.aquecer()  # o 0.6B fica no ar o tempo todo
    print(f"[0.6B] pronto em {time.time() - inicio:.2f}s", flush=True)
    if erro:
        print(erro)
    if "--chamar" in sys.argv[1:]:
        modo_chamada()
        return
    if modo_voz and bolha is not None and getattr(bolha._b, "ativa", False) and "--sem-ativacao" not in sys.argv[1:]:
        modo_ativacao()
        return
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
                atender_por_voz()
        except KeyboardInterrupt:
            print("\n[interrompido]")


if __name__ == "__main__":
    main()
