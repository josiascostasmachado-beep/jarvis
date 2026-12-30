#!/usr/bin/env bash
# Testa fora do celular o leitor de notificações, a caixa, os comandos de tela por voz, o WhatsApp, os avisos sozinhos, a API de qualquer provedor, a personalidade (Safira), as lembranças dela, a influência dele nos gostos dela, o desbloqueio por voz, a atualização pela Release, o agente de tela, a palavra de chamada (Safira), os lembretes e alarmes por voz, o guia de configuração e o abrir app ou site (navegador) e o modelo do celular (sem Termux) e o chat por texto e o ajuste do reconhecedor de voz (sem censura, nome dela) e a Safira só agir com pedido claro e os caminhos aprendidos pelo agente de tela e o Jarvis original (sem a Safira) e a música que toca agora (e a permissão dele para mexer no celular) e as ordens do Claude por notificação e o fazer sem confirmar com a autoanálise da madrugada e os padrões fixos sem IA e as memórias de execução (cartão e voz) e os botões da aba de configurações rápidas e o rosto anime da Safira (como ela se vê).
# Uso: app/testes/teste_caixa.sh CAMINHO/android-all.jar CAMINHO/onnxruntime-classes.jar
# android-all: https://repo1.maven.org/maven2/org/robolectric/android-all/14-robolectric-10818077/
set -euo pipefail
cd "$(dirname "$0")/.."
ANDROID_ALL=${1:?android-all.jar}; ORT=${2:?classes.jar do onnxruntime}
SAIDA=$(mktemp -d)
# Shizuku (reserva da depuração sem fio): os jars que o build.sh baixa em lib/shizuku
SHZ=""; for j in lib/shizuku/{api,provider,aidl,shared}.jar; do [ -f "$j" ] && SHZ="$SHZ:$j"; done
[ -n "$SHZ" ] || echo "aviso: rode build.sh antes (ou baixe lib/shizuku), senão a pasta adb não compila"
javac --release 11 -Xlint:-options -nowarn -cp "$ANDROID_ALL:$ORT$SHZ" -d "$SAIDA" $(find src testes/java -name '*.java') 2>&1 | grep -v '^Note:' || true
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.TesteCaixa "$SAIDA/caixa"
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteTela
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteWhatsApp
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteAvisos
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteProvedor
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteSegredo
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TestePersonalidade
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteLembrancas
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteHistorico
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteInfluencia
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteTarefas
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL:$ORT" com.josias.jarvis.cerebro.TesteDesbloqueio ${3:-}   # 3º argumento opcional: wespeaker_en_voxceleb_CAM++.onnx
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteAtualizador
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.TesteVigia
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.TesteGravador
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteAgente
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL:$ORT" com.josias.jarvis.cerebro.TesteChamada
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteLembretes
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteGuia
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteAbertura
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteModeloLocal
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteQueda
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteChat
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteTranscricao
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteIntencao
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteCaminhos
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteIdentidade
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteMusica
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteOrdens
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteAutonomia
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TestePadroes
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteMemoriaExecucao
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteAjustes
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteFimDaFala
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteAparencia
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.TesteGestos
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteRoupas
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteGeradorImagem
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL:$ORT$SHZ" com.josias.jarvis.TesteServidorLocal
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL$SHZ" com.josias.jarvis.TesteSeguranca
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteDadosSeguros
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL" com.josias.jarvis.cerebro.TesteArmazem
java -Dstdout.encoding=UTF-8 -cp "$SAIDA:$ANDROID_ALL:$ORT" com.josias.jarvis.TesteModelosPalavra
