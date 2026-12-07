#!/usr/bin/env python3
"""Tabela de tempos por etapa (ms) a partir de logs/latencia_detalhe.jsonl, agrupada por modo_lat (antigo/novo).
Também lista, por atendimento, a linha do tempo dos estados da bolha e destaca "espera" entre "ouvindo" e "pensando".
Uso: python3 tabela_latencia.py [arquivo]"""
import json, statistics, sys
from collections import defaultdict
from pathlib import Path
ARQ = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[2] / "logs" / "latencia_detalhe.jsonl"

ETAPAS = [  # nome, (campo de, campo até); campos "a:" do app, "p:" do python
    ("detecção -> evento no Python", "a:t_det", "p:evento_recebido"),
    ("detecção -> reconhecedor pronto", "a:t_det", "a:t_pronto"),
    ("pronto -> início da fala (Josias)", "a:t_pronto", "a:t_inicio_fala"),
    ("início -> fim da fala (Josias)", "a:t_inicio_fala", "a:t_fim_fala"),
    ("fim da fala -> resultado (reconhecedor)", "a:t_fim_fala", "a:t_resultado"),
    ("resultado (app) -> texto no Python", "a:t_resultado", "p:texto_recebido"),
    ("texto -> 'pensando' enviado", "p:texto_recebido", "p:pensando_enviado"),
    ("'pensando' enviado -> fim da classificação", "p:pensando_enviado", "p:fim_classificacao"),
    ("classificação -> fim da execução", "p:fim_classificacao", "p:fim_execucao"),
    ("fim da execução -> início do TTS", "p:fim_execucao", "p:tts_inicio"),
    ("TTS (chamada -> fim)", "p:tts_inicio", "p:tts_fim"),
    ("TOTAL: fim da fala -> início do TTS", "a:t_fim_fala", "p:tts_inicio"),
]

def campo(d, c):
    g, k = c.split(":")
    return (d.get("app" if g == "a" else "python") or {}).get(k)

linhas = [json.loads(l) for l in open(ARQ) if l.strip()]
grupos = defaultdict(list)
for d in linhas:
    grupos[d.get("modo_lat", "?")].append(d)
modos = sorted(grupos)
print(f"{'etapa (mediana em ms, n)':<46}" + "".join(f"{m:>16}" for m in modos))
for nome, de, ate in ETAPAS:
    cel = []
    for m in modos:
        v = [campo(d, ate) - campo(d, de) for d in grupos[m] if campo(d, de) and campo(d, ate)]
        cel.append(f"{statistics.median(v):>10.0f} ({len(v)})" if v else f"{'-':>14}")
    print(f"{nome:<46}" + "".join(f"{c:>16}" for c in cel))
print()
for d in linhas:
    es = d.get("estados_bolha") or []
    if not es: continue
    t0 = es[0]["t"]
    seq = " -> ".join(f"{e['e']}@{e['t']-t0}ms[{e['origem']}]" for e in es)
    print(f"[{d.get('modo_lat')}] {d.get('ts')} {d.get('texto')!r}: {seq}")
    nomes = [e["e"] for e in es]
    for i in range(len(nomes) - 2):
        if nomes[i] == "ouvindo" and nomes[i + 1] == "espera" and "pensando" in nomes[i + 2:]:
            e = es[i + 1]
            print(f"   >> 'espera' entre ouvindo e pensando: aplicado por '{e['origem']}', pedido chegou em {e['rec']-t0} ms, durou {es[i+2]['t']-e['t']} ms")
