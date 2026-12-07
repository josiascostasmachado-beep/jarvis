H="X-Jarvis-Token: $(cat ~/jarvis/app/.token)"; cd ~/jarvis; O=app/testes/rec3.out; : > $O
for m in ondevice aiai padrao; do
  curl -s -H "$H" localhost:8765/eventos >/dev/null
  echo "Rodada $m. Fale agora" | termux-tts-speak -s MUSIC; sleep 2.5
  t0=$(date +%s.%N); curl -s -H "$H" "localhost:8765/escutar?modo=$m" >/dev/null
  for i in $(seq 1 18); do sleep 1; e=$(curl -s -H "$H" localhost:8765/eventos); echo "$e" | grep -q '"fala"' && break; done
  echo "$m: $e (t=$(echo "$(date +%s.%N) - $t0" | python3 -c 'print(round(eval(input()),1))')s)" >> $O
  sleep 3
done
echo FIM >> $O
