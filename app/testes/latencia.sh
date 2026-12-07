#!/data/data/com.termux/files/usr/bin/bash
# Mede a latência de 5 comandos por voz. Rode com o Claude Code FECHADO (ele disputa CPU/memória).
# Uso: ./latencia.sh [--forca]      Saída: ~/jarvis/logs/latencia.jsonl
# Executa os comandos de verdade (liga/desliga o wifi, pausa/toca mídia). "desliga o wifi" tira a rede: com o
# motor 'padrao' (Google na nuvem) o comando seguinte pode falhar; o 'ondevice' funciona sem rede.
cd "$(dirname "$0")" || exit 1
if [ "$1" != "--forca" ] && pgrep -x claude >/dev/null; then
  echo "O Claude Code está aberto. Feche-o e rode de novo (ou use --forca)."; exit 1
fi
exec python3 latencia.py "$@"
