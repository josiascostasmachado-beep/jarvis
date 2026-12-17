# Jarvis

Assistente de voz pessoal que roda **inteiro no celular (Termux, Android)**, sem nuvem: palavra de ativação ("Jarvis") dentro de um app Android próprio, reconhecimento de fala (Whisper local), LLM local (Qwen via llama.cpp), execução de ações no aparelho (Shizuku/rish) e resposta falada.

> **Novo (branch do plano de independência):** o app agora tem o cérebro dentro dele (`app/src/com/josias/jarvis/cerebro/`) e roda sem Termux, Python, Termux:API nem Shizuku. Veja `docs/PLANO_INDEPENDENCIA_TERMUX.md`. As seções abaixo sobre Termux/Python descrevem o caminho antigo, mantido até a validação no celular.

> **Instalar no celular:** a cada mudança na `main`, o GitHub compila o APK e o publica na Release **"Jarvis: APK mais recente"** (aba *Releases* do repositório). No celular, com o GitHub aberto no navegador e logado, toque em `jarvis.apk` para baixar e instalar. Link fixo: `https://github.com/josiascostasmachado-beep/jarvis/releases/latest/download/jarvis.apk`.

> **Sem Termux (2026-12-17):** instalar, guardar dados, conversar (API ou modelo do celular), dar ordens na tela e se atualizar acontecem dentro do app. O modelo do celular (0.6B ou 1.5B, para quando não há internet) vem no APK: o CI compila o `llama-server` do llama.cpp para arm64 e o app baixa o `.gguf` oficial do Qwen no cartão *Modelo do celular*, conferindo o sha256. Limpar ou desinstalar o Termux não afeta o Jarvis; antes, se quiser o histórico do Jarvis antigo em Python, rode `bash ~/jarvis/app/backup.sh` e use *Importar backup* no app.

> Repositório **privado**. Segredos (token, senhas, chaves `.jks`) e arquivos pesados (modelos, APKs, SDK) **não** estão aqui — ver "Reconstruir do zero".

## Estrutura

| Pasta/arquivo | O que é |
|---|---|
| `core/` | Python: `main.py` (laço principal), `voz.py` (ouvir/falar), `bolha.py` (cliente HTTP do app), `router.py`, `camada_acoes.py`, `android_bridge.py`, `llm_client.py`, `aprendizado.py`, `memoria.py`… |
| `app/` | App Android "bolha" (Java puro, sem Gradle): `src/`, `AndroidManifest.xml`, `build.sh`, `install.sh`, `testes/` |
| `scripts/` | `start_model.sh` / `start_servers.sh` (llama-server 0.5B e 1.5B) |
| `memory/` | Perfil, personalidade e mapa de apps (`historico.jsonl` fica fora do git) |
| `relatorios/` | Relatório de cada etapa de trabalho |
| `ui/` | Protótipo antigo da bolha em HTML |
| `rish`, `rish2` | Wrappers do shell do Shizuku (`rish_shizuku.dex` fica fora do git) |
| *(fora do git)* | `models/`, `whisper.cpp/`, `app/sdk/`, `app/lib/`, `app/modelos/`, `resign/`, `logs/`, `.venv/`, `tools/`, `*.jks`, `app/.token`, `app/.senha` |

## Reconstruir do zero

### 1. Termux e dependências
Instale **Termux, Termux:API, Termux:Widget/Styling/Tasker** (família reassinada, ver passo 6) e depois:
```bash
pkg update && pkg install git gh python openjdk-21 aapt2 apktool zipalign ffmpeg \
    termux-api llama-cpp cmake clang make gnupg curl
git clone https://github.com/<usuario>/jarvis ~/jarvis   # gh auth login antes
```
Pacote do `llama-server`: `llama-cpp` (repositório do Termux). Se o nome mudar, `pkg search llama`.

### 2. Modelos (ficam fora do git)
| Para quê | Arquivo | Destino | Origem |
|---|---|---|---|
| Classificador de ações | `qwen2.5-0.5b-instruct-q4_k_m.gguf` | `models/` | https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF |
| Conversa leve | `qwen2.5-1.5b-instruct-q4_k_m.gguf` | `models/` | https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF |
| Fala → texto (padrão) | `ggml-small-q5_1.bin` | `models/voz/whisper/` | https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin |
| Fala → texto (leve) | `ggml-base.bin` | `models/voz/whisper/` | https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin |
| Palavra de ativação | `melspectrogram.onnx`, `embedding_model.onnx` | `app/modelos/` | https://github.com/dscripka/openWakeWord/releases/tag/v0.5.1 |
| (opcional, em desuso) Piper pt-BR | `pt_BR-*-medium.onnx` | `models/voz/piper/` | https://huggingface.co/rhasspy/piper-voices (pasta `pt/pt_BR`) |

