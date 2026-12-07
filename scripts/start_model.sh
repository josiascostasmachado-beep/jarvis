#!/bin/bash
# O 0.5B (classificador de ações) fica sempre no ar, na porta 8001.
# 1.5B e 3B se revezam: um de cada vez.
# Uso: start_model.sh 3b|1_5b|0_5b|stop|stop_all
MODELS_DIR="$HOME/jarvis/models"
LOGS_DIR="$HOME/jarvis/logs"
TROCAVEIS='^llama-server .*qwen2\.5-(1\.5b|3b)-instruct'

case "$1" in
  3b)   ARQ=qwen2.5-3b-instruct-q4_k_m.gguf;   PORTA=8080; CTX=2048 ;;
  1_5b) ARQ=qwen2.5-1.5b-instruct-q4_k_m.gguf; PORTA=8081; CTX=2048 ;;
  0_5b) ARQ=qwen2.5-0.5b-instruct-q4_k_m.gguf; PORTA=8001; CTX=2048 ;;
  stop|stop_all) ARQ= ;;
  *) echo "Uso: $0 3b|1_5b|0_5b|stop|stop_all"; exit 1 ;;
esac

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
  3b|1_5b|stop) derrubar "$TROCAVEIS" ;;
  0_5b)         derrubar '^llama-server .*qwen2\.5-0\.5b' ;;  # so quando nao esta respondendo
  stop_all)     derrubar '^llama-server ' ;;
esac

[ -z "$ARQ" ] && { echo "Servidores parados ($1)."; exit 0; }

# setsid: o servidor vira líder da própria sessão e sobrevive ao main.py, ao Ctrl+C e ao fim do terminal
THREADS=4
EXTRA=()
if [ "$1" = 0_5b ]; then  # prompt fixo salvo em disco: o aquecimento não reprocessa os exemplos
  N=$(nproc); THREADS=$(( N < 6 ? N : 6 ))  # medido no Helio G99: 6 é o mais rápido; com menos núcleos, só eles
  mkdir -p "$MODELS_DIR/cache_05b"
  # mmap+mlock: o modelo fica travado na RAM; sem isso ele vai para o swap quando o celular fica parado
  EXTRA=(--slot-save-path "$MODELS_DIR/cache_05b/" --load-mode mmap+mlock)
fi

setsid nohup llama-server -m "$MODELS_DIR/$ARQ" --port $PORTA --host 127.0.0.1 \
  --ctx-size $CTX --parallel 1 --threads $THREADS "${EXTRA[@]}" > "$LOGS_DIR/server_$PORTA.log" 2>&1 < /dev/null &
PID=$!

for i in $(seq 1 90); do
  curl -sf -m 3 "http://127.0.0.1:$PORTA/health" >/dev/null && { echo "$1 pronto na porta $PORTA"; exit 0; }
  kill -0 $PID 2>/dev/null || break
  sleep 2
done
echo "Falha ao subir $1; veja $LOGS_DIR/server_$PORTA.log"; exit 1
