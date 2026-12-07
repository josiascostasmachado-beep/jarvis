"""Mede o engasgo da tela nas transições que desligam microfone/reconhecedor (achado 2.7). Sem voz.

  python3 testes/medir_engasgo.py montar <ref-git|-> <apk>   # APK instrumentado (- = fontes atuais)
  python3 testes/medir_engasgo.py medir                      # com o APK instrumentado já instalado

O APK instrumentado (nunca vai para o build normal) ganha a rota /simular (faz o mesmo que ouvir "Jarvis")
e um medidor de quadros na thread principal. Precisa da tela ligada, desbloqueada e a bolha visível.
O "Python" é um processo de mentira, morto com SIGKILL enquanto a bolha está em "ouvindo"."""
import os
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import time
from pathlib import Path

APP = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(APP.parent / "core"))
import bolha

RISH = str(APP.parent / "rish2")
JAVA = "src/com/josias/jarvis/JarvisService.java"

MEDIDOR = '''
    private long medUltimo = 0;
    private void medirQuadros() {
        final long periodo = (long) (1e9 / ((android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE))
                .getDisplay(0).getRefreshRate());
        android.view.Choreographer.getInstance().postFrameCallback(new android.view.Choreographer.FrameCallback() {
            public void doFrame(long t) {
                long agora = System.nanoTime();
                if (medUltimo > 0) {
                    long pulados = Math.round((double) (agora - medUltimo) / periodo) - 1;
                    if (pulados >= 2) Log.i(TAG, "MED quadros=" + pulados + " ms=" + (agora - medUltimo) / 1000000);
                }
                medUltimo = agora;
                android.view.Choreographer.getInstance().postFrameCallback(this);
            }
        });
    }
'''


def montar(ref, destino):
    with tempfile.TemporaryDirectory() as tmp:
        pasta = Path(tmp)
        shutil.copytree(APP / "src", pasta / "src")
        shutil.copytree(APP / "modelos", pasta / "modelos")
        for nome in ("AndroidManifest.xml", "build.sh"):
            shutil.copy2(APP / nome, pasta / nome)
        for nome in ("sdk", "lib", "jarvis-app.jks", ".senha"):
            (pasta / nome).symlink_to(APP / nome)
        if ref != "-":
            for arq in (pasta / "src").rglob("*.java"):
                rel = "app/" + str(arq.relative_to(pasta))
                arq.write_bytes(subprocess.run(["git", "-C", str(APP.parent), "show", f"{ref}:{rel}"],
                                               check=True, capture_output=True).stdout)
        t = (pasta / JAVA).read_text()
        for velho, novo in (
                ("    @Override\n    public void onCreate() {", MEDIDOR + "\n    @Override\n    public void onCreate() {"),
                ("        ui.postDelayed(ciclo, 1000);\n", "        ui.postDelayed(ciclo, 1000);\n        ui.post(this::medirQuadros);\n"),
                ('            case "/parar":\n', '            case "/simular": ui.post(() -> aoDetectar(1f)); return "{\\"ok\\":true}";\n            case "/parar":\n'),
                ("        semPython = true; origemEstado = origem;\n",
                 '        semPython = true; origemEstado = origem;\n        Log.i(TAG, "MED sem_python recAtivo=" + recAtivo);\n')):
            assert t.count(velho) == 1, velho
            t = t.replace(velho, novo)
        (pasta / JAVA).write_text(t)
        subprocess.run(["bash", "build.sh"], cwd=pasta, check=True, capture_output=True, timeout=600)
        shutil.copy2(pasta / "build" / "jarvis.apk", destino)
    print("montado:", destino)


def sh(cmd):
    return subprocess.run([RISH, "-c", cmd], capture_output=True, text=True, timeout=60).stdout


PYTHON_DE_MENTIRA = """
import sys, time
sys.path.insert(0, sys.argv[1])
import bolha
b = bolha.Bolha()
if not b.iniciar(espera=20):
    sys.exit(1)
print("pronto", flush=True)
while True:
    if b.aguardar(("ativacao",), timeout=5):
        b.estado("ouvindo")
"""


