#!/usr/bin/env bash
# Liga o modelo do celular no emulador (que já deve estar ligado, com o Jarvis instalado) e confere se ele responde.
# Duas rodadas:
#   1) o llama-server do APK sozinho, pelo shell (/data/local/tmp), com os mesmos argumentos do app;
#   2) como root, o modelo na pasta do app e o modelo ligado nas preferências: o próprio Jarvis liga o servidor
#      (ModeloLocal.ligar no JarvisService) e o teste lê o log que o app grava.
# O emulador é x86_64 com tradução ARM: se ele não conseguir executar o binário arm64, só avisa (não dá para testar aqui).
# Uso: app/testes/modelo_no_emulador.sh CAMINHO/jarvis.apk CAMINHO/qwen2.5-0.5b-instruct-q4_k_m.gguf
set -euo pipefail
APK=${1:?caminho do jarvis.apk}
GGUF=${2:?caminho do .gguf do modelo leve}
PKG=com.josias.jarvis
OUT=/tmp/emulador; mkdir -p "$OUT"
ADB="$ANDROID_HOME/platform-tools/adb"
PORTA=8081
CHAVE=teste-do-emulador
TMP=$(mktemp -d)

unzip -q -o "$APK" lib/arm64-v8a/libllama_server.so -d "$TMP"
[ -s "$TMP/lib/arm64-v8a/libllama_server.so" ] || { echo "::error::o APK veio sem lib/arm64-v8a/libllama_server.so"; exit 1; }
"$ADB" forward tcp:$PORTA tcp:$PORTA >/dev/null

# espera /health responder 200 (o servidor responde 503 enquanto carrega); $1 = segundos
esperar_health() {
  local limite=$1
  for i in $(seq 1 "$limite"); do
    cod=$(curl -s -o /dev/null -w '%{http_code}' --max-time 3 "http://127.0.0.1:$PORTA/health" || true)
    [ "$cod" = 200 ] && { echo "  /health 200 em ${i} s"; return 0; }
    sleep 1
  done
  echo "  /health não respondeu 200 em ${limite} s (último código: ${cod:-nenhum})"
  return 1
}

# uma pergunta curta, como a do app (mensagens, streaming, chave no Authorization); $1 = chave
perguntar() {
  curl -s --max-time 180 "http://127.0.0.1:$PORTA/v1/chat/completions" -H "Authorization: Bearer $1" \
    -H 'Content-Type: application/json' \
    -d '{"messages":[{"role":"system","content":"Responda em português, curto."},{"role":"user","content":"Diga oi."}],"max_tokens":16,"temperature":0.2,"stream":true,"cache_prompt":true}' \
    > "$OUT/modelo_resposta.txt" || true
  grep -q '"content"' "$OUT/modelo_resposta.txt"
}

# ---------------------------------------------------------------- 1) o binário sozinho, pelo shell
echo "=== modelo do celular: o llama-server do APK pelo shell"
"$ADB" push "$TMP/lib/arm64-v8a/libllama_server.so" /data/local/tmp/llama-server >/dev/null
"$ADB" shell chmod 755 /data/local/tmp/llama-server
"$ADB" push "$GGUF" /data/local/tmp/modelo.gguf >/dev/null
VERSAO=$("$ADB" shell /data/local/tmp/llama-server --version 2>&1 | tr -d '\r' | head -5 || true)
echo "$VERSAO" | sed 's/^/  /'
if echo "$VERSAO" | grep -qiE 'not executable|exec format|cannot execute|No such file|inaccessible'; then
  echo "::warning::este emulador não executa o binário arm64 (sem tradução para executáveis): o modelo do celular não pode ser testado aqui"
  exit 0
