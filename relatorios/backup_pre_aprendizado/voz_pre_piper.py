"""Voz pelo Termux:API: ouvir (termux-speech-to-text) e falar (termux-tts-speak)."""
import os
import re
import signal
import subprocess

LIMITE_OUVIR = 20  # segundos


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
    """Fala o texto em português. Retorna False se o comando falhar."""
    texto = _limpar_para_fala(texto or "")
    if not texto:
        return False
    try:
        # o texto vai pela entrada padrão, para nunca ser lido como opção
        # sem -l/-n: forçar o idioma troca a voz escolhida nas configurações do Android;
        # MUSIC: o padrão (notificação) fica mudo com o celular no silencioso
        codigo, _, erro = _rodar(["termux-tts-speak", "-s", "MUSIC"],
                                 30 + len(texto) // 8, entrada=texto)
    except (subprocess.TimeoutExpired, OSError) as falha:
        print(f"[voz] não consegui falar: {falha}", flush=True)
        return False
    if codigo != 0:
        print(f"[voz] erro ao falar: {erro or codigo}", flush=True)
    return codigo == 0
