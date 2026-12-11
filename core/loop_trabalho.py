"""Loop de trabalho autônomo do Jarvis: segue tarefas de projetos sozinho, com limites e confirmação.

Em cima da lista de tarefas (core/tarefas.py): uma tarefa de trabalho é uma lista de passos, e cada passo
usa UMA ferramenta:

    termux:<comando>   shell do Termux (ls, git status, python3 ...)
    gh:<argumentos>    GitHub pelo gh (sem shell), ex.: "pr list --repo dono/repo"
    claude:<pedido>    Claude Code no Termux, só consulta (claude -p, modo plan: não edita nada)
    claude_edita:<p>   Claude Code podendo editar arquivos (sempre pede confirmação)
    api:<pergunta>     chat pela API escolhida no app (ou o modelo local, se não houver API)

Cada ciclo pega as tarefas ativas em ordem e executa os próximos passos, até o teto do ciclo. Regras de segurança:
  - desligado por padrão ("liga o modo trabalho" ou `python3 core/loop_trabalho.py ligar`);
  - teto de passos por ciclo (max_por_ciclo) e de tempo por ciclo;
  - falha em um passo pausa a tarefa; falhas seguidas demais desligam o loop todo e avisam;
  - ação irreversível ou que gasta créditos NÃO roda sem o OK do Jorge: o passo fica "aguardando", o Jarvis avisa
    (notificação do Termux:API e log) e só segue com "confirma a tarefa N". Silêncio nunca vale como sim;
  - na dúvida o passo é tratado como irreversível (shell fora da lista de comandos só de leitura, gh que não
    seja consulta, git push, apagar, mover, redirecionar saída, claude que edita);
  - o Jorge pode liberar uma cota de chamadas pagas ("libera 5 chamadas pagas"); acabou a cota, volta a pedir;
  - arquivo memory/trabalho/PARAR no celular desliga na hora; tudo fica em memory/trabalho/log.jsonl.

Terminal:
    python3 core/loop_trabalho.py nova "revisar PRs" --passo "gh:pr list --repo dono/repo" --passo "claude:resume os PRs"
    python3 core/loop_trabalho.py ligar | desligar | status | ciclo | relatorio
    python3 core/loop_trabalho.py confirmar 3 | negar 3 | cota 5 | cancelar 3
"""
import json
import os
import re
import shlex
import subprocess
import sys
import threading
import time
from pathlib import Path

import tarefas

DIR = tarefas.DIR_MEMORIA / "trabalho"
CONFIG = DIR / "config.json"
LOG = DIR / "log.jsonl"
PARAR = DIR / "PARAR"

PADRAO = {"ligado": False, "intervalo_s": 600, "max_por_ciclo": 5, "tempo_max_ciclo_s": 900,
          "falhas_seguidas_para_desligar": 3, "orcamento_pago": 0, "falhas_seguidas": 0, "motivo_desligado": None}
TIMEOUT_S = {"termux": 120, "gh": 60, "claude": 600, "claude_edita": 900, "api": 90}
FERRAMENTAS = tuple(TIMEOUT_S)
MAX_RESULTADO = 600

# ---------------------------------------------------------------- estado

def config():
    try:
        return {**PADRAO, **json.loads(CONFIG.read_text(encoding="utf-8"))}
    except (OSError, ValueError):
        return dict(PADRAO)


def _salvar_config(cfg):
    DIR.mkdir(parents=True, exist_ok=True)
    temp = CONFIG.with_suffix(".tmp")
    temp.write_text(json.dumps(cfg, ensure_ascii=False, indent=1), encoding="utf-8")
    os.replace(temp, CONFIG)


def mudar_config(**campos):
    with tarefas._trava:
        cfg = config()
        cfg.update(campos)
        _salvar_config(cfg)
        return cfg


def registrar(**campos):
    DIR.mkdir(parents=True, exist_ok=True)
    with open(LOG, "a", encoding="utf-8") as f:
        f.write(json.dumps({"ts": tarefas._agora(), **campos}, ensure_ascii=False) + "\n")


def ultimos_registros(n=5):
    if not LOG.exists():
        return []
    itens = []
    for linha in LOG.read_text(encoding="utf-8").splitlines()[-n:]:
        try:
            itens.append(json.loads(linha))
        except ValueError:
            continue
    return itens


# ---------------------------------------------------------------- tarefas de trabalho

