"""Etapa 0: toca frases com termux-tts-speak e compara com o que o termux-speech-to-text transcreve."""
import json, subprocess, sys, time
FRASES = ["Jarvis, que horas são", "desliga o wifi", "abre a Netflix", "pausa a música", "qual é a previsão do tempo amanhã"]
res = []
for f in FRASES:
    t0 = time.time()
    stt = subprocess.Popen(["termux-speech-to-text"], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    time.sleep(2.5)                       # dá tempo do reconhecedor abrir
    t_fala = time.time()
    subprocess.run(["termux-tts-speak", "-s", "MUSIC"], input=f, text=True, timeout=30)
    t_fim = time.time()                   # termux-tts-speak retorna ao fim da fala
    try:
        out, err = stt.communicate(timeout=20)
    except subprocess.TimeoutExpired:
        stt.kill(); out, err = "", "timeout"
    t_txt = time.time()
    res.append({"esperado": f, "transcrito": out.strip(), "erro": err.strip()[:120],
                "latencia_fim_fala_s": round(t_txt - t_fim, 2), "fala_s": round(t_fim - t_fala, 2)})
    print(json.dumps(res[-1], ensure_ascii=False), flush=True)
    time.sleep(1.5)
