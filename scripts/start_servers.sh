#!/bin/bash
MODELS_DIR="$HOME/jarvis/models"
LOGS_DIR="$HOME/jarvis/logs"

llama-server -m "$MODELS_DIR/qwen2.5-3b-instruct-q4_k_m.gguf" --port 8080 --host 127.0.0.1 > "$LOGS_DIR/server_8080.log" 2>&1 &
llama-server -m "$MODELS_DIR/qwen2.5-1.5b-instruct-q4_k_m.gguf" --port 8081 --host 127.0.0.1 > "$LOGS_DIR/server_8081.log" 2>&1 &
llama-server -m "$MODELS_DIR/qwen2.5-0.5b-instruct-q4_k_m.gguf" --port 8082 --host 127.0.0.1 --ctx-size 256 > "$LOGS_DIR/server_8082.log" 2>&1 &

echo "Servidores iniciados em background."
echo "Logs em $LOGS_DIR/"