def criar_trabalho(titulo, passos):
    """passos: lista de "ferramenta:argumento". Valida a ferramenta; devolve a tarefa."""
    lista = []
    for p in passos:
        ferramenta, _, arg = p.partition(":")
        ferramenta, arg = ferramenta.strip(), arg.strip()
        if ferramenta not in FERRAMENTAS or not arg:
            raise ValueError(f"passo inválido {p!r}: use ferramenta:argumento com ferramenta em {', '.join(FERRAMENTAS)}")
        lista.append({"ferramenta": ferramenta, "arg": arg, "texto": f"{ferramenta}: {arg}"[:120],
                      "estado": "pendente", "resultado": None, "ts": None})
    if not lista:
        raise ValueError("a tarefa precisa de pelo menos um passo")
    with tarefas._trava:
        dados = tarefas.carregar()
        tarefa = tarefas._nova(dados, tipo="trabalho", titulo=titulo[:80], estado="ativa", passos=lista)
        tarefas.salvar(dados)
        return tarefa


def _trabalhos(dados, estados=("ativa", "pausada", "aguardando")):
    return [t for t in dados["tarefas"] if t.get("tipo") == "trabalho" and t["estado"] in estados]


# ---------------------------------------------------------------- o que exige confirmação

LEITURA_SHELL = {"ls", "cat", "head", "tail", "wc", "grep", "pwd", "date", "df", "du", "echo", "whoami", "uname",
                 "uptime", "which", "stat", "sort", "uniq", "cut", "tr", "diff", "basename", "dirname",
                 "termux-battery-status", "termux-notification-list", "termux-wifi-connectioninfo"}
LEITURA_GIT = {"status", "log", "diff", "show", "branch", "fetch", "remote", "rev-parse", "ls-files", "blame", "describe"}
PERIGO_SHELL = re.compile(r"[;&<>`\n]|\$\(|\bsudo\b|\brm\b|\bmv\b|\bdd\b|\bchmod\b|\bkill\w*\b|\bsed\s+-i|\btee\b|-delete|-exec|--force|-f\b")
GH_LEITURA = {("pr", "list"), ("pr", "view"), ("pr", "diff"), ("pr", "checks"), ("pr", "status"), ("issue", "list"),
              ("issue", "view"), ("run", "list"), ("run", "view"), ("repo", "view"), ("release", "list"),
              ("release", "view"), ("search", "code"), ("search", "issues"), ("search", "prs"), ("search", "repos"),
              ("search", "commits"), ("auth", "status")}


def _shell_so_leitura(cmd):
    if PERIGO_SHELL.search(cmd):
        return False
    for segmento in cmd.split("|"):
        try:
            p = shlex.split(segmento)
        except ValueError:
            return False
        if not p:
            return False
        if p[0] == "git":
            if len(p) < 2 or p[1] not in LEITURA_GIT:
                return False
        elif p[0] == "find":
            continue  # -delete/-exec já barrados acima
        elif p[0] == "python3":
            if p[1:3] not in (["core/tarefas.py", "lista"], ["core/loop_trabalho.py", "status"],
                              ["core/loop_trabalho.py", "relatorio"]):
                return False
        elif p[0] not in LEITURA_SHELL:
            return False
    return True


def _gh_so_consulta(arg):
    try:
        p = shlex.split(arg)
    except ValueError:
        return False
    if p and p[0] == "api":  # gh api só com GET puro: -X/-f/-F/--input mudam o método
        return not any(a in ("-X", "--method", "-f", "-F", "--field", "--raw-field", "--input", "graphql")
                       or a.startswith(("-X", "--method=", "--input=")) for a in p[1:]) and "graphql" not in arg
    return len(p) >= 2 and (p[0], p[1]) in GH_LEITURA


def avaliar(passo):
    """(motivo_irreversivel | None, pago). Motivo preenchido = precisa do OK do Jorge antes."""
    f, arg = passo["ferramenta"], passo["arg"]
    if f == "termux":
        if re.search(r"\bgit\s+push\b", arg):
            return "faz git push", False
        return (None if _shell_so_leitura(arg) else "comando do Termux que pode alterar ou apagar algo"), False
    if f == "gh":
        return (None if _gh_so_consulta(arg) else "ação do GitHub que escreve (não é só consulta)"), False
    if f == "claude":
        return None, True
    if f == "claude_edita":
        return "Claude Code com permissão para editar arquivos", True
    if f == "api":
        return None, _api_paga()
    return f"ferramenta desconhecida {f}", False


