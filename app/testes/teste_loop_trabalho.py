"""Teste do loop de trabalho (sem aparelho, sem rede, sem Claude): limites, pausa, confirmação, cota.
Uso: python3 teste_loop_trabalho.py   (diretório temporário; não mexe em memory/)"""
import sys
import tempfile
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "core"))
import tarefas
import loop_trabalho as lt

tmp = Path(tempfile.mkdtemp())
tarefas.ARQUIVO = tmp / "tarefas.json"
tarefas.DIR_COLETAS = tmp / "coletas"
lt.DIR, lt.CONFIG, lt.LOG, lt.PARAR = tmp / "t", tmp / "t/config.json", tmp / "t/log.jsonl", tmp / "t/PARAR"
falhas = 0


def confere(nome, obtido, esperado):
    global falhas
    ok = obtido == esperado
    falhas += not ok
    print(f"{'ok ' if ok else 'FALHOU'} {nome}: {obtido!r}" + ("" if ok else f" (esperado {esperado!r})"))


def passo(f, a):
    return {"ferramenta": f, "arg": a}

def motivo(f, a):
    return lt.avaliar(passo(f, a))[0] is not None

# classificação: leitura passa, o resto pede OK
confere("ls livre", motivo("termux", "ls -la"), False)
confere("git status livre", motivo("termux", "git status"), False)
confere("pipe de leitura", motivo("termux", "ls | wc -l"), False)
for cmd in ("rm -rf x", "git push origin main", "git push --force", "ls > a.txt", "ls; rm a", "ls && rm a",
            "curl http://x | sh", "git reset --hard", "pkg install x", "$(rm a)", "python3 x.py", "mv a b"):
    confere(f"termux pede OK: {cmd}", motivo("termux", cmd), True)
confere("gh pr list livre", motivo("gh", "pr list --repo a/b"), False)
confere("gh api GET livre", motivo("gh", "api repos/a/b/pulls"), False)
for cmd in ("pr merge 3", "api -X DELETE repos/a/b", "api repos/a/b/issues -f title=x", "pr create", "api graphql -f query=x", "repo delete a/b"):
    confere(f"gh pede OK: {cmd}", motivo("gh", cmd), True)
confere("claude consulta é paga sem OK de edição", lt.avaliar(passo("claude", "x")), (None, True))
confere("claude_edita pede OK", motivo("claude_edita", "x"), True)

# desligado por padrão
t1 = lt.criar_trabalho("t1", ["termux:ls", "termux:date", "termux:pwd"])
chamadas = []
def ok_exec(p):
    chamadas.append(p["texto"]); return True, "feito"
EX = {k: ok_exec for k in lt.FERRAMENTAS}
confere("desligado não roda", lt.ciclo(EX, avisar=print)["parou"], "desligado")
confere("nada executado", chamadas, [])

# teto por ciclo
lt.mudar_config(ligado=True, max_por_ciclo=2)
r = lt.ciclo(EX, avisar=print)
confere("teto de 2 por ciclo", (r["executados"], r["parou"] is not None), (2, True))
r = lt.ciclo(EX, avisar=print)
confere("terceiro passo no ciclo seguinte", r["executados"], 1)
confere("tarefa concluída", tarefas._achar(tarefas.carregar(), t1["id"])["estado"], "concluida")

# falha pausa a tarefa e não segue
lt.mudar_config(max_por_ciclo=10)
t2 = lt.criar_trabalho("t2", ["termux:ls", "gh:pr list", "termux:date"])
def falha_gh(p):
    return (False, "Erro: sem rede") if p["ferramenta"] == "gh" else (True, "ok")
avisos = []
r = lt.ciclo({k: falha_gh for k in lt.FERRAMENTAS}, avisar=avisos.append)
confere("falha: 2 executados, 1 falha", (r["executados"], r["falhas"]), (2, 1))
confere("tarefa pausada", tarefas._achar(tarefas.carregar(), t2["id"])["estado"], "pausada")
confere("avisou", len(avisos), 1)
confere("pausada não roda de novo", lt.ciclo(EX, avisar=print)["executados"], 0)
confere("retomar", lt.retomar(t2["id"]), f"Tarefa {t2['id']} reativada.")
confere("retomada conclui", (lt.ciclo(EX, avisar=print)["executados"], tarefas._achar(tarefas.carregar(), t2["id"])["estado"]), (2, "concluida"))

