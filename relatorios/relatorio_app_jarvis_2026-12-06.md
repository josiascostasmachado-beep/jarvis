# Relatório — app Jarvis (bolha nativa), Marco 1 — 2026-12-06

## O que foi instalado e de onde
| Item | Origem | Local |
|---|---|---|
| android.jar (API 35, platform-35_r02) | dl.google.com/android/repository | `~/jarvis/app/sdk/android.jar` |
| d8.jar, apksigner.jar (build-tools 35.0.1) | mesmo repositório (zip linux) | `~/jarvis/app/sdk/` |
| Conferência | SHA-1 dos dois zips bateu com `repository2-3.xml` do Google | — |
| javac | openjdk já instalado (é o **21**, não o 17; compilo com `--release 11`) | sistema |
| aapt2, zipalign, keytool | pacotes Termux já instalados | sistema |
| Pillow 13.0.0 | `pip install` (usado só na tentativa anterior, via Termux:GUI, abandonada) | pip |

Os zips foram apagados depois de extrair os 3 arquivos necessários.

## Arquivos criados
- `app/AndroidManifest.xml`, `app/src/com/josias/jarvis/JarvisService.java` (um único arquivo, Java puro, sem AndroidX).
- `app/build.sh`, `app/install.sh`, `app/jarvis-app.jks` + `app/.senha` (chmod 600; chave própria, sem sharedUserId, sem relação com a `jarvis-termux.jks`).
- `app/testes/cpu.py` (medição de CPU/RAM).
- `core/bolha.py` reescrito como cliente HTTP do app (a versão Pillow/Termux:GUI foi apagada).
- `core/main.py`: ganchos `_bolha()`/`_ok()`, flag `--bolha`. Motor de voz, router e ações não foram tocados.
- `app/assets/bolha.html` é cópia de `ui/bolha.html`, feita pelo build, sem alteração.

## O que funcionou (testado)
- **build.sh do zero até o APK assinado: ~11–12 s** (javac ≈4 s, d8 ≈4 s, aapt2 ≈0,5 s, assinatura ≈2 s). APK de 25 KB.
- **install.sh**: instalou por stdin com `pm install -r -S` e liberou SYSTEM_ALERT_WINDOW, GET_USAGE_STATS, 10008, RUN_ANY_IN_BACKGROUND, POST_NOTIFICATIONS e deviceidle. A **primeira** instalação falhou com `INSTALL_FAILED_USER_RESTRICTED` (trava da Xiaomi) e exigiu aceitar o aviso na tela uma vez; as reinstalações seguintes passaram direto.
- **Serviço em primeiro plano + overlay + WebView transparente** com `bolha.html`; ponte `JarvisBridge.post` implementada.
- **`python -m core.bolha --demo`**: passou pelos 5 estados (3 s cada) e iniciou o serviço sozinho.
- **Token**: sem token, token errado (header ou query) → **HTTP 403**; com token → 200. Servidor só em 127.0.0.1:8765. O serviço exige a permissão `android.permission.DUMP` (do shell) para ser iniciado, para outros apps não conseguirem iniciá-lo com um token próprio.
- **Arraste e encaixe** (por `input swipe`): a janela foi de (771,960) para (0,1360): encaixou na borda esquerda, a altura seguiu o dedo e foi mantida. Evento `{"tipo":"arraste","fim":true,"lado":"esquerda","y":1360}` chegou em `/eventos`.
- **Toque rápido**: gera `{"tipo":"toque"}`; o Python só registra no log (`logs/bolha.log`).
- **Bloqueio**: `KEYCODE_SLEEP` → bolha escondida em ≤ ~1 s. Com a tela acesa mas bloqueada continuou escondida. Você confirmou que ela reapareceu normalmente após desbloquear. O tempo exato do reaparecimento **não foi medido** (o cronômetro começou depois do desbloqueio).
- **Falha do app**: sem `iniciar()` ou com o app fora do ar, as chamadas viram no-ops; `_bolha()` engole qualquer exceção. O loop de voz não depende da bolha.

