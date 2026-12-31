#!/data/data/com.termux/files/usr/bin/bash
# Compila, empacota e assina o APK do Jarvis. Uso: ./build.sh  (gera build/jarvis.apk)
set -euo pipefail
cd "$(dirname "$0")"
SDK=sdk; B=build; INICIO=$(date +%s%N)
t() { local ms=$(( ($(date +%s%N) - INICIO) / 1000000 )); printf '  %-22s %d.%03ds (acumulado)\n' "$1" $((ms/1000)) $((ms%1000)); }
rm -rf "$B"; mkdir -p "$B/classes" "$B/dex"

# o visual vem do arquivo de referência, sem alterações

ORT=lib/ort/classes.jar
# Shizuku (reserva da depuração sem fio): biblioteca do Maven Central, conferida pelo sha256
SHZ_V=13.1.5; mkdir -p lib/shizuku
for par in api:4def9bde498ef8626614c2fc5db9af4749c86f16f6c33e3f5658d35e70bab59b \
           provider:b0f18cd9812464ec171c53cac93a819fe411718a3965c311f01eb4de265381b3 \
           aidl:33fe7191cdd69fcb66d649264f3b0c47acb2f3d6343afc05b98dbbff6f221963 \
           shared:4659642c9339be0a26e9c65bb8648f7ad6d8f4a465f557993ccbc78802381635; do
  n=${par%%:*}; h=${par#*:}
  [ -f "lib/shizuku/$n.jar" ] && continue
  curl -fsSL -o "lib/shizuku/$n.aar" "https://repo1.maven.org/maven2/dev/rikka/shizuku/$n/$SHZ_V/$n-$SHZ_V.aar"
  echo "$h  lib/shizuku/$n.aar" | sha256sum -c - >/dev/null || { echo "sha256 errado em shizuku/$n"; rm -f "lib/shizuku/$n.aar"; exit 1; }
  python3 -c "import zipfile,sys; open(sys.argv[2],'wb').write(zipfile.ZipFile(sys.argv[1]).read('classes.jar'))" "lib/shizuku/$n.aar" "lib/shizuku/$n.jar"
  rm -f "lib/shizuku/$n.aar"
done
SHZ="lib/shizuku/api.jar:lib/shizuku/provider.jar:lib/shizuku/aidl.jar:lib/shizuku/shared.jar"
javac --release 11 -Xlint:-options -cp "$SDK/android.jar:$ORT:$SHZ" -d "$B/classes" $(find src -name '*.java'); t "javac"
rm -rf assets; mkdir -p assets; cp modelos/melspectrogram.onnx modelos/embedding_model.onnx assets/   # modelos do openWakeWord
if [ -f modelos/voz_dono.onnx ]; then cp modelos/voz_dono.onnx assets/; else echo "  (sem modelos/voz_dono.onnx: desbloqueio por voz fica indisponível)"; fi   # verificação de voz (CAM++)
# versão: o commit e a hora dele (o Jarvis compara com a Release para se atualizar). versionCode = minutos desde 1970
# pela hora do commit: sempre cresce na main e o Android recusa instalar um mais velho por cima.
COMMIT=${GITHUB_SHA:-$(git -C .. rev-parse HEAD 2>/dev/null || echo "")}
TEMPO=$(git -C .. log -1 --format=%ct "${COMMIT:-HEAD}" 2>/dev/null || date +%s)
VC=$(( TEMPO / 60 ))
printf 'commit=%s\ntempo=%s\nversionCode=%s\n' "$COMMIT" "$TEMPO" "$VC" > assets/versao.txt
echo "  versão: commit ${COMMIT:0:7}, versionCode $VC"
[ -f lib/llama/arm64-v8a/libllama_server.so ] || echo "  (sem lib/llama/arm64-v8a/libllama_server.so: o modelo do celular fica indisponível)"
[ -f lib/sd/arm64-v8a/libsd_cli.so ] || echo "  (sem lib/sd/arm64-v8a/libsd_cli.so: o gerador de poses da Safira fica indisponível)"
mkdir -p assets/rosto assets/rosto_rosa; cp rosto/*.webp assets/rosto/; cp rosto_rosa/*.webp assets/rosto_rosa/; mkdir -p assets/rosto_ruivo; cp rosto_ruivo/*.webp assets/rosto_ruivo/
mkdir -p assets/corpo; cp corpo/*.webp assets/corpo/   # o corpo inteiro: as roupas que vêm com o app (azul e rosa)   # a ilustração do rosto da Safira (quadros em camadas; azul e rosa)
mkdir -p assets/memory; cp ../memory/perfil_usuario.md ../memory/personalidade.md ../memory/mapas_apps.json assets/memory/   # arquivos de partida (o app copia para a pasta dele)
CLASSES=$(find "$B/classes" -name '*.class')
java -cp "$SDK/d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib "$SDK/android.jar" \
     --output "$B/dex" $CLASSES $ORT ${SHZ//:/ }; t "d8"

aapt2 compile --dir res -o "$B/res.zip"; t "aapt2 compile"   # ícone do app
aapt2 link --manifest AndroidManifest.xml -I "$SDK/android.jar" -A assets "$B/res.zip" \
     --min-sdk-version 26 --target-sdk-version 35 --version-code "$VC" --version-name "1.0-${COMMIT:0:7}" \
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
# ONNX Runtime e o llama-server do modelo do celular (lib/llama, compilado pelo CI; sem ele o app só não tem o modelo local)
for so in sorted(glob.glob("lib/ort/jni/arm64-v8a/*.so") + glob.glob("lib/llama/arm64-v8a/*.so") + glob.glob("lib/sd/arm64-v8a/*.so")):  # sem compressão, para o zipalign -p alinhar
    # o sd-cli (gerador de poses, 52 MB) vai comprimido: com extractNativeLibs o Android extrai ao instalar, e o APK
    # que o Jarvis baixa para se atualizar fica ~35 MB menor
    comp = zipfile.ZIP_DEFLATED if os.path.basename(so) == "libsd_cli.so" else zipfile.ZIP_STORED
    out.write(so, "lib/arm64-v8a/" + os.path.basename(so), compress_type=comp)
out.close()
PY
t "empacotar"
zipalign -f -p 4 "$B/unaligned.apk" "$B/aligned.apk"; t "zipalign"
java -jar "$SDK/apksigner.jar" sign --ks jarvis-app.jks --ks-pass file:.senha \
     --ks-key-alias jarvis --out "$B/jarvis.apk" "$B/aligned.apk"; t "apksigner"
java -jar "$SDK/apksigner.jar" verify --print-certs "$B/jarvis.apk" | head -2
ls -l "$B/jarvis.apk"
