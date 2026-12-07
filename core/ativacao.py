"""
Palavra de ativação: fica ouvindo e só retorna quando alguém diz "Jarvis".

Como funciona (barato em CPU):
- Uma única gravação contínua do Termux:API (amr_wb). O arquivo é MP4/3GP e só fecha ao parar, mas os
  quadros AMR ficam em 'mdat' e já podem ser lidos durante a gravação.
- Os quadros novos vão para UM ffmpeg que decodifica em fluxo para PCM 16 kHz.
- Um detector de energia (VAD) recorta cada fala. O Whisper (modelo base) só roda nesses recortes.
- Só retorna se o texto tiver "Jarvis" (ou as variações que o Whisper escreve: "Jarves", "puxarvis"...).
O microfone é exclusivo: pausar() libera o microfone para o voz.ouvir() e retomar() volta a escutar.
"""
import array
import math
import os
import re
import shutil
import subprocess
import threading
import time
import wave
from pathlib import Path

_TERMUX = Path("/data/data/com.termux/files/home/jarvis")  # caminho que o app Termux:API enxerga
RAIZ = _TERMUX if _TERMUX.exists() else Path(__file__).resolve().parent.parent
TEMP = RAIZ / "tmp_voz"
ARQ = TEMP / "escuta.amr"
_COMPILADO = RAIZ / "whisper.cpp" / "build" / "bin" / "whisper-cli"
WHISPER = str(_COMPILADO) if _COMPILADO.exists() else "whisper-cli"
MODELO = RAIZ / "models" / "voz" / "whisper" / os.environ.get("JARVIS_WHISPER_CHAMADA", "ggml-base.bin")

LIMIAR_NOME = 0.75     # semelhança mínima com "jarvis" ("Jardis", "Jarves", "Garvis"...)


def achar_chamada(texto):
    """Se alguma palavra do texto lembra "Jarvis", devolve o que veio depois dela ('' se nada); senão None."""
    import difflib
    import unicodedata
    for m in re.finditer(r"\w+", texto or ""):
        palavra = unicodedata.normalize("NFD", m.group(0).casefold())
        palavra = "".join(c for c in palavra if not unicodedata.combining(c))
        if palavra.endswith("arvis") or difflib.SequenceMatcher(None, palavra, "jarvis").ratio() >= LIMIAR_NOME:
            return texto[m.end():].strip(" ,.!?:;-")
    return None
ALUCINACOES = ("obrigado", "legendas pela comunidade", "tchau")
TAM_QUADRO = [18, 24, 33, 37, 41, 47, 51, 59, 61, 6, 1, 1, 1, 1, 1, 1]  # AMR-WB com o byte de cabeçalho, por FT
BLOCO = 1600            # amostras por bloco de análise (0,1 s a 16 kHz)
FIM_SILENCIO = 7        # blocos de silêncio que encerram a fala (0,7 s)
MAX_BLOCOS = 70         # fala mais longa que isso (7 s) é cortada
PREROLL = 3             # blocos guardados antes do início da fala


def _rms(pcm):
    a = array.array("h", pcm)
    return math.sqrt(sum(x * x for x in a) / len(a)) if a else 0.0


