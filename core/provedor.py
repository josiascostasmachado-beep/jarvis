"""Quem responde a conversa: o modelo do celular (1.5B) ou uma API na nuvem compatível com OpenAI
(Gemini, Groq, OpenRouter, OpenAI, um VPS com llama.cpp...).

A escolha é feita na tela do app Jarvis e lida aqui pela rota /api do serviço (com o token da sessão),
no máximo a cada CACHE_S segundos: trocar no app vale já na próxima pergunta, sem reiniciar o Python.
Sem o app, sem internet ou com erro da API, a conversa volta para o modelo do celular.
"""
import json
import re
import time
import urllib.error
import urllib.parse
import urllib.request

import llm_client

CACHE_S = 5
TIMEOUT_S = 30
LOCAL = {"uso": "local"}
_cache = (0.0, None)
ultimo = "1_5b"  # quem respondeu a última conversa (vai para o histórico)


def config():
    """Configuração atual do app: {"uso": "local"|"complexas"|"nuvem", "nome", "url", "modelo", "chave",
    "como_chave", "extras", "corpo_extra"}."""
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
    if not cfg.get("url"):  # basta a URL: chave e modelo podem ficar vazios
        return False
    return cfg.get("uso") == "nuvem" or (cfg.get("uso") == "complexas" and complexa)


FINAIS_CHAT = ("/chat/completions", "/completions", "/api/chat", "/chat", "/api/generate", "/generate", "/messages")
_NOME_CABECALHO = re.compile(r"^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")


def endereco_chat(url):
    """A URL como está se já terminar num caminho de conversa; senão base + /chat/completions."""
    base, _, query = (url or "").strip().partition("?")
    base = base.rstrip("/")
    query = f"?{query}" if query else ""
    if base.endswith(FINAIS_CHAT):
        return base + query
    return base + "/chat/completions" + query


def cabecalho_chave(como, chave):
    """(nome, valor) do cabeçalho da chave, ou None. Mesmas regras da tela do app (cerebro/Provedor.java)."""
    como, chave = (como or "").strip(), (chave or "").strip()
    if not chave or como.startswith("?") or como.lower() in ("nenhum", "nenhuma", "-", "none"):
        return None
    if not como:
        return ("Authorization", f"Bearer {chave}")
    nome, dois_pontos, valor = como.partition(":")
    nome, valor = nome.strip(), valor.strip()
    if not _NOME_CABECALHO.match(nome):
        return ("Authorization", f"Bearer {chave}")
    if not dois_pontos:
        return (nome, chave)
    valor = valor.replace("{chave}", chave) if "{chave}" in valor else (f"{valor} {chave}" if valor else chave)
    return (nome, valor)


def cabecalhos_extras(texto, chave):
    r = {}
    for linha in (texto or "").splitlines():
        linha = linha.strip()
        if not linha or linha.startswith("#"):
            continue
        sep = ":" if ":" in linha else "="
        nome, achou, valor = linha.partition(sep)
        if not achou:
            continue
        nome = nome.strip()
        if nome and _NOME_CABECALHO.match(nome):
            r[nome] = valor.strip().replace("{chave}", chave or "")
    return r


def url_com_chave(endereco, como, chave):
    como = (como or "").strip()
    if not chave or not como.startswith("?"):
        return endereco
    param = re.split(r"[=&?\s]", como[1:])[0] or "key"
    return endereco + ("&" if "?" in endereco else "?") + urllib.parse.urlencode({param: chave})


