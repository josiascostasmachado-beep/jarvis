#!/usr/bin/env python3
"""Confere se o tamanho e o sha256 dos .gguf em ModeloLocal.java batem com a API do Hugging Face.
Uso: python3 conferir_modelos.py CAMINHO/ModeloLocal.java   (sai com 1 se algum não bate; imprime os valores certos)"""
import json, re, sys, urllib.request

fonte = open(sys.argv[1], encoding="utf-8").read()
modelos = re.findall(r'new Modelo\("([^"]+)",\s*"[^"]*",\s*"([^"]+)",\s*"([^"]+)",\s*(\d+)L,\s*"([0-9a-f]*)"\)', fonte)
if len(modelos) < 2:
    sys.exit("não achei os modelos em " + sys.argv[1])
erros = 0
for ident, arquivo, repo, tamanho, sha in modelos:
    url = f"https://huggingface.co/api/models/Qwen/{repo}/tree/main"
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "jarvis-ci"}), timeout=60) as r:
        arvore = json.load(r)
    item = next((i for i in arvore if i.get("path") == arquivo), None)
    if not item or "lfs" not in item:
        print(f"FALHOU {ident}: {arquivo} não está em Qwen/{repo}"); erros += 1; continue
    certo_t, certo_sha = item["lfs"]["size"], item["lfs"]["oid"]
    ok = int(tamanho) == certo_t and sha == certo_sha
    print(f"{'ok    ' if ok else 'FALHOU'} {ident}: {arquivo} {certo_t} bytes, sha256 {certo_sha}")
    if not ok:
        print(f"       no código: {tamanho} bytes, sha256 {sha or '(vazio)'}"); erros += 1
sys.exit(1 if erros else 0)
