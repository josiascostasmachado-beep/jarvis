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

## 2b. Abrir, ler, entrar e editar (PR seguinte)

- **Ações novas** (`Acao`): `ler` (traz o texto inteiro de um item cortado no resumo, até 1.500 caracteres; não conta como passo parado), `segurar` (toque longo, 0,7 s), `digitar` com `"substituir":true` (apaga o campo e escreve: editar nome, nota, legenda) e `rolar` para `esquerda`/`direita` (abas, fotos, stories).
- **Senha**: `JarvisAcessibilidade.escreverCampo` recusa campo de senha mesmo quando o modelo digita sem dar o índice.
- **Rotas**: "abre X e …" vai para o agente antes do resumo das notificações ("abre o Gmail e lê o último email"); verbos novos (tira, grava, edita, muda, troca, mexe…); "<verbo> … no/na/da <app>" ("apaga a última foto da galeria", "desliga o Bluetooth nas configurações"), sem pegar música ("toca … no Spotify") nem ligação ("liga pra … no WhatsApp").
- **Configurações**: "Configurações", "Ajustes", "Definições" abrem `com.android.settings` (o mesmo no Xiaomi/HyperOS); artigo na frente ("as configurações") não atrapalha.
- **Confirmação ampliada** (`AgenteTela.confirmacao`), só pelo botão Confirmar (código de voz não vale):
  - conta e segurança: sair/desconectar, senha, PIN, biometria, bloqueio de tela, permitir/permissão, restaurar/redefinir, depuração, desenvolvedor, fontes desconhecidas, encontrar dispositivo, esquecer, bloquear, denunciar, cancelar assinatura;
  - interruptores de acessibilidade, localização, VPN e modo avião (desligar a acessibilidade mata o próprio Jarvis);
  - lixeira, esvaziar, limpar dados/conversa, chamadas de voz e vídeo (em `Ponte.SO_TOQUE`, vale também para "toca em …");
  - **app de banco/carteira** (pelo pacote: Nubank, Inter, Itaú, Bradesco, Caixa, BB, PicPay, Mercado Pago, PayPal…): Continuar, Confirmar, Concluir, Avançar, OK, Transferir, Enviar e o Enter.
  - Envio de mensagem continua aceitando o código de voz, como antes.

## 2c. Só com pedido claro

- O roteador (`Router.pedido`) só manda para abrir app, Netflix, mídia, wi-fi e hora quando a fala **começa** com um verbo dirigido à Safira ("abre…", "pode abrir…", "quero que você…", "quero continuar…"). No meio de uma frase de conversa ("ver a série tem um peso redobrado", "o próximo episódio foi foda", "eu abri a porta") não é comando.
- A marca `[tela:…]` da conversa só roda o agente se a mensagem atual tiver um pedido (`Router.pedeAcao`); senão ela responde "Não mexi no celular, você não pediu". Rotinas criadas por ele continuam podendo.
- O histórico diz o que cada comando fez ("abriu a Netflix para continuar a série"), e o prompt manda contar a verdade sobre o que fez e nunca repetir uma ação antiga como pedido novo.
- Oferta e "pode" (`Oferta.java`): quando ela quer agir sem pedido, pergunta ("Quer que eu faça isso agora no celular?") em vez de dizer "vou abrir" e não fazer. Um sim curto logo depois ("por favor pode fazer isso", "sim, faz", "pode") conta como pedido daquela ação por até 10 min. Antes de cada resposta o app avisa se esta mensagem pode virar ação, para ela não prometer o que não vai fazer nem dizer que não consegue mexer.
- Depois da oferta dela (22/12): qualquer resposta que aceita ou manda fazer ("por favor pode dar sequência", "exatamente isso", "eu quero isso", "tu vai apagar…") faz a ação que ela ofereceu; se a conversa não marcar `[tela:]`, o app usa o que vinha depois de "Quer que eu…?". Não vale com negação, agradecimento ou pergunta.
- "digita isso (aqui pra mim)", "escreve o texto que você fez": digita o texto que ela escreveu antes (entre aspas ou depois de "Manda isso:"), e a resposta diz o que foi digitado.
- "me avisa quando chegar notificação do Claude": espera de uma vez (24 h) nos avisos automáticos (`Avisos`, op `esperar`).
- Na fala dele, "Cloud" e "Cláudio Duarte" viram "Claude"/"Claude Duet" (`Transcricao.nomeDoClaude`); "abre o Claude" acha o app.
- Ouvir enquanto age (22/12): com o agente rodando, chamar "Safira" segura o próximo toque (até 12 s) e abre o microfone. "para", "cancela", "chega", "esquece" (com ou sem o nome, "não, para") param na hora; "espera"/"calma" seguram até ele falar de novo (até 60 s); qualquer outra frase vira instrução que corrige o rumo no próximo passo (a ação que o modelo tinha escolhido antes dela não é feita, e o caminho guardado deixa de valer). Escrito no chat com o agente rodando também vira instrução. Testes em `TesteAgente.ouvirNoMeio`.
- Sem pedir autorização (23/12, pedido do Jorge): a marca `[tela:]` da conversa roda direto, sem "Quer que eu faça? É só dizer pode". O prompt manda fazer na hora o que ele pede e só perguntar se não der para saber o que ele quer; conversa e opinião continuam só conversa (roteador e prompt). As confirmações do agente para pagar, enviar, apagar e senha continuam no cartão.
- Testes: `TesteIntencao` (no `teste_caixa.sh`).

