#!/data/data/com.termux/files/usr/bin/bash
# Cadastro guiado do "Jarvis" (≈20 amostras) + 10 min de negativo real + sugestão de limiar.
# O limiar atual só muda depois de mostrar os números e você confirmar. Uso: ./calibrar.sh
# Atenção: o cadastro anterior é substituído quando a 1ª amostra nova é gravada.
cd "$(dirname "$0")" || exit 1
exec python3 calibrar.py "$@"
