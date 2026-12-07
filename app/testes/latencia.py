"""Guia por voz 5 comandos e grava a latência em logs/latencia.jsonl. Rode com o Claude Code FECHADO."""
import statistics, sys, time
import guia_comum as g
import main, bolha, camada_acoes

COMANDOS = ["que horas são", "desliga o wifi", "liga o wifi", "pausa a música", "toca a música"]

if g.claude_aberto() and "--forca" not in sys.argv:
    sys.exit("O Claude Code está aberto e compete por CPU/memória: feche-o e rode de novo (ou use --forca).")
estava_pausado = g.conectar()
if estava_pausado:
    g.app("/escuta", ativa="1")
print("[latência] preparando o classificador...", flush=True)
print(camada_acoes.aquecer() or "[0.6B] pronto", flush=True)
camada_acoes.iniciar_watchdog()
g.falar("Teste de latência. Vou pedir cinco comandos. Para cada um, diga Jarvis, espere a vibração e fale o comando.")
linhas = []
try:
    for i, cmd in enumerate(COMANDOS, 1):
        for tentativa in (1, 2):
            g.falar(f"Comando {i}: {cmd}.")
            g.aviso(f"{i}/5 — diga: Jarvis, {cmd}")
            ev = bolha.aguardar(("ativacao",), timeout=45)
            if ev:
                break
            g.falar("Não ouvi o Jarvis. Vamos de novo.")
        else:
            print(f"[latência] comando {i} sem ativação; pulado")
            continue
        main.EXTRA_LAT.clear(); main.EXTRA_LAT.update({"n": i, "esperado": cmd})
        linhas.append(main.atender_ativacao(ev, latencia=True))
        time.sleep(4)  # o app volta a escutar 3 s depois de 'espera'
finally:
    if estava_pausado:
        g.app("/escuta", ativa="0")
    bolha.sair()
print("\n n | esperado             | motor    | texto ouvido           | fim_fala | classif. | exec.  | resposta | total")
for l in linhas:
    f = lambda v: "-" if v is None else f"{v:.2f}"
    print(f" {l['n']} | {l['esperado']:<20} | {str(l['motor']):<8} | {str(l['texto'])[:22]:<22} | {f(l['fim_fala_s']):>8} | {f(l['classificacao_s']):>8} | {f(l['execucao_s']):>6} | {f(l['inicio_resposta_s']):>8} | {f(l['total_s'])}")
tot = [l["total_s"] for l in linhas]
if tot:
    print(f"\ntotal: mediana {statistics.median(tot):.2f}s, máx {max(tot):.2f}s ({len(tot)} comandos). Registro em logs/latencia.jsonl")