def _api_paga():
    try:
        import provedor
        return provedor.usar_nuvem(True, provedor.config())
    except Exception:
        return False


# ---------------------------------------------------------------- ferramentas (devolvem (ok, texto))

def _rodar(args, timeout, cwd=None, shell=False):
    try:
        r = subprocess.run(args, capture_output=True, text=True, timeout=timeout, cwd=cwd, shell=shell,
                           executable="/bin/bash" if shell else None)
    except FileNotFoundError as erro:
        return False, f"Erro: ferramenta não encontrada ({erro.filename})"
    except subprocess.TimeoutExpired:
        return False, f"Erro: passou de {timeout}s"
    texto = (r.stdout or "").strip() or (r.stderr or "").strip()
    return r.returncode == 0, texto if r.returncode == 0 else f"Erro (código {r.returncode}): {texto}"


def ferr_termux(passo):
    return _rodar(passo["arg"], TIMEOUT_S["termux"], cwd=str(tarefas.DIR_MEMORIA.parent), shell=True)


def ferr_gh(passo):
    return _rodar(["gh", *shlex.split(passo["arg"])], TIMEOUT_S["gh"])


def _claude(passo, modo):
    cmd = ["claude", "-p", passo["arg"], "--permission-mode", modo]
    return _rodar(cmd, TIMEOUT_S[passo["ferramenta"]], cwd=passo.get("pasta") or str(tarefas.DIR_MEMORIA.parent))


def ferr_claude(passo):
    return _claude(passo, "plan")


def ferr_claude_edita(passo):
    return _claude(passo, "acceptEdits")


def ferr_api(passo):
    import provedor
    mensagens = [{"role": "user", "content": passo["arg"]}]
    texto = "".join(provedor.stream_conversa(mensagens, True, 8081)).strip()
    return (bool(texto) and not texto.startswith("Erro")), texto or "Erro: resposta vazia"


EXECUTORES = {"termux": ferr_termux, "gh": ferr_gh, "claude": ferr_claude, "claude_edita": ferr_claude_edita, "api": ferr_api}


# ---------------------------------------------------------------- confirmação

def _avisar_padrao(msg):
    print(f"[trabalho] {msg}", flush=True)
    try:
        subprocess.run(["termux-notification", "--title", "Jarvis precisa do seu OK", "--content", msg[:200],
                        "--id", "jarvis-trabalho"], timeout=10, capture_output=True)
    except Exception:
        pass


def aguardando():
    """[(tarefa, indice, passo)] com passos esperando o OK."""
    achados = []
    for t in _trabalhos(tarefas.carregar(), ("aguardando",)):
        for i, p in enumerate(t["passos"]):
            if p["estado"] == "aguardando":
                achados.append((t, i, p))
    return achados


def decidir(id_, aprovar):
    """OK ou negativa do Jorge para o passo que espera na tarefa id_ (None = a única que espera)."""
    with tarefas._trava:
        dados = tarefas.carregar()
        espera = [t for t in _trabalhos(dados, ("aguardando",))]
        if id_ is None:
            if len(espera) != 1:
                return "Qual tarefa? " + (", ".join(str(t["id"]) for t in espera) or "nenhuma está esperando.")
            tarefa = espera[0]
        else:
            tarefa = next((t for t in espera if t["id"] == id_), None)
            if tarefa is None:
                return f"A tarefa {id_} não está esperando confirmação."
        passo = next(p for p in tarefa["passos"] if p["estado"] == "aguardando")
        if aprovar:
            passo["estado"], passo["confirmado"], tarefa["estado"] = "pendente", True, "ativa"
            msg = f"Confirmado. Na próxima rodada executo: {passo['texto']}."
        else:
            passo["estado"], passo["resultado"], tarefa["estado"] = "negado", "negado pelo Jorge", "cancelada"
            msg = f"Cancelei a tarefa {tarefa['id']}, não executo: {passo['texto']}."
        tarefa["atualizada"] = tarefas._agora()
        tarefas.salvar(dados)
    registrar(tarefa=tarefa["id"], passo=passo["texto"], evento="confirmado" if aprovar else "negado")
    return msg


# ---------------------------------------------------------------- o ciclo

