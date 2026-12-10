#!/data/data/com.termux/files/usr/bin/bash
# Liga/desliga o Jarvis em segundo plano. Chamado pelo botão do app (intent RUN_COMMAND do Termux)
# ou à mão: scripts/jarvis.sh ligar | desligar | status. Saída do Python em logs/jarvis.out.
RAIZ="$(cd "$(dirname "$0")/.." && pwd)"
PADRAO="python3? .*core/main\.py"
mkdir -p "$RAIZ/logs"

case "${1:-status}" in
    ligar)
        if pgrep -f "$PADRAO" >/dev/null; then echo "já ligado"; exit 0; fi
        termux-wake-lock 2>/dev/null   # o HyperOS não derruba o Termux com a tela apagada
        cd "$RAIZ" || exit 1
        echo "=== $(date '+%F %T') ligar (app)" >> logs/jarvis.out
        setsid nohup python3 core/main.py --voz --bolha >> logs/jarvis.out 2>&1 < /dev/null &
        echo "ligando (pid $!)"
        ;;
    desligar)
        # SIGTERM: o Python põe a bolha em espera e solta o microfone antes de sair
        pkill -TERM -f "$PADRAO" && echo "desligado" || echo "já estava desligado"
        echo "=== $(date '+%F %T') desligar (app)" >> "$RAIZ/logs/jarvis.out"
        termux-wake-unlock 2>/dev/null
        ;;
    status)
        pgrep -af "$PADRAO" || echo "desligado"
        ;;
    *)
        echo "uso: $0 ligar | desligar | status"; exit 2
        ;;
esac
