"""Calibração: 10x "hey Jarvis" e 10x "Jarvis". Só registra a pontuação máxima do modelo por tentativa (sem áudio)."""
import json, subprocess, sys, time, urllib.request
tok = open("/root/jarvis/app/.token").read().strip()
def get(rota):
    return json.loads(urllib.request.urlopen(urllib.request.Request("http://127.0.0.1:8765" + rota, headers={"X-Jarvis-Token": tok}), timeout=3).read())
get("/config?calibracao=1")              # não dispara o fluxo
res = {"hey_jarvis": [], "jarvis": []}
time.sleep(8)
for grupo in ("hey_jarvis", "jarvis"):
    if grupo == "jarvis":
        for _ in range(2): subprocess.run(["termux-vibrate", "-d", "700"]); time.sleep(1.2)
        time.sleep(4)
    for i in range(10):
        get("/scores?reset=1")
        subprocess.run(["termux-vibrate", "-d", "200"])
        time.sleep(4.0)
        r = get("/scores")
        res[grupo].append(round(r["max"], 3))
        print(grupo, i + 1, round(r["max"], 3), flush=True)
        time.sleep(2.0)
get("/config?calibracao=0")
json.dump(res, open("/root/jarvis/app/testes/calibracao_positivos.json", "w"))
print("FIM", flush=True)
