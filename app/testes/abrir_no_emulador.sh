#!/usr/bin/env bash
# Liga o emulador "teste" (criado pelo workflow), instala o APK, abre a tela principal e confere se o Jarvis
# continua vivo depois de alguns segundos, em duas rodadas: instalação nova e como celular já pareado. Falha (saída 1) se o app fechar sozinho: foi o que aconteceu no PR 31,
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

# abre a tela principal, olha por $ESPERA s e falha se o processo morrer ou aparecer crash do Jarvis
abrir_e_olhar() {
  local rodada=$1
  "$ADB" shell am force-stop $PKG || true
  "$ADB" logcat -c || true
  "$ADB" logcat -b crash -c || true
  echo "=== rodada: $rodada"
  "$ADB" shell am start -W -n $PKG/.MainActivity
  echo "aberto; olhando por ${ESPERA}s..."
  local vivo=1
  for _ in $(seq 1 "$ESPERA"); do
    sleep 1
    if [ -z "$("$ADB" shell pidof $PKG 2>/dev/null | tr -d '\r')" ]; then vivo=0; break; fi
  done
  sleep 1
  local nome=${rodada// /_}
  "$ADB" logcat -b crash -d > "$OUT/crash_$nome.txt" 2>&1 || true
  "$ADB" logcat -d > "$OUT/logcat_$nome.txt" 2>&1 || true
  local caiu=0
  grep -q "Process: $PKG" "$OUT/crash_$nome.txt" && caiu=1
  if [ $caiu = 1 ] || [ $vivo = 0 ]; then
    echo "----- logcat -b crash -----"
    cat "$OUT/crash_$nome.txt"
    if [ $caiu = 1 ]; then
      local causa
      causa=$(grep -m1 -oE '[A-Za-z_.$]+(Exception|Error)\b.*' "$OUT/crash_$nome.txt" | cut -c1-200 || true)
      echo "::error::o Jarvis fechou ao abrir no emulador ($rodada): ${causa:-veja o log acima}"
    else
      echo "::error::o processo do Jarvis sumiu em menos de ${ESPERA}s depois de abrir ($rodada), sem crash no log; veja o artefato emulador-log"
    fi
    exit 1
  fi
  grep -q "ANR in $PKG" "$OUT/logcat_$nome.txt" && echo "::warning::o Jarvis travou (ANR) ao abrir no emulador ($rodada); não bloqueia, mas vale olhar"
  echo "OK ($rodada): o Jarvis abriu e continuou vivo por ${ESPERA}s"
}

# 1) como quem acabou de instalar
abrir_e_olhar "instalacao nova"

# 2) como o celular do Jorge, já pareado com a depuração sem fio: várias telas só rodam esse caminho
#    (o crash do PR 31 vinha da linha de estado da depuração, que só consulta a rede quando está pareado).
#    Marca pareado=true nas preferências do app, como root do emulador; o app não muda.
if "$ADB" root >/dev/null 2>&1 && "$ADB" wait-for-device && [ "$("$ADB" shell id -u | tr -d '\r')" = 0 ]; then
  "$ADB" shell am force-stop $PKG
  ARQ=/data/data/$PKG/shared_prefs/depuracao_sem_fio.xml
  DONO=$("$ADB" shell stat -c %u:%g /data/data/$PKG | tr -d '\r')
  ATUAL=$("$ADB" shell cat $ARQ 2>/dev/null | tr -d '\r' || true)
  python3 -I - "$ATUAL" > "$OUT/prefs_pareado.xml" <<'PY'
import re, sys
atual = sys.argv[1]
if "<map" not in atual:
    atual = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n"
atual = re.sub(r'\s*<boolean name="pareado"[^>]*/>', "", atual)
atual = atual.replace("<map/>", "<map>\n</map>")
print(atual.replace("</map>", '    <boolean name="pareado" value="true" />\n</map>'), end="")
PY
  "$ADB" shell mkdir -p /data/data/$PKG/shared_prefs
  "$ADB" push "$OUT/prefs_pareado.xml" $ARQ >/dev/null
  "$ADB" shell chown "$DONO" /data/data/$PKG/shared_prefs $ARQ
  "$ADB" shell chmod 660 $ARQ
  "$ADB" shell restorecon -R /data/data/$PKG/shared_prefs || true
  abrir_e_olhar "ja pareado"
else
  echo "::warning::sem root no emulador: pulei a rodada como celular já pareado"
fi
echo "OK: o Jarvis abriu sem fechar em todas as rodadas"
