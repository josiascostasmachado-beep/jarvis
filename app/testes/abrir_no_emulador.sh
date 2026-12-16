#!/usr/bin/env bash
# Liga o emulador "teste" (criado pelo workflow), instala o APK, abre a tela principal e confere se o Jarvis
# continua vivo depois de alguns segundos. Falha (saída 1) se o app fechar sozinho: foi o que aconteceu no PR 31,
# quando faltava ACCESS_NETWORK_STATE e o app caía em menos de 1 s ao abrir.
# Uso: app/testes/abrir_no_emulador.sh CAMINHO/jarvis.apk [SEGUNDOS_ABERTO]
set -euo pipefail
APK=${1:?caminho do jarvis.apk}
ESPERA=${2:-20}
PKG=com.josias.jarvis
OUT=/tmp/emulador; mkdir -p "$OUT"
ADB="$ANDROID_HOME/platform-tools/adb"
EMU="$ANDROID_HOME/emulator/emulator"

"$EMU" -avd teste -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect \
       -camera-back none -camera-front none > "$OUT/emulador.txt" 2>&1 &
EMU_PID=$!
trap '"$ADB" emu kill >/dev/null 2>&1 || true; kill $EMU_PID 2>/dev/null || true' EXIT

echo "esperando o emulador ligar..."
LIGOU=0
for _ in $(seq 1 200); do   # até ~7 min
  if [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; then LIGOU=1; break; fi
  if ! kill -0 $EMU_PID 2>/dev/null; then break; fi
  sleep 2
done
if [ $LIGOU != 1 ]; then
  tail -30 "$OUT/emulador.txt"
  echo "::error::o emulador não ligou (problema do runner, não do app): rode o workflow de novo"
  exit 1
fi
for s in window_animation_scale transition_animation_scale animator_duration_scale; do
  "$ADB" shell settings put global $s 0
done
echo "emulador ligado: Android $("$ADB" shell getprop ro.build.version.release | tr -d '\r'), ABIs $("$ADB" shell getprop ro.product.cpu.abilist | tr -d '\r')"

# -g: concede as permissões de tempo de execução (microfone, notificações), como no celular já configurado
"$ADB" install -r -g "$APK"
"$ADB" shell appops set $PKG SYSTEM_ALERT_WINDOW allow || true

"$ADB" logcat -c || true
"$ADB" logcat -b crash -c || true
"$ADB" shell am start -W -n $PKG/.MainActivity
echo "aberto; olhando por ${ESPERA}s..."
VIVO=1
for _ in $(seq 1 "$ESPERA"); do
  sleep 1
  if [ -z "$("$ADB" shell pidof $PKG 2>/dev/null | tr -d '\r')" ]; then VIVO=0; break; fi
done
sleep 1
"$ADB" logcat -b crash -d > "$OUT/crash.txt" 2>&1 || true
"$ADB" logcat -d > "$OUT/logcat.txt" 2>&1 || true

CAIU=0
grep -q "Process: $PKG" "$OUT/crash.txt" && CAIU=1
if [ $CAIU = 1 ] || [ $VIVO = 0 ]; then
  echo "----- logcat -b crash -----"
  cat "$OUT/crash.txt"
  if [ $CAIU = 1 ]; then
    CAUSA=$(grep -m1 -oE '[A-Za-z_.$]+(Exception|Error)\b.*' "$OUT/crash.txt" | cut -c1-200 || true)
    echo "::error::o Jarvis fechou ao abrir no emulador: ${CAUSA:-veja o log acima}"
  else
    echo "::error::o processo do Jarvis sumiu em menos de ${ESPERA}s depois de abrir (sem crash no log; veja logcat.txt no artefato emulador-log)"
  fi
  exit 1
fi
grep -q "ANR in $PKG" "$OUT/logcat.txt" && echo "::warning::o Jarvis travou (ANR) ao abrir no emulador; não bloqueia, mas vale olhar"
echo "OK: o Jarvis abriu e continuou vivo por ${ESPERA}s"
