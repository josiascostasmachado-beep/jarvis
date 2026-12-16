#!/bin/bash
# O 0.5B (classificador de ações) fica sempre no ar, na porta 8001.
# 1_5b é o modelo de conversa (porta 8081).
# Uso: start_model.sh 1_5b|0_5b|stop|stop_all
MODELS_DIR="$HOME/jarvis/models"
LOGS_DIR="$HOME/jarvis/logs"
mkdir -p "$LOGS_DIR"   # clone novo ainda não tem a pasta e o redirecionamento do log falhava
TROCAVEIS='^llama-server .*qwen2\.5-1\.5b-instruct'

case "$1" in
  1_5b) ARQ=qwen2.5-1.5b-instruct-q4_k_m.gguf; PORTA=8081; CTX=2048 ;;
  0_5b) ARQ=qwen2.5-0.5b-instruct-q4_k_m.gguf; PORTA=8001; CTX=2048 ;;
  stop|stop_all) ARQ= ;;
  *) echo "Uso: $0 1_5b|0_5b|stop|stop_all"; exit 1 ;;
esac

# o Jarvis tem prioridade: rebaixa (nice +10) os outros processos do Termux; llama-server e main.py ficam de fora
python3 "$HOME/jarvis/core/prioridade.py" >> "$LOGS_DIR/prioridade.log" 2>&1

# se o modelo pedido ja esta pronto, nao recarrega
if [ -n "$ARQ" ] && pgrep -f "^llama-server .*$ARQ .*--port $PORTA" >/dev/null && curl -sf -m 3 "http://127.0.0.1:$PORTA/health" >/dev/null; then
  echo "$1 ja esta pronto na porta $PORTA"; exit 0
fi

derrubar() {  # $1 = padrao da linha de comando; espera liberar a memoria
  pkill -f "$1"
  for i in $(seq 1 30); do pgrep -f "$1" >/dev/null || return; sleep 1; done
  pkill -9 -f "$1"
}

case "$1" in
  1_5b|stop)    derrubar "$TROCAVEIS" ;;
  0_5b)         derrubar '^llama-server .*qwen2\.5-0\.5b' ;;  # so quando nao esta respondendo
  stop_all)     derrubar '^llama-server ' ;;
esac

[ -z "$ARQ" ] && { echo "Servidores parados ($1)."; exit 0; }

# setsid: o servidor vira líder da própria sessão e sobrevive ao main.py, ao Ctrl+C e ao fim do terminal
# 4 threads: no Helio G99, 6 é ~0,15 s mais rápido, mas leva 10 s por frase se o Android prender o processo nos 4 núcleos lentos
EXTRA=()
if [ "$1" = 0_5b ]; then  # prompt fixo salvo em disco: o aquecimento não reprocessa os exemplos
  mkdir -p "$MODELS_DIR/cache_05b"
  # mmap+mlock: o modelo fica travado na RAM; sem isso ele vai para o swap quando o celular fica parado
  EXTRA=(--slot-save-path "$MODELS_DIR/cache_05b/" --load-mode mmap+mlock)
else  # conversa: o prompt fixo também fica salvo em disco
  mkdir -p "$MODELS_DIR/cache_conversa"
  EXTRA=(--slot-save-path "$MODELS_DIR/cache_conversa/")
fi

setsid nohup llama-server -m "$MODELS_DIR/$ARQ" --port $PORTA --host 127.0.0.1 \
  --ctx-size $CTX --parallel 1 --threads 4 "${EXTRA[@]}" > "$LOGS_DIR/server_$PORTA.log" 2>&1 < /dev/null &
PID=$!

for i in $(seq 1 90); do
  curl -sf -m 3 "http://127.0.0.1:$PORTA/health" >/dev/null && { echo "$1 pronto na porta $PORTA"; exit 0; }
  kill -0 $PID 2>/dev/null || break
  sleep 2
done
echo "Falha ao subir $1; veja $LOGS_DIR/server_$PORTA.log"; exit 1
