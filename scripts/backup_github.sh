#!/data/data/com.termux/files/usr/bin/bash
# Backup do Jarvis do celular para o GitHub e download da versão do GitHub para comparar.
#
# Uso no Termux (depois de "gh auth login"):
#   bash backup_github.sh            # Jarvis em ~/jarvis
#   bash backup_github.sh /outro/caminho
#
# 1. Copia o Jarvis do celular (código, Safira, memória, mapas, configs) para um ramo novo
#    backup-celular-AAAAMMDD-HHMMSS no repo privado. A main não é tocada.
# 2. Fica de fora: modelos (.gguf etc.), logs, compilados, dependências e qualquer segredo
#    (chaves, .env, keystore, tokens, senhas). Arquivo acima de 40 MB também fica de fora.
#    Se algum arquivo parecer ter chave de API dentro, ele sai do backup e aparece na lista.
# 3. Baixa (ou atualiza) a main em ~/jarvis-github, sem mexer no ~/jarvis que está rodando.
# 4. Salva em ~/jarvis-comparacao.txt o que o celular tem de diferente da main.
set -u
REPO=josiascostasmachado-beep/jarvis
ORIGEM="${1:-$HOME/jarvis}"
BAIXAR="$HOME/jarvis-github"
COMPARA="$HOME/jarvis-comparacao.txt"
LIMITE_MB=40
DATA="$(date +%Y%m%d-%H%M%S)"
RAMO="backup-celular-$DATA"

erro() { echo "ERRO: $*"; exit 1; }

# --- ferramentas e login ---
command -v git >/dev/null || erro "falta o git. Rode: pkg install -y git gh"
command -v gh  >/dev/null || erro "falta o gh. Rode: pkg install -y git gh"
gh auth status >/dev/null 2>&1 || erro "GitHub sem login. Rode: gh auth login"
gh auth setup-git >/dev/null 2>&1 || erro "não consegui ligar o git ao login do gh"

# --- onde está o Jarvis do celular ---
if [ ! -f "$ORIGEM/core/main.py" ]; then
  achado="$(find "$HOME" -maxdepth 4 -path '*/core/main.py' -not -path "$BAIXAR/*" -not -path '*/.jarvis-backup-*' 2>/dev/null | head -1)"
  [ -n "$achado" ] || erro "não achei o Jarvis (core/main.py) em $ORIGEM nem em $HOME. Passe o caminho: bash backup_github.sh /caminho"
  ORIGEM="$(dirname "$(dirname "$achado")")"
fi
ORIGEM="$(cd "$ORIGEM" && pwd)"
echo ">> Jarvis do celular: $ORIGEM"

# --- 1. backup para um ramo novo ---
TMP="$(mktemp -d "$HOME/.jarvis-backup-XXXX")" || erro "não criei a pasta temporária"
trap 'rm -rf "$TMP"' EXIT
echo ">> baixando a main para montar o backup..."
git clone -q --depth 1 "https://github.com/$REPO.git" "$TMP/repo" || erro "falha no git clone (login ou internet)"
cd "$TMP/repo" || exit 1
git checkout -q -b "$RAMO"
cp .gitignore "$TMP/ignore-main"

# troca o conteúdo pela cópia do celular (arquivos apagados no celular aparecem como apagados no ramo)
find . -mindepth 1 -maxdepth 1 ! -name .git -exec rm -rf {} +
echo ">> copiando do celular (sem modelos, logs e segredos)..."
( cd "$ORIGEM" && tar -cf - \
    --exclude=./.git --exclude='*/.git' \
    --exclude=./models --exclude=./logs --exclude=./tmp_voz --exclude=./amostras_voz \
    --exclude=./app/build --exclude=./app/sdk --exclude=./app/lib --exclude=./app/modelos --exclude=./app/assets \
    --exclude=./llama.cpp --exclude=./whisper.cpp --exclude=./openjarvis --exclude=./openjarvis_adaptado \
    --exclude=./tools --exclude=./termux-api-work --exclude=./resign --exclude=./.venv \
    --exclude='kali*' --exclude='*proot*' --exclude='__pycache__' \
    --exclude='*.gguf' --exclude='*.onnx' --exclude='*.bin' --exclude='*.safetensors' --exclude='*.pt' --exclude='*.tflite' \
    --exclude='*.apk' --exclude='*.aar' --exclude='*.dex' \
    --exclude='*.jks' --exclude='*.keystore' --exclude='*.p12' --exclude='*.pem' --exclude='*.key' \
    --exclude='.env' --exclude='.env.*' --exclude='.token' --exclude='.senha' --exclude='.git-credentials' \
    . ) | tar -xf - || erro "falha ao copiar de $ORIGEM"

