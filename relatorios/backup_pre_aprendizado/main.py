import re
import time

import android_bridge
import camada_acoes
import llm_client
import mapas
import memoria
import router

PORTAS = {"modelo:1_5b": 8081, "modelo:3b": 8080}
NOME_APP = re.compile(r"\babr[ei]\b\s+(?:(?:o|a)\s+)?(.+)", re.IGNORECASE)
CORTESIA = re.compile(
    r"(?:[\s,.!?]+(?:por favor|por gentileza|pra mim|para mim|pfv|aí))+$",
    re.IGNORECASE,
)


def limpar_nome(nome):
    nome = nome.strip(" ,.!?")
    return CORTESIA.sub("", nome).strip(" ,.!?")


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
        print(aviso)
        return

    mensagem, elementos = android_bridge.abrir_e_ler("netflix", verificar_bloqueio=False)  # já verificado acima
    print(mensagem)
    etapa("abrir e ler")
    if elementos is None:
        return

    mapa = mapas.carregar_mapa("netflix") or {}
    perfil = mapa.get("perfil")
    print(f"[mapa] {mapa if mapa else 'nenhum mapa salvo'}")

    # uma única leitura decide o caminho
    textos = [e["texto"] for e in elementos]
    if any(t.startswith("Escolha o seu perfil") for t in textos):
        atual = next((e for e in elementos if "josias" in e["texto"].casefold()), None)
        if atual is None:
            print("Perfil Josias não encontrado; nada foi tocado.")
            return
        # só usa as coordenadas salvas se o perfil continua nelas (a lista já foi lida)
        if perfil and (atual["x"], atual["y"]) == (perfil["x"], perfil["y"]):
            print("[mapa] tocando no perfil pelas coordenadas salvas")
        else:
            perfil = {"x": atual["x"], "y": atual["y"]}
        resultado = android_bridge.tocar_perfil_e_esperar(perfil["x"], perfil["y"], "Josias", elementos)
        print(resultado)
        etapa("tocar no perfil e esperar a tela inicial")
        if not resultado.startswith("Toque confirmado"):
            return
    elif "Minha Netflix" in textos:
        print("[perfil já escolhido]")
    else:
        print(f"Não reconheci a tela da Netflix; nada foi tocado. Textos: {textos[:5]}")
        return

    resultado = None
    if "rolagens" in mapa:
        resultado = android_bridge.continuar_assistindo_pelo_mapa(mapa["rolagens"], mapa.get("item"))
        if resultado is None:
            print("[mapa] a fileira não está onde o mapa indica; voltando ao topo e buscando")
            android_bridge.rolar_varias("cima", mapa["rolagens"] + 1)
    if resultado is None:
        resultado = android_bridge.buscar_continuar_assistindo()
    print(resultado)
    etapa("buscar a seção e tocar")

    achado = re.search(r"\((\d+), (\d+)\): player aberto\. Rolagens: (\d+)", resultado)
    if resultado.startswith("Toque confirmado") and achado:
        x, y, rolagens = map(int, achado.groups())
        novo = {"rolagens": rolagens, "item": {"x": x, "y": y}}
        if perfil:
            novo["perfil"] = perfil
        mapas.salvar_mapa("netflix", novo)
        print(f"[mapa] salvo: {novo}")
    print(f"[etapa] total: {time.time() - inicio:.2f}s")


def processar(texto):
    rota = router.classificar(texto)
    parametros = getattr(rota, "parametros", {})  # preenchido quando vem do 0.6B

    if rota == "acao:abrir_app":
        achado = NOME_APP.search(texto)
        nome = parametros.get("nome_app") or (achado.group(1) if achado else "")
        if nome:
            mensagem, elementos = android_bridge.abrir_e_ler(limpar_nome(nome))
            print(mensagem)
            if elementos is not None:
                textos = ", ".join(e["texto"][:40] for e in elementos[:10])
                print(f"[{len(elementos)} elementos na tela: {textos}]")
        else:
            print("Não entendi qual app abrir.")
        return

    if rota == "acao:continuar_netflix":
        continuar_netflix()
        return

    if rota == "acao:hora_atual":
        print(android_bridge.hora_atual())
        return

    if rota == "acao:toggle_wifi":
        if "estado" in parametros:
            ligar = parametros["estado"] == "ligar"
        else:
            ligar = not re.search(r"\bdesliga\b", texto, re.IGNORECASE)
        print(android_bridge.toggle_wifi(ligar))
        return

    if rota == "acao:controle_midia":
        if "acao" in parametros:
            acao = {"proxima": "proximo"}.get(parametros["acao"], parametros["acao"])
        else:
            acao = "proximo" if re.search(r"\bpróxim", texto, re.IGNORECASE) else "play_pause"
        print(android_bridge.controle_midia(acao))
        return

    if rota.startswith("acao:"):
        acao = rota.split(":", 1)[1]
        print(f"[ação reconhecida: {acao}, execução ainda não implementada]")
        return

    contexto = memoria.carregar_contexto()
    print("[carregando modelo, pode levar alguns segundos...]", flush=True)
    resposta = llm_client.chamar_modelo(PORTAS[rota], texto, contexto)
    print(resposta)
    memoria.salvar_troca(texto, resposta, rota.split(":", 1)[1])


def main():
    print("[preparando o classificador de ações...]", flush=True)
    inicio = time.time()
    erro = camada_acoes.aquecer()  # o 0.6B fica no ar o tempo todo
    print(f"[0.6B] pronto em {time.time() - inicio:.2f}s", flush=True)
    if erro:
        print(erro)
    while True:
        try:
            texto = input("> ").strip()
        except (EOFError, KeyboardInterrupt):
            print()
            break

        if not texto:
            continue
        if texto.lower() == "sair":
            break

        try:
            processar(texto)
        except KeyboardInterrupt:
            print("\n[interrompido]")


if __name__ == "__main__":
    main()
