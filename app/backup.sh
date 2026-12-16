#!/data/data/com.termux/files/usr/bin/bash
# Backup do Jarvis antes de reinstalar. Rode no Termux:  bash ~/jarvis/app/backup.sh
# Copia chave de assinatura, memória e coletas para Download/jarvis-backup, gera jarvis-backup.zip
# (para o botão "Importar backup" do app novo). A chave de assinatura, a senha dela e o token do GitHub NÃO vão em
# texto puro: entram num pacote cifrado (AES-256, senha que você escolhe na hora): jarvis-segredos.tar.enc.
# Para abrir:  openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -in jarvis-segredos.tar.enc | tar -x
set -uo pipefail
RAIZ="$(cd "$(dirname "$0")/.." && pwd)"
DEST=/sdcard/Download/jarvis-backup
[ -d /sdcard/Download ] || { termux-setup-storage; sleep 5; }
[ -d /sdcard/Download ] || { echo "Sem acesso ao armazenamento: aceite a permissão e rode de novo."; exit 1; }
mkdir -p "$DEST" || exit 1
for f in memory/historico.jsonl memory/tarefas.json memory/perfil_usuario.md memory/personalidade.md memory/mapas_apps.json; do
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
SEGREDOS=()
for f in app/jarvis-app.jks app/.senha app/.token; do [ -f "$RAIZ/$f" ] && SEGREDOS+=("$f"); done
if [ ${#SEGREDOS[@]} -gt 0 ]; then
  command -v openssl >/dev/null || { echo "Falta o openssl (pkg install openssl): sem ele a chave e o token NÃO são copiados."; exit 1; }
  read -r -s -p "Senha para cifrar a chave de assinatura e o token (não aparece na tela): " S1; echo
  read -r -s -p "Repita a senha: " S2; echo
  [ -n "$S1" ] && [ "$S1" = "$S2" ] || { echo "Senhas vazias ou diferentes: chave e token NÃO foram copiados. Rode de novo."; exit 1; }
  rm -f "$DEST/jarvis-segredos.tar.enc"
  # a senha vai por variável de ambiente (-pass env:), não pela linha de comando, que outros processos podem ler
  tar -C "$RAIZ" -c "${SEGREDOS[@]}" | JARVIS_BKP_SENHA="$S1" openssl enc -aes-256-cbc -pbkdf2 -iter 600000 -salt -pass env:JARVIS_BKP_SENHA -out "$DEST/jarvis-segredos.tar.enc" \
    || { rm -f "$DEST/jarvis-segredos.tar.enc"; echo "Falhou ao cifrar: nada foi copiado."; exit 1; }
  unset S1 S2
  echo "ok  jarvis-segredos.tar.enc (${SEGREDOS[*]})"
  echo "Para usar o APK com a mesma assinatura, depois de abrir o pacote, cadastre nos segredos do GitHub (Settings > Secrets > Actions):"
  echo "  JARVIS_KEYSTORE_B64   = saída de: base64 -w0 app/jarvis-app.jks"
  echo "  JARVIS_KEYSTORE_SENHA = conteúdo de app/.senha"
else
  echo "ATENÇÃO: app/jarvis-app.jks, app/.senha e app/.token não encontrados em $RAIZ/app — sem a chave o APK novo sai com chave de teste e você terá de desinstalar o antigo."
fi
echo
echo "Chaves de API: ficam dentro do app antigo e não saem dele. Anote/copie as suas antes de desinstalar."
echo "Backup em: $DEST  (guarde também fora do celular: Drive, PC)"
