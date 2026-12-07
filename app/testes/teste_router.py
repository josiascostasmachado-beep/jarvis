"""Teste automático do router (texto direto, sem voz, sem executar nada no aparelho).
Uso: python3 teste_router.py   (o 0.6B na porta 8001 precisa estar no ar para as frases em linguagem natural)"""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "core"))
import main, router, llm_client

# (frase, rota esperada, decisão esperada) — decisão: "ligar"/"desligar" (wifi) ou ação de mídia
CASOS = [
    ("corta o wi-fi um pouco", "acao:toggle_wifi", "desligar"),
    ("quero a rede wifi ativada", "acao:toggle_wifi", "ligar"),
    ("não desliga o wifi", "modelo:1_5b", None),
    ("dá um pause aí", "acao:controle_midia", "play_pause"),
    ("solta o som", "acao:controle_midia", "tocar"),
    ("passa pra faixa seguinte", "acao:controle_midia", "proximo"),
    ("volta pra música anterior", "acao:controle_midia", "anterior"),
    ("continua o som aí", "acao:controle_midia", "tocar"),
    ("pausa a música", "acao:controle_midia", "play_pause"),
    ("toca a música", "acao:controle_midia", "play_pause"),
    ("que horas são", "acao:hora_atual", None),
    ("abre a netflix", "acao:abrir_app", None),
    # novos
    ("desligue o wi-fi", "acao:toggle_wifi", "desligar"),
    ("liga o wi-fi", "acao:toggle_wifi", "ligar"),
    ("Desligar o Wi Fi.", "acao:toggle_wifi", "desligar"),
    ("ligue o wifi!", "acao:toggle_wifi", "ligar"),
    ("abra o Spotify", "acao:abrir_app", None),
    ("abrir o chrome", "acao:abrir_app", None),
    ("pause a música", "acao:controle_midia", "play_pause"),
    ("toque a música", "acao:controle_midia", "play_pause"),
    ("próxima música", "acao:controle_midia", "proximo"),
    ("proxima faixa", "acao:controle_midia", "proximo"),
    ("Que horas são?", "acao:hora_atual", None),
    # clima
    ("qual a previsão do tempo", "acao:clima", None),
    ("vai chover amanhã?", "acao:clima", None),
    ("como tá o tempo em Florianópolis", "acao:clima", None),
    ("tá frio agora?", "acao:clima", None),
    ("previsão pro sábado", "acao:clima", None),
    ("what's the weather tomorrow", "acao:clima", None),
    ("vai chover no próximo sábado?", "acao:clima", None),
    ("qual a temperatura?", "acao:clima", None),
    ("vai fazer calor hoje?", "acao:clima", None),
    ("quanto tempo falta pro almoço", "modelo:1_5b", None),
    ("há quanto tempo você existe", "modelo:1_5b", None),
    ("qual a temperatura do forno pra assar bolo", "modelo:1_5b", None),
    ("estou com frio", "modelo:1_5b", None),
    # antes iam para o 3B (heurística de complexidade)
    ("compare as vantagens de usar Python e Rust em sistemas embarcados", "modelo:1_5b", None),
    ("explique por que o céu é azul", "modelo:1_5b", None),
    ("resuma a história do Brasil colonial", "modelo:1_5b", None),
    ("escreva um poema sobre o mar", "modelo:1_5b", None),
    ("me ajuda a planejar a semana porque tenho muita coisa para fazer no trabalho e em casa e ainda preciso estudar para a prova de sexta feira e ir ao médico", "modelo:1_5b", None),
]
if not llm_client._pronto(8001):
    print("AVISO: 0.6B fora do ar; frases em linguagem natural serão puladas")
import camada_acoes
print("aquecendo o 0.6B:", camada_acoes.aquecer() or "ok")  # como o main.py faz ao subir
falhas = pulados = 0
for frase, rota_esp, dec in CASOS:
    rota = str(router.classificar(frase))
    r = rota
    if rota != rota_esp:
        if rota == "modelo:1_5b" and rota_esp.startswith("acao:") and not llm_client._pronto(8001):
            pulados += 1; print(f"PULADO  {frase!r}"); continue
        falhas += 1; print(f"FALHOU  {frase!r}: rota {rota}, esperado {rota_esp}"); continue
    obj = router.classificar(frase)
    par = getattr(obj, "parametros", {})
    if rota == "acao:toggle_wifi":
        got = ("ligar" if par["estado"] == "ligar" else "desligar") if "estado" in par else ("ligar" if main._quer_ligar(frase) else "desligar")
    elif rota == "acao:controle_midia":
        got = par["acao"] if "acao" in par else main._acao_midia(frase)
        got = {"proxima": "proximo"}.get(got, got)
    else:
        got = None
    if dec != got:
        falhas += 1; print(f"FALHOU  {frase!r}: decisão {got}, esperado {dec}"); continue
    print(f"ok      {frase!r} -> {rota} {got or ''}")
print(f"\n{len(CASOS)-falhas-pulados}/{len(CASOS)} ok, {falhas} falhas, {pulados} pulados")
sys.exit(1 if falhas else 0)
