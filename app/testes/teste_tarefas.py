"""Teste da lista de tarefas (sem modelo, sem aparelho): roteiro, falha e retomada, recorrências, coleta.
Uso: python3 teste_tarefas.py   (usa um diretório temporário; não mexe em memory/)"""
import json
import sys
import tempfile
import time
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "core"))
import tarefas

tmp = Path(tempfile.mkdtemp())
tarefas.ARQUIVO = tmp / "tarefas.json"
tarefas.DIR_COLETAS = tmp / "coletas"
falhas = 0


def confere(nome, obtido, esperado):
    global falhas
    ok = obtido == esperado
    falhas += not ok
    print(f"{'ok ' if ok else 'FALHOU'} {nome}: {obtido!r}" + ("" if ok else f" (esperado {esperado!r})"))


# interpretação dos comandos falados
CASOS = [
    ("cria uma tarefa: abre o Spotify e depois me diz que horas são", "nova"),
    ("Jarvis monta um roteiro pra ligar o wifi, abrir o YouTube e pausar a música", "nova"),
    ("lista as tarefas", "listar"),
    ("quais são as minhas recorrências", "listar"),
    ("continua a tarefa", "continuar"),
    ("continua a tarefa 3", "continuar"),
    ("cancela a tarefa dois", "cancelar"),
    ("cancela a recorrência 4", "cancelar"),
    ("a cada 30 minutos verifica o WhatsApp", "recorrencia"),
    ("todo dia às 8 horas me diz a previsão do tempo", "recorrencia"),
    ("cria uma recorrência de hora em hora checar o e-mail", "recorrencia"),
    ("o que chegou no whatsapp", "coleta"),
    ("abre o whatsapp", None),
    ("continua a minha série", None),
    ("que horas são", None),
    ("liga o wifi", None),
    ("me explica o que é uma tarefa recorrente", None),
]
for frase, esperado in CASOS:
    achado = tarefas.interpretar(frase)
    confere(frase, achado and achado[0], esperado)

confere("argumento continua 3", tarefas.interpretar("continua a tarefa 3")[1], 3)
confere("argumento cancela dois", tarefas.interpretar("cancela a tarefa dois")[1], ("tarefa", 2))
confere("pedido preserva acentos", tarefas.interpretar("cria uma tarefa: abre o Spotify e depois me diz que horas são")[1],
        "abre o Spotify e depois me diz que horas são")

r = tarefas.interpretar_recorrencia("a cada 30 minutos verifica o WhatsApp")
confere("recorrência whatsapp", (r["intervalo_s"], r["acao"]), (1800, {"coletor": "whatsapp"}))
r = tarefas.interpretar_recorrencia("todo dia às 8 horas me diz a previsão do tempo")
confere("recorrência diária", (r["intervalo_s"], r["horario"], r["acao"]), (86400, "08:00", {"comando": "me diz a previsao do tempo"}))
r = tarefas.interpretar_recorrencia("a cada 1 minuto que horas são")
confere("intervalo mínimo", r["intervalo_s"], tarefas.INTERVALO_MINIMO_S)

# divisão sem modelo e parse da resposta do modelo
confere("dividir simples", tarefas.dividir_simples("abre o Spotify, toca música e depois me diz que horas são"),
        ["abre o Spotify", "toca música", "me diz que horas são"])
confere("roteiro do modelo", tarefas.gerar_roteiro("x", chamar=lambda p, c: "1. Abre o Spotify\n2) toca a música\nPronto!"),
        ["Abre o Spotify", "toca a música"])
confere("modelo fora do ar", tarefas.gerar_roteiro("liga o wifi e depois abre o YouTube", chamar=lambda p, c: "Erro: porta"),
        ["liga o wifi", "abre o YouTube"])

# primeira carga cria as coletas padrão
confere("coletas padrão", sorted(t["titulo"] for t in tarefas.recorrencias()), ["coletar email", "coletar whatsapp"])

# execução com falha e retomada
respostas = {"abre o Spotify": "Spotify aberto.", "toca música": "Não consegui tocar."}
executados = []
def executor(texto):
    executados.append(texto)
    return respostas.get(texto, "ok")
fala = tarefas.responder("cria uma tarefa: abre o Spotify, toca música e depois me diz que horas são", executor,
                         chamar=lambda p, c: "Erro")
confere("para no passo que falhou", "Parei no passo 2" in fala, True)
id_ = tarefas.pendentes()[0]["id"]
confere("estado pausada", tarefas.pendentes()[0]["estado"], "pausada")
respostas["toca música"] = "Tocando."
fala = tarefas.responder("continua a tarefa", executor)
confere("retomada conclui", fala, f"Tarefa {id_} concluída, 2 passos feitos.")
confere("não repete o passo feito", executados, ["abre o Spotify", "toca música", "toca música", "me diz que horas são"])
confere("sem pendentes", tarefas.pendentes(), [])

# recorrências: criar, rodar, cancelar
fala = tarefas.responder("a cada 2 horas que horas são", executor)
confere("criou recorrência", fala.startswith("Recorrência") and "a cada 2 horas" in fala, True)
rec = [t for t in tarefas.recorrencias() if t["acao"].get("comando")][0]
feitas = tarefas.checar_agora(executor, agora=rec["proxima"] + 1)
confere("rodou a vencida", [i for i, _ in feitas if i == rec["id"]], [rec["id"]])
import threading
trava = threading.RLock()
dados = tarefas.carregar(); tarefas._achar(dados, rec["id"])["proxima"] = 0; tarefas.salvar(dados)
segura = threading.Event(); solta = threading.Event()
def ocupar():
    with trava:
        segura.set(); solta.wait()
threading.Thread(target=ocupar).start(); segura.wait()
feitas = tarefas.checar_agora(executor, ocupado=trava)
solta.set()
confere("ocupado adia o comando", [i for i, _ in feitas if i == rec["id"]], [])
confere("cancelar recorrência", tarefas.responder(f"cancela a recorrência {rec['id']}", executor).startswith("Cancelei"), True)

# coleta pelas notificações (lista falsa no formato do termux-notification-list)
notifs = [{"key": "a", "when": 1, "packageName": "com.whatsapp", "title": "Maria", "content": "chego às 8"},
          {"key": "b", "when": 2, "packageName": "com.google.android.gm", "title": "Banco", "content": "fatura"},
          {"key": "c", "when": 3, "packageName": "com.android.systemui", "title": "Bateria", "content": "20%"}]
confere("coleta whatsapp", tarefas.coletar("whatsapp", ler=lambda: notifs), 1)
confere("coleta sem repetir", tarefas.coletar("whatsapp", ler=lambda: notifs), 0)
confere("coleta email", tarefas.coletar("email", ler=lambda: notifs), 1)
confere("resumo", tarefas.resumo_coletas(), "whatsapp: Maria: chego às 8 | email: Banco: fatura")
confere("falar coleta", tarefas.responder("o que chegou no whatsapp", executor), "Últimas do whatsapp: Maria, chego às 8")

print(f"\n{falhas} falha(s)")
sys.exit(1 if falhas else 0)
