#!/usr/bin/env python3
"""Confere se o tamanho e o sha256 dos arquivos do gerador de imagem (GeradorImagem.java) batem com a API do Hugging Face.
Uso: python3 conferir_gerador.py CAMINHO/GeradorImagem.java [--baixar PASTA]
Com --baixar, também baixa cada arquivo para PASTA (com o nome local) e confere o sha256 (a bancada do gerador usa)."""
import hashlib, json, os, re, sys, urllib.request

fonte = open(sys.argv[1], encoding="utf-8").read()
arqs = re.findall(r'new Arquivo\("([^"]+)",\s*"([^"]+)",\s*"([^"]+)",\s*"([^"]+)",\s*(\d+)L,\s*"([0-9a-f]*)"\)', fonte)
if len(arqs) < 3:
    sys.exit("não achei os arquivos em " + sys.argv[1])
pasta = sys.argv[sys.argv.index("--baixar") + 1] if "--baixar" in sys.argv else None
erros = 0
for ident, local, repo, norepo, tamanho, sha in arqs:
    url = f"https://huggingface.co/api/models/{repo}/tree/main"
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "jarvis-ci"}), timeout=60) as r:
        arvore = json.load(r)
    item = next((i for i in arvore if i.get("path") == norepo), None)
    if not item or "lfs" not in item:
        print(f"FALHOU {ident}: {norepo} não está em {repo}"); erros += 1; continue
    certo_t, certo_sha = item["lfs"]["size"], item["lfs"]["oid"]
    ok = int(tamanho) == certo_t and sha == certo_sha
    print(f"{'ok    ' if ok else 'FALHOU'} {ident}: {repo}/{norepo} {certo_t} bytes, sha256 {certo_sha}")
    if not ok:
        print(f"       no código: {tamanho} bytes, sha256 {sha or '(vazio)'}"); erros += 1; continue
    if pasta:
        os.makedirs(pasta, exist_ok=True)
        destino = os.path.join(pasta, local)
        h = hashlib.sha256()
        with urllib.request.urlopen(urllib.request.Request(f"https://huggingface.co/{repo}/resolve/main/{norepo}",
                                                           headers={"User-Agent": "jarvis-ci"}), timeout=120) as r, open(destino, "wb") as f:
            while True:
                b = r.read(1 << 20)
                if not b: break
                h.update(b); f.write(b)
        if h.hexdigest() != sha:
            print(f"FALHOU {ident}: o arquivo baixado tem sha256 {h.hexdigest()}"); erros += 1
        else:
            print(f"       baixado em {destino}")
sys.exit(1 if erros else 0)
