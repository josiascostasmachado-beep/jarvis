#!/usr/bin/env bash
# Testa fora do celular o leitor de notificações, a caixa os comandos de tela por voz e o WhatsApp.
# Uso: app/testes/teste_caixa.sh CAMINHO/android-all.jar CAMINHO/onnxruntime-classes.jar
# android-all: https://repo1.maven.org/maven2/org/robolectric/android-all/14-robolectric-10818077/
set -euo pipefail
cd "$(dirname "$0")/.."
ANDROID_ALL=${1:?android-all.jar}; ORT=${2:?classes.jar do onnxruntime}
SAIDA=$(mktemp -d)
javac --release 11 -Xlint:-options -nowarn -cp "$ANDROID_ALL:$ORT" -d "$SAIDA" $(find src testes/java -name '*.java') 2>&1 | grep -v '^Note:' || true
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.TesteCaixa "$SAIDA/caixa"
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteTela
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteWhatsApp
