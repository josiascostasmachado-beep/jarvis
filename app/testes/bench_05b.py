"""Mede o classificador 0.5B num servidor próprio (porta 8002), sem tocar no 8001.
Uso: python3 bench_05b.py plano.json saida.jsonl
Rode no Termux nativo e sem outra carga; sob o proot os tempos saem diferentes (o campo "rastreado" registra isso).

plano.json: {"configs": [{"nome", "codigo": "atual"|<pasta com camada_acoes.py>, "args": [...], "threads": N|"melhor",
             "mascara": "c0"|null, "frases": 20|0 (0 = todas), "cache": "frio"|"disco", "pressao": bool}], "pausa_s": N}"""
import json
import os
import statistics
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
PORTA = 8002
MODELO = RAIZ / "models" / "qwen2.5-0.5b-instruct-q4_k_m.gguf"

# (frase, ação esperada, valor esperado): as primeiras 20 são variadas (tabela de tempos); depois o resto
FRASES = [
    ("corta o wi-fi um pouco", "toggle_wifi", "desligar"), ("quero a rede wifi ativada", "toggle_wifi", "ligar"),
    ("dá um pause aí", "controle_midia", None), ("solta o som", "controle_midia", None),
    ("passa pra faixa seguinte", "controle_midia", None), ("volta pra música anterior", "controle_midia", None),
    ("que horas são", "hora_atual", None), ("abre a netflix", "abrir_app", "netflix"),
    ("abra o Spotify", "abrir_app", "spotify"), ("abrir o chrome", "abrir_app", "chrome"),
    ("qual a previsão do tempo", "clima", None), ("vai chover amanhã?", "clima", None),
    ("como tá o tempo em Florianópolis", "clima", None), ("tá frio agora?", "clima", None),
    ("quanto tempo falta pro almoço", None, None), ("há quanto tempo você existe", None, None),
    ("estou com frio", None, None), ("não desliga o wifi", None, None),
    ("qual a temperatura do forno pra assar bolo", None, None), ("continua o som aí", "controle_midia", None),
    # resto do teste_router.py
    ("pausa a música", "controle_midia", None), ("toca a música", "controle_midia", None),
    ("desligue o wi-fi", "toggle_wifi", "desligar"), ("liga o wi-fi", "toggle_wifi", "ligar"),
    ("Desligar o Wi Fi.", "toggle_wifi", "desligar"), ("ligue o wifi!", "toggle_wifi", "ligar"),
    ("pause a música", "controle_midia", None), ("toque a música", "controle_midia", None),
    ("próxima música", "controle_midia", None), ("proxima faixa", "controle_midia", None),
    ("Que horas são?", "hora_atual", None), ("previsão pro sábado", "clima", None),
    ("what's the weather tomorrow", "clima", None), ("vai chover no próximo sábado?", "clima", None),
    ("qual a temperatura?", "clima", None), ("vai fazer calor hoje?", "clima", None),
    # fora do teste_router e fora dos exemplos do modelo
    ("quero entrar no instagram", "abrir_app", "instagram"), ("põe o youtube na tela", "abrir_app", "youtube"),
    ("me mostra o whatsapp", "abrir_app", "whatsapp"), ("preciso usar o gmail", "abrir_app", "gmail"),
    ("me diz a hora", "hora_atual", None), ("sabe que horas são agora", "hora_atual", None),
    ("quero continuar vendo minha série", "continuar_netflix", None),
    ("volta pro seriado que eu tava vendo", "continuar_netflix", None),
    ("conecta no wifi", "toggle_wifi", "ligar"), ("pula pra próxima", "controle_midia", None),
    ("me conta uma piada", None, None), ("qual é o seu nome", None, None),
    ("preciso levar guarda-chuva?", "clima", None), ("não tenho tempo pra nada", None, None),
]


def memoria(pid):
    d = {}
    for linha in Path(f"/proc/{pid}/status").read_text().splitlines():
        k, _, v = linha.partition(":")
        if k in ("VmRSS", "VmSwap", "VmLck"):
            d[k] = int(v.split()[0]) // 1024
        elif k == "TracerPid":
            d["rastreado"] = v.strip() != "0"
    try:
        d["cpuset"] = Path(f"/proc/{pid}/cpuset").read_text().strip()
    except OSError:
        pass
    return d


def livre():
    return subprocess.run(["free", "-m"], capture_output=True, text=True).stdout.strip()


def temperatura():
    try:
        r = subprocess.run(["termux-battery-status"], capture_output=True, text=True, timeout=15)
        return json.loads(r.stdout).get("temperature")
    except Exception:
        return None


def subir(cfg, pasta_cache):
    cmd = ["llama-server", "-m", str(MODELO), "--port", str(PORTA), "--host", "127.0.0.1", "--ctx-size", "2048",
           "--parallel", "1", "--threads", str(cfg["threads"]), "--slot-save-path", f"{pasta_cache}/"] + cfg.get("args", [])
    if cfg.get("mascara"):
        cmd = ["taskset", cfg["mascara"]] + cmd
    t0 = time.time()
    log = open(pasta_cache.parent / f"server_{cfg['nome']}.log", "a")
    p = subprocess.Popen(cmd, stdout=log, stderr=log)
    while True:
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{PORTA}/health", timeout=2) as r:
                if r.status == 200:
                    return p, round(time.time() - t0, 1)
        except OSError:
            pass
        if p.poll() is not None or time.time() - t0 > 120:
            p.kill()
            raise RuntimeError("o servidor não subiu (ver o log)")
        time.sleep(0.25)


