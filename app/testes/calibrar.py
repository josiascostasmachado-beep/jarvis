"""Cadastro guiado do "Jarvis" + 10 min de negativo real + sugestão de limiar (só aplica depois de confirmar)."""
import json, sys, time
import guia_comum as g
import bolha

BLOCOS = [  # (quantas, instrução falada, rótulo)
    (5, "Perto do celular, voz normal.", "perto/normal"),
    (4, "Perto do celular, voz baixa.", "perto/baixa"),
    (5, "A um ou dois metros, voz normal.", "1-2 m/normal"),
    (4, "A um ou dois metros, voz mais baixa.", "1-2 m/baixa"),
    (2, "Perto, falando um pouco mais rápido e com outro tom.", "perto/variado"),
]
NEGATIVO_S = 600
total = sum(b[0] for b in BLOCOS)
if "--negativo-s" in sys.argv:
    NEGATIVO_S = int(sys.argv[sys.argv.index("--negativo-s") + 1])  # só para teste do script

estava_pausado = g.conectar()
if estava_pausado:
    g.app("/escuta", ativa="1")
limiar_antigo = g.app("/config")["limiar"]
print(f"[calibrar] limiar atual: {limiar_antigo:.4f} (continua valendo até você confirmar)", flush=True)
g.app("/config", calibracao="1")  # só mede: nenhuma detecção dispara o fluxo durante a calibração
try:
    g.falar(f"Vamos cadastrar a sua voz. Serão {total} vezes a palavra Jarvis, em situações diferentes. "
            "O microfone já fica ligado antes de cada pedido. Quando a bolha vibrar e mostrar o aviso, diga só: Jarvis.")
    feitas = 0
    limpar = True   # o cadastro antigo só é apagado quando a 1ª amostra é armada (antes disso nada foi tocado)
    for qtd, instrucao, rotulo in BLOCOS:
        g.falar(f"{instrucao} {qtd} vezes. Você tem uns cinco segundos para se posicionar.")
        time.sleep(5)
        for k in range(1, qtd + 1):
            for tentativa in range(3):
                antes = g.app("/cadastro/status")["modelos"]
                g.app("/cadastro/iniciar", **({"limpar": "1"} if limpar else {}))   # 1) o script arma a captura ANTES de pedir a fala
                limpar = False
                time.sleep(0.5)
                g.aviso(f"{feitas + 1}/{total} — diga: Jarvis  ({rotulo})")   # 2) só então o pedido (bolha + vibração)
                fim = time.time() + 9
                ok = False
                while time.time() < fim:
                    time.sleep(0.3)
                    if g.app("/cadastro/status")["modelos"] > antes:
                        ok = True; break
                g.app("/cadastro/fim")
                if ok:
                    break
                g.aviso("Não peguei essa. De novo.", vibrar=False); time.sleep(1.5)
            feitas += 1 if ok else 0
            time.sleep(2.5)  # silêncio entre falas (o trecho precisa fechar)
    st = g.app("/cadastro/status")
    print(f"[calibrar] cadastro: {st['modelos']} amostras ({feitas} pedidas ok); rejeitadas {st['rejeitadas']}, curtas {st['curtas']}")
    if st["modelos"] < 12:
        sys.exit("Poucas amostras para calibrar com segurança. Rode de novo.")

    g.falar(f"Agora o ambiente. Vou ouvir {NEGATIVO_S // 60} minutos sem você falar o Jarvis. "
            "Deixe a vida normal: televisão, conversa, cozinha. Não diga a palavra Jarvis até eu avisar.")
    g.app("/cadastro/negativo", ativa="1", zerar="1")
    t0 = time.time()
    while time.time() - t0 < NEGATIVO_S:
        time.sleep(30)
        rest = int(NEGATIVO_S - (time.time() - t0))
        print(f"[calibrar] negativo: {g.app('/cadastro/status')['neg_trechos']} trechos, faltam {max(rest, 0)} s", flush=True)
        if rest > 0 and rest % 120 < 30:
            g.aviso(f"Ambiente: faltam {max(rest // 60, 1)} min", vibrar=False)
    g.app("/cadastro/negativo", ativa="0")
    g.aviso("Negativo concluído. Calculando...", vibrar=True)
    r = g.app("/cadastro/calibrar", timeout=300)   # o app aplica o limiar novo aqui: voltamos ao antigo já
    g.app("/config", limiar=repr(limiar_antigo))
finally:
    g.app("/config", calibracao="0")

if "erro" in r:
    sys.exit(f"Calibração falhou: {r['erro']}")
pos, neg = sorted(r["pos"]), sorted(r["neg_menores"])
neg_min = r["neg_min"]
print("\n=== NÚMEROS ===")
print(f"amostras: {r['amostras']}   trechos de negativo: {r['neg_trechos']}")
print("distância de cada 'Jarvis' às outras (leave-one-out), ordenado:", pos)
print("8 menores distâncias do negativo (menor = quase disparou):   ", neg)
if neg_min is None:
    sys.exit("Sem negativo medido: não dá para sugerir limiar.")
sug = round(neg_min * 0.98, 4)   # o maior limiar que ainda deixa 0 disparos no negativo, com 2% de folga
def acertos(t): return sum(1 for p in pos if p <= t)
print(f"\nlimiar atual {limiar_antigo:.4f}: acertos {acertos(limiar_antigo)}/{len(pos)}, disparos no negativo: {'≥1' if limiar_antigo >= neg_min else 0}")
print(f"limiar sugerido {sug:.4f}: acertos {acertos(sug)}/{len(pos)}, disparos no negativo: 0 (menor distância do negativo = {neg_min:.4f})")
print(f"(calculado pelo app: {r['limiar']:.4f}). Observação: acertos aqui = leave-one-out dos cadastros, não taxa real; a taxa real é o teste dos 20 'Jarvis'.")
g.falar("Calibração pronta. Veja os números no terminal e confirme se quer aplicar o limiar sugerido.")
resp = input(f"\nAplicar o limiar {sug:.4f}? [s/N] ").strip().lower()
if resp == "s":
    print(g.app("/config", limiar=str(sug)))
    print("Aplicado e salvo no app.")
else:
    print(f"Não aplicado: segue o limiar {limiar_antigo:.4f}. (Os novos modelos do cadastro já ficaram salvos.)")
if estava_pausado:
    g.app("/escuta", ativa="0")
bolha.sair()
