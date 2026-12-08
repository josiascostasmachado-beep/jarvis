#!/usr/bin/env python3
"""Mede o modelo de conversa: bench_conversa.py plano.json saida.jsonl

Sobe um llama-server próprio na porta 8082, mantém o 0.5B (8001) no ar e faz 20 perguntas em streaming.
Plano: {"configs": [{"nome", "modelo", "modo": "antes"|"voz", "threads", "args": [], "mascara", "cache": bool}]}
Escreve o arquivo "fim" na pasta da saída ao terminar.
"""
import json
import os
import re
import statistics
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(RAIZ / "core"))
import camada_acoes  # noqa: E402
import llm_client    # noqa: E402

PORTA = 8082

# (pergunta, regex que a resposta factual precisa conter ou None)
PERGUNTAS = [
    ("me explica o que é inflação", None),
    ("me dá uma ideia de janta rápida", None),
    ("quanto é 15% de 230", r"34[,.]5"),
    ("quem descobriu o Brasil", r"Cabral"),
    ("me conta uma curiosidade", None),
    ("qual é a capital da Austrália", r"C[aâ]nb?m?e?rr?a|Camberra|Canberra"),
    ("como faço pra dormir melhor", None),
    ("o que posso fazer num domingo de chuva", None),
    ("em que ano o homem pisou na Lua", r"1969"),
    ("me dá uma dica pra organizar o dia", None),
    ("qual a diferença entre vírus e bactéria", None),
    ("quantos lados tem um hexágono", r"\b(6|seis)\b"),
    ("me sugere um filme de comédia", None),
    ("como tirar mancha de café da camisa", None),
    ("o que é inteligência artificial", None),
    ("me ajuda a decidir entre café e chá", None),
    ("como se faz arroz soltinho", None),
    ("por que o céu é azul", None),
    ("me fala uma frase de motivação", None),
    ("vale a pena guardar dinheiro na poupança", None),
]

# contexto como o código fazia até aqui (personalidade e perfil; sem histórico, para repetir igual)
CONTEXTO_ANTES = "\n\n".join((RAIZ / "memory" / n).read_text(encoding="utf-8")
                             for n in ("personalidade.md", "perfil_usuario.md"))


def mensagens(modo, pergunta):
    if modo == "antes":
        return [{"role": "system", "content": CONTEXTO_ANTES}, {"role": "user", "content": pergunta}]
    import conversa
    return conversa.mensagens(pergunta, trocas=[])


def memoria(pid):
    d = {}
    for linha in Path(f"/proc/{pid}/status").read_text().splitlines():
        chave = linha.split(":")[0]
        if chave in ("VmRSS", "VmSwap", "VmLck"):
            d[chave] = int(linha.split()[1]) // 1024
        elif chave == "TracerPid":
            d["rastreado"] = linha.split()[1] != "0"
    d["cpuset"] = Path(f"/proc/{pid}/cpuset").read_text().strip()
    return d


def pid_da_porta(porta):
    r = subprocess.run(["pgrep", "-f", f"^[^ ]*llama-server .*--port {porta}"], capture_output=True, text=True)
    return int(r.stdout.split()[0]) if r.stdout.split() else None


def post(caminho, corpo, timeout=300):
    return urllib.request.urlopen(urllib.request.Request(
        f"http://127.0.0.1:{PORTA}{caminho}", json.dumps(corpo).encode(),
        {"Content-Type": "application/json"}), timeout=timeout)


def perguntar(modo, pergunta, max_tokens, extra=None):
    corpo = {"messages": mensagens(modo, pergunta), "max_tokens": max_tokens, "temperature": 0.7, "seed": 42,
             "stream": True, "cache_prompt": True, "timings_per_token": True, **(extra or {})}
    t0, ttft, t_frase, texto, tempos = time.time(), None, None, "", {}
    with post("/v1/chat/completions", corpo) as r:
        for linha in r:
            if not linha.startswith(b"data: ") or linha.strip() == b"data: [DONE]":
                continue
            d = json.loads(linha[6:])
            tempos = d.get("timings") or tempos
            for c in d.get("choices") or []:
                pedaco = (c.get("delta") or {}).get("content") or ""
                if pedaco:
                    ttft = ttft or time.time() - t0
                    texto += pedaco
                    if t_frase is None and re.search(r"[.!?…](\s|$)|\n", texto.strip() + (" " if texto[-1:].isspace() else "")) \
                            and len(texto.strip()) > 3:
                        t_frase = time.time() - t0
    total = time.time() - t0
    return {"pergunta": pergunta, "ttft_s": round(ttft or total, 2), "frase1_s": round(t_frase or total, 2),
            "total_s": round(total, 2), "prompt_ts": round(tempos.get("prompt_per_second", 0), 1),
            "gerar_ts": round(tempos.get("predicted_per_second", 0), 1), "prompt_n": tempos.get("prompt_n"),
            "tokens": tempos.get("predicted_n"), "draft_n": tempos.get("draft_n"),
            "draft_ok": tempos.get("draft_n_accepted"), "resposta": texto.strip()}


