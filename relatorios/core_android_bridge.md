```python
import subprocess
from pathlib import Path

RISH = Path.home() / "jarvis" / "rish"

def executar(comando):
    if not RISH.exists():
        return "Erro: arquivo rish não encontrado."

    try:
        resultado = subprocess.run(
            [str(RISH), "-c", comando],
            capture_output=True,
            text=True,
            timeout=20
        )

        if resultado.returncode != 0:
            return resultado.stderr.strip()

        return resultado.stdout.strip()

    except subprocess.TimeoutExpired:
        return "Erro: tempo limite excedido."
    except Exception as erro:
        return f"Erro: {erro}"

def obter_modelo():
    return executar("getprop ro.product.model")

def obter_android():
    return executar("getprop ro.build.version.release")

if __name__ == "__main__":
    print("JARVIS ANDROID BRIDGE")
    print("Modelo:", obter_modelo())
    print("Android:", obter_android())
```