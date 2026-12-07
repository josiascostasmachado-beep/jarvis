"""
Voz: ouvir pelo Whisper local com português fixo; falar pelo Piper (TTS neural local).

O termux-speech-to-text não aceita idioma: o app Termux:API fixa "en-US" no código.
Ele só é usado enquanto o whisper-cli e o ffmpeg não estiverem instalados.
"""
import os
import re
import shutil
import signal
import subprocess
import time
import wave
from pathlib import Path

LIMITE_OUVIR = 20      # segundos (reconhecimento do Termux:API)
SEGUNDOS_GRAVACAO = 6  # duração de cada fala gravada para o Whisper
RAIZ = Path(__file__).resolve().parent.parent  # caminho que o app Termux:API também enxerga
TEMP = RAIZ / "tmp_voz"
PIPER = RAIZ / "tools" / "piper_dl" / "piper" / "piper"
VOZES = RAIZ / "models" / "voz" / "piper"
VOZ = os.environ.get("JARVIS_VOZ", "dii")  # feminina; masculinas: "faber", "cadu"
MODELO_WHISPER = RAIZ / "models" / "voz" / "whisper" / os.environ.get("JARVIS_WHISPER", "ggml-base.bin")


def _rodar(comando, limite, entrada=None):
    """Retorna (código, stdout, stderr). Estourando o tempo, mata o grupo inteiro (o script usa pipe)."""
    processo = subprocess.Popen(
        comando, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
        text=True, start_new_session=True)
    try:
        saida, erro = processo.communicate(entrada, timeout=limite)
    except (subprocess.TimeoutExpired, KeyboardInterrupt):
        os.killpg(processo.pid, signal.SIGKILL)
        processo.communicate()
        raise
    return processo.returncode, saida.strip(), erro.strip()


def ouvir():
    """Texto reconhecido, ou None se não entendeu nada (silêncio, erro ou tempo esgotado)."""
    if shutil.which("whisper-cli") and shutil.which("ffmpeg") and MODELO_WHISPER.exists():
        return _ouvir_whisper()
    print("[voz] AVISO: Whisper indisponível; o reconhecimento do Termux:API só entende inglês", flush=True)
    return _ouvir_termux()


def _ouvir_whisper():
    TEMP.mkdir(exist_ok=True)
    gravado, wav = TEMP / "fala.m4a", TEMP / "fala.wav"
    try:
        for arquivo in (gravado, wav):
            arquivo.unlink(missing_ok=True)
        _rodar(["termux-microphone-record", "-f", str(gravado), "-l", str(SEGUNDOS_GRAVACAO),
                "-e", "aac", "-r", "16000", "-c", "1"], 15)
        print(f"[voz] gravando por {SEGUNDOS_GRAVACAO}s...", flush=True)
        time.sleep(SEGUNDOS_GRAVACAO + 0.5)
        _rodar(["termux-microphone-record", "-q"], 15)
        codigo, _, erro = _rodar(["ffmpeg", "-y", "-i", str(gravado), "-ar", "16000", "-ac", "1", str(wav)], 30)
        if codigo != 0:
            print(f"[voz] gravação ilegível: {erro[-200:]}", flush=True)
            return None
        codigo, saida, erro = _rodar(
            ["whisper-cli", "-m", str(MODELO_WHISPER), "-l", "pt", "-nt", "-np", "-f", str(wav)], 90)
    except (subprocess.TimeoutExpired, OSError) as falha:
        print(f"[voz] falha ao ouvir: {falha}", flush=True)
        return None
    finally:
        for arquivo in (gravado, wav):  # não guarda áudio do usuário
            arquivo.unlink(missing_ok=True)
    if codigo != 0:
        print(f"[voz] erro no reconhecimento: {erro[-200:]}", flush=True)
        return None
    # marcas como [BLANK_AUDIO] ou (música) não são fala
    texto = re.sub(r"\[[^\]]*\]|\([^)]*\)", "", saida)
    return " ".join(texto.split()).strip(" .") or None


def _ouvir_termux():
    try:
        codigo, saida, erro = _rodar(["termux-speech-to-text"], LIMITE_OUVIR)
    except subprocess.TimeoutExpired:
        print("[voz] tempo esgotado sem reconhecer nada", flush=True)
        return None
    except OSError as falha:
        print(f"[voz] não consegui chamar o reconhecimento: {falha}", flush=True)
        return None
    # erros do Termux:API (ex.: falta de permissão) vêm como texto na própria saída
    if codigo != 0 or saida.startswith(("{", "}", "ERROR")) or '"error"' in saida:
        print(f"[voz] erro no reconhecimento: {saida or erro or codigo}", flush=True)
        if saida.endswith("}"):
            print("[voz] confira a permissão de Microfone do app Termux:API", flush=True)
        return None
    return saida or None


def _limpar_para_fala(texto):
    texto = re.sub(r"\([^)]*\)", "", texto)       # pacotes, coordenadas, "(confirmado)"
    texto = re.sub(r"[*_`#>\[\]]", "", texto)      # marcação das respostas do modelo
    return re.sub(r"\s+([.,:!?])", r"\1", re.sub(r"\s+", " ", texto)).strip()


def gerar_audio(texto, destino, voz=None) -> bool:
    """Gera um WAV com o Piper."""
    modelo = VOZES / f"pt_BR-{voz or VOZ}-medium.onnx"
    try:
        codigo, _, erro = _rodar([str(PIPER), "--model", str(modelo), "--output_file", str(destino)],
                                 60 + len(texto) // 8, entrada=texto)
    except (subprocess.TimeoutExpired, OSError) as falha:
        print(f"[voz] Piper falhou: {falha}", flush=True)
        return False
    if codigo != 0:
        print(f"[voz] Piper falhou: {erro[-200:]}", flush=True)
    return codigo == 0


def tocar(arquivo) -> bool:
    """Toca pelo termux-media-player e espera terminar, para o microfone não pegar a resposta."""
    try:
        with wave.open(str(arquivo)) as audio:
            duracao = audio.getnframes() / audio.getframerate()
        codigo, saida, erro = _rodar(["termux-media-player", "play", str(arquivo)], 15)
    except (subprocess.TimeoutExpired, OSError, wave.Error, EOFError) as falha:
        print(f"[voz] não consegui tocar: {falha}", flush=True)
        return False
    if codigo != 0 or "Now Playing" not in saida:
        print(f"[voz] não consegui tocar: {saida or erro or codigo}", flush=True)
        return False
    time.sleep(duracao + 0.5)
    return True


def falar(texto) -> bool:
    """Fala o texto com a voz do Piper. Retorna False se não conseguir."""
    texto = _limpar_para_fala(texto or "")
    if not texto:
        return False
    TEMP.mkdir(exist_ok=True)
    arquivo = TEMP / "resposta.wav"
    return gerar_audio(texto, arquivo) and tocar(arquivo)