def derrubar(p):
    p.terminate()
    try:
        p.wait(20)
    except subprocess.TimeoutExpired:
        p.kill()
        p.wait()


def medir(cfg, pasta):
    """Uma configuração, num processo Python só para ela (cada versão do classificador é importada à parte)."""
    if cfg["codigo"] != "atual":
        sys.path.insert(0, cfg["codigo"])
    sys.path.insert(1, str(RAIZ / "core"))
    import camada_acoes as c
    c.PORTA = PORTA
    c._registrar = lambda *a, **k: None
    pasta_cache = pasta / "cache"
    pasta_cache.mkdir(exist_ok=True)
    c.DIR_CACHE = pasta_cache
    for velho in pasta_cache.glob("*.bin"):
        velho.unlink()
    res = {"nome": cfg["nome"], "config": cfg, "temp_antes": temperatura(), "free_antes": livre()}

    if cfg.get("cache") == "disco":  # prepara o arquivo e sobe de novo: mede só a restauração
        p, _ = subir(cfg, pasta_cache)
        erro = c.aquecer()
        derrubar(p)
        assert not erro, erro
        res["arquivo_cache_kb"] = sum(f.stat().st_size for f in pasta_cache.glob("*.bin")) // 1024
        time.sleep(3)

    p, res["carga_s"] = subir(cfg, pasta_cache)
    try:
        if cfg.get("cache") == "disco":
            t0 = time.time()
            res["restaurou"] = c.restaurar_cache()
            c._perguntar("oi", 300)
        else:
            t0 = time.time()
            c._perguntar("oi", 300)
        res["aquecimento_s"] = round(time.time() - t0, 2)
        res["mem_depois_aquecer"] = memoria(p.pid)

        frases = FRASES[: cfg.get("frases") or len(FRASES)]
        linhas = []
        for frase, esperado, valor in frases:
            t0 = time.time()
            resposta = c._perguntar(frase, 120)
            s = time.time() - t0
            r = c.interpretar(resposta, frase)
            acao = r and r["acao"]
            par = (r or {}).get("parametros", {})
            ok = acao == esperado
            if ok and valor:
                ok = str(par.get("estado") or par.get("nome_app")).lower() == valor
            linhas.append({"frase": frase, "s": round(s, 2), "resposta": resposta.strip()[:60], "ok": ok})
        res["frases"] = linhas
        tempos = [x["s"] for x in linhas]
        res.update(mediana_s=round(statistics.median(tempos), 2), max_s=max(tempos),
                   acima_1s=sum(t > 1 for t in tempos), acertos=sum(x["ok"] for x in linhas), total=len(linhas))
        res["mem_depois_frases"] = memoria(p.pid)

        if cfg.get("pressao"):  # outro app toma 800 MB: quanto o servidor perde e quanto demora a 1ª frase depois
            bloco = bytearray(800 * 1024 * 1024)
            for i in range(0, len(bloco), 4096):
                bloco[i] = (i >> 12) & 255
            time.sleep(5)
            res["mem_sob_pressao"] = memoria(p.pid)
            del bloco
            time.sleep(3)
            depois = []
            for frase in ("solta o som", "me conta uma piada"):
                t0 = time.time()
                c._perguntar(frase, 120)
                depois.append(round(time.time() - t0, 2))
            res["apos_pressao_s"] = depois
        res["free_depois"] = livre()
        res["temp_depois"] = temperatura()
    finally:
        derrubar(p)
    return res


def main(plano_arq, saida):
    plano = json.loads(Path(plano_arq).read_text())
    saida = Path(saida)
    pasta = saida.parent
    medianas = {}  # configs de threads: a mais rápida vale para "melhor"
    for cfg in plano["configs"]:
        if cfg.get("threads") == "melhor":
            grupo = {n: v for n, v in medianas.items() if n.startswith(cfg["grupo"])}
            mediana, threads, mascara = min(grupo.values(), key=lambda v: v[0])
            cfg = dict(cfg, threads=threads, mascara=mascara)
        print(f"== {cfg['nome']}", flush=True)
        r = subprocess.run([sys.executable, __file__, "--um", json.dumps(cfg), str(pasta)], capture_output=True, text=True)
        try:
            res = json.loads(r.stdout.strip().splitlines()[-1])
            medianas[cfg["nome"]] = (res["mediana_s"], cfg["threads"], cfg.get("mascara"))
        except (IndexError, ValueError, KeyError):
            res = {"nome": cfg["nome"], "erro": (r.stderr or r.stdout)[-600:]}
        with open(saida, "a", encoding="utf-8") as f:
            f.write(json.dumps(res, ensure_ascii=False) + "\n")
        time.sleep(plano.get("pausa_s", 30))
    (pasta / "fim").write_text("ok")


if __name__ == "__main__":
    if sys.argv[1] == "--um":
        print(json.dumps(medir(json.loads(sys.argv[2]), Path(sys.argv[3])), ensure_ascii=False))
    else:
        main(sys.argv[1], sys.argv[2])
