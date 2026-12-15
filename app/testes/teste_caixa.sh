#!/usr/bin/env bash
# Testa fora do celular o leitor de notificações, a caixa, os comandos de tela por voz, o WhatsApp, os avisos sozinhos, a API de qualquer provedor, a personalidade (Safira) o desbloqueio por voz e o agente de tela.
# Uso: app/testes/teste_caixa.sh CAMINHO/android-all.jar CAMINHO/onnxruntime-classes.jar
# android-all: https://repo1.maven.org/maven2/org/robolectric/android-all/14-robolectric-10818077/
set -euo pipefail
cd "$(dirname "$0")/.."
ANDROID_ALL=${1:?android-all.jar}; ORT=${2:?classes.jar do onnxruntime}
SAIDA=$(mktemp -d)
# Shizuku (reserva da depuração sem fio): os .jar que o build.sh baixa em lib/shizuku, se já estiverem aí
SHZ=$(ls lib/shizuku/*.jar 2>/dev/null | tr '\n' ':' || true)
javac --release 11 -Xlint:-options -nowarn -cp "$ANDROID_ALL:$ORT:$SHZ" -d "$SAIDA" $(find src testes/java -name '*.java') 2>&1 | grep -v '^Note:' || true
[ -f "$SAIDA/com/josias/jarvis/cerebro/TesteAgente.class" ] || { echo "a compilação dos testes falhou (faltam os .jar do Shizuku em lib/shizuku? rode o build.sh uma vez)"; exit 1; }
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.TesteCaixa "$SAIDA/caixa"
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteTela
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteWhatsApp
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteAvisos
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteProvedor
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TestePersonalidade
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL:$ORT" com.josias.jarvis.cerebro.TesteDesbloqueio ${3:-}   # 3º argumento opcional: wespeaker_en_voxceleb_CAM++.onnx
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteAgente
