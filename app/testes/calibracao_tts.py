"""Calibração com áudio sintético (termux-tts-speak, voz do sistema, pelo alto-falante). Mede a pontuação máx. por tentativa."""
import json, subprocess, time, urllib.request
tok = open("/root/jarvis/app/.token").read().strip()
def get(rota):
    return json.loads(urllib.request.urlopen(urllib.request.Request("http://127.0.0.1:8765" + rota, headers={"X-Jarvis-Token": tok}), timeout=3).read())
def tocar(frase):
    get("/scores?reset=1")
    subprocess.run(["termux-tts-speak", "-s", "MUSIC"], input=frase, text=True, timeout=30)
    time.sleep(1.5)
    return round(get("/scores")["max"], 3)
get("/config?calibracao=1")
res = {}
for nome, frase, n in [("hey_jarvis", "hey Jarvis", 10), ("jarvis", "Jarvis", 10), ("jarvis_frase", "Jarvis, que horas são", 5),
                       ("negativo", "abre a Netflix. Que horas são. Obrigado. Pausa a música. Qual é a previsão do tempo", 5)]:
    res[nome] = [tocar(frase) for _ in range(n)]
    print(nome, res[nome], flush=True)
get("/config?calibracao=0")
json.dump(res, open("/root/jarvis/app/testes/calibracao_tts.json", "w"))
