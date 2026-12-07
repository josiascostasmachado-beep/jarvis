H="X-Jarvis-Token: $(cat ~/jarvis/app/.token)"; B=localhost:8765; cd ~/jarvis
curl -s -H "$H" "$B/config?calibracao=1" >/dev/null
curl -s -H "$H" "$B/cadastro/iniciar?limpar=1" >/dev/null; date +%T > app/testes/seq.fase
echo cadastro >> app/testes/seq.fase; sleep 75
curl -s -H "$H" $B/cadastro/fim > app/testes/seq.cad
curl -s -H "$H" "$B/cadastro/negativo?ativa=1&zerar=1" >/dev/null; echo negativo >> app/testes/seq.fase; sleep 600
curl -s -H "$H" "$B/cadastro/negativo?ativa=0" >/dev/null
curl -s -m 300 -H "$H" $B/cadastro/calibrar > app/testes/seq.out
curl -s -H "$H" "$B/config?calibracao=0" >/dev/null