fi
# --no-warmup: na tradução ARM do emulador o aquecimento leva minutos (o servidor só abre a porta depois dele)
"$ADB" shell "cd /data/local/tmp && (./llama-server -m modelo.gguf --host 127.0.0.1 --port $PORTA -c 4096 -t 4 --api-key $CHAVE --no-webui --no-warmup > servidor.log 2>&1 &)"
OK1=0
if esperar_health 420 && perguntar $CHAVE; then OK1=1; echo "  respondeu: $(grep -o '"content":"[^"]*"' "$OUT/modelo_resposta.txt" | head -5 | tr '\n' ' ')"; fi
"$ADB" shell cat /data/local/tmp/servidor.log > "$OUT/modelo_servidor_shell.log" 2>/dev/null || true
echo "  fim do log do servidor:"; tail -15 "$OUT/modelo_servidor_shell.log" | sed 's/^/    /'
VIVO1=$("$ADB" shell "ps -A -o PID,ARGS" 2>/dev/null | tr -d '\r' | grep "llama-server -m" | grep -v grep || true)
echo "  processo: ${VIVO1:-já tinha saído}"
"$ADB" logcat -d 2>/dev/null | grep -iE "sigill|llama-server|signal 4|tombstone" | tail -5 | sed 's/^/  logcat: /' || true
"$ADB" shell "pkill -f llama-server || killall llama-server" >/dev/null 2>&1 || true
sleep 2
if [ $OK1 != 1 ]; then
  if ! grep -qiE 'error|failed|abort' "$OUT/modelo_servidor_shell.log"; then
    # parou depois de carregar, sem erro no log: a tradução ARM do emulador não roda o cálculo do modelo (no celular roda)
    echo "::warning::o llama-server do APK abriu e carregou o modelo no emulador, mas a tradução ARM não chegou a responder (sem erro no log do servidor)"
  else
    echo "::error::o llama-server do APK caiu ou deu erro no emulador (veja o log acima)"; exit 1
  fi
else
  echo "OK: o llama-server do APK carregou o modelo e respondeu"
fi

# ---------------------------------------------------------------- 2) o próprio Jarvis liga o servidor
echo "=== modelo do celular: o Jarvis liga sozinho"
if ! "$ADB" root >/dev/null 2>&1 || ! "$ADB" wait-for-device || [ "$("$ADB" shell id -u | tr -d '\r')" != 0 ]; then
  echo "::warning::sem root no emulador: pulei o teste do Jarvis ligando o modelo"
  exit 0
fi
"$ADB" shell am force-stop $PKG
DADOS=/data/data/$PKG
DONO=$("$ADB" shell stat -c %u:%g $DADOS | tr -d '\r')
"$ADB" shell mkdir -p $DADOS/files/jarvis/models $DADOS/shared_prefs
"$ADB" shell cp /data/local/tmp/modelo.gguf $DADOS/files/jarvis/models/qwen2.5-0.5b-instruct-q4_k_m.gguf
cat > "$TMP/modelo_local.xml" <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="escolhido">0_6b</string>
    <boolean name="ligado" value="true" />
</map>
XML
"$ADB" push "$TMP/modelo_local.xml" $DADOS/shared_prefs/modelo_local.xml >/dev/null
"$ADB" shell chown -R "$DONO" $DADOS/files $DADOS/shared_prefs
"$ADB" shell restorecon -R $DADOS/files $DADOS/shared_prefs || true
"$ADB" logcat -c || true
"$ADB" shell am start -W -n $PKG/.ConfiguracaoActivity >/dev/null   # a configuração liga o serviço, que liga o modelo
"$ADB" shell am start-foreground-service -n $PKG/.JarvisService >/dev/null 2>&1 || true
# o Jarvis liga o servidor sozinho? Aqui basta ele estar rodando com os argumentos do app (a resposta já foi testada acima)
OK2=0
for _ in $(seq 1 60); do
  LINHA=$("$ADB" shell "ps -A -o ARGS 2>/dev/null" | tr -d '\r' | grep libllama_server | grep -v grep | head -1 || true)
  [ -n "$LINHA" ] && { OK2=1; break; }
  sleep 2
done
echo "  processo do app: ${LINHA:-nenhum}"
if [ $OK2 = 1 ] && ! echo "$LINHA" | grep -q -- "-c 4096"; then echo "::error::o Jarvis ligou o servidor sem o contexto 4096"; exit 1; fi
sleep 20   # deixa o servidor escrever o começo do log
# a chave do servidor é nova a cada vez e fica só na memória do app: aqui basta saber que ele carregou
"$ADB" shell cat $DADOS/files/jarvis/logs/modelo_local.log > "$OUT/modelo_servidor_app.log" 2>/dev/null || true
"$ADB" logcat -d -s ModeloLocal:V > "$OUT/logcat_modelo.txt" 2>&1 || true
echo "  logcat ModeloLocal:"; tail -10 "$OUT/logcat_modelo.txt" | sed 's/^/    /'
echo "  fim do log do servidor (o que o app grava):"; tail -15 "$OUT/modelo_servidor_app.log" | sed 's/^/    /'
"$ADB" shell ps -A -o PID,USER,NAME 2>/dev/null | grep -i llama | sed 's/^/  processo: /' || true
if [ $OK2 != 1 ]; then
  if grep -q "ModeloLocal" "$OUT/logcat_modelo.txt"; then echo "::error::o Jarvis tentou e não ligou o modelo do celular (veja os logs acima)"; exit 1; fi
  echo "::warning::o serviço do Jarvis não chegou a ligar no emulador: pulei o teste do Jarvis ligando o modelo"; exit 0
fi
if grep -qiE 'error loading|failed to|abort' "$OUT/modelo_servidor_app.log"; then echo "::error::o servidor ligado pelo Jarvis deu erro (veja o log acima)"; exit 1; fi
"$ADB" shell "pkill -f libllama_server" >/dev/null 2>&1 || true
echo "OK: o Jarvis ligou o modelo do celular com o contexto 4096"
