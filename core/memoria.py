import json
from datetime import datetime, timezone
from pathlib import Path

MEMORY_DIR = Path(__file__).resolve().parent.parent / "memory"


def carregar_contexto():
    partes = []

    personalidade = MEMORY_DIR / "personalidade.md"
    if personalidade.exists():
        partes.append(personalidade.read_text(encoding="utf-8"))

    perfil = MEMORY_DIR / "perfil_usuario.md"
    if perfil.exists():
        partes.append(perfil.read_text(encoding="utf-8"))

    trocas = ultimas_trocas(2)
    if trocas:
        linhas = [f"Usuário: {t['pergunta']}\nJarvis: {t['resposta']}" for t in trocas]
        partes.append("Conversa recente:\n" + "\n".join(linhas))

    return "\n\n".join(partes)


def ultimas_trocas(n):
    """Últimas n trocas válidas do histórico, ignorando erros."""
    historico = MEMORY_DIR / "historico.jsonl"
    if not historico.exists():
        return []

    validas = []
    for linha in reversed(historico.read_text(encoding="utf-8").splitlines()):
        try:
            registro = json.loads(linha)
            pergunta, resposta = registro["pergunta"], registro["resposta"]
        except (json.JSONDecodeError, KeyError, TypeError):
            continue
        if str(resposta).startswith(("Erro:", "Erro ao ")):
            continue
        resposta = str(resposta)
        if len(resposta) > 200:
            resposta = resposta[:200] + "..."
        validas.append({"pergunta": pergunta, "resposta": resposta})
        if len(validas) == n:
            break

    return validas[::-1]


def salvar_troca(pergunta, resposta, modelo_usado):
    registro = {
        "ts": datetime.now(timezone.utc).isoformat(),
        "pergunta": pergunta,
        "resposta": resposta,
        "modelo": modelo_usado,
    }
    MEMORY_DIR.mkdir(parents=True, exist_ok=True)
    with open(MEMORY_DIR / "historico.jsonl", "a", encoding="utf-8") as f:
        f.write(json.dumps(registro, ensure_ascii=False) + "\n")