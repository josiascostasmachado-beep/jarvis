import json
import os
from pathlib import Path

ARQUIVO = Path(__file__).resolve().parent.parent / "memory" / "mapas_apps.json"


def _ler_todos():
    try:
        dados = json.loads(ARQUIVO.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}
    return dados if isinstance(dados, dict) else {}


def carregar_mapa(app):
    return _ler_todos().get(app)


def salvar_mapa(app, dados):
    todos = _ler_todos()
    todos[app] = dados
    ARQUIVO.parent.mkdir(parents=True, exist_ok=True)
    # grava em arquivo temporário e troca, para não deixar o JSON pela metade
    temporario = ARQUIVO.with_suffix(".tmp")
    temporario.write_text(json.dumps(todos, ensure_ascii=False, indent=2), encoding="utf-8")
    os.replace(temporario, ARQUIVO)