def _resumo(texto):
    return " ".join(str(texto).split())[:MAX_RESULTADO]


def ciclo(executores=None, avisar=None, ocupado=None, agora=time.time):
    """Uma rodada. Devolve {"executados", "falhas", "aguardando", "parou"} (parou = motivo de ter parado, ou None)."""
    executores = {**EXECUTORES, **(executores or {})}
    avisar = avisar or _avisar_padrao
    rel = {"executados": 0, "falhas": 0, "aguardando": 0, "parou": None}
    cfg = config()
    if PARAR.exists():
        mudar_config(ligado=False, motivo_desligado="arquivo PARAR")
        rel["parou"] = "arquivo PARAR"
        return rel
    if not cfg["ligado"]:
        rel["parou"] = "desligado"
        return rel
    inicio = agora()

    for tarefa in _trabalhos(tarefas.carregar(), ("ativa",)):
        for indice, passo in enumerate(tarefa["passos"]):
            if passo["estado"] == "feito":
                continue
            if passo["estado"] != "pendente":
                break
            if rel["executados"] >= cfg["max_por_ciclo"]:
                rel["parou"] = f"teto de {cfg['max_por_ciclo']} passos por ciclo"
                return rel
            if agora() - inicio > cfg["tempo_max_ciclo_s"]:
                rel["parou"] = "teto de tempo do ciclo"
                return rel
            if PARAR.exists():
                mudar_config(ligado=False, motivo_desligado="arquivo PARAR")
                rel["parou"] = "arquivo PARAR"
                return rel

            motivo, pago = avaliar(passo)
            cota = config()["orcamento_pago"]
            if not passo.get("confirmado"):
                if not motivo and pago and cota <= 0:
                    motivo = "gasta créditos e a cota liberada acabou"
                if motivo:
                    _marcar_aguardando(tarefa["id"], indice, motivo)
                    rel["aguardando"] += 1
                    avisar(f"Tarefa {tarefa['id']} ({tarefa['titulo']}) quer: {passo['texto']}. Motivo: {motivo}. "
                           f"Diga confirma a tarefa {tarefa['id']} ou nega a tarefa {tarefa['id']}.")
                    break
            if pago and not passo.get("confirmado"):
                mudar_config(orcamento_pago=cota - 1)

            ok, texto = _executar_um(passo, executores, ocupado)
            rel["executados"] += 1
            if not _gravar_resultado(tarefa["id"], indice, ok, texto):
                break
            if not ok:
                rel["falhas"] += 1
                avisar(f"Tarefa {tarefa['id']} pausada no passo {indice + 1}: {_resumo(texto)[:120]}")
                cfg = config()
                if cfg["falhas_seguidas"] >= cfg["falhas_seguidas_para_desligar"]:
                    mudar_config(ligado=False, motivo_desligado=f"{cfg['falhas_seguidas']} falhas seguidas")
                    avisar("Desliguei o modo trabalho: falhas seguidas demais. Veja o relatório e ligue de novo quando quiser.")
                    rel["parou"] = "falhas seguidas"
                    return rel
                break
    return rel


def _executar_um(passo, executores, ocupado):
    funcao = executores.get(passo["ferramenta"])
    if funcao is None:
        return False, f"Erro: sem executor para {passo['ferramenta']}"
    travou = False
    try:
        if passo["ferramenta"] == "termux" and ocupado is not None:  # só o shell disputa a CPU com a voz
            if not ocupado.acquire(timeout=30):
                return False, "Erro: Jarvis ocupado atendendo"
            travou = True
        ok, texto = funcao(passo)
    except Exception as erro:
        ok, texto = False, f"Erro: {erro}"
    finally:
        if travou:
            ocupado.release()
    return bool(ok), str(texto)


def _marcar_aguardando(id_, indice, motivo):
    with tarefas._trava:
        dados = tarefas.carregar()
        tarefa = tarefas._achar(dados, id_)
        tarefa["passos"][indice].update(estado="aguardando", motivo=motivo)
        tarefa["estado"], tarefa["atualizada"] = "aguardando", tarefas._agora()
        tarefas.salvar(dados)
    registrar(tarefa=id_, passo=tarefa["passos"][indice]["texto"], evento="aguardando", motivo=motivo)


def _gravar_resultado(id_, indice, ok, texto):
    """Grava o resultado do passo. False se a tarefa foi cancelada no meio."""
    with tarefas._trava:
        dados = tarefas.carregar()
        tarefa = tarefas._achar(dados, id_)
        if tarefa is None or tarefa["estado"] == "cancelada":
            return False
        passo = tarefa["passos"][indice]
        passo.update(estado="feito" if ok else "falhou", resultado=_resumo(texto), ts=tarefas._agora())
        tarefa["atualizada"] = tarefas._agora()
        if not ok:
            tarefa["estado"] = "pausada"
        elif all(p["estado"] == "feito" for p in tarefa["passos"]):
            tarefa["estado"] = "concluida"
        tarefas.salvar(dados)
    registrar(tarefa=id_, passo=passo["texto"], ferramenta=passo["ferramenta"], ok=ok, resumo=_resumo(texto))
    cfg = config()
    mudar_config(falhas_seguidas=0 if ok else cfg["falhas_seguidas"] + 1)
    return True


def retomar(id_):
    """Tarefa pausada por falha volta a ativa; o passo que falhou é tentado de novo na próxima rodada."""
    with tarefas._trava:
        dados = tarefas.carregar()
        tarefa = tarefas._achar(dados, id_)
        if not tarefa or tarefa.get("tipo") != "trabalho" or tarefa["estado"] != "pausada":
            return f"A tarefa {id_} não está pausada."
        for p in tarefa["passos"]:
            if p["estado"] == "falhou":
                p["estado"] = "pendente"
        tarefa["estado"] = "ativa"
        tarefas.salvar(dados)
    mudar_config(falhas_seguidas=0)
    return f"Tarefa {id_} reativada."


def cancelar(id_):
    with tarefas._trava:
        dados = tarefas.carregar()
        tarefa = tarefas._achar(dados, id_)
        if not tarefa or tarefa.get("tipo") != "trabalho" or tarefa["estado"] in ("concluida", "cancelada"):
            return f"Não achei tarefa de trabalho {id_} em andamento."
        tarefa["estado"] = "cancelada"
        tarefas.salvar(dados)
    return f"Cancelei a tarefa de trabalho {id_}."


# ---------------------------------------------------------------- agendador

def iniciar(ocupado=None, avisar=None):
    """Thread que roda um ciclo a cada intervalo_s (lido a cada volta). Com o loop desligado não faz nada."""
    def laco():
        while True:
            try:
                if config()["ligado"]:
                    rel = ciclo(ocupado=ocupado, avisar=avisar)
                    if rel["executados"] or rel["aguardando"]:
                        print(f"[trabalho] ciclo: {rel}", flush=True)
            except Exception as erro:
                print(f"[trabalho] erro no ciclo: {erro}", flush=True)
            time.sleep(max(60, config()["intervalo_s"]))
    t = threading.Thread(target=laco, daemon=True, name="loop-trabalho")
    t.start()
    return t


# ---------------------------------------------------------------- texto falado e relatório

def status():
    cfg = config()
    dados = tarefas.carregar()
    abertas = _trabalhos(dados)
    partes = ["Modo trabalho " + ("ligado" if cfg["ligado"] else "desligado")]
    if not cfg["ligado"] and cfg["motivo_desligado"]:
        partes[0] += f" ({cfg['motivo_desligado']})"
    partes.append(f"{len(abertas)} tarefa{'s' if len(abertas) != 1 else ''} em aberto")
    for t in abertas:
        feitos = sum(p["estado"] == "feito" for p in t["passos"])
        partes.append(f"{t['id']} {t['titulo']}: {t['estado']}, {feitos} de {len(t['passos'])}")
    if cfg["orcamento_pago"]:
        partes.append(f"cota paga: {cfg['orcamento_pago']}")
    return "; ".join(partes) + "."


def relatorio(n=5):
    itens = ultimos_registros(n)
    if not itens:
        return "O modo trabalho ainda não fez nada."
    return "Últimas ações: " + "; ".join(
        f"{i.get('passo', '?')}: " + (i.get("evento") or ("ok" if i.get("ok") else "falhou")) +
        (f", {i['resumo'][:60]}" if i.get("resumo") else "") for i in itens) + "."