A resposta falada usa a voz padrão do Android (Google TTS pt-BR), não o Piper.

**3B (removido do celular em 07/12/2026, não é usado pelo código).** Para baixar de novo:
```bash
curl -L -o ~/jarvis/models/qwen2.5-3b-instruct-q4_k_m.gguf \
  https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf
# 2104932768 bytes; sha256 626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d
```

### 3. whisper.cpp
```bash
cd ~/jarvis && git clone https://github.com/ggml-org/whisper.cpp
cd whisper.cpp && cmake -B build && cmake --build build -j4 --config Release
# esperado: whisper.cpp/build/bin/whisper-cli
```

### 4. SDK do app e build
O `build.sh` usa `javac` + `d8` + `aapt2` + `apksigner` (sem Gradle). Coloque em `app/sdk/`:
- `android.jar` (API 35, `platform-35_r02`) e `d8.jar`, `apksigner.jar` (build-tools 35.0.1), baixados de `https://dl.google.com/android/repository/` (conferir o SHA-1 em `repository2-3.xml`);
- em `app/lib/`: `onnxruntime-android-1.32.0.aar` (Maven Central, `com.microsoft.onnxruntime:onnxruntime-android`) e, extraídos dele, `ort/classes.jar` e `ort/jni/` (as `.so`).

Crie a chave do app (uma vez) e a senha **só local**:
```bash
cd ~/jarvis/app
# gere a senha, guarde em app/.senha (chmod 600) e crie a chave com ela:
keytool -genkeypair -keystore jarvis-app.jks -alias jarvis -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass:file .senha -keypass:file .senha
./build.sh      # gera build/jarvis.apk assinado
./install.sh    # instala via rish2 e libera as permissões
```
(Se você restaurar o backup das chaves — ver abaixo — pule o `keytool`.)

**Atualizar sozinho (sem Termux):** depois de instalado uma vez, o próprio Jarvis se atualiza pela Release
`apk-mais-recente` (o GitHub Actions publica lá o APK de cada commit na main). No cartão *Atualizar o Jarvis*, cole um
token do GitHub *fine-grained* só deste repositório, com *Contents: Read-only* (fica cifrado no Android Keystore, só no
celular). Ele verifica a cada 6 h, por "Jarvis, atualiza" ou pelo botão; achando versão nova, só avisa. Instala quando
você toca em *Instalar* (ou em *Confirmar* no cartão da bolha): baixa, confere o sha256, o versionCode maior e a mesma
chave de assinatura do app instalado, e instala pela depuração sem fio (reservas: Shizuku, depois o instalador do
Android). No Xiaomi, toque em *Instalar* na janela "Instalar via USB" (10 s). O `versionCode` é a hora do commit em
minutos, então o Android nunca aceita uma versão mais velha por cima.

### 5. rish2 / Shizuku
1. Instale o app **Shizuku** e inicie-o (depuração sem fio ou adb).
2. No Shizuku: "Usar o Shizuku em apps de terminal" → exporte `rish` e `rish_shizuku.dex` para `~/jarvis/`.
3. `chmod 400 ~/jarvis/rish_shizuku.dex` (Android 14+ não carrega dex gravável).
4. `rish2` (já no repo) é o wrapper com `RISH_APPLICATION_ID=com.termux`. Teste: `~/jarvis/rish2 -c id`.

### 6. Reassinar a família Termux
Termux e seus plugins devem ser assinados **com a mesma chave**, para a família toda ter uma única assinatura. Procedimento, com a chave `jarvis-termux.jks` (fora do git):
1. Baixe os APKs (mesma arquitetura/versão) de https://github.com/termux/ — `termux-app`, `termux-api`, `termux-styling`, `termux-tasker`, `termux-widget`, `termux-gui` — para `resign/apks/`.
2. (Se precisar mexer no manifesto) `apktool d app.apk -o src && apktool b src -o app-novo.apk`.
3. `zipalign -p -f 4 entrada.apk alinhado.apk`
4. `java -jar app/sdk/apksigner.jar sign --ks resign/jarvis-termux.jks --ks-pass stdin --out assinado.apk alinhado.apk` (digite a senha; **não** coloque em arquivo versionado).
5. Desinstale as versões antigas (assinatura diferente impede atualizar por cima — faça backup antes) e instale os APKs `assinado` da família juntos.
6. Conceda as permissões do Termux:API (microfone etc.).

