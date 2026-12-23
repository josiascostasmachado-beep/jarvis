# Plano: Jarvis independente do Termux

**Meta (pedido do Jorge):** o app roda sozinho no celular, sem Termux, Python, Termux:API nem Shizuku.
**Situação hoje (main):** o app Java faz a bolha, a palavra de ativação (ONNX), o TTS, o reconhecimento de comando (Google), o estado de bloqueio e a tela de ativação. Todo o resto roda no Termux: `core/*.py`, `llama-server` (Qwen 0.5B/1.5B), Whisper, e o controle da tela via `rish2` (Shizuku). O app só liga o Python pelo intent `RUN_COMMAND`.

> **Decisão do Jorge (2026-12-11): o Shizuku sai de vez, sem opção.** O que for perdido por isso está no §3.
>
> **Andamento (neste PR):** Etapas 1 a 4 escritas e compiladas (só a compilação foi conferida aqui; nada rodou num celular). A Etapa 5 (modelo local) e a Etapa 6 (apagar o Python) ficam para depois da sua validação, porque o Python antigo é a única referência que funciona hoje. O app já liga o serviço sozinho, sem `RUN_COMMAND`.
>
> Os pontos do §5 só dá para confirmar no seu celular (Redmi Note 14 4G, HyperOS 3, Android 16).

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

**Etapa 1: cérebro mínimo em Java, conversa pela API.** *(feita: `app/src/.../cerebro/`: Conversa, Memoria, Clima, Armazem)*
Portar `provedor`, `conversa`, `memoria`, perfil/personalidade (`memory/*.md` passam para a pasta do app) e `clima`. O app já tem a tela de API (PR 3). Resultado: conversar por voz sem Python e sem `llama-server`, usando a nuvem. Escolha: começar pela API porque é o que mais reduz o peso (modelos locais saem do caminho crítico) e usa só `HttpURLConnection`.

**Etapa 2: mãos e olhos por Acessibilidade.** *(feita: `JarvisAcessibilidade`, `Controle`, `Ponte`, `Aprendizado`)*
Interface `Controle` (ler tela, tocar, rolar, voltar, home, digitar, abrir app, foco atual) sobre o serviço de acessibilidade, e `android_bridge.py` portado para `Ponte`/`Aprendizado` (receitas da Netflix incluídas, com as mesmas coordenadas salvas). Como o Shizuku saiu, não há segunda implementação; o benchmark de velocidade fica contra os tempos que o `rish2` tinha nos relatórios.

**Etapa 3: notificações, mídia e Wi-Fi.** *(feita: `JarvisNotificacoes`, `Midia`, `Ponte.toggleWifi`)*
`NotificationListenerService` (substitui `termux-notification-list`), mídia por `MediaSessionManager`; hora e bloqueio já estão no app. Wi-Fi: abrir o painel de Internet do sistema e tocar no botão via acessibilidade (limite em §3).

**Etapa 4: roteador, tarefas e aprendizado em Java.** *(feita: `Router`, `Tarefas`, `Cerebro`; o agendador roda numa thread do serviço, não em `AlarmManager`, porque o serviço já fica em primeiro plano)*
Portar `router`, `camada_acoes`, `tarefas` (roteiros e recorrências, com `AlarmManager` no lugar do laço Python), `aprendizado` e `mapas`. O classificador 0.5B virou regras em Java (conservadoras: na dúvida vai para a conversa, nunca executa ação por palpite); modelo local só se a medição mostrar que as regras não bastam. Bônus: abrir qualquer app pelo nome que aparece no lançador, não só os 13 do mapa.

**Etapa 5: modelo local opcional.** *(feita em 2026-12-17; falta testar no celular)*
O workflow compila o `llama-server` (llama.cpp b13442, NDK, arm64 armv8.2-a+dotprod+fp16, estático) e o `build.sh` o empacota como `lib/arm64-v8a/libllama_server.so`; o manifesto tem `extractNativeLibs="true"` para ele existir como arquivo em `nativeLibraryDir`, de onde o Android deixa executar. No cartão *Modelo do celular* o Jorge baixa o 0.6B (Qwen 2.5 0.5B) ou o 1.5B do repositório oficial do Qwen; o app retoma download parado, confere tamanho e sha256 (o CI confere os valores do código contra a API do Hugging Face) e guarda em `files/jarvis/models`. `cerebro/ModeloLocal.java` liga o servidor em 127.0.0.1:8081 com uma chave aleatória (`--api-key`), religa se o Android o fechar e desliga com o Jarvis. Um modelo por vez (5,5 GB de RAM). Termux não é mais usado em nenhum caminho.

**Etapa 6: cortar o cordão.** *(feita em 2026-12-23: Python, scripts e wrappers do Shizuku apagados do repositório)*
Remover `RUN_COMMAND`, `scripts/jarvis.sh`, `core/*.py`, o texto de "configurar o Termux" da tela e tirar o Shizuku do caminho padrão. Adicionar `BOOT_COMPLETED`, isenção de bateria e início automático (HyperOS) no assistente de permissões do app.

**Transversal: build sem Termux.** *(feito: `.github/workflows/apk.yml`)*
O workflow compila e assina o APK na nuvem e o deixa em "Artifacts" da execução; o Jorge só baixa e instala. Com os segredos `JARVIS_KEYSTORE_B64` e `JARVIS_KEYSTORE_SENHA` o APK sai com a mesma assinatura do instalado (atualiza sem desinstalar); sem eles sai com chave de teste.

## 3. O que não dá para tirar sem perder recurso

1. **Ligar/desligar Wi-Fi sem tocar na tela.** Desde o Android 10 app comum não faz isso; só o shell (`svc wifi`, via Shizuku). Sem Shizuku, o Jarvis abre o painel e toca no botão (só com a tela desbloqueada, mais lento). **O comando de Wi-Fi com o celular travado deixa de existir.**
2. **Permissões dadas por shell** (`pm grant`, `settings put`, `cmd`): só com Shizuku. Nada do plano depende delas além do Wi-Fi.
3. **Acessibilidade com tela bloqueada.** `dispatchGesture` na tela de bloqueio é limitado. O Jorge já aceitou que ações de tela esperem o desbloqueio, então o impacto é pequeno.
4. **Telas protegidas (`FLAG_SECURE`) e apps que bloqueiam acessibilidade** (alguns bancos) não são lidos pela acessibilidade.
5. **Liberações manuais, uma vez:** Acessibilidade, acesso a notificações, sobreposição, bateria sem restrição e início automático. No Android 13+ app instalado fora da loja precisa de "Permitir configurações restritas". Dá para guiar na tela do app, não dá para automatizar.
6. **Offline total:** sem Whisper e sem modelo local, o comando de voz usa o Google (rede ou pacote de idioma offline) e a conversa usa API. A Etapa 5 cobre a conversa offline.

**Decidido:** Shizuku eliminado. Consequências aceitas: Wi-Fi só com o celular desbloqueado; o que o `install.sh` concedia por shell (sobreposição, uso de apps, autoinício, bateria, microfone, notificações) agora é liberado uma vez na tela do app.

### 3.1 Atualização (2026-12-15): shell pela depuração sem fio, Shizuku de reserva

O Jorge revogou o "Shizuku eliminado" (2026-12-11: pode usar por enquanto, mas quer autonomia pela depuração Wi-Fi, porque o Shizuku fecha sozinho). O app agora tem um cliente ADB próprio em Java (`app/src/com/josias/jarvis/adb/`): pareia com a depuração sem fio do próprio celular (código de 6 dígitos, SPAKE2 + TLS 1.3, igual ao `adb pair`) e se conecta em `127.0.0.1` como usuário `shell`. Isso devolve os itens 1 e 2 acima:

- **Wi-Fi com o celular travado:** desligar funciona pelo shell (derruba a própria conexão, mas o comando chega). Ligar o Wi-Fi não dá pela depuração sem fio (ela precisa de Wi-Fi): só pelo Shizuku, se estiver rodando; senão continua o painel com a tela desbloqueada.
- **Permissões por shell:** na primeira conexão o Jarvis se dá as mesmas do `install.sh` e mais `WRITE_SECURE_SETTINGS`, que deixa ele religar a depuração sem fio (`adb_wifi_enabled`) sozinho.
- **Depois de reiniciar:** quando o Wi-Fi conecta, o Jarvis religa a depuração sem fio, se reconecta, religa a acessibilidade e o acesso às notificações (se o HyperOS desligou) e liga o próprio serviço pelo shell (`am start-foreground-service`).
- **Reserva:** sem depuração sem fio, os mesmos comandos vão pelo Shizuku (biblioteca oficial 13.1.5, só se ele estiver rodando e liberado).
- O shell só roda comandos fixos do próprio Jarvis; a conversa (LLM) não manda comando livre para o shell.

Limites que o Android/HyperOS impõe: só no Wi-Fi; as opções do desenvolvedor precisam ficar ligadas; numa rede nova o Android pergunta "Permitir depuração sem fio nesta rede?" (marcar "Sempre permitir" evita); se o celular esquecer as autorizações ("Revogar autorizações" ou 7 dias sem uso), precisa parear de novo. O cliente foi testado fora do celular contra o código de pareamento do AOSP (`app/testes/teste_adb.sh`); no celular, ainda falta testar.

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
- [x] **Decisão:** Shizuku removido de vez (Jorge, 2026-12-11).
- [ ] **Liberações manuais** na tela do app (uma vez): microfone, sobreposição, **acessibilidade**, acesso às notificações, acesso ao uso de apps, sem restrição de bateria, início automático (HyperOS) e, se o Android pedir, "Permitir configurações restritas".
- [ ] **Abrir app por voz** com a bolha visível e com ela escondida (o Android 15/16 limita abrir telas em segundo plano; se falhar, avise).

## 6. Ordem e próximo passo

1 → 2 → 3 → 4 → 5 → 6. As Etapas 1 e 2 já entregam o essencial (conversar e mexer na tela sem Termux/Shizuku); a 5 é a única que aumenta o APK e pode ser adiada. **Próximo PR:** Etapa 1 mais o workflow de build, se o Jorge aprovar este plano.