def texto_de(o):
    """Texto de um pedaço ou de uma resposta inteira, nos formatos mais comuns."""
    if not isinstance(o, dict):
        return ""
    if o.get("error") and "choices" not in o:
        erro = o["error"]
        raise ValueError(f"erro do provedor: {(erro.get('message') if isinstance(erro, dict) else erro)}"[:220])

    def conteudo(c):
        if c is None:
            return ""
        if isinstance(c, list):
            return "".join(p.get("text", "") if isinstance(p, dict) else str(p) for p in c)
        if isinstance(c, dict):
            return c.get("text", "") or ""
        return str(c)

    if "choices" in o:
        c0 = (o.get("choices") or [{}])[0] or {}
        for k in ("delta", "message"):
            if isinstance(c0.get(k), dict) and "content" in c0[k]:
                return conteudo(c0[k]["content"])
        return conteudo(c0.get("text"))
    if isinstance(o.get("message"), dict) and "content" in o["message"]:
        return conteudo(o["message"]["content"])
    if isinstance(o.get("delta"), dict) and "text" in o["delta"]:
        return conteudo(o["delta"]["text"])
    for k in ("response", "output_text", "text", "content", "answer", "reply", "result", "output", "generated_text"):
        if k in o:
            return conteudo(o[k])
    return ""


def _pedido(cfg, mensagens, max_tokens, temperatura, completo):
    corpo = {"messages": mensagens, "stream": bool(completo)}
    if cfg.get("modelo"):
        corpo["model"] = cfg["modelo"]
    if completo:
        corpo.update({"max_tokens": max_tokens, "temperature": temperatura})
    if (cfg.get("corpo_extra") or "").strip():
        corpo.update(json.loads(cfg["corpo_extra"]))
    cabecalhos = {"Content-Type": "application/json", "Accept": "application/json, text/event-stream, */*"}
    auth = cabecalho_chave(cfg.get("como_chave"), cfg.get("chave"))
    if auth:
        cabecalhos[auth[0]] = auth[1]
    cabecalhos.update(cabecalhos_extras(cfg.get("extras"), cfg.get("chave")))
    url = url_com_chave(endereco_chat(cfg["url"]), cfg.get("como_chave"), cfg.get("chave"))
    return urllib.request.Request(url, json.dumps(corpo).encode("utf-8"), cabecalhos)


def _ler(resp):
    """Pedaços de texto da resposta: SSE, linhas JSON, JSON inteiro ou texto puro."""
    bruto, entregou = [], False
    for linha in resp:
        bruto.append(linha)
        t = linha.decode("utf-8", "replace").strip()
        if t.startswith("data:"):
            t = t[5:].strip()
        if not t.startswith("{"):
            continue
        try:
            pedaco = texto_de(json.loads(t))
        except json.JSONDecodeError:
            continue
        if pedaco:
            entregou = True
            yield pedaco
    if not entregou:
        tudo = b"".join(bruto).decode("utf-8", "replace").strip()
        if tudo.startswith("{"):
            try:
                pedaco = texto_de(json.loads(tudo))
            except json.JSONDecodeError:
                pedaco = ""
            if pedaco:
                yield pedaco
        elif tudo and (resp.headers.get("Content-Type") or "").startswith("text/plain"):
            yield tudo


def _stream_nuvem(cfg, mensagens, max_tokens=1024, temperatura=0.7):
    """Conversa com qualquer provedor (formato OpenAI de pedido). Um erro vem como um único pedaço "Erro..."."""
    entregou = False
    falha = None
    for completo in (True, False):
        try:
            with urllib.request.urlopen(_pedido(cfg, mensagens, max_tokens, temperatura, completo), timeout=TIMEOUT_S) as resp:
                for pedaco in _ler(resp):
                    entregou = True
                    yield pedaco
            if entregou:
                return
            falha = "a resposta veio sem texto"
            break
        except urllib.error.HTTPError as erro:
            falha = erro
            if entregou or erro.code not in (400, 415, 422, 501):  # só tenta de novo sem extras se recusou o pedido
                break
        except (OSError, ValueError) as erro:
            falha = erro
            break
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
            ultimo = f"api:{cfg.get('nome') or cfg.get('modelo') or cfg['url']}"
            return
    ultimo = "1_5b"
    yield from llm_client.stream(porta_local, mensagens)