class Escuta:
    def __init__(self, log=print):
        self.log = log
        self._ff = None
        self._buf = bytearray()
        self._trava = threading.Lock()
        self._pos = None
        self._piso = 300.0   # nível de ruído de fundo, se adapta
        self.gravando = False

    # ---- microfone
    def retomar(self):
        TEMP.mkdir(exist_ok=True)
        ARQ.unlink(missing_ok=True)
        subprocess.run(["termux-microphone-record", "-q"], capture_output=True, timeout=15)
        r = subprocess.run(["termux-microphone-record", "-f", str(ARQ), "-l", "0", "-e", "amr_wb",
                            "-r", "16000", "-c", "1"], capture_output=True, text=True, timeout=20)
        self._pos = None
        self._buf = bytearray()
        self._ff = subprocess.Popen(
            ["ffmpeg", "-loglevel", "error", "-fflags", "nobuffer", "-flush_packets", "1", "-f", "amr", "-i", "-",
             "-f", "s16le", "-ar", "16000", "-ac", "1", "-"],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        self._ff.stdin.write(b"#!AMR-WB\n")
        self._ff.stdin.flush()
        threading.Thread(target=self._ler_pcm, args=(self._ff,), daemon=True).start()
        self.gravando = True
        return r.returncode == 0

    def pausar(self):
        """Libera o microfone (o voz.ouvir() precisa dele)."""
        self.gravando = False
        try:
            subprocess.run(["termux-microphone-record", "-q"], capture_output=True, timeout=15)
        except Exception:
            pass
        if self._ff:
            try:
                self._ff.kill()
            except Exception:
                pass
            self._ff = None
        ARQ.unlink(missing_ok=True)

    def _ler_pcm(self, ff):
        while True:
            dado = ff.stdout.read(3200)
            if not dado:
                return
            with self._trava:
                self._buf += dado

    def _alimentar(self):
        """Lê do arquivo os quadros AMR novos e entrega ao ffmpeg."""
        try:
            d = ARQ.read_bytes()
        except OSError:
            return
        if self._pos is None:
            i = d.find(b"mdat")
            if i < 0:
                return
            self._pos = i + 4
        novos = bytearray()
        p = self._pos
        while p < len(d):
            n = TAM_QUADRO[(d[p] >> 3) & 0xF]
            if p + n > len(d):
                break  # quadro ainda incompleto: fica para a próxima leitura
            novos += d[p:p + n]
            p += n
        self._pos = p
        if novos and self._ff:
            try:
                self._ff.stdin.write(bytes(novos))
                self._ff.stdin.flush()
            except OSError:
                pass

    def _blocos(self):
        with self._trava:
            while len(self._buf) >= BLOCO * 2:
                b = bytes(self._buf[:BLOCO * 2])
                del self._buf[:BLOCO * 2]
                yield b

    # ---- reconhecimento
    def _transcrever(self, pcm):
        TEMP.mkdir(exist_ok=True)
        wav = TEMP / "chamada.wav"
        with wave.open(str(wav), "wb") as w:
            w.setnchannels(1); w.setsampwidth(2); w.setframerate(16000); w.writeframes(pcm)
        try:
            r = subprocess.run([WHISPER, "-m", str(MODELO), "-l", "pt", "-nt", "-np", "-t", "4", "-ac", "400",
                                "--prompt", "Jarvis.", "-f", str(wav)], capture_output=True, text=True, timeout=60)
        except (subprocess.TimeoutExpired, OSError):
            return None
        finally:
            wav.unlink(missing_ok=True)  # não guarda áudio do usuário
        if r.returncode != 0:
            return None
        t = re.sub(r"\[[^\]]*\]|\([^)]*\)", "", r.stdout)
        t = " ".join(t.split()).strip(" .")
        return None if not t or t.casefold().startswith(ALUCINACOES) else t

    def esperar_chamada(self, parar=lambda: False):
        """Bloqueia até ouvir "Jarvis". Retorna o texto dito depois da chamada ('' se só chamou)."""
        if not self.gravando and not self.retomar():
            time.sleep(2)
            return None
        recorte, fala, silencio, acima, anteriores = [], False, 0, 0, []
        ultimo_inicio = time.time()
        while not parar():
            self._alimentar()
            for b in self._blocos():
                nivel = _rms(b)
                limiar = max(250.0, self._piso * 3)
                if not fala:
                    self._piso = 0.98 * self._piso + 0.02 * min(nivel, self._piso * 2)  # só sobe devagar
                    anteriores = (anteriores + [b])[-PREROLL:]
                    acima = acima + 1 if nivel > limiar else 0
                    if acima >= 2:
                        fala, recorte, silencio = True, list(anteriores), 0
                        self.log(f"[chamada] voz detectada (nível {nivel:.0f}, limiar {limiar:.0f})")
                else:
                    recorte.append(b)
                    silencio = silencio + 1 if nivel <= limiar else 0
                    if silencio >= FIM_SILENCIO or len(recorte) >= MAX_BLOCOS:
                        util = len(recorte) - silencio
                        self.log(f"[chamada] fim da fala: {util/10:.1f}s")
                        fala, acima, anteriores = False, 0, []
                        if util >= 4:  # ≥ 0,4 s de voz
                            texto = self._transcrever(b"".join(recorte))
                            self.log(f"[chamada] ouvi: {texto!r}")
                            resto = achar_chamada(texto)
                            if resto is not None:
                                return resto
                        recorte = []
            if time.time() - ultimo_inicio > 600:  # recomeça a gravação de tempos em tempos
                self.pausar(); self.retomar(); ultimo_inicio = time.time()
            time.sleep(0.4)
        return None


if __name__ == "__main__":
    e = Escuta()
    try:
        print("[chamada] diga 'Jarvis'... (Ctrl+C sai)")
        print("retornou:", repr(e.esperar_chamada()))
    finally:
        e.pausar()
