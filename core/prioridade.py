"""Dá prioridade ao modelo: rebaixa (nice +10) os processos do próprio usuário no Termux, exceto
os servidores de modelo (llama-server) e o main.py.

- Só aumenta o valor de nice (menos prioridade): não precisa de root.
- Só mexe em processos do mesmo UID real deste processo (lido de /proc/self/status).
- Processos que já estão em nice >= 10 ficam como estão.

Uso: python3 prioridade.py          (imprime o que mudou)
Também chamado por main.py e por scripts/start_model.sh.
"""
import os
import sys
from pathlib import Path

NICE_ALVO = 10


def _uid_real(pid):
    for linha in Path(f"/proc/{pid}/status").read_text().splitlines():
        if linha.startswith("Uid:"):
            return int(linha.split()[1])  # uid real
    return None


def _argv(pid):
    bruto = Path(f"/proc/{pid}/cmdline").read_bytes()
    return [a.decode(errors="replace") for a in bruto.split(b"\0") if a]


def _e_modelo(argv):
    return os.path.basename(argv[0]) == "llama-server"


def _e_main(argv):
    if not os.path.basename(argv[0]).startswith("python"):
        return False
    script = next((a for a in argv[1:] if not a.startswith("-")), "")
    return os.path.basename(script) == "main.py"


def _ancestrais(pid):
    """O processo, o pai, o avô... até o init. Quem lança o modelo (shell do start_model.sh) fica de fora,
    para o llama-server que ele abre herdar a prioridade normal."""
    cadeia, atual = set(), pid
    while atual > 1 and atual not in cadeia:
        cadeia.add(atual)
        try:
            estado = Path(f"/proc/{atual}/stat").read_text()
            atual = int(estado[estado.rindex(")") + 2:].split()[1])  # campo 4 do stat: ppid
        except (OSError, ValueError, IndexError):
            break
    return cadeia


def rebaixar_outros(alvo=NICE_ALVO):
    """Devolve a lista (pid, nice_antes, nice_depois, comando) dos processos que foram rebaixados."""
    meu_uid = _uid_real(os.getpid())
    fora = _ancestrais(os.getpid())
    mudados = []
    for entrada in Path("/proc").iterdir():
        if not entrada.name.isdigit():
            continue
        pid = int(entrada.name)
        if pid in fora:
            continue
        try:
            if _uid_real(pid) != meu_uid:
                continue
            argv = _argv(pid)
            if not argv or _e_modelo(argv) or _e_main(argv):
                continue
            antes = os.getpriority(os.PRIO_PROCESS, pid)
            if antes >= alvo:
                continue
            os.setpriority(os.PRIO_PROCESS, pid, alvo)
        except (OSError, ValueError, IndexError):
            continue  # o processo acabou no meio, ou não é nosso
        mudados.append((pid, antes, alvo, os.path.basename(argv[0])))
    return mudados


if __name__ == "__main__":
    for pid, antes, depois, nome in rebaixar_outros():
        print(f"pid {pid} {nome}: nice {antes} -> {depois}")
    sys.exit(0)