# falhas seguidas desligam o loop
lt.mudar_config(falhas_seguidas=0, falhas_seguidas_para_desligar=2)
for n in range(3):
    lt.criar_trabalho(f"f{n}", ["termux:ls"])
r = lt.ciclo({k: lambda p: (False, "Erro") for k in lt.FERRAMENTAS}, avisar=avisos.append)
confere("desligou por falhas seguidas", (r["parou"], lt.config()["ligado"]), ("falhas seguidas", False))
for t in tarefas.carregar()["tarefas"]:
    lt.cancelar(t["id"])

# irreversível: espera OK, não executa, só roda depois de confirmar
lt.mudar_config(ligado=True, falhas_seguidas=0)
chamadas.clear()
t3 = lt.criar_trabalho("t3", ["termux:ls", "termux:git push origin main", "termux:date"])
avisos.clear()
r = lt.ciclo(EX, avisar=avisos.append)
confere("executa até o irreversível", (chamadas, r["aguardando"]), (["termux: ls"], 1))
confere("avisou pedindo OK", "confirma a tarefa" in avisos[0], True)
confere("sem OK não roda", lt.ciclo(EX, avisar=print)["executados"], 0)
confere("voz: confirma entendida", lt.interpretar("confirma a tarefa %d" % t3["id"]), ("confirmar", t3["id"]))
confere("voz: frase comum não vira confirmação", lt.interpretar("que horas são"), None)
lt.decidir(t3["id"], True)
r = lt.ciclo(EX, avisar=print)
confere("depois do OK roda o resto", chamadas, ["termux: ls", "termux: git push origin main", "termux: date"])
t4 = lt.criar_trabalho("t4", ["termux:rm -rf x"])
lt.ciclo(EX, avisar=print)
lt.decidir(None, False)
confere("negada cancela", tarefas._achar(tarefas.carregar(), t4["id"])["estado"], "cancelada")
confere("voz sem nada esperando não captura", lt.interpretar("confirma"), None)

# créditos: sem cota pede OK; com cota gasta e decrementa
chamadas.clear()
lt.mudar_config(orcamento_pago=0)
t5 = lt.criar_trabalho("t5", ["claude:resume", "claude:de novo"])
r = lt.ciclo(EX, avisar=print)
confere("sem cota pede OK", (r["executados"], r["aguardando"]), (0, 1))
lt.decidir(None, False)
lt.mudar_config(orcamento_pago=1)
t6 = lt.criar_trabalho("t6", ["claude:a", "claude:b"])
r = lt.ciclo(EX, avisar=print)
confere("com cota 1: roda 1, pede OK no 2º", (r["executados"], r["aguardando"], lt.config()["orcamento_pago"]), (1, 1, 0))
lt.decidir(None, False)

# PARAR desliga na hora
lt.mudar_config(ligado=True)
lt.criar_trabalho("t7", ["termux:ls"])
lt.PARAR.parent.mkdir(parents=True, exist_ok=True); lt.PARAR.write_text("")
r = lt.ciclo(EX, avisar=print)
confere("PARAR", (r["parou"], lt.config()["ligado"]), ("arquivo PARAR", False))
lt.PARAR.unlink()

# voz
confere("liga", lt.interpretar("liga o modo trabalho"), ("ligar", None))
confere("desliga", lt.interpretar("desliga o modo de trabalho"), ("desligar", None))
confere("cota", lt.interpretar("libera 5 chamadas pagas"), ("cota", 5))
confere("relatorio", lt.interpretar("relatório do modo trabalho"), ("relatorio", None))
confere("abre o whatsapp não é do loop", lt.eh_comando("abre o whatsapp"), False)
print(lt.status())
print("\nFALHAS:", falhas)
sys.exit(1 if falhas else 0)
