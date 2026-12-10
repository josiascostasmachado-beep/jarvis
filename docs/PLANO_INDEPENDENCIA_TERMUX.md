# Plano: Jarvis independente do Termux

**Meta (pedido do Jorge):** o app roda sozinho no celular, sem Termux, Python, Termux:API nem Shizuku.
**Situação hoje (main):** o app Java faz a bolha, a palavra de ativação (ONNX), o TTS, o reconhecimento de comando (Google), o estado de bloqueio e a tela de ativação. Todo o resto roda no Termux: `core/*.py`, `llama-server` (Qwen 0.5B/1.5B), Whisper, e o controle da tela via `rish2` (Shizuku). O app só liga o Python pelo intent `RUN_COMMAND`.

> Este é um plano, não foi testado no aparelho. Os pontos marcados no §5 só dá para confirmar no seu celular (Redmi Note 14 4G, HyperOS 3, Android 16).

## 1. Mapa das dependências

| Hoje usa | Para quê | Substituto dentro do app | Perde algo? |
|---|---|---|---|
| Python (`main`, `router`, `tarefas`, `aprendizado`, `memoria`, `clima`, `conversa`, `provedor`) | Cérebro: roteamento, roteiros, aprendizado, clima, chamada de API | Reescrever em Java (~3,5 mil linhas) | Não |
| `llama-server` + Qwen 0.5B/1.5B | Conversa e classificação de ações | (a) API na nuvem, que o app já guarda (PR 3); (b) `llama-server` compilado para Android e empacotado no APK, com o modelo baixado pelo app | Offline só com o pacote opcional (b) |
| Whisper + ffmpeg + `termux-microphone-record` | Ativação/comando por voz (caminho antigo) | Já substituído: ONNX de ativação e `SpeechRecognizer` estão no app. Remover o caminho Python | Whisper local some; o Google exige rede ou pacote offline do idioma |
| `termux-tts-speak` | Reserva da fala | `TextToSpeech` do app (já é o principal) | Não |
| `termux-notification-list` | Notificações (tarefas) | `NotificationListenerService` | Não (liberar o acesso uma vez) |
| Shizuku/`rish`: `uiautomator dump` | Ler a tela | `AccessibilityService` (`getRootInActiveWindow`) | Telas `FLAG_SECURE` e apps que bloqueiam acessibilidade |
| `input tap` / `input swipe` | Tocar e rolar | `dispatchGesture` e `performAction(CLICK/SCROLL)` | Tela bloqueada (§3) |
| `input keyevent` (voltar, home, mídia) | Teclas | `performGlobalAction` e `MediaSessionManager`/`AudioManager.dispatchMediaKeyEvent` | Teclas exóticas |
| `input text` | Digitar | `ACTION_SET_TEXT` no campo focado | Não |
| `am start` / `monkey` | Abrir app | `PackageManager.getLaunchIntentForPackage` | Não |
| `dumpsys window/media_session/wifi` | Foco, mídia, Wi-Fi | Eventos de acessibilidade (foco), `MediaSessionManager`, `WifiManager` (só leitura) | Wi-Fi (§3) |
| `termux-wake-lock`, `nice` | Manter vivo/prioridade | Serviço em primeiro plano (já existe) + `WakeLock` + isenção de bateria | Não |
| `RUN_COMMAND` | Ligar/desligar | O próprio serviço do app; `BOOT_COMPLETED` para iniciar com o celular | Não |

## 2. Etapas (cada uma vira um PR e deixa o app funcionando)

Regra: **cada etapa mantém o caminho antigo como reserva** até o Jorge validar; só a Etapa 6 apaga o Termux. Assim nenhuma etapa quebra o que já funciona.

**Etapa 1: cérebro mínimo em Java, conversa pela API.**
Portar `provedor`, `conversa`, `memoria`, perfil/personalidade (`memory/*.md` passam para a pasta do app) e `clima`. O app já tem a tela de API (PR 3). Resultado: conversar por voz sem Python e sem `llama-server`, usando a nuvem. Escolha: começar pela API porque é o que mais reduz o peso (modelos locais saem do caminho crítico) e usa só `HttpURLConnection`.

**Etapa 2: mãos e olhos por Acessibilidade, com Shizuku como opção.**
Criar uma interface `Controle` (ler tela, tocar, rolar, voltar, home, digitar, abrir app, foco atual) com duas implementações: `ControleAcessibilidade` (nova) e `ControleShizuku` (o que o `rish2` faz hoje). Portar `android_bridge.py` usando a interface. Escolha: duas implementações permitem comparar velocidade e confiabilidade no aparelho antes de largar o Shizuku, que fica como reserva (§3).

**Etapa 3: notificações, mídia e Wi-Fi.**
`NotificationListenerService` (substitui `termux-notification-list`), mídia por `MediaSessionManager`; hora e bloqueio já estão no app. Wi-Fi: abrir o painel de Internet do sistema e tocar no botão via acessibilidade (limite em §3).