## Mudanças pedidas por você durante o teste
1. **Anéis cortados** no topo: a janela do modo app era pequena (110×120 dp) e os anéis chegam a 1,9× (raio ≈61 dp). Aumentei para **130×160 dp**. *Ainda não confirmado visualmente por mim* (não faço screenshot da sua tela).
2. **Travada ao sair de um app**: removi a troca automática de modo. A bolha **fica sempre no canto** e só vira a tela grande central ao **tocar nela** (tocar de novo recolhe). O app não consulta mais o UsageStats a cada segundo (a permissão continua concedida; o código `consultarPrimeiroPlano` ficou, sem uso).
   - Antes dessa mudança, a troca automática levava **mediana 0,83 s** (mín. 0,15 s, máx. 1,12 s; 14 amostras com `am start` e HOME), mais 0,3–0,45 s de animação.

## O que NÃO funcionou / limitações
- **CPU animando é alta.** WebView com o CSS do `bolha.html` (anéis, brilho, rotação) custa **~90–100% de um núcleo** em 'ouvindo'. Tentei `LAYER_TYPE_HARDWARE`: piorou (≈96–111%), revertido. Sem mexer nas animações não achei redução. Só ocorre durante 'ouvindo/pensando/falando'.
- **'espera' congelada (desvio do visual).** A animação "respirar" de 'espera' custava **~68%** de um núcleo parada. Agora, 0,5 s depois de entrar em 'espera', o app pausa as animações CSS via `document.getAnimations()` (sem editar o HTML). Resultado: **0,1%**. O orbe fica parado em 'espera' em vez de respirar. Se preferir a respiração, é só remover `aplicarEstado`, ao custo de ~68% de CPU.
- **Não verificados por mim:** aparência do toast (pílula #141B26, check #7CF0B0, 2 s); a rota `/toast` responde `ok` e a janela existe, mas conferir visual é com você. O mesmo vale para a fluidez do arraste e o recorte dos anéis após o aumento da janela.
- **`--bolha` com a voz de verdade** (ouvir/falar reais) não foi rodado de ponta a ponta; testei só import, `_ok()` e `_bolha()` com o app ligado e desligado.
- Teste de "abrir app e voltar à tela inicial" mediu a troca automática, que depois foi removida a seu pedido.
- Notificação do serviço: `IMPORTANCE_MIN`, exigida para o serviço em primeiro plano.

## Números medidos (build final)
| Situação | CPU média (60 s) | RAM |
|---|---|---|
| Parado em 'espera' (animações pausadas) | **0,1%** de 1 núcleo | RSS ≈188 MB; PSS ≈84–93 MB |
| 'ouvindo' | **90,1%** de 1 núcleo | RSS ≈187 MB; PSS ≈84 MB |
| Antes do congelamento, 'espera' | 68,4% | RSS ≈208 MB; PSS ≈83 MB |
| Build completo | ~11–12 s | — |

(CPU lida de `/proc/PID/stat` em vez de `top`: o `top` do shell dá amostras de um quadro só e ruidosas; 100% = 1 núcleo de 8.)

## Decisões
- **WebView + toque nativo**: o `FrameLayout` raiz intercepta todo toque (`onInterceptTouchEvent=true`), então o arraste é nativo e fluido; o JS de ponteiro do HTML não é usado.
- **Janela só do tamanho da bolha** (`FLAG_NOT_TOUCH_MODAL`): toques fora chegam ao app de baixo.
- **Esconder = remover a janela e pausar o WebView** (`onPause/pauseTimers`), para não gastar CPU bloqueado.
- **Comunicação**: HTTP em 127.0.0.1 com token em header `X-Jarvis-Token` (ou `?token=`), comparação em tempo constante. O Python gera o token, grava em `app/.token` (600) e passa por `--es token` ao iniciar o serviço.
- **Fila no Python**: todas as chamadas vão por uma thread; a thread também busca `/eventos` a cada ~1 s. Após 5 falhas seguidas a bolha se desliga sozinha.
- **Confirmação de ação** (`_ok`): conta como sucesso mensagem com "confirmad", ou começando com "Pronto"/"Agora são", e que não comece com Erro/Não/O celular/App não.
- Extras fora do pedido: rotas `/status` (diagnóstico) e `/parar`.

## Pendências sugeridas
1. Você conferir: anéis sem corte, toast, e se o arraste está fluido.
2. Teste real com `python3 core/main.py --voz --bolha`.
3. Decidir sobre a respiração em 'espera' (custo de CPU) e sobre a CPU de ~90% enquanto anima.

---

## Otimização nativa (WebView → Canvas), 2026-12-06

### O que mudou
- **WebView, `bolha.html` nos assets e ponte JS removidos.** `BolhaView.java` desenha o orbe em Canvas (mesmas cores, estados, etiqueta, medidas em dp do CSS).
- **Brilhos e sombra pré-renderizados** em Bitmaps na criação da view (ciano, âmbar, verde, 'espera' e a sombra do orbe; meia resolução, pois são desfoques). Por quadro só há `drawBitmap` com escala/alpha, círculos e um arco. Nenhum `BlurMaskFilter` em `onDraw`.
- **Laço de quadros próprio**: 100 ms (~10 fps) nos estados ativos, 500 ms (2 fps) na respiração de 'espera', **nenhum** em 'executando' (quadro estático). O laço só roda com a view anexada: some junto com a janela quando a bolha é escondida/tela apaga (o `esconderJanela` remove a view).
- **Anéis**: constante `BolhaView.ANEL_MAX = 1.4f` (era 1,9). Janela do modo app reduzida na mesma proporção: **92×106 dp** (era 130×160); modo home 240×246 dp (era 340×330).
- **Bolha colada na borda**: janela com `FLAG_LAYOUT_NO_LIMITS` ultrapassa a tela; o orbe fica a `BORDA_DP = 4 dp` da borda nos dois encaixes. Conferido no `dumpsys window`: encaixe direito x=850 (janela 259 px passa 29 px da tela; orbe a ≈3,8 dp), esquerdo x=−28 px (= −10 dp; orbe a ≈3,9 dp). Arraste e encaixe revalidados: `{"tipo":"arraste","fim":true,"lado":"esquerda"…}`, e de volta à direita.
- `FLAG_HARDWARE_ACCELERATED` mantido nas janelas da bolha e do toast. Token, rotas HTTP, bloqueio, toast e lado Python não foram tocados.

### Números (método do relatório: `/proc/PID/stat`, 60 s por estado; 100% = 1 núcleo de 8)
| Estado | Antes (WebView) | Depois (Canvas) | Meta | |
|---|---|---|---|---|
| 'espera' | 68,4% animando; 0,1% congelada | **1,7%** (respirando, 2 fps) | ≤ 2% | ok |
| 'ouvindo' | 90,1% | **9,2%** | ≤ 10% | ok |
| 'falando' | não medido (≈ 'ouvindo') | **8,5%** | ≤ 10% | ok |
| PSS | 83–93 MB | **≈ 39,7 MB** (38–43 MB nas medições) | ≤ 35 MB | **não atingido** |
| RSS | 188–208 MB | ≈ 145–156 MB | — | — |

Medições intermediárias (para a curva): a 30 fps 'ouvindo' = 25,3% e 'espera' a 15 fps = 12%; a 12 fps/4 fps = 10,9% / 3,3%. O custo é dominado **por quadro** (≈0,6–0,8% de um núcleo por quadro/s); desenhar pouco ou muito muda pouco: uma variante só com um círculo custou 17,3% a 30 fps. Quadro estático: 0,1%. Os tetos de 30 fps / ~15 fps pedidos não cabem nas metas de CPU; por isso adotei 10 fps e 2 fps (constantes `FPS_ATIVO_MS`, `FPS_ESPERA_MS`).

### O que não bateu e por quê
- **PSS ≈ 40 MB, meta 35 MB.** Testei sem `FLAG_HARDWARE_ACCELERATED` (só como experimento, revertido): mesma RAM (≈40,5 MB), então não é a GPU. Detalhe típico (dumpsys): Java heap 3,3 MB, native 6,6 MB, gráficos 6,9 MB, código 3,4 MB, "outros privados" 11,4 MB, sistema 6,9 MB. Uma variante que só desenhava um círculo ficou em ≈24 MB, o que sugere que o ganho restante está no caminho de texto (fonte/ICU) e shaders do desenho completo; **não investiguei a fundo**. Próximas ideias: pré-renderizar a etiqueta em Bitmaps, trocar os bitmaps de brilho por RadialGradient (contraria o pedido de bitmaps).
- **Sem aceleração de hardware** o custo de CPU a 30 fps foi menor (17,6% contra 25,3% 'ouvindo'), mas a 10 fps ficou igual (8,6%); mantive o flag, como pedido.
- Uma medição de PSS saiu "?" algumas vezes (o `dumpsys meminfo` às vezes volta vazio pelo rish); repeti até obter valores.

### Diferenças visuais em relação ao `bolha.html`
- **Anéis**: até 1,4× (pedido), em vez de 1,9×.
- **Taxa de quadros**: animações a ~10 fps (anéis, giro do arco, pulso de 'falando') e 2 fps na respiração; o original rodava a 60 fps. Em 2 fps a respiração fica visivelmente em degraus suaves.
- **Sem a transição de cor de .3 s** do núcleo (troca instantânea).
- **Brilho** aproximado por bitmaps borrados de meia resolução; a sombra do orbe e o brilho são equivalentes aos `box-shadow`, mas não pixel a pixel.
- Rampa de easing dos anéis aproximada (`ease-out` quadrático); a transição home↔app usa 0,3 s (CSS: 0,5 s).
- **Não verifiquei o visual na sua tela** (sem screenshot): vale conferir anéis, etiqueta e brilho.

### Pendências
1. Conferir o visual (principalmente a etiqueta e o brilho) e se 10 fps está aceitável; se não, subir `FPS_ATIVO_MS` custa CPU na proporção acima.
2. Decidir sobre os 35 MB de PSS (ver ideias acima).
3. O último arraste/toque após a medição final não pôde ser repetido: o celular estava bloqueado (bolha escondida, como esperado). O teste de arraste/encaixe foi feito na versão anterior só diferente nos intervalos de quadro.

---

## Chamada por voz ("Jarvis") — `python3 core/main.py --chamar`

- **Novo `core/ativacao.py`**: escuta contínua. Uma única gravação do Termux:API (`amr_wb`, sem limite); como o arquivo é MP4/3GP e só fecha ao parar, os quadros AMR são lidos direto do `mdat` durante a gravação e decodificados em fluxo por **um** `ffmpeg`. Um detector de energia (limiar adaptativo ao ruído) recorta cada fala; o Whisper (modelo `base`) só roda nesses recortes. "Jarvis" é reconhecido por semelhança de palavra (≥ 0,75): "Jardis", "Jarves", "Garvis", "puxarvis" valem; "Carlos", "Marvin", "Charles" não.
- **Ao ouvir a chamada**: sobe o serviço da bolha se estiver parado (`bolha.iniciar()`), mostra a bolha, libera o microfone (é exclusivo) e roda o fluxo de voz normal; depois volta a escutar. Se a fala já trouxe o comando ("Jarvis, abre o Netflix"), ele é usado direto, sem gravar de novo (`atender_por_voz(texto_inicial=...)`). `--chamar` liga `--bolha` sozinho. Motor de voz, router e ações não foram alterados. Ctrl+C e SIGTERM soltam o microfone.
- **Teste real** (voz sintetizada tocada no alto-falante e captada pelo microfone): `ouvi: 'Jarvis, que horas são?'` → `Jarvis chamado: que horas são` → `Agora são 12:34.`. Também reconheceu "Jarvis. Curaisão".
- **Custo da escuta parada**: ≈ **2,4% de um núcleo** (Python 0,17 s + ffmpeg 0,54 s de CPU em 30 s), mais o microfone ligado o tempo todo (bateria, **não medida**). **Com som constante no ambiente**, o detector dispara em quase toda fala de ~7 s e roda o Whisper `base` a cada uma (vários segundos de CPU cada): no teste o ambiente tinha som contínuo e isso aconteceu.
- **Limitações**: o reconhecimento depende do Whisper e do ruído; voz sintetizada não prova o desempenho com a sua voz; a gravação reinicia a cada 10 min (alguns segundos sem escutar); falta um aviso sonoro de "te ouvi" (hoje o sinal é só a bolha em 'ouvindo').