def python_de_mentira():
    p = subprocess.Popen([sys.executable, "-u", "-c", PYTHON_DE_MENTIRA, str(APP.parent / "core")],
                         stdout=subprocess.PIPE, text=True)
    assert p.stdout.readline().strip() == "pronto", "o app não respondeu"
    app = bolha.Bolha()
    app.token = bolha.ARQ_TOKEN.read_text().strip()
    return p, app


def esperar(app, cond, limite=15):
    fim = time.time() + limite
    while time.time() < fim:
        st = app._chamar("/status")
        if cond(st):
            return st
        time.sleep(0.3)
    return app._chamar("/status")


def colher(nome):
    log = sh("logcat -d -v time -s JarvisBolha:I Choreographer:I")
    quadros = [(int(a), int(b)) for a, b in re.findall(r"MED quadros=(\d+) ms=(\d+)", log)]
    skipped = re.findall(r"Skipped (\d+) frames", log)
    rec = re.findall(r"MED sem_python recAtivo=(\w+)", log)
    erros = [l for l in log.splitlines() if "destroy do reconhecedor" in l]
    pior = max((m for _, m in quadros), default=0)
    print(f"{nome:34} travadas={len(quadros)} quadros_pulados={sum(q for q, _ in quadros):3} pior={pior:3}ms "
          f"choreographer={skipped or 'nada'}" + (f" recAtivo={rec}" if rec else "") + (f" ERRO={erros}" if erros else ""), flush=True)


def medir(vezes=4):
    for cenario in ("kill -9 em ouvindo", "saída avisada em ouvindo", "pausa manual", "detecção (aoDetectar)"):
        for i in range(vezes):
            p, app = python_de_mentira()
            try:
                st = esperar(app, lambda s: s["escuta"])
                assert st["escuta"] and st["visivel"], f"sem escuta ou bolha escondida: {st}"
                time.sleep(1.5)
                if cenario == "pausa manual":
                    sh("logcat -c")
                    app._chamar("/escuta", ativa="0")
                    time.sleep(2)
                    colher(f"{cenario} #{i + 1}")
                    app._chamar("/escuta", ativa="1")
                    continue
                sh("logcat -c")
                if cenario.startswith("detecção"):
                    app._chamar("/simular")
                    time.sleep(2)
                    colher(f"{cenario} #{i + 1}")
                    continue
                app._chamar("/simular")
                time.sleep(1.5)
                st = app._chamar("/status")
                assert st["estado"] == "ouvindo", st
                sh("logcat -c")  # só a transição para sem_python
                if cenario.startswith("kill"):
                    os.kill(p.pid, signal.SIGKILL)
                else:
                    app._chamar("/python", vivo="0")
                    os.kill(p.pid, signal.SIGKILL)
                esperar(app, lambda s: s["motivo"] == "sem_python")
                time.sleep(1.5)
                colher(f"{cenario} #{i + 1}")
            finally:
                if p.poll() is None:
                    p.kill()
                p.wait()
                time.sleep(1)
    # depois de tudo, o reconhecedor ainda abre normalmente?
    p, app = python_de_mentira()
    try:
        esperar(app, lambda s: s["escuta"])
        sh("logcat -c")
        app._chamar("/simular")
        time.sleep(9)
        log = sh("logcat -d -s JarvisBolha:I")
        print("reconhecedor depois dos testes:", [l.split("JarvisBolha: ")[-1] for l in log.splitlines()
                                                  if re.search(r"rec(\(\w+\))? (pronto|erro|resultado)|destroy do", l)])
    finally:
        p.kill()
        p.wait()


if __name__ == "__main__":
    if sys.argv[1:2] == ["montar"]:
        montar(sys.argv[2], Path(sys.argv[3]).resolve())
    elif sys.argv[1:] == ["medir"]:
        medir()
    else:
        print(__doc__)
