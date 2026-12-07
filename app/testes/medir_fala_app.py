#!/usr/bin/env python3
"""Mede (modo app) o atraso do TextToSpeech do app, com o MESMO método do medir_tts.py: da chamada até o áudio do mecanismo de voz começar (e até terminar).
Só mede; não altera falar() nem a voz. O início do áudio é visto pelo dumpsys audio (player do mecanismo TTS em
'state:started'), amostrado em laço; a resolução é o tempo de uma amostragem (~0,2-0,5 s), então o valor é um limite superior.
Uso: python3 medir_tts.py [repetições] [texto]"""
import json, re, subprocess, sys, time
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "core"))
import bolha
from pathlib import Path
RAIZ = Path(__file__).resolve().parents[2]
RISH = str(RAIZ / "rish2")
N = int(sys.argv[1]) if len(sys.argv) > 1 else 5
TEXTO = sys.argv[2] if len(sys.argv) > 2 else "Agora são nove e cinquenta e sete."
LOG = RAIZ / "logs" / "tts_medicao_app.jsonl"
assert bolha.iniciar(), "app indisponível"

def rish(c, t=20):
    return subprocess.run([RISH, "-c", c], capture_output=True, text=True, timeout=t).stdout

uid = re.search(r"uid:(\d+)", rish("cmd package list packages -U com.google.android.tts")).group(1)
laco = (f'end=$(( $(date +%s) + 25 )); while [ $(date +%s) -lt $end ]; do t=$(date +%s%N); '
        f'n=$(dumpsys audio | grep -c "u/pid:{uid}/.*state:started"); echo "$t $n"; done')
resultados = []
for i in range(N):
    amostras = subprocess.Popen([RISH, "-c", laco], stdout=subprocess.PIPE, text=True)
    time.sleep(1.5)
    t0 = time.time()
    res = bolha.falar_app(TEXTO)
    t1 = time.time()
    time.sleep(1.0)
    amostras.kill()
    pontos = [(int(a) / 1e9, int(b)) for a, b in (l.split() for l in amostras.stdout.read().splitlines() if len(l.split()) == 2)]
    ini = next((t for t, n in pontos if n > 0 and t >= t0), None)
    ult_ant = max([t for t, n in pontos if t < (ini or 0)] or [t0])
    r = {"ts": time.strftime("%Y-%m-%dT%H:%M:%S"), "texto": TEXTO, "chamada_ate_audio_s": round(ini - t0, 2) if ini else None,
         "audio_comeca_entre_s": [round(max(ult_ant, t0) - t0, 2), round(ini - t0, 2)] if ini else None,
         "chamada_ate_fim_s": round(t1 - t0, 2), "amostras": len(pontos), "resultado": res, "voz": (getattr(bolha._b, "ultima_fala", {}) or {}).get("voz"), "app_inicio_menos_chamada_s": round((bolha._b.ultima_fala.get("t_inicio_app", 0) / 1000 - t0), 2) if bolha._b.ultima_fala.get("t_inicio_app") else None}
    resultados.append(r)
    print(r, flush=True)
    LOG.parent.mkdir(exist_ok=True)
    with open(LOG, "a") as f:
        f.write(json.dumps(r, ensure_ascii=False) + "\n")
    time.sleep(2)
v = [r["chamada_ate_audio_s"] for r in resultados if r["chamada_ate_audio_s"] is not None]
if v:
    print(f"atraso até o áudio: mín {min(v)} s, média {sum(v)/len(v):.2f} s, máx {max(v)} s ({len(v)}/{N} medidas)")
