import json
import subprocess
import threading
import urllib.request
from pathlib import Path

START_MODEL = Path(__file__).resolve().parent.parent / "scripts" / "start_model.sh"
MODELOS = {8081: "1_5b", 8001: "0_5b"}


_travas = {p: threading.Lock() for p in MODELOS}  # uma subida por vez em cada porta


def _pronto(porta: int, timeout: float = 3) -> bool:
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{porta}/health", timeout=timeout) as resp:
            return resp.status == 200
    except OSError:
        return False


def _garantir_modelo(porta: int) -> str:
    """Sobe o modelo da porta se não estiver no ar. Retorna "" ou a mensagem de erro."""
    if _pronto(porta):
        return ""
    if porta not in MODELOS:
        return f"Erro: nenhum modelo configurado para a porta {porta}"
    with _travas[porta]:
        if _pronto(porta):  # outra thread acabou de subir
            return ""
        return _subir(porta)


def _subir(porta: int) -> str:
    try:
        r = subprocess.run(
            ["bash", str(START_MODEL), MODELOS[porta]],
            capture_output=True,
            text=True,
            timeout=300,
        )
    except subprocess.TimeoutExpired:
        return f"Erro: tempo limite ao subir o modelo {MODELOS[porta]}"
    if r.returncode != 0:
        return f"Erro: {(r.stdout + r.stderr).strip()}"
    return ""


def chamar_modelo(porta: int, prompt: str, contexto: str = "") -> str:
    """
    Garante que o modelo da porta está carregado e faz POST para
    /v1/chat/completions: o contexto (personalidade, perfil e histórico
    recente) vai na mensagem "system" e o prompt na mensagem "user".
    Timeout de 120s (quem chama a partir da voz impõe o limite total). Retorna apenas o texto da resposta.
    """
    erro = _garantir_modelo(porta)
    if erro:
        return erro

    mensagens = []
    if contexto:
        mensagens.append({"role": "system", "content": contexto})
    mensagens.append({"role": "user", "content": prompt})

    payload = json.dumps(
        {"messages": mensagens, "max_tokens": 256, "temperature": 0.7}
    ).encode("utf-8")
    req = urllib.request.Request(
        f"http://127.0.0.1:{porta}/v1/chat/completions",
        data=payload,
        headers={"Content-Type": "application/json"},
        method="POST",
    )

    try:
        with urllib.request.urlopen(req, timeout=120) as resp:
            dados = json.loads(resp.read().decode("utf-8"))
        return dados["choices"][0]["message"]["content"]
    except OSError as erro:
        return f"Erro ao conectar na porta {porta}: {erro}"
    except (ValueError, KeyError, IndexError, TypeError) as erro:
        return f"Erro ao ler resposta: {erro}"


def stream(porta: int, mensagens: list, max_tokens: int = 120, temperatura: float = 0.7):
    """Como chamar_modelo, mas entrega o texto aos pedaços. Um erro vem como um único pedaço "Erro...". """
    erro = _garantir_modelo(porta)
    if erro:
        yield erro
        return
    corpo = {"messages": mensagens, "max_tokens": max_tokens, "temperature": temperatura,
             "stream": True, "cache_prompt": True}
    req = urllib.request.Request(f"http://127.0.0.1:{porta}/v1/chat/completions", json.dumps(corpo).encode("utf-8"),
                                 {"Content-Type": "application/json"})
    entregou = False
    try:
        with urllib.request.urlopen(req, timeout=120) as resp:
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
            yield f"Erro ao conectar na porta {porta}: {falha}"
