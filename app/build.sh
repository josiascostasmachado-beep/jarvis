#!/data/data/com.termux/files/usr/bin/bash
# Compila, empacota e assina o APK do Jarvis. Uso: ./build.sh  (gera build/jarvis.apk)
set -euo pipefail
cd "$(dirname "$0")"
SDK=sdk; B=build; INICIO=$(date +%s%N)
t() { local ms=$(( ($(date +%s%N) - INICIO) / 1000000 )); printf '  %-22s %d.%03ds (acumulado)\n' "$1" $((ms/1000)) $((ms%1000)); }
rm -rf "$B"; mkdir -p "$B/classes" "$B/dex"

# o visual vem do arquivo de referência, sem alterações

ORT=lib/ort/classes.jar
javac --release 11 -Xlint:-options -cp "$SDK/android.jar:$ORT" -d "$B/classes" $(find src -name '*.java'); t "javac"
rm -rf assets; mkdir -p assets; cp modelos/melspectrogram.onnx modelos/embedding_model.onnx assets/   # modelos do openWakeWord
if [ -f modelos/voz_dono.onnx ]; then cp modelos/voz_dono.onnx assets/; else echo "  (sem modelos/voz_dono.onnx: desbloqueio por voz fica indisponível)"; fi   # verificação de voz (CAM++)
mkdir -p assets/memory; cp ../memory/perfil_usuario.md ../memory/personalidade.md ../memory/mapas_apps.json assets/memory/   # arquivos de partida (o app copia para a pasta dele)
CLASSES=$(find "$B/classes" -name '*.class')
java -cp "$SDK/d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib "$SDK/android.jar" \
     --output "$B/dex" $CLASSES $ORT; t "d8"

aapt2 compile --dir res -o "$B/res.zip"; t "aapt2 compile"   # ícone do app
aapt2 link --manifest AndroidManifest.xml -I "$SDK/android.jar" -A assets "$B/res.zip" \
     --min-sdk-version 26 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
     -o "$B/base.apk"; t "aapt2 link"

# junta classes.dex ao APK (sem o utilitário zip)
python3 - <<'PY'
import zipfile
src = zipfile.ZipFile("build/base.apk")
out = zipfile.ZipFile("build/unaligned.apk", "w", zipfile.ZIP_DEFLATED)
for i in src.infolist():
    out.writestr(i, src.read(i.filename), compress_type=i.compress_type)
out.write("build/dex/classes.dex", "classes.dex")
import glob, os
for so in sorted(glob.glob("lib/ort/jni/arm64-v8a/*.so")):  # sem compressão, para o zipalign -p alinhar
    out.write(so, "lib/arm64-v8a/" + os.path.basename(so), compress_type=zipfile.ZIP_STORED)
out.close()
PY
t "empacotar"
zipalign -f -p 4 "$B/unaligned.apk" "$B/aligned.apk"; t "zipalign"
java -jar "$SDK/apksigner.jar" sign --ks jarvis-app.jks --ks-pass file:.senha \
     --ks-key-alias jarvis --out "$B/jarvis.apk" "$B/aligned.apk"; t "apksigner"
java -jar "$SDK/apksigner.jar" verify --print-certs "$B/jarvis.apk" | head -2
ls -l "$B/jarvis.apk"