def bateria(cfg, saida):
    subprocess.run(["pkill", "-f", f"llama-server .*--port {PORTA}"])
    time.sleep(cfg.get("pausa_s", 15))
    llm_client._garantir_modelo(8001)
    camada_acoes.classificar_acao("solta o som")
    pasta = saida.parent / "cache"
    pasta.mkdir(exist_ok=True)
    comando = ["llama-server", "-m", str(RAIZ / "models" / cfg["modelo"]), "--port", str(PORTA), "--host", "127.0.0.1",
               "--parallel", "1", "--threads", str(cfg.get("threads", 4)), "--slot-save-path", str(pasta) + "/"]
    args = list(cfg.get("args", []))
    if "--ctx-size" not in args:
        args += ["--ctx-size", "2048"]
    if cfg.get("mascara"):
        comando = ["taskset", cfg["mascara"]] + comando
    inicio = time.time()
    with open(saida.parent / f"server_{cfg['nome']}.log", "w") as log:
        servidor = subprocess.Popen(comando + args, stdout=log, stderr=log)
    try:
        while not llm_client._pronto(PORTA):
            if servidor.poll() is not None or time.time() - inicio > 180:
                return {"nome": cfg["nome"], "erro": "servidor não subiu"}
            time.sleep(0.5)
        carga = time.time() - inicio
        modo, max_tokens = cfg.get("modo", "voz"), 256 if cfg.get("modo") == "antes" else 120
        t0 = time.time()
        perguntar(modo, "oi", 1, cfg.get("corpo_extra"))
        aquecimento = time.time() - t0
        restaurado_s = None
        if cfg.get("cache"):  # salva o prompt fixo, zera o servidor e mede a volta pelo disco
            post("/slots/0?action=save", {"filename": "p.bin"}).read()
            post("/slots/0?action=erase", {}).read()
            t0 = time.time()
            post("/slots/0?action=restore", {"filename": "p.bin"}).read()
            perguntar(modo, "oi", 1)
            restaurado_s = round(time.time() - t0, 2)
        respostas = [perguntar(modo, p, max_tokens, cfg.get("corpo_extra")) for p, _ in PERGUNTAS[:cfg.get("perguntas", 20)]]
        factuais = [bool(re.search(r, x["resposta"], re.I)) for (_, r), x in zip(PERGUNTAS, respostas) if r]
        # o classificador continua na memória?
        p05 = pid_da_porta(8001)
        antes05 = memoria(p05) if p05 else {}
        t0 = time.time()
        camada_acoes.classificar_acao("dá um pause aí")
        resumo = {k: {"mediana": round(statistics.median(x[k] for x in respostas), 2),
                      "pior": (min if k.endswith("_ts") else max)(x[k] for x in respostas)}
                  for k in ("ttft_s", "frase1_s", "total_s", "prompt_ts", "gerar_ts", "tokens")}
        temp = Path("/sys/class/power_supply/battery/temp")
        return {"nome": cfg["nome"], "carga_s": round(carga, 2), "aquecimento_s": round(aquecimento, 2),
                "restaurado_s": restaurado_s, **resumo, "factuais": f"{sum(factuais)}/{len(factuais)}",
                "mem": memoria(pid_da_porta(PORTA)), "mem_05b": antes05, "classificar_05b_s": round(time.time() - t0, 2),
                "temp": int(temp.read_text()) / 10 if os.access(temp, os.R_OK) else None,
                "free": subprocess.run(["free", "-m"], capture_output=True, text=True).stdout,
                "respostas": respostas}
    finally:
        servidor.terminate()
        try:
            servidor.wait(20)
        except subprocess.TimeoutExpired:
            servidor.kill()


def main():
    plano, saida = json.loads(Path(sys.argv[1]).read_text()), Path(sys.argv[2])
    for cfg in plano["configs"]:
        print("==", cfg["nome"], flush=True)
        try:
            r = bateria(cfg, saida)
        except Exception as erro:
            r = {"nome": cfg["nome"], "erro": repr(erro)}
        with open(saida, "a") as f:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")
    (saida.parent / "fim").touch()


if __name__ == "__main__":
    main()
