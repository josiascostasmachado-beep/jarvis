#!/bin/bash
# Sobe o classificador (8001) e o modelo de conversa (8081).
DIR="$(dirname "$0")"
bash "$DIR/start_model.sh" 0_5b && bash "$DIR/start_model.sh" 1_5b
