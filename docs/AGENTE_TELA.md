# Agente de tela: o Jarvis controla qualquer app por voz

## 1. Mapa do que já existia (antes deste PR)

| Capacidade | Onde está | Como funciona |
|---|---|---|
| **Ler a tela** | `JarvisAcessibilidade.lerTela()` → `Controle.lerTela()` | Percorre `getRootInActiveWindow()` e devolve só nós visíveis com texto ou descrição, com o ponto central. Não sabia o tipo do nó (botão, campo). |
| **Tocar** | `JarvisAcessibilidade.tocar(x,y)` (`dispatchGesture`, 60 ms) | Por coordenada. Bloqueado enquanto há cartão de confirmação (`ControleAcessibilidade` + `Confirmacao.bloqueiaTela()`). |
| **Rolar** | `JarvisAcessibilidade.deslizar(...)`; `Ponte.rolar` | Gesto de arrastar; a `Ponte` confere se a tela mudou. |
| **Digitar** | `JarvisAcessibilidade.digitar` | `ACTION_SET_TEXT` no campo em foco (ou no primeiro editável); acrescenta ao texto. |
| **Voltar / início** | `performGlobalAction` | `GLOBAL_ACTION_BACK` / `HOME`. |
| **Abrir app** | `Controle.abrir(pacote)`; `Ponte.resolverPacote(nome)` | Mapa fixo de 13 apps, depois o nome no lançador. |
| **Interruptores** | `JarvisAcessibilidade.alternarSwitch` | Usado no painel de Wi-Fi. |
| **Comandos de tela por voz** | `Router.comandoDeTela` → `Ponte.tocarPorVoz` etc. | "toca em X", "rola pra baixo", "digita ...", "lê a tela": **um comando, um passo**. |
| **Confirmação** | `Confirmacao`, cartão em `JarvisService.mostrarCartao`, `CodigoVoz` | Botão que envia/paga/apaga só toca depois do **Confirmar** no cartão; "sim" por voz não vale; envio de mensagem aceita também o código de voz. |
| **Shell** | `adb/DepuracaoSemFio.shell` (PR 19) | Cliente ADB próprio pela depuração sem fio; Shizuku de reserva. Só comandos fixos do Jarvis. |
| **Cérebro / provedor** | `Cerebro`, `Router`, `Conversa`, `Provedor` | Roteia a frase; `Conversa.completar` fala com o provedor escolhido no app (Luna por padrão). |

O que **faltava**: encadear passos. Cada comando de tela era isolado, sem o modelo olhar o resultado e decidir o próximo passo.

## 2. O que o PR acrescenta

**`AgenteTela`** (`cerebro/AgenteTela.java`): a cada passo (máx. 25)

1. lê a árvore (`Controle.lerNos()`: texto, tipo botão/campo/interruptor/texto, ligado/vazio, senha);
2. resume em texto curto e numerado (`ResumoTela`: no máx. 60 linhas, texto cortado em 70 caracteres, botões/campos têm prioridade, senha nunca aparece);
3. manda ao provedor atual o pedido, os últimos 10 passos e a tela;
4. recebe **uma** ação em JSON (`Acao`, parser tolerante): `abrir_app`, `tocar` (índice), `digitar`, `enter`, `rolar`, `voltar`, `inicio`, `esperar`, `tocar_xy` (só com imagem), `concluir`;
5. executa, espera a tela assentar e repete até `concluir`.

**Roteamento** (`Router.comandoDeAgente`): "abre X **e** <verbo>…", "procura X no <app>", "no <app> <verbo>…", "agente: …". "abre o WhatsApp" continua abrindo só o app.

**Confirmação** (nunca automático): tocar em botão que **envia, paga, compra, apaga, posta/publica/compartilha** (ou que o modelo marque `"sensivel":true`), e `enter` numa tela com botão Enviar. O agente guarda o passo, mostra o cartão e termina; no **Confirmar** ele confere bloqueio, app em foco e se o botão está no mesmo lugar, toca e **continua de onde parou**. Pagar/apagar/postar: só o botão. Envio de mensagem: botão ou código de voz (como já era). "Sim" solto por voz continua **não** confirmando (decisão anterior do projeto, por causa de TV/outra pessoa); "cancela" por voz cancela.

**Tela sem árvore** (jogos, canvas): `CapturaTela` tira a foto pelo shell da depuração sem fio (`screencap -p | base64`), encolhe (≤1280 px, JPEG 70) e manda ao provedor junto com o pedido. O modelo devolve `tocar_xy` (0–1000) com `alvo`. Só vale com provedor de visão (formatos OpenAI e Anthropic); senão o Jarvis explica que não consegue ver a tela.

**Bolha e "para"**: a bolha mostra "3/25 · tocando em Buscar". Enquanto o agente roda a palavra "Jarvis" fica escutando; **"Jarvis, para"** (ou "pare", "chega", "cancela") interrompe na hora, até no meio da resposta do modelo (ele roda numa thread e o laço confere a parada a cada 80 ms).

**Segurança**: o prompt diz que texto da tela é dado, nunca ordem; campos de senha nunca são lidos nem preenchidos; celular bloqueado ou acessibilidade desligada interrompem o agente.

## 3. O que testar no celular

Pré-requisitos: acessibilidade do Jarvis ligada; provedor configurado; depuração sem fio pareada (só para tela sem texto).

1. "Jarvis, abre o Mercado Livre e procura furadeira" → abre, toca na busca, digita, aperta buscar, e conclui falando o que achou.
2. "Jarvis, abre a configuração e liga o Bluetooth" → entra em Bluetooth/Dispositivos e liga o interruptor.
3. "Jarvis, abre o Instagram e me lê a última DM" → abre as mensagens e fala a última (não responde nada).
4. Peça algo que termine em **Comprar/Pagar/Enviar/Publicar**: o cartão deve aparecer **antes** do toque; Confirmar continua, Cancelar não toca.
5. No meio de um pedido: "Jarvis, para" → deve parar em menos de ~2 s.
6. Abra um jogo e peça "toca em Jogar": deve usar a imagem (precisa de provedor com visão).
7. Veja se a escuta da palavra "Jarvis" durante o agente atrapalha música ou o próprio reconhecedor (HyperOS).

## 4. Limites

- Nada disto foi rodado num celular: testes automáticos usam um celular de mentira (`app/testes/java/.../TesteAgente.java`), e o APK compila na CI.
- Qualidade depende do modelo: modelo local 1,5B quase certamente não segue o JSON; use a nuvem (Luna ou outro).
- `enter` usa `ACTION_IME_ENTER` (Android 11+) e, se falhar, `input keyevent 66` pelo shell; sem depuração sem fio nem Shizuku, só tocar na lupa.
- Apps que bloqueiam acessibilidade ou usam `FLAG_SECURE` (bancos, alguns streamings) vêm vazios e a captura sai preta.
- Tela com um único texto e nada tocável é tratada como "sem árvore" e tenta a imagem.
- Cada passo é uma chamada ao provedor (custo e latência de ~2–6 s por passo); 25 passos é o teto.
- Só o texto visível entra no resumo: listas longas exigem o modelo rolar.
- Não mexe na personalidade (Safira) nem nos arquivos de memória; o agente usa um prompt técnico próprio.
