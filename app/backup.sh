#!/data/data/com.termux/files/usr/bin/bash
# Backup do Jarvis antes de reinstalar. Rode no Termux:  bash ~/jarvis/app/backup.sh
# Copia chave de assinatura, memória e coletas para Download/jarvis-backup, gera jarvis-backup.zip
# (para o botão "Importar backup" do app novo) e imprime os dois segredos do GitHub.
set -u
RAIZ="$(cd "$(dirname "$0")/.." && pwd)"
DEST=/sdcard/Download/jarvis-backup
[ -d /sdcard/Download ] || { termux-setup-storage; sleep 5; }
[ -d /sdcard/Download ] || { echo "Sem acesso ao armazenamento: aceite a permissão e rode de novo."; exit 1; }
mkdir -p "$DEST" || exit 1
for f in app/jarvis-app.jks app/.senha app/.token memory/historico.jsonl memory/tarefas.json memory/perfil_usuario.md memory/personalidade.md memory/mapas_apps.json; do
  if [ -f "$RAIZ/$f" ]; then mkdir -p "$DEST/$(dirname "$f")"; cp -p "$RAIZ/$f" "$DEST/$f" && echo "ok  $f"; else echo "--  $f (não existe)"; fi
done
[ -d "$RAIZ/memory/coletas" ] && { mkdir -p "$DEST/memory"; cp -rp "$RAIZ/memory/coletas" "$DEST/memory/" && echo "ok  memory/coletas"; }
for f in "$RAIZ"/memory/tarefas.*.json; do [ -f "$f" ] && cp -p "$f" "$DEST/memory/"; done

# zip só com o que o app novo importa
python3 - "$RAIZ" "$DEST/jarvis-backup.zip" <<'PY'
import sys, os, zipfile
raiz, saida = sys.argv[1:3]
n = 0
with zipfile.ZipFile(saida, "w", zipfile.ZIP_DEFLATED) as z:
    for rel in ("memory/historico.jsonl", "memory/tarefas.json"):
        p = os.path.join(raiz, rel)
        if os.path.isfile(p): z.write(p, rel); n += 1
    d = os.path.join(raiz, "memory/coletas")
    if os.path.isdir(d):
        for f in sorted(os.listdir(d)):
            if os.path.isfile(os.path.join(d, f)): z.write(os.path.join(d, f), "memory/coletas/" + f); n += 1
print(f"ok  jarvis-backup.zip ({n} arquivos)")
PY

echo
if [ -f "$RAIZ/app/jarvis-app.jks" ] && [ -f "$RAIZ/app/.senha" ]; then
  base64 -w0 "$RAIZ/app/jarvis-app.jks" > "$DEST/JARVIS_KEYSTORE_B64.txt"
  echo "===== Segredos do GitHub (Settings > Secrets and variables > Actions > New repository secret) ====="
  echo "JARVIS_KEYSTORE_B64   = conteúdo do arquivo $DEST/JARVIS_KEYSTORE_B64.txt (abra, copie tudo)"
  echo "JARVIS_KEYSTORE_SENHA = $(cat "$RAIZ/app/.senha")"
else
  echo "ATENÇÃO: app/jarvis-app.jks ou app/.senha não encontrados em $RAIZ/app — sem eles o APK novo sai com chave de teste e você terá de desinstalar o antigo."
fi
echo
echo "Chaves de API: ficam dentro do app antigo e não saem dele. Anote/copie as suas antes de desinstalar."
echo "Backup em: $DEST  (guarde também fora do celular: Drive, PC)"
