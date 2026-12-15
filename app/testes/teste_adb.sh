#!/usr/bin/env bash
# Testa o cliente ADB do Jarvis (app/src/com/josias/jarvis/adb) fora do celular, contra um adbd de mentira feito com o
# código de pareamento do próprio Android (pairing_auth do AOSP) e o BoringSSL. Roda num PC Linux (não no Termux).
# Precisa de git, cmake, g++ (C++20), go (BoringSSL), openssl, java 11+ e curl. Uso: app/testes/teste_adb.sh
set -euo pipefail
AQUI=$(cd "$(dirname "$0")" && pwd); APP=$(cd "$AQUI/.." && pwd)
T=${TMPDIR:-/tmp}/jarvis-teste-adb; mkdir -p "$T"; cd "$T"
[ -d adb ] || git clone -q --depth 1 https://github.com/LineageOS/android_packages_modules_adb adb
[ -d boringssl ] || git clone -q --depth 1 https://github.com/google/boringssl boringssl
[ -f boringssl/build/libssl.a ] || { cmake -S boringssl -B boringssl/build -DCMAKE_BUILD_TYPE=Release >/dev/null; make -C boringssl/build -j"$(nproc)" ssl crypto >/dev/null; }
P=adb/pairing_auth
g++ -std=c++20 -O1 -I"$AQUI/adb/shim" -I$P/include -Iboringssl/include "$AQUI/adb/servidor.cc" $P/pairing_auth.cpp $P/aes_128_gcm.cpp \
    boringssl/build/libssl.a boringssl/build/libcrypto.a -lpthread -o servidor
[ -f srv-chave.pem ] || openssl req -x509 -newkey rsa:2048 -nodes -keyout srv-chave.pem -out srv-cert.pem -days 30 -subj /CN=adbd >/dev/null 2>&1
# o Java desktop não tem "exportKeyingMaterial" (o Android tem, em android.net.ssl.SSLSockets): o teste usa o Conscrypt
[ -f conscrypt.jar ] || curl -fsSL -o conscrypt.jar https://repo1.maven.org/maven2/org/conscrypt/conscrypt-openjdk-uber/2.5.2/conscrypt-openjdk-uber-2.5.2.jar
rm -rf classes; mkdir classes
javac --release 11 -nowarn -d classes "$APP"/src/com/josias/jarvis/adb/{Ed25519,Spake2,ChaveAdb,Pareamento,ConexaoAdb}.java \
      "$AQUI"/java/com/josias/jarvis/adb/TesteAdb.java
java -cp classes:conscrypt.jar com.josias.jarvis.adb.TesteAdb ./servidor srv-cert.pem srv-chave.pem
