"""Quem responde a conversa: o modelo do celular (1.5B) ou uma API na nuvem compatível com OpenAI
(Gemini, Groq, OpenRouter, OpenAI, um VPS com llama.cpp...).

A escolha é feita na tela do app Jarvis e lida aqui pela rota /api do serviço (com o token da sessão),
no máximo a cada CACHE_S segundos: trocar no app vale já na próxima pergunta, sem reiniciar o Python.
Sem o app, sem internet ou com erro da API, a conversa volta para o modelo do celular.
"""
import json
import time
import urllib.request

import llm_client

CACHE_S = 5
TIMEOUT_S = 30
LOCAL = {"uso": "local"}
_cache = (0.0, None)
ultimo = "1_5b"  # quem respondeu a última conversa (vai para o histórico)


def config():
    """Configuração atual do app: {"uso": "local"|"complexas"|"nuvem", "nome", "url", "modelo", "chave"}."""
    global _cache
    if _cache[1] is not None and time.monotonic() - _cache[0] < CACHE_S:
        return _cache[1]
    cfg = LOCAL
    try:
        import bolha
        if getattr(bolha._b, "ativa", False):
            dado = bolha._b._chamar("/api", _timeout=1.0)
            if isinstance(dado, dict) and dado.get("uso") in ("local", "complexas", "nuvem"):
                cfg = dado
    except Exception:
        pass
    _cache = (time.monotonic(), cfg)
    return cfg


def usar_nuvem(complexa, cfg):
    if not (cfg.get("url") and cfg.get("modelo")):
        return False
    return cfg.get("uso") == "nuvem" or (cfg.get("uso") == "complexas" and complexa)


def _stream_nuvem(cfg, mensagens, max_tokens=1024, temperatura=0.7):
    """Streaming de /chat/completions (formato OpenAI). Um erro vem como um único pedaço "Erro..."."""
    corpo = {"model": cfg["modelo"], "messages": mensagens, "max_tokens": max_tokens,
             "temperature": temperatura, "stream": True}
    cabecalhos = {"Content-Type": "application/json"}
    if cfg.get("chave"):
        cabecalhos["Authorization"] = f"Bearer {cfg['chave']}"
    req = urllib.request.Request(cfg["url"].rstrip("/") + "/chat/completions",
                                 json.dumps(corpo).encode("utf-8"), cabecalhos)
    entregou = False
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT_S) as resp:
            for linha in resp:
                if not linha.startswith(b"data: ") or linha.strip() == b"data: [DONE]":
                    continue
                escolhas = json.loads(linha[6:].decode("utf-8")).get("choices") or []
                pedaco = (escolhas[0].get("delta") or {}).get("content") if escolhas else None
                if pedaco:
                    entregou = True
                    yield pedaco
    except (OSError, ValueError) as falha:
        if not entregou:
            yield f"Erro da API {cfg.get('nome') or cfg['url']}: {falha}"


def stream_conversa(mensagens, complexa, porta_local):
    """Texto da resposta aos pedaços, da API escolhida no app ou do modelo local (também quando a API falha)."""
    global ultimo
    cfg = config()
    if usar_nuvem(complexa, cfg):
        entregou = False
        for pedaco in _stream_nuvem(cfg, mensagens):
            if not entregou and pedaco.startswith("Erro da API"):
                print(f"[api] {pedaco}; respondendo com o modelo do celular", flush=True)
                break
            entregou = True
            yield pedaco
        if entregou:
            ultimo = f"api:{cfg.get('nome') or cfg['modelo']}"
            return
    ultimo = "1_5b"
    yield from llm_client.stream(porta_local, mensagens)