### 7. Subir e rodar
**Pelo app (sem abrir o Termux):** toque no ícone **Jarvis** → *Ligar Jarvis*. O app pede ao Termux (intent `RUN_COMMAND`) para rodar `scripts/jarvis.sh ligar`, que sobe o `main.py --voz --bolha` em segundo plano (saída em `logs/jarvis.out`). Uma vez só, no Termux:
```bash
echo "allow-external-apps = true" >> ~/.termux/termux.properties && termux-reload-settings
```
e conceda no app a permissão "Executar comandos no Termux" (o `install.sh` já faz isso).

**Troca de API:** no cartão *Cérebro da conversa* escolha o modelo do celular, a API só nas perguntas difíceis ou a API sempre, e o provedor (Luna, o gpt-6-luna da Experiential Labs, que já vem marcado; Gemini, Groq, OpenRouter, OpenAI, um VPS ou qualquer outro em Outro). A chave fica guardada no app; o Python a lê pela rota `/api` a cada pergunta (`core/provedor.py`), então a troca vale na hora. Se a API falhar, responde o 1.5B.

À mão, como antes:
```bash
~/jarvis/scripts/start_model.sh 0_5b     # classificador sempre no ar (porta 8001)
python3 ~/jarvis/core/main.py --voz --bolha
```
O token do app (`app/.token`) é gerado pelo Python **a cada início** (`bolha.iniciar`): o serviço recebe o novo pelo `am start-foreground-service --es token ...` (mesmo com o serviço já no ar) e o anterior deixa de valer. O servidor HTTP (127.0.0.1:8765) aceita o token **só** pelo cabeçalho `X-Jarvis-Token`; `?token=` foi removido.

Sobre o `--es token` na linha de comando do `am`: no Android 7 ou mais novo (hidepid), um app não consegue ler a linha de comando de processos de outros apps; o `am` roda no shell do Shizuku, fora do alcance de apps comuns. O token também só vive durante aquela execução do Python, então não há token persistente útil em `app/.token` além da sessão atual.

## Servidor do classificador (0.6B, porta 8001)

- Ele é **independente do Python**: `scripts/start_model.sh 0_5b` o inicia com `setsid nohup`, em sessão própria. Sobe uma vez e continua no ar quando o `main.py` sai ou leva Ctrl+C.
- O `main.py` só **confere** `/health`. Se estiver fora, a voz segue sem ele (regra fixa e heurística) e o 0.6B sobe em segundo plano para a próxima fala. Nada espera o modelo.
- O watchdog (thread do modo de ativação) verifica a cada 5 s: servidor caído → sobe de novo em segundo plano; slot preso por mais de 30 s → reinicia (no máximo 1 vez por minuto). Log em `logs/classificador.jsonl`.
- Modelo de conversa (1.5B): a voz fala "Deixa eu pensar..." se não houver resposta em 3 s e desiste em 45 s ("Demorei demais, tenta de novo daqui a pouco"); o modelo continua subindo.
- **Subir com o celular:** o Termux:Boot **não está instalado**. Se instalar (app Termux:Boot, aberto uma vez), basta criar `~/.termux/boot/jarvis.sh` com `termux-wake-lock; bash ~/jarvis/scripts/start_model.sh 0_5b`. Hoje o servidor sobe na primeira fala após o boot.

## Backup das chaves
`jarvis-termux.jks`, `jarvis-app.jks` e `app/.senha` estão num pacote criptografado com `gpg --symmetric`:
`/sdcard/Download/jarvis-chaves.tar.gpg`. **Guarde uma cópia FORA do celular** (Google Drive ou e-mail). A senha do gpg não está em nenhum arquivo — só com o dono. Restaurar:
```bash
gpg -d /sdcard/Download/jarvis-chaves.tar.gpg | tar -x -C ~/jarvis-restore/
# depois copie jarvis-app.jks e .senha para app/, jarvis-termux.jks para resign/
```
Se a chave do Termux for perdida, é preciso reinstalar a família inteira com uma chave nova (perde os dados do Termux).

## Regras
- Desbloqueio do celular **nunca** por voz.
- Um commit por tarefa concluída, em português; push no fim da tarefa.

## Loop de trabalho autônomo (`core/loop_trabalho.py`)

O Jarvis segue tarefas de projetos sozinho, em rodadas, usando Termux, `gh`, Claude Code (`claude -p`) e a API de chat.
Desligado por padrão: diga "liga o modo trabalho". Limites, pausa em falha e confirmação do Jorge para ação
irreversível ou que gasta créditos estão descritos no topo do arquivo. Teste: `python3 app/testes/teste_loop_trabalho.py`.
