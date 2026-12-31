#!/usr/bin/env bash
# Liga o emulador "teste" (criado pelo workflow), instala o APK, abre o chat (ícone) e a configuração e confere se o Jarvis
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
  "$ADB" shell am start -W -n $PKG/.MainActivity   # o ícone (agora abre o chat)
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

# a tela atual tem esse texto (texto ou descrição)? Tenta algumas vezes: o uiautomator falha se a tela ainda mexe
tem_na_tela() {
  for _ in 1 2 3 4 5 6; do
    if "$ADB" shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && "$ADB" shell cat /sdcard/ui.xml > "$OUT/ui.xml" 2>/dev/null \
       && grep -q "$1" "$OUT/ui.xml"; then return 0; fi
    sleep 2
  done
  return 1
}

# o emulador do GitHub às vezes mostra "System UI isn't responding" por cima do app (não é o Jarvis):
# toca em "Wait" e fecha os avisos do sistema antes de olhar a tela de novo
fechar_aviso_sistema() {
  grep -q "isn't responding" "$OUT/ui.xml" 2>/dev/null || return 1
  echo "::warning::aviso do sistema por cima do app (System UI isn't responding); tocando em Wait"
  local xy
  xy=$(python3 -I - "$OUT/ui.xml" <<'PY3'
import re, sys
xml = open(sys.argv[1], encoding="utf-8").read()
m = re.search(r'text="Wait"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
if m:
    x1, y1, x2, y2 = map(int, m.groups())
    print((x1 + x2) // 2, (y1 + y2) // 2)
PY3
)
  [ -n "$xy" ] && "$ADB" shell input tap $xy
  "$ADB" shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true
  sleep 3
  return 0
}

# toca no centro do elemento com essa descrição (content-desc)
tocar_descricao() {
  local xy
  xy=$(python3 -I - "$OUT/ui.xml" "$1" <<'PY2'
import re, sys
xml = open(sys.argv[1], encoding="utf-8").read()
m = re.search(r'content-desc="' + re.escape(sys.argv[2]) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
if m:
    x1, y1, x2, y2 = map(int, m.groups())
    print((x1 + x2) // 2, (y1 + y2) // 2)
PY2
)
  [ -n "$xy" ] && "$ADB" shell input tap $xy
}

# o ícone abre o chat; a engrenagem leva à configuração (os cartões) e o voltar traz o chat de novo.
# Instalação nova começa no Jarvis original (sem a Safira): o chat e a configuração dizem "o Jarvis".
conferir_telas() {
  "$ADB" shell am force-stop $PKG || true
  "$ADB" shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1   # como tocar no ícone
  sleep 3
  if ! tem_na_tela 'Mensagem para o Jarvis'; then
    # o emulador do GitHub às vezes demora (abertura a frio de 7 s ou mais): abre de novo uma vez antes de dar erro
    echo "::warning::o chat não apareceu na primeira abertura; abrindo de novo"
    cp "$OUT/ui.xml" "$OUT/ui_primeira_tentativa.xml" 2>/dev/null || true
    "$ADB" shell am force-stop $PKG || true
    "$ADB" shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
    sleep 8
    tem_na_tela 'Mensagem para o Jarvis' || { fechar_aviso_sistema && tem_na_tela 'Mensagem para o Jarvis'; } || {
      # o artefato nem sempre dá para baixar: mostra no log o que estava na tela
      echo "----- tela (textos e descrições) -----"
      grep -oE '(text|content-desc|package)="[^"]+"' "$OUT/ui.xml" 2>/dev/null | sort -u | head -60 || true
      echo "----- atividade em primeiro plano -----"
      "$ADB" shell dumpsys activity activities 2>/dev/null | grep -m3 -E 'mResumedActivity|topResumedActivity' || true
      echo "::error::o ícone não abriu o chat com o Jarvis original"; exit 1; }
  fi
  echo "OK: o ícone abriu o chat"
  tocar_descricao "Configuração" || { echo "::error::não achei a engrenagem da configuração no chat"; exit 1; }
  sleep 2
  tem_na_tela 'Chat com o Jarvis' || { echo "::error::a engrenagem não abriu a configuração"; exit 1; }
  echo "OK: a engrenagem abriu a configuração"
  "$ADB" shell input keyevent KEYCODE_BACK
  sleep 2
  tem_na_tela 'Mensagem para o Jarvis' || { echo "::error::voltar da configuração não trouxe o chat"; exit 1; }
  echo "OK: voltar trouxe o chat"
  "$ADB" shell am force-stop $PKG
  "$ADB" shell am start -W -n $PKG/.ConfiguracaoActivity >/dev/null   # como a notificação "toque para ligar", sem o chat embaixo
  sleep 2
  "$ADB" shell input keyevent KEYCODE_BACK
  sleep 2
  tem_na_tela 'Mensagem para o Jarvis' || { echo "::error::voltar da configuração aberta sozinha não abriu o chat"; exit 1; }
  echo "OK: configuração aberta sozinha volta para o chat"
  [ -z "$("$ADB" shell pidof $PKG 2>/dev/null | tr -d '\r')" ] && { echo "::error::o Jarvis fechou ao trocar de tela"; exit 1; }
  "$ADB" logcat -b crash -d | grep -q "Process: $PKG" && { "$ADB" logcat -b crash -d; echo "::error::o Jarvis fechou ao trocar de tela"; exit 1; }
  return 0
}

# grava um arquivo de preferências do app (como root do emulador): $1 = nome sem .xml, $2 = linhas dentro do <map>
gravar_pref() {
  local arq=/data/data/$PKG/shared_prefs/$1.xml dono
  dono=$("$ADB" shell stat -c %u:%g /data/data/$PKG | tr -d '\r')
  printf "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n%s\n</map>\n" "$2" > "$OUT/pref_$1.xml"
  "$ADB" shell mkdir -p /data/data/$PKG/shared_prefs
  "$ADB" push "$OUT/pref_$1.xml" $arq >/dev/null
  "$ADB" shell chown "$dono" /data/data/$PKG/shared_prefs $arq
  "$ADB" shell chmod 660 $arq
  "$ADB" shell restorecon -R /data/data/$PKG/shared_prefs || true
}

# toca no centro do elemento com esse texto
tocar_texto() {
  local xy
  xy=$(python3 -I - "$OUT/ui.xml" "$1" <<'PY4'
import re, sys
xml = open(sys.argv[1], encoding="utf-8").read()
m = re.search(r'text="' + re.escape(sys.argv[2]) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
if m:
    x1, y1, x2, y2 = map(int, m.groups())
    print((x1 + x2) // 2, (y1 + y2) // 2)
PY4
)
  if [ -n "$xy" ]; then "$ADB" shell input tap $xy; else echo "::warning::não achei \"$1\" na tela"; fi
}

# vídeo curto da prévia falando (3 s): 24 quadros seguidos (20 por segundo) num print só, para ver a fluidez, e a
# diferença entre quadros vizinhos (saltos aparecem como números bem maiores que os outros)
gravar_video_rosto() {
  "$ADB" shell screenrecord --time-limit 3 --size 540x1200 /sdcard/rosto.mp4 >/dev/null 2>&1 || { echo "::warning::screenrecord falhou"; return 0; }
  "$ADB" pull /sdcard/rosto.mp4 "$OUT/rosto.mp4" >/dev/null 2>&1 || { echo "::warning::sem o vídeo do rosto"; return 0; }
  echo "rosto: vídeo de $(stat -c %s "$OUT/rosto.mp4" 2>/dev/null) bytes"
  command -v ffmpeg >/dev/null || sudo apt-get install -y -qq ffmpeg >/dev/null 2>&1 || true
  command -v ffmpeg >/dev/null || { echo "::warning::sem ffmpeg para o vídeo do rosto"; return 0; }
  python3 -m pip install --quiet --disable-pip-version-check pillow >/dev/null 2>&1 || true
  rm -rf "$OUT/qv"; mkdir -p "$OUT/qv"
  ffmpeg -loglevel error -i "$OUT/rosto.mp4" -vf "fps=20,crop=220:220:160:290" "$OUT/qv/q%03d.png" || { echo "::warning::ffmpeg não leu o vídeo"; return 0; }
  echo "rosto: $(ls "$OUT/qv" | wc -l) quadros extraídos"
  python3 -I - "$OUT/qv" "$OUT/rosto_6_video.png" <<'PY6' || true
import glob, sys
from PIL import Image, ImageChops, ImageStat
fs = sorted(glob.glob(sys.argv[1] + "/q*.png"))
fs = fs[6:30] if len(fs) > 30 else fs[:24]
if not fs: sys.exit(0)
ims = [Image.open(f).convert("RGB") for f in fs]
dif = [round(sum(ImageStat.Stat(ImageChops.difference(a, b)).mean) / 3, 2) for a, b in zip(ims, ims[1:])]
print("rosto: video", len(fs), "quadros; diferença entre vizinhos:", dif)
W = Image.new("RGB", (6 * 180, 4 * 180))
for i, im in enumerate(ims): W.paste(im.resize((180, 180)), ((i % 6) * 180, (i // 6) * 180))
W.save(sys.argv[2])
PY6
}

# uma roupa de teste para o corpo inteiro (boneco simples, fundo transparente): o app só mostra o que estiver em corpo/
por_roupa_teste() {
  python3 -I - "$OUT/roupa_teste.png" <<'PY7'
import struct, sys, zlib
W, H = 360, 640
px = bytearray(W * H * 4)
def ret(x0, y0, x1, y1, c):
    for y in range(max(0, y0), min(H, y1)):
        for x in range(max(0, x0), min(W, x1)):
            i = (y * W + x) * 4; px[i:i + 4] = bytes(c)
def circ(cx, cy, r, c):
    for y in range(cy - r, cy + r):
        for x in range(cx - r, cx + r):
            if (x - cx) ** 2 + (y - cy) ** 2 <= r * r and 0 <= x < W and 0 <= y < H:
                i = (y * W + x) * 4; px[i:i + 4] = bytes(c)
ret(120, 60, 240, 330, (30, 40, 110, 255))        # cabelo
circ(180, 105, 52, (250, 214, 190, 255))          # rosto
ret(165, 150, 195, 175, (250, 214, 190, 255))     # pescoço
ret(120, 170, 240, 360, (25, 25, 30, 255))        # jaqueta
ret(150, 172, 210, 355, (240, 240, 245, 255))     # camiseta
ret(100, 180, 122, 350, (25, 25, 30, 255)); ret(238, 180, 260, 350, (25, 25, 30, 255))  # braços
ret(130, 360, 176, 590, (60, 90, 160, 255)); ret(184, 360, 230, 590, (60, 90, 160, 255))  # jeans
ret(122, 590, 178, 615, (245, 245, 245, 255)); ret(182, 590, 238, 615, (245, 245, 245, 255))  # tênis
raw = b"".join(b"\x00" + bytes(px[y * W * 4:(y + 1) * W * 4]) for y in range(H))
def chunk(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
open(sys.argv[1], "wb").write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", W, H, 8, 6, 0, 0, 0))
                              + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))
PY7
  printf '{"lista":[{"nome":"Dia a dia","arquivo":"teste.png"}],"atual":"Dia a dia","pijamaNoite":true}' > "$OUT/roupas.json"
  local d=/data/data/$PKG/files/jarvis/corpo dono
  dono=$("$ADB" shell stat -c %u:%g /data/data/$PKG | tr -d '\r')
  "$ADB" shell mkdir -p $d
  "$ADB" push "$OUT/roupa_teste.png" $d/teste.png >/dev/null
  "$ADB" push "$OUT/roupas.json" $d/roupas.json >/dev/null
  "$ADB" shell chown -R "$dono" /data/data/$PKG/files
  "$ADB" shell restorecon -R /data/data/$PKG/files || true
}

# rosto anime da Safira: liga o cartão, abre a configuração no cartão "Rosto da Safira", tira prints da prévia em alguns
# estados e da bolha com o rosto; falha se o Jarvis fechar. Os prints vão para o log (base64) e para o artefato.
conferir_rosto() {
  "$ADB" shell am force-stop $PKG
  gravar_pref rosto '    <boolean name="ligado" value="true" />
    <boolean name="perguntou" value="true" />'
  gravar_pref identidade '    <string name="modo">safira</string>'
  # as roupas que vêm com o app (dia a dia, biquíni, pijama) já entraram na primeira abertura; sem elas, o boneco de teste
  "$ADB" shell ls /data/data/$PKG/files/jarvis/corpo/ 2>/dev/null | grep -q padrao_dia_a_dia || { echo "::warning::sem as roupas do app"; por_roupa_teste; }
  "$ADB" shell "am start -W -n $PKG/.ConfiguracaoActivity --es cartao 'Rosto da Safira'" >/dev/null || echo "::warning::am start do cartão do rosto falhou"
  sleep 4
  "$ADB" exec-out screencap -p > "$OUT/rosto_1_cartao.png" || true
  if tem_na_tela 'Falando'; then
    tocar_texto 'Falando'; sleep 1.2; "$ADB" exec-out screencap -p > "$OUT/rosto_2_falando.png" || true
    gravar_video_rosto
    tocar_texto 'Ouvindo'; sleep 1.5; "$ADB" exec-out screencap -p > "$OUT/rosto_3_ouvindo.png" || true
    "$ADB" shell input swipe 900 1110 150 1110 300; sleep 0.6   # os botões de estado rolam: o Feliz fica no fim
    tem_na_tela 'Feliz' >/dev/null || true
    tocar_texto 'Feliz'; sleep 0.8; "$ADB" exec-out screencap -p > "$OUT/rosto_4_feliz.png" || true
    if tem_na_tela 'Piscadinha'; then tocar_texto 'Piscadinha'; sleep 0.4; "$ADB" exec-out screencap -p > "$OUT/rosto_6_piscadinha.png" || true; fi
    if tem_na_tela 'Rosa'; then tocar_texto 'Rosa'; sleep 1.2; "$ADB" exec-out screencap -p > "$OUT/rosto_7_rosa.png" || true; fi
    if tem_na_tela 'Ruivo'; then tocar_texto 'Ruivo'; sleep 1.2; "$ADB" exec-out screencap -p > "$OUT/rosto_7b_ruivo.png" || true; fi
    # o corpo inteiro no cartão (mais abaixo): rola até "Adicionar roupa"
    for _ in 1 2 3 4; do tem_na_tela 'Adicionar roupa' && break; "$ADB" shell input swipe 540 1700 540 900 300; sleep 1; done
    if tem_na_tela 'Adicionar roupa'; then "$ADB" shell input swipe 540 1200 540 1000 200; sleep 1.5; "$ADB" exec-out screencap -p > "$OUT/rosto_8_corpo_cartao.png" || true
    else echo "::warning::não achei o corpo inteiro no cartão"; fi
    "$ADB" logcat -d | grep -E "rosto: [0-9]+ fps" | tail -3 || true
  else
    echo "::warning::não achei os botões da prévia do rosto"
  fi
  [ -n "$("$ADB" shell pidof $PKG 2>/dev/null | tr -d '\r')" ] || { "$ADB" logcat -b crash -d; echo "::error::o cartão do rosto fechou o Jarvis"; exit 1; }
  "$ADB" logcat -b crash -d | grep -q "Process: $PKG" && { "$ADB" logcat -b crash -d; echo "::error::o cartão do rosto fechou o Jarvis"; exit 1; }
  echo "OK: o cartão do rosto abriu"
  # a bolha com o rosto: liga o Jarvis e vai para a tela inicial
  "$ADB" shell am start -W -n $PKG/.ConfiguracaoActivity --ez ligar true >/dev/null || echo "::warning::am start ligar falhou"
  sleep 6
  "$ADB" shell input keyevent KEYCODE_HOME
  sleep 4
  "$ADB" exec-out screencap -p > "$OUT/rosto_5_bolha.png" || true
  "$ADB" logcat -b crash -d | grep -q "Process: $PKG" && { "$ADB" logcat -b crash -d; echo "::error::a bolha com o rosto fechou o Jarvis"; exit 1; }
  "$ADB" logcat -d | grep -E "rosto:|bolha vis" | tail -8 || true
  # toque na bolinha: a bolha grande com o corpo inteiro (a bolinha fica à direita, a 40% da altura)
  local tam dens bx by pos
  tam=$("$ADB" shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1); dens=$("$ADB" shell wm density | grep -oE '[0-9]+' | tail -1)
  bx=$(( ${tam%x*} - (4 + 32) * dens / 160 )); by=$(( ${tam#*x} * 40 / 100 + 46 * dens / 160 ))
  # onde a bolinha está de verdade (o serviço anota ao mostrar): centro do orbe = x + largura/2, y + 46 dp
  pos=$("$ADB" logcat -d | grep -oE 'bolha visível \(app\) em -?[0-9]+,[0-9]+ [0-9]+x[0-9]+' | tail -1 | grep -oE '\-?[0-9]+,[0-9]+ [0-9]+' || true)
  if [ -n "$pos" ]; then
    local px=${pos%%,*} resto=${pos#*,}; local py=${resto%% *} pw=${resto##* }
    bx=$(( px + pw / 2 )); by=$(( py + 46 * dens / 160 ))
  fi
  for desvio in 0 24 48; do   # a janela pode contar a partir de baixo da barra de status
    echo "tocando na bolinha em $bx,$(( by + desvio * dens / 160 ))"
    "$ADB" shell input tap $bx $(( by + desvio * dens / 160 )); sleep 3
    "$ADB" logcat -d | grep -q "modo app -> home" && break
  done
  "$ADB" exec-out screencap -p > "$OUT/rosto_9_corpo_bolha.png" || true
  "$ADB" logcat -d | grep -E "modo app -> home" | tail -2 | grep . || echo "::warning::o toque não abriu a bolha grande"
  "$ADB" logcat -b crash -d | grep -q "Process: $PKG" && { "$ADB" logcat -b crash -d; echo "::error::a bolha com o corpo fechou o Jarvis"; exit 1; }
  "$ADB" shell input tap $(( ${tam%x*} / 2 )) $(( ${tam#*x} / 2 )); sleep 1   # fecha a bolha grande
  "$ADB" shell am start -W -n $PKG/.MainActivity >/dev/null || true
  sleep 3
  "$ADB" exec-out screencap -p > "$OUT/rosto_9b_corpo_chat.png" || true
  "$ADB" logcat -b crash -d | grep -q "Process: $PKG" && { "$ADB" logcat -b crash -d; echo "::error::o chat com o corpo fechou o Jarvis"; exit 1; }
  echo "OK: o corpo inteiro abriu na bolha e no chat"
  "$ADB" shell cat /data/data/$PKG/shared_prefs/rosto.xml /data/data/$PKG/shared_prefs/identidade.xml || true
  echo "OK: a bolha com o rosto não fechou o Jarvis"
  # poses da Safira: o cartão do gerador abre e o sd-cli veio no APK (gerar mesmo não dá: emulador x86 sem o modelo de 1,9 GB)
  "$ADB" shell am force-stop $PKG; sleep 1   # o cartão só é procurado ao abrir a tela de novo
  "$ADB" shell "am start -W -n $PKG/.ConfiguracaoActivity --es cartao 'Poses da Safira'" >/dev/null || echo "::warning::am start do cartão das poses falhou"
  sleep 4
  "$ADB" exec-out screencap -p > "$OUT/rosto_10_poses.png" || true
  tem_na_tela 'Baixar o gerador' >/dev/null && echo "OK: o cartão Poses da Safira mostra o download" || echo "::warning::não achei o botão Baixar o gerador"
  "$ADB" logcat -b crash -d | grep -q "Process: $PKG" && { "$ADB" logcat -b crash -d; echo "::error::o cartão das poses fechou o Jarvis"; exit 1; }
  local apkdir
  apkdir=$("$ADB" shell pm path $PKG | head -1 | sed 's/^package://; s#/base.apk.*##' | tr -d '\r')
  echo "APK instalado em: $apkdir"
  "$ADB" shell "ls -l $apkdir/lib/arm64/" || true
  "$ADB" shell "[ -x $apkdir/lib/arm64/libsd_cli.so ]" && echo "OK: o sd-cli veio no APK e ficou executável" || echo "::warning::não achei o libsd_cli.so executável no APK instalado"
  "$ADB" shell "$apkdir/lib/arm64/libsd_cli.so --version 2>&1 | head -3" || echo "::warning::o sd-cli não rodou no emulador (tradução ARM)"
  # prints no log, menores (o artefato nem sempre sobe)
  python3 -m pip install --quiet --disable-pip-version-check pillow >/dev/null 2>&1 || true
  for f in "$OUT"/rosto_*.png; do
    [ -s "$f" ] || continue
    echo "=== PRINT $(basename "$f")"
    python3 -I - "$f" <<'PY5' || base64 -w0 "$f"
import base64, io, sys
from PIL import Image
im = Image.open(sys.argv[1]).convert("RGB")
im.thumbnail((540, 1200))
b = io.BytesIO(); im.save(b, "JPEG", quality=82)
print(base64.b64encode(b.getvalue()).decode())
PY5
    echo
    echo "=== FIM $(basename "$f")"
  done
}

# 1) como quem acabou de instalar
abrir_e_olhar "instalacao nova"
conferir_telas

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
  "$ADB" shell am start -W -n $PKG/.ConfiguracaoActivity   # a configuração tem as linhas que só rodam quando pareado
  sleep 5
  [ -n "$("$ADB" shell pidof $PKG 2>/dev/null | tr -d '\r')" ] || { "$ADB" logcat -b crash -d; echo "::error::a configuração fechou o Jarvis (ja pareado)"; exit 1; }
  echo "OK (ja pareado): a configuração abriu"
  conferir_rosto
else
  echo "::warning::sem root no emulador: pulei a rodada como celular já pareado"
fi
echo "OK: o Jarvis abriu sem fechar em todas as rodadas"

# o modelo do celular (llama-server do APK) carrega e responde? Só com o .gguf leve baixado pelo workflow.
if [ -n "${MODELO_GGUF:-}" ] && [ -s "$MODELO_GGUF" ]; then
  bash "$(dirname "$0")/modelo_no_emulador.sh" "$APK" "$MODELO_GGUF"
else
  echo "::warning::sem MODELO_GGUF: pulei o teste do modelo do celular"
fi