LIGAR = re.compile(r"\b(?:liga\w*|ativ\w*|inici\w*|comec\w*)\b.*\bmodo (?:de )?(?:trabalho|autonomo)\b")
DESLIGAR = re.compile(r"\b(?:desliga\w*|desativ\w*|par[ae]\w*|encerr\w*)\b.*\bmodo (?:de )?(?:trabalho|autonomo)\b")
CONFIRMAR = re.compile(r"\b(?:confirm\w*|autoriz\w*|pode (?:fazer|executar|rodar)|aprov\w*)\b(?: a| o)? ?(?:tarefa|trabalho|passo)?(?: (?:numero )?(\w+))?$")
NEGAR = re.compile(r"\b(?:neg[ao]\w*|recus\w*|nao (?:pode|faz|execut\w*))\b(?: a| o)? ?(?:tarefa|trabalho|passo)?(?: (?:numero )?(\w+))?$")
COTA = re.compile(r"\blibera\w*\b (\w+) (?:chamadas?|usos?|execucoes)(?: pagas?)?")
RELATORIO = re.compile(r"\b(?:relatorio|o que (?:voce )?(?:fez|andou fazendo)|status)\b.*\b(?:trabalho|autonomo)\b|\bmodo (?:de )?trabalho\b.*\bstatus\b")


def interpretar(texto):
    """(comando, argumento) ou None. Só confirma/nega quando há algo esperando OK (evita capturar frases comuns)."""
    q = tarefas.normalizar(texto)
    if (m := COTA.search(q)) and tarefas._numero(m.group(1)):
        return ("cota", tarefas._numero(m.group(1)))
    if DESLIGAR.search(q):
        return ("desligar", None)
    if LIGAR.search(q):
        return ("ligar", None)
    if RELATORIO.search(q):
        return ("relatorio", None)
    if aguardando():
        for padrao, comando in ((NEGAR, "negar"), (CONFIRMAR, "confirmar")):
            if (m := padrao.search(q)) and len(q.split()) <= 6:
                return (comando, tarefas._numero(m.group(1)) if m.group(1) else None)
    return None


def eh_comando(texto):
    return interpretar(texto) is not None


def responder(texto):
    comando, arg = interpretar(texto) or (None, None)
    if comando == "ligar":
        if PARAR.exists():
            PARAR.unlink()
        mudar_config(ligado=True, motivo_desligado=None, falhas_seguidas=0)
        return "Modo trabalho ligado. Executo no máximo " + f"{config()['max_por_ciclo']} passos por rodada e peço seu OK para o que for irreversível ou gastar créditos."
    if comando == "desligar":
        mudar_config(ligado=False, motivo_desligado="desligado por você")
        return "Modo trabalho desligado."
    if comando == "relatorio":
        return status() + " " + relatorio(3)
    if comando == "cota":
        mudar_config(orcamento_pago=arg)
        return f"Liberei {arg} chamada{'s' if arg != 1 else ''} paga{'s' if arg != 1 else ''} para o modo trabalho."
    if comando in ("confirmar", "negar"):
        return decidir(arg, comando == "confirmar")
    return "Não entendi o comando do modo trabalho."


# ---------------------------------------------------------------- terminal

def _cli(args):
    if not args or args[0] == "status":
        print(status())
    elif args[0] == "nova" and len(args) >= 2:
        titulo, passos, i = args[1], [], 2
        while i + 1 < len(args) and args[i] == "--passo":
            passos.append(args[i + 1])
            i += 2
        t = criar_trabalho(titulo, passos)
        print(f"Tarefa de trabalho {t['id']} criada com {len(passos)} passos.")
    elif args[0] == "ligar":
        print(responder("liga o modo trabalho"))
    elif args[0] == "desligar":
        print(responder("desliga o modo trabalho"))
    elif args[0] == "ciclo":
        print(ciclo(avisar=lambda m: print("AVISO:", m)))
    elif args[0] == "relatorio":
        print(relatorio(10))
    elif args[0] in ("confirmar", "negar") and len(args) == 2 and args[1].isdigit():
        print(decidir(int(args[1]), args[0] == "confirmar"))
    elif args[0] == "retomar" and len(args) == 2 and args[1].isdigit():
        print(retomar(int(args[1])))
    elif args[0] == "cancelar" and len(args) == 2 and args[1].isdigit():
        print(cancelar(int(args[1])))
    elif args[0] == "cota" and len(args) == 2 and args[1].isdigit():
        mudar_config(orcamento_pago=int(args[1]))
        print(f"Cota paga: {args[1]}")
    else:
        print(__doc__)


if __name__ == "__main__":
    _cli(sys.argv[1:])
