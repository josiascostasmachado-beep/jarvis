#!/data/data/com.termux/files/usr/bin/bash
# Instala o APK pelo rish2 (via stdin: o shell do rish não lê a pasta do Termux) e libera as permissões.
set -uo pipefail
cd "$(dirname "$0")"
R=../rish2; PKG=com.josias.jarvis; APK=build/jarvis.apk
[ -f "$APK" ] || ./build.sh || exit 1
TAM=$(stat -c %s "$APK")
SAIDA=$(cat "$APK" | $R -c "/system/bin/pm install -r -S $TAM" 2>&1); echo "$SAIDA"
echo "$SAIDA" | grep -q Success || { echo "Instalação falhou (no Xiaomi: aceite o aviso na tela, ou ligue 'Instalar via USB' nas opções do desenvolvedor)"; exit 1; }
r() { echo "+ $*"; $R -c "$*"; }
r "/system/bin/cmd appops set $PKG SYSTEM_ALERT_WINDOW allow"
r "/system/bin/cmd appops set $PKG GET_USAGE_STATS allow"
r "/system/bin/cmd appops set $PKG 10008 allow"            # autoinício (Xiaomi)
r "/system/bin/cmd appops set $PKG RUN_ANY_IN_BACKGROUND allow"
r "/system/bin/pm grant $PKG android.permission.POST_NOTIFICATIONS"
r "/system/bin/pm grant $PKG android.permission.RECORD_AUDIO"
r "/system/bin/pm grant $PKG com.termux.permission.RUN_COMMAND"   # botão Ligar/Desligar do app
r "/system/bin/cmd deviceidle whitelist +$PKG"
echo "ok"
