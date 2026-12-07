#!/data/data/com.termux/files/usr/bin/bash
# Teste real único (modo novo). Rode com o Claude Code FECHADO:   bash ~/jarvis/app/testes/teste_real.sh
cd ~/jarvis || exit 1
TS=$(date +%Y%m%d_%H%M%S); LOG=logs/teste_real_$TS.log
[ -f logs/latencia_detalhe.jsonl ] && mv logs/latencia_detalhe.jsonl logs/latencia_detalhe_antes_$TS.jsonl
cat <<TXT

=== TESTE REAL DO JARVIS ===
1) Quando aparecer "bolha ativa", diga 5 vezes, esperando a resposta falada terminar a cada uma:
       "Jarvis" ... (bolha acende) ... "que horas são"
2) Ouça a resposta: a voz deve ser a mesma Voz III de sempre (anote se mudou).
3) Dê um TOQUE LONGO na bolha: deve aparecer o toast "Escuta pausada". Toque longo de novo: "Escuta retomada".
4) Aperte Ctrl+C aqui (para o Python). Confira, SEM tocar em nada:
       - vibração dupla
       - toast "Jarvis desligado no Termux"
       - bolha cinza escura, tracejada (rótulo "pausado")
5) A tabela aparece sozinha. Depois abra o Claude Code e diga "terminei o teste".
TXT
trap 'echo; echo "--- Python parado: confira vibração dupla, toast e bolha cinza escura tracejada ---"; sleep 6; echo "--- TABELA ---"; python3 app/testes/tabela_latencia.py 2>&1 | tee logs/teste_real_${TS}_tabela.txt; echo "Log: $LOG"' EXIT
python3 core/main.py --voz --bolha 2>&1 | tee "$LOG"