**Etapa 4: roteador, tarefas e aprendizado em Java.**
Portar `router`, `camada_acoes`, `tarefas` (roteiros e recorrências, com `AlarmManager` no lugar do laço Python), `aprendizado` e `mapas`. O classificador 0.5B vira regras e mapa de apps em Java primeiro; modelo local só se a medição mostrar que as regras não bastam.

**Etapa 5: modelo local opcional.**
Compilar o `llama-server` (llama.cpp) com o NDK em um workflow do GitHub Actions e empacotar como biblioteca nativa do APK (o Android 10+ permite executar de `nativeLibraryDir`, mas não da pasta de dados). O app baixa o `.gguf` (Qwen 1.5B) na primeira vez e fala com ele em `127.0.0.1`, como o Python faz hoje. Fica como **pacote opcional**: APK maior e 5,5 GB de RAM já é apertado.

**Etapa 6: cortar o cordão.**
Remover `RUN_COMMAND`, `scripts/jarvis.sh`, `core/*.py`, o texto de "configurar o Termux" da tela e tirar o Shizuku do caminho padrão. Adicionar `BOOT_COMPLETED`, isenção de bateria e início automático (HyperOS) no assistente de permissões do app.

**Transversal: build sem Termux.**
Hoje o APK só compila no celular (o `android.jar` não baixa no ambiente de nuvem). Proposta: workflow do GitHub Actions que compila, assina (chave em *secret* do repositório) e publica o APK; o Jorge só baixa e instala. Exige cadastrar o *secret* da chave (que não está no git).

## 3. O que não dá para tirar sem perder recurso

1. **Ligar/desligar Wi-Fi sem tocar na tela.** Desde o Android 10 app comum não faz isso; só o shell (`svc wifi`, via Shizuku). Sem Shizuku, o Jarvis abre o painel e toca no botão (só com a tela desbloqueada, mais lento). **O comando de Wi-Fi com o celular travado deixa de existir.**
2. **Permissões dadas por shell** (`pm grant`, `settings put`, `cmd`): só com Shizuku. Nada do plano depende delas além do Wi-Fi.
3. **Acessibilidade com tela bloqueada.** `dispatchGesture` na tela de bloqueio é limitado. O Jorge já aceitou que ações de tela esperem o desbloqueio, então o impacto é pequeno.
4. **Telas protegidas (`FLAG_SECURE`) e apps que bloqueiam acessibilidade** (alguns bancos) não são lidos pela acessibilidade.
5. **Liberações manuais, uma vez:** Acessibilidade, acesso a notificações, sobreposição, bateria sem restrição e início automático. No Android 13+ app instalado fora da loja precisa de "Permitir configurações restritas". Dá para guiar na tela do app, não dá para automatizar.
6. **Offline total:** sem Whisper e sem modelo local, o comando de voz usa o Google (rede ou pacote de idioma offline) e a conversa usa API. A Etapa 5 cobre a conversa offline.

**Decisão do Jorge:** manter o Shizuku como *opção* (só Wi-Fi com celular travado e ajustes avançados) ou eliminar de vez. Recomendo **opcional**: o app funciona sem ele e ganha o recurso se estiver ativo.

## 4. Riscos principais

- **Velocidade da leitura de tela:** a árvore de acessibilidade costuma ser mais rápida que `uiautomator dump`, mas não medimos; a Etapa 2 inclui benchmark lado a lado.
- **HyperOS matando serviços:** acessibilidade e serviço em primeiro plano precisam sobreviver com a tela apagada, como o Termux sobrevive hoje com o `wake-lock`.
- **Tamanho:** o grosso é `android_bridge` + `tarefas` + `aprendizado`, com muita lógica de tentativa e espera. Por isso a migração é por etapas.
- **Sem Gradle:** o projeto segue Java puro, sem bibliotecas Maven. Tudo acima usa só a SDK do Android.

## 5. O que só o Jorge pode validar no celular

- [ ] **Etapa 1:** conversa por voz funciona com o Termux fechado, só pela API; custo e limite da API escolhida.
- [ ] **Etapa 2:** a Acessibilidade sobrevive com a tela apagada no HyperOS; latência de ler tela e tocar comparada com o `rish2`; Netflix (Continuar assistindo) funciona; quais apps do dia a dia bloqueiam a leitura.
- [ ] **Etapa 3:** o botão do painel de Wi-Fi é tocado de forma confiável; mídia controlada sem `dumpsys`.
- [ ] **Etapa 5:** o `llama-server` empacotado carrega sem o Android matar o app e com latência igual ou melhor que a do Termux.
- [ ] **Etapa 6:** reiniciar o celular e o Jarvis voltar sozinho; desinstalar Termux, Termux:API e Shizuku e repetir `relatorios/checklist_testes_2026-12-06.md`.
- [ ] **Decisão:** Shizuku opcional ou removido de vez (§3).

## 6. Ordem e próximo passo

1 → 2 → 3 → 4 → 5 → 6. As Etapas 1 e 2 já entregam o essencial (conversar e mexer na tela sem Termux/Shizuku); a 5 é a única que aumenta o APK e pode ser adiada. **Próximo PR:** Etapa 1 mais o workflow de build, se o Jorge aprovar este plano.
