# Jarvis

Assistente de voz pessoal (a Safira) que roda **inteiro dentro de um app Android próprio**, em Java puro sem Gradle: palavra de ativação (ONNX), reconhecimento de fala (Google, online ou offline), cérebro em Java (`app/src/com/josias/jarvis/cerebro/`), conversa pela API escolhida no app ou pelo modelo do celular (`llama-server` empacotado no APK), ações no aparelho pela Acessibilidade e pela depuração sem fio, e resposta falada.

Desde a Etapa 6 do plano (`docs/PLANO_INDEPENDENCIA_TERMUX.md`) não há mais Termux, Python, Termux:API nem Shizuku no repositório: o código antigo (`core/`, `scripts/`, `rish`, `rish2`, `install.sh`, `backup.sh` e os testes que dependiam dele) foi apagado. Ele continua no histórico do git, antes do commit da Etapa 6.

> **Instalar no celular:** a cada mudança na `main`, o GitHub compila o APK e o publica na Release **"Jarvis: APK mais recente"** (aba *Releases*). No celular, com o GitHub aberto no navegador e logado, toque em `jarvis.apk` para baixar e instalar. Link fixo: `https://github.com/josiascostasmachado-beep/jarvis/releases/latest/download/jarvis.apk`.

> Repositório **privado**. Segredos (token, senhas, chaves `.jks`) e arquivos pesados (modelos, APKs, SDK) **não** estão aqui.

## Estrutura

| Pasta/arquivo | O que é |
|---|---|
| `app/` | App Android (Java puro, sem Gradle): `src/`, `AndroidManifest.xml`, `build.sh`, `testes/` (testes Java, checagem de permissões, emulador, cliente ADB) |
| `memory/` | Perfil, personalidade da Safira e mapa de apps, empacotados no APK |
| `docs/` | Plano de independência, agente de tela e `PROGRESSO.md` (pendências) |
| `relatorios/` | Relatórios das etapas antigas (histórico) |
| `ui/` | Protótipo antigo da bolha em HTML (referência das cores do `BolhaView`) |

## Compilar

O workflow `.github/workflows/apk.yml` baixa o SDK, compila (`javac` + `d8` + `aapt2` + `apksigner`), roda os testes, abre o app num emulador e publica a Release. Com os segredos `JARVIS_KEYSTORE_B64` e `JARVIS_KEYSTORE_SENHA` o APK sai com a mesma assinatura do instalado (atualiza sem desinstalar); sem eles sai com chave de teste.

À mão, num PC Linux: coloque em `app/sdk/` o `android.jar` (API 35) e os `d8.jar`/`apksigner.jar` (build-tools 35.0.1), em `app/lib/` o `onnxruntime-android-1.32.0.aar` com `ort/classes.jar` e `ort/jni/`, e rode `cd app && ./build.sh` (gera `build/jarvis.apk`). O workflow mostra os comandos exatos.

## Atualizar sozinho

Depois de instalado uma vez, o Jarvis se atualiza pela Release `apk-mais-recente`. No cartão *Atualizar o Jarvis*, cole um token do GitHub *fine-grained* só deste repositório, com *Contents: Read-only* (fica cifrado no Android Keystore). Ele verifica a cada 6 h, por "Jarvis, atualiza" ou pelo botão; achando versão nova, só avisa. Instala quando você toca em *Instalar*: baixa, confere o sha256, o versionCode maior e a mesma chave de assinatura, e instala pela depuração sem fio (reservas: Shizuku, depois o instalador do Android). No Xiaomi, toque em *Instalar* na janela "Instalar via USB" (10 s).

## Cérebro da conversa

No cartão *Cérebro da conversa* escolha o modelo do celular, a API só nas perguntas difíceis ou a API sempre, e o provedor (Luna, que já vem marcado; Gemini, Groq, OpenRouter, OpenAI ou qualquer outro em Outro). A chave fica cifrada no app. Se a API falhar, responde o modelo do celular, se estiver baixado.

## Regras
- Um commit por tarefa concluída, em português.
