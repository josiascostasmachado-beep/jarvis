"""
Motor genérico de "aprender o caminho e repetir rápido".

Receita (salva em mapas.py, uma por chave, ex.: "netflix:continuar"):
    {"passos": [{"acao": "esperar", "segundos": 1},
                {"acao": "rolar", "direcao": "baixo", "vezes": 2, "pausa": 0.5},
                {"acao": "tocar", "x": 186, "y": 586}],
     "confirmacao": {"tipo": "foco_contem", "valor": "PlayerActivity", "limite": 4,
                     "sucesso": "player aberto", "falha": "sem player confirmado"}}

Os passos rodam às cegas, em uma única chamada ao rish2; o último é o toque,
que vai junto com a confirmação.

passos_lentos_fn() é a busca normal de quem chama. Retorna (mensagem, receita);
receita é None se a busca não deu certo (nada é gravado).
"""
import android_bridge
import mapas

NAO_VOLTOU = "Não consegui voltar à tela inicial do app; busca cancelada."


class TelaBase:
    """Como reconhecer, na recuperação, o ponto de partida de uma receita."""

    def __init__(self, pacote, reconhecer, atalho=None, max_voltas=5, mensagem_cancelado=NAO_VOLTOU):
        self.pacote = pacote
        self.reconhecer = reconhecer  # elementos -> True se é a tela base
        self.atalho = atalho          # opcional: elementos -> alvo já visível, ou None
        self.max_voltas = max_voltas
        self.mensagem_cancelado = mensagem_cancelado


def _passos_para_shell(passos):
    comandos = []
    for passo in passos:
        if passo["acao"] == "esperar":
            comandos.append(f"sleep {passo['segundos']}")
        elif passo["acao"] == "rolar":
            gesto = android_bridge.GESTOS[passo["direcao"]]
            comandos += [f"input swipe {gesto}; sleep {passo['pausa']}"] * passo["vezes"]
        else:
            raise ValueError(f"ação desconhecida na receita: {passo['acao']}")
    return comandos


def _confirmar_foco(alvo, antes, confirmacao):
    return android_bridge.tocar_e_esperar_foco(
        alvo, antes, confirmacao["valor"], confirmacao["limite"],
        confirmacao["sucesso"], confirmacao["falha"])


# tipo -> função(alvo, comandos_antes, confirmacao) -> (deu_certo, mensagem, foco)
CONFIRMACOES = {"foco_contem": _confirmar_foco}


def _receita_valida(receita):
    try:
        *antes, toque = receita["passos"]
        _passos_para_shell(antes)
        return (toque["acao"] == "tocar" and "x" in toque and "y" in toque
                and receita["confirmacao"]["tipo"] in CONFIRMACOES)
    except (KeyError, TypeError, ValueError):
        return False


def _total_rolagens(receita, direcao):
    return sum(p["vezes"] for p in receita["passos"]
               if p["acao"] == "rolar" and p["direcao"] == direcao)


def _tocar(receita, alvo, antes=()):
    confirmacao = receita["confirmacao"]
    return CONFIRMACOES[confirmacao["tipo"]](alvo, antes, confirmacao)


def voltar_para_base(base, foco="", confirmacao=None):
    """
    Aperta voltar até a tela base aparecer. Não aperta se já estiver nela.
    "foco" é o foco já conhecido antes do primeiro passo.
    Retorna os elementos da tela base, ou None se não conseguiu chegar nela.
    """
    # na tela que a própria receita abre não adianta ler: é voltar direto
    destino = (confirmacao or {}).get("valor") if (confirmacao or {}).get("tipo") == "foco_contem" else None
    for volta in range(base.max_voltas + 1):
        foco = foco or android_bridge._ler_foco()
        if foco and f"{base.pacote}/" not in foco:
            return None  # saiu do app: não há o que voltar
        if not (destino and destino in foco):
            try:
                elementos = android_bridge.ler_tela()
            except RuntimeError:
                elementos = []
            if base.reconhecer(elementos):
                return elementos
        if volta < base.max_voltas:
            android_bridge._medir("voltar (KEYCODE_BACK)", android_bridge.executar,
                                  "input keyevent KEYCODE_BACK; sleep 1")
            foco = ""  # a tela mudou: o foco conhecido não vale mais
    return None


def _repetir(receita, base):
    """
    Executa a receita e, se falhar, recupera.
    Retorna (estado, mensagem, receita): "ok", "buscar" ou "cancelar".
    """
    *antes, toque = receita["passos"]
    alvo = {"texto": "posição salva no mapa", "x": toque["x"], "y": toque["y"]}
    ok, mensagem, foco = _tocar(receita, alvo, _passos_para_shell(antes))
    if ok:
        return "ok", mensagem, receita

    print(f"[mapa] {mensagem}", flush=True)
    if base is None:  # sem como reconhecer o ponto de partida: só resta a busca
        return "buscar", mensagem, None
    elementos = voltar_para_base(base, foco, receita["confirmacao"])
    if elementos is not None:
        visivel = base.atalho(elementos) if base.atalho else None
        if not visivel:
            return "buscar", mensagem, None
        print("[mapa] alvo visível na leitura; tocando direto", flush=True)
        ok, mensagem, foco = _tocar(receita, visivel)
        if ok:
            nova = {**receita, "passos": antes + [{"acao": "tocar", "x": visivel["x"], "y": visivel["y"]}]}
            return "ok", mensagem, nova
        print(f"[mapa] {mensagem}", flush=True)
        if voltar_para_base(base, foco, receita["confirmacao"]) is not None:
            return "buscar", mensagem, None
    return "cancelar", base.mensagem_cancelado, None


def _gravar(chave, receita):
    mapas.salvar_mapa(chave, receita)
    print(f"[mapa] salvo ({chave}): {receita}", flush=True)


def executar_receita(chave, passos_lentos_fn, tela_base=None):
    """Repete a receita salva; sem ela, ou se falhar, usa a busca lenta e aprende. Retorna (deu_certo, mensagem)."""
    receita = mapas.carregar_mapa(chave)
    if receita is not None and not _receita_valida(receita):
        print(f"[mapa] receita inválida em {chave}; ignorada", flush=True)
        receita = None

    if receita is not None:
        estado, mensagem, nova = _repetir(receita, tela_base)
        if estado == "ok":
            if nova != receita:
                _gravar(chave, nova)
            return True, mensagem
        if estado == "cancelar":
            return False, mensagem
        subir = _total_rolagens(receita, "baixo")
        print("[mapa] o alvo não está onde o mapa indica; voltando ao topo e buscando", flush=True)
        if subir:
            android_bridge.rolar_varias("cima", subir + 1)

    mensagem, nova = passos_lentos_fn()
    if nova is None:
        return False, mensagem
    _gravar(chave, nova)
    return True, mensagem
