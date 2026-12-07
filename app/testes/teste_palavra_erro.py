"""Força a falha no carregamento da palavra de ativação e confere /status, /log e o toast; depois restaura.
Os modelos vão dentro do APK: o teste monta um APK numa cópia temporária com o modelo renomeado
(os originais não são tocados), instala, confere e reinstala o APK normal (build/jarvis.apk).
Precisa da tela ligada e desbloqueada. Uso: ./build.sh && python3 testes/teste_palavra_erro.py"""
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

APP = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(APP.parent / "core"))
import bolha

RISH = str(APP.parent / "rish2")
falhas = 0


def conferir(nome, ok, detalhe=""):
    global falhas
    falhas += not ok
    print(f"{'ok    ' if ok else 'FALHOU'}  {nome} {detalhe}", flush=True)


def sh(cmd):
    return subprocess.run([RISH, "-c", cmd], capture_output=True, text=True, timeout=120).stdout


def instalar(apk):
    with open(apk, "rb") as arquivo:
        r = subprocess.run([RISH, "-c", f"/system/bin/pm install -r -S {apk.stat().st_size}"],
                           stdin=arquivo, capture_output=True, text=True, timeout=180)
    if "Success" not in r.stdout:
        raise RuntimeError(f"instalação falhou: {r.stdout} {r.stderr}")


def iniciar_app():
    sh("logcat -c")
    b = bolha.Bolha()
    if not b.iniciar(espera=20):
        raise RuntimeError("o app não respondeu")
    time.sleep(6)  # carga dos modelos e um ciclo de 1 s
    return b


def apk_sem_modelo(pasta):
    for nome in ("src", "modelos"):
        shutil.copytree(APP / nome, pasta / nome)
    for nome in ("AndroidManifest.xml", "build.sh"):
        shutil.copy2(APP / nome, pasta / nome)
    for nome in ("sdk", "lib", "jarvis-app.jks", ".senha"):
        (pasta / nome).symlink_to(APP / nome)
    script = (pasta / "build.sh").read_text()
    marca = "# modelos do openWakeWord"
    assert marca in script
    script = script.replace(marca, marca + "\nmv assets/embedding_model.onnx assets/embedding_model.onnx.renomeado")
    (pasta / "build.sh").write_text(script)
    subprocess.run(["bash", "build.sh"], cwd=pasta, check=True, capture_output=True, timeout=600)
    return pasta / "build" / "jarvis.apk"


with tempfile.TemporaryDirectory() as tmp:
    print("montando o APK com o modelo renomeado...", flush=True)
    quebrado = apk_sem_modelo(Path(tmp))
    try:
        instalar(quebrado)
        b = iniciar_app()
        st = b._chamar("/status")
        conferir("/status tem palavra_erro", "embedding_model.onnx" in st.get("palavra_erro", ""), repr(st.get("palavra_erro")))
        conferir("escuta desligada", st.get("escuta") is False)
        linhas = b._chamar("/log", n="50")["linhas"]
        conferir("/log registra a falha", any("palavra de ativação indisponível" in l for l in linhas), repr(linhas[-1:]))
        conferir("/log?n=1 devolve 1 linha", len(b._chamar("/log", n="1")["linhas"]) == 1)
        log = sh("logcat -d -s JarvisBolha")
        conferir("toast mostrado uma única vez", log.count("aviso mostrado: palavra indisponível") == 1 and "toast:" not in log,
                 f"(tela bloqueada: {st.get('bloqueado')})")
        b.token = "errado" * 4
        try:
            b._chamar("/log")
            conferir("/log sem token é recusado", False)
        except Exception as erro:
            conferir("/log sem token é recusado", "403" in str(erro), str(erro))
    finally:
        print("restaurando o APK normal...", flush=True)
        instalar(APP / "build" / "jarvis.apk")

b = iniciar_app()
st = b._chamar("/status")
conferir("restaurado: palavra_erro vazio", st.get("palavra_erro") == "", repr(st.get("palavra_erro")))
conferir("restaurado: cadastro preservado", b._chamar("/scores").get("modelos", 0) > 0, f"({b._chamar('/scores').get('modelos')} amostras)")
b.sair()
print(f"\n{falhas} falhas")
sys.exit(1 if falhas else 0)