## 2d. Caminhos aprendidos (aprende com a primeira vez)

- **O problema**: cada pedido começava do zero; na segunda vez o agente repetia as mesmas tentativas erradas da primeira.
- **`Caminhos`** (`cerebro/Caminhos.java`): quando o pedido conclui com sucesso, guarda os passos que levaram ao acerto: tocar em "Brave", digitar no campo "Pesquisar…", tocar na sugestão. As voltas erradas saem sozinhas (passo que sai de uma tela que já apareceu corta o que veio depois dela).
- **Na próxima vez** (mesmo pedido, ou dito de outro jeito com as mesmas palavras): repete os passos direto, achando cada item pelo texto na tela atual, **sem perguntar ao modelo**; só no fim o modelo confere a tela e conclui. Se um item não aparece (espera ~2 s), volta a explorar com o modelo, que recebe o caminho como guia; o caminho novo substitui o velho. Duas falhas seguidas apagam o caminho.
- **Correções**: se o pedido não deu certo e, em até 5 min, o Jorge ensina ("toca em Favoritos", "digita music.youtube.com", ou outro pedido do agente que não fala de outro app), esses passos entram na mesma tentativa. Quando der certo, ou quando ele disser **"deu certo"** / **"aprende isso"** / **"guarda esse caminho"**, o caminho fica guardado no pedido original.
- **Lacuna**: "procura furadeira no Mercado Livre" ensina "procura parafuso no Mercado Livre" (o texto digitado que veio do pedido é trocado pelo do pedido novo).
- **Privacidade**: nunca guarda senha, nem o conteúdo de campo preenchido, nem texto de mensagem; o texto digitado só fica se for endereço de site ou parte do próprio pedido. Arquivo cifrado com o mesmo cofre das lembranças (`memory/caminhos.bin`). **"Esquece os caminhos"** apaga tudo.
- **Confirmação continua igual**: repetir um caminho passa pelo mesmo `agir`, então enviar, pagar, apagar e postar ainda pedem o cartão.
- **Rota do navegador**: "abre o Brave e o YouTube Music (dentro do Brave)", "abre o Brave e entra no YouTube Music" abrem `music.youtube.com` no Brave direto (`Abertura.NAVEGADOR_E_SITE`); antes o nome inteiro ia para o agente procurar um ícone na tela inicial.
- Testes: `TesteCaminhos` (no `teste_caixa.sh`).

## 3. O que testar no celular

Pré-requisitos: acessibilidade do Jarvis ligada; provedor configurado; depuração sem fio pareada (só para tela sem texto).

1. "Jarvis, abre o Mercado Livre e procura furadeira" → abre, toca na busca, digita, aperta buscar, e conclui falando o que achou.
2. "Jarvis, abre a configuração e liga o Bluetooth" → entra em Bluetooth/Dispositivos e liga o interruptor.
3. "Jarvis, abre o Instagram e me lê a última DM" → abre as mensagens e fala a última (não responde nada).
3b. "Safira, abre o WhatsApp e lê a última mensagem" → entra na conversa de cima e lê a mensagem inteira (sem tocar em Enviar).
3c. "Safira, entra nas Configurações e liga o Wi-Fi" → abre Configurações, entra em Wi-Fi e liga o interruptor, sem cartão.
3d. "Safira, muda meu nome no Instagram" → edita o campo (apaga e escreve); o "Concluído" final não pede cartão, mas "Sair" ou "Permitir" pedem.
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