# regras da main valem mesmo que o .gitignore do celular seja mais antigo
cp "$TMP/ignore-main" .git/info/exclude
git add -A
# dados de uso que a main ignora, mas que são justamente o que só existe no celular
for f in memory/historico.jsonl memory/tarefas.json memory/tarefas.*.json memory/coletas; do
  [ -e "$f" ] && git add -f -- "$f"
done

# arquivo grande demais sai
git diff --cached --name-only -z | while IFS= read -r -d '' f; do
  [ -f "$f" ] || continue
  if [ "$(wc -c < "$f")" -gt $((LIMITE_MB * 1024 * 1024)) ]; then
    git rm -q --cached -- "$f"; echo "   fora (maior que ${LIMITE_MB} MB): $f"
  fi
done

# arquivo que parece ter chave ou token dentro sai
PADRAO='(sk-[A-Za-z0-9_-]{20,}|ghp_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{30,}|gh[ousr]_[A-Za-z0-9]{30,}|AIza[0-9A-Za-z_-]{35}|xox[abpr]-[A-Za-z0-9-]{10,}|hf_[A-Za-z0-9]{30,}|-----BEGIN [A-Z ]*PRIVATE KEY)'
SUSPEITOS="$TMP/suspeitos"
git diff --cached --name-only -z | xargs -0 -r grep -lIE "$PADRAO" -- 2>/dev/null > "$SUSPEITOS"
if [ -s "$SUSPEITOS" ]; then
  while IFS= read -r f; do git rm -q --cached -- "$f"; echo "   fora (parece ter chave/token): $f"; done < "$SUSPEITOS"
fi

if git diff --cached --quiet; then
  echo ">> o celular está igual à main: nada para guardar."
else
  git -c user.name="Jarvis backup" -c user.email="backup@jarvis.local" \
      commit -q -m "Backup do celular $DATA" || erro "falha no commit"
  echo ">> enviando para o ramo $RAMO..."
  git push -q -u origin "$RAMO" || erro "falha no push (login do gh ou internet)"
  echo "ok  backup no GitHub: ramo $RAMO"
  git diff --name-status main HEAD > "$COMPARA"
  echo "ok  diferenças celular x main: $(wc -l < "$COMPARA") arquivos (lista em $COMPARA)"
  echo "    A = só no celular, D = só no GitHub, M = diferente"
  head -20 "$COMPARA"
fi
cd "$HOME" || exit 1

# --- 2. baixar/atualizar a main em ~/jarvis-github ---
if [ -d "$BAIXAR/.git" ]; then
  echo ">> atualizando $BAIXAR..."
  git -C "$BAIXAR" pull -q --ff-only || erro "não atualizei $BAIXAR (tem alteração local lá?)"
else
  [ -e "$BAIXAR" ] && erro "$BAIXAR já existe e não é um clone do git. Renomeie e rode de novo."
  echo ">> baixando a main em $BAIXAR..."
  git clone -q "https://github.com/$REPO.git" "$BAIXAR" || erro "falha ao baixar a main"
fi
echo "ok  main do GitHub em $BAIXAR ($(git -C "$BAIXAR" log -1 --format='%h %cd' --date=short))"
echo
echo "Seu $ORIGEM não foi alterado. Modelos e chaves de API continuam só no celular."
