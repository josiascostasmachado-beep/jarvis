"""
Voz: ouvir pelo Whisper local com português fixo; falar pela voz padrão do Android.

O termux-speech-to-text não aceita idioma: o app Termux:API fixa "en-US" no código.
Ele só é usado enquanto faltar o whisper-cli ou o ffmpeg.
"""
import os
import re
import shutil
import signal
import subprocess
import time
from pathlib import Path

LIMITE_OUVIR = 20      # segundos (reconhecimento do Termux:API)
SEGUNDOS_GRAVACAO = 6  # duração de cada fala gravada para o Whisper
RAIZ = Path(__file__).resolve().parent.parent  # caminho que o app Termux:API também enxerga
TEMP = RAIZ / "tmp_voz"
_COMPILADO = RAIZ / "whisper.cpp" / "build" / "bin" / "whisper-cli"
WHISPER = str(_COMPILADO) if _COMPILADO.exists() else "whisper-cli"
# vocabulário esperado: ajuda o Whisper com nomes e comandos que ele erraria sozinho
DICA = ("Jarvis, abre o WhatsApp. Que horas são? Liga o wifi. Desliga o wifi. "
        "Continua a série. Pausa a música. Próxima música. Abre o Netflix.")
ALUCINACOES = ("obrigado", "legendas pela comunidade", "tchau")
MODELO_WHISPER = RAIZ / "models" / "voz" / "whisper" / os.environ.get("JARVIS_WHISPER", "ggml-small-q5_1.bin")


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
    if shutil.which(WHISPER) and shutil.which("ffmpeg") and MODELO_WHISPER.exists():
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
            [WHISPER, "-m", str(MODELO_WHISPER), "-l", "pt", "-nt", "-np", "-t", "8",
             "-ac", "400",  # contexto de áudio curto (8s): a gravação tem 6s e fica bem mais rápido
             "--prompt", DICA, "-f", str(wav)], 90)
        if os.environ.get("JARVIS_GUARDAR_AUDIO"):  # para diagnosticar erros de reconhecimento
            shutil.copy(wav, TEMP / f"ultima_{int(time.time())}.wav")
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
    texto = " ".join(texto.split()).strip(" .")
    # em silêncio o Whisper costuma "ouvir" despedidas ou a própria dica
    if not texto or texto.casefold().startswith(ALUCINACOES) or texto in DICA:
        return None
    return texto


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


def falar(texto) -> bool:
    """Fala o texto com a voz padrão escolhida no Android. Retorna False se não conseguir."""
    texto = _limpar_para_fala(texto or "")
    if not texto:
        return False
    try:  # primeiro o TextToSpeech do app (voz padrão do sistema, stream de música); sem resposta do app: termux-tts-speak
        import bolha
        r = bolha.falar_app(texto)
        if r is not None:
            return r
    except Exception:
        pass
    try:
        # sem -l/-n: assim vale a voz escolhida nas configurações do Android
        # MUSIC: volume de mídia; o texto vai pela entrada padrão, para nunca ser lido como opção
        codigo, _, erro = _rodar(["termux-tts-speak", "-s", "MUSIC"],
                                 30 + len(texto) // 8, entrada=texto)
    except (subprocess.TimeoutExpired, OSError) as falha:
        print(f"[voz] não consegui falar: {falha}", flush=True)
        return False
    if codigo != 0:
        print(f"[voz] erro ao falar: {erro or codigo}", flush=True)
    return codigo == 0
