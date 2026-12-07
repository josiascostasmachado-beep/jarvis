#!/usr/bin/env python3
"""Streaming da conversa com modelo e voz falsos (não precisa de servidor, microfone nem app)."""
import sys
import tempfile
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "core"))
import conversa    # noqa: E402
import llm_client  # noqa: E402
import main        # noqa: E402

eventos = []
main.voz.falar = lambda t: (eventos.append(("fala", t, time.time())), time.sleep(0.2), True)[-1]
main._bolha = lambda f, *a: eventos.append((f, *a, time.time())) if f == "estado" else None
main.memoria.salvar_troca = lambda *a: None
main.router.classificar = lambda t: "modelo:1_5b"
main.LOG_VOZ = Path(tempfile.mkdtemp()) / "voz.jsonl"
falhas = 0


def confere(nome, ok):
    global falhas
    falhas += not ok
    print("ok  " if ok else "FALHA", nome)


def modelo(pausa, antes=0.0):
    def gerar(porta, mensagens, max_tokens=120):
        time.sleep(antes)
        for p in ["Dormir bem ajuda, ", "e muito. ", "Evite telas à noite. ", "Boa noite"]:
            time.sleep(pausa)
            yield p
        eventos.append(("fim_geracao", time.time()))
    llm_client.stream = gerar


FRASES = ["Dormir bem ajuda,", "e muito.", "Evite telas à noite.", "Boa noite"]

modelo(0.4)
eventos.clear()
r = main.atender_por_voz("como durmo melhor")
falas = [e for e in eventos if e[0] == "fala"]
fim = next(e for e in eventos if e[0] == "fim_geracao")[1]
confere("cada trecho falado uma vez, na ordem", [f[1] for f in falas] == FRASES)
confere("primeira fala antes de a geração terminar", falas[0][2] < fim - 0.5)
confere("resposta completa devolvida", r["resposta"] == " ".join(FRASES))
estados = [e[1] for e in eventos if e[0] == "estado"]
confere("bolha: pensando até a 1ª frase, depois falando, depois espera",
        estados.index("pensando") < estados.index("falando") and estados[-1] == "espera" and "pensando" not in estados[estados.index("falando"):])
confere("registro marca o início da fala", abs(r["t_resposta_ini"] - falas[0][2]) < 0.1)

main.LIMITE_AVISO_S = 0.3
modelo(0.05, antes=0.8)
eventos.clear()
main.atender_por_voz("pergunta lenta")
falas = [e[1] for e in eventos if e[0] == "fala"]
confere("aviso quando demora, sem repetir a resposta", falas == [main.AVISO_PENSANDO] + FRASES)

main.LIMITE_TOTAL_S = 0.6
modelo(0.05, antes=1.5)
eventos.clear()
r = main.atender_por_voz("pergunta que estoura")
confere("desiste e fala o aviso uma vez", [e[1] for e in eventos if e[0] == "fala"] == [main.AVISO_PENSANDO, main.AVISO_DEMOROU])

time.sleep(1.5)
main.LIMITE_TOTAL_S = 45
modelo(0.05)
eventos.clear()
confere("modo texto não fala", main.processar("oi") == " ".join(FRASES) and not [e for e in eventos if e[0] == "fala"])

mensagens = conversa.mensagens("oi", trocas=[{"pergunta": "a" * 900, "resposta": "b" * 200},
                                             {"pergunta": "c" * 600, "resposta": "d" * 200}], perfil="")
confere("memória limitada a ~500 tokens, prefixo fixo primeiro",
        mensagens[0]["content"] == conversa.SISTEMA and sum(len(m["content"]) for m in mensagens[1:-1]) <= conversa.LIMITE_MEMORIA)
print(f"{falhas} falhas")
sys.exit(1 if falhas else 0)
