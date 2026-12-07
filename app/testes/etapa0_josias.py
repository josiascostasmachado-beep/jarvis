"""Etapa 0 com o Josias: vibra, ele fala a frase, registra o texto do termux-speech-to-text e o tempo."""
import json, subprocess, time
FRASES = ["Jarvis, que horas são", "desliga o wifi", "abre a Netflix", "pausa a música", "qual é a previsão do tempo amanhã"]
time.sleep(6)
for f in FRASES:
    subprocess.run(["termux-vibrate", "-d", "250"])
    t0 = time.time()
    try:
        r = subprocess.run(["termux-speech-to-text"], capture_output=True, text=True, timeout=15)
        out, err = r.stdout.strip(), r.stderr.strip()[:100]
    except subprocess.TimeoutExpired:
        out, err = "", "timeout 15 s"
    print(json.dumps({"esperado": f, "transcrito": out, "erro": err, "s_ate_resultado": round(time.time() - t0, 2)}, ensure_ascii=False), flush=True)
    time.sleep(3)
print("FIM", flush=True)
