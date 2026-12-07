# Jarvis — análise completa do app e dos testes (2026-12-06)

Escopo: o app Android `com.josias.jarvis` (bolha flutuante + escuta da palavra "Jarvis"), o lado Python que o controla, e tudo o que foi testado até agora no Redmi Note 14 4G (HyperOS, Android 16, sem root, shell via Shizuku/`rish2`).

Convenções: "medido" = número lido no aparelho; "inferido" = conclusão minha sem prova direta; "não testado" = existe código, mas nunca foi exercitado com você. Os logs do Termux estão 3 h adiante do logcat do Android (19:xx no Termux = 16:xx no logcat); aqui uso a hora do Termux quando cito minutos.

---

## 1. Resumo executivo

| Item | Situação |
|---|---|
| Bolha nativa (Canvas, arraste, encaixe, bloqueio, toast, HTTP com token) | Funciona. Aprovada visualmente por você. |
| Escuta de "Jarvis" offline com a sua voz | Funciona na prática (detectou ao vivo ≥ 4 vezes, pontuações 0,65 a 0,73), mas **o limiar está frouxo: há indício de disparo falso**. |
| Reconhecimento do comando pelo Google dentro do app | Funciona: "Que horas são" e "desligue o wi-fi" corretos. Whisper foi removido deste fluxo. |
| Fluxo ponta a ponta "Jarvis → comando → ação → resposta falada" | Fechou **1 vez** ("que horas são"). O 2º comando travou no classificador (0.6B). |
| CPU da escuta | 2,8 % em silêncio (medido 1 vez); 10,1 % no ambiente atual (medido agora). Meta 3 % só vale em silêncio. |
| Celular bloqueado, toque longo, "para de ouvir", auto-ativação, falsos/hora, bateria 1 h | **Código escrito, não testado.** |
| Risco novo achado nesta análise | O app reconhece fala e manda ao Google mesmo sem o Python rodando (seção 8.1). |

Três coisas que eu corrigiria primeiro: (1) recalibrar o limiar com ambiente real; (2) o app só ouvir comando quando o Python estiver conectado; (3) destravar o classificador (regex "desligue"/"wi-fi" e a lentidão do 0.6B).

---

## 2. Inventário

### 2.1 Código (linhas)
| Arquivo | Linhas | Papel |
|---|---|---|
| `app/src/com/josias/jarvis/JarvisService.java` | 785 | Serviço em primeiro plano: janela flutuante, toque, modos, HTTP, reconhecimento, fluxo de ativação |
| `app/src/com/josias/jarvis/PalavraAtivacao.java` | 461 | Detector da palavra: AudioRecord, filtro de energia, melspectrograma, embedding, DTW, cadastro, calibração |
| `app/src/com/josias/jarvis/BolhaView.java` | 243 | Desenho do orbe em Canvas (estados espera/ouvindo/pensando/falando/executando/pausado) |
| `core/bolha.py` | 279 | Cliente HTTP do app (fila de comandos, eventos, pausar/retomar escuta) |
| `core/main.py` | 393 | Loop principal; `modo_ativacao()`, `executor_ativacao()`, `ouvir_do_app()` |
| `core/ativacao.py` | 207 | Escuta por Whisper (reserva, ainda existe; não é mais usada no fluxo `--voz --bolha`) |
| `core/voz.py` | 128 | `ouvir()` (Whisper) e `falar()` — **não alterado** |

### 2.2 Artefatos
- `app/build/jarvis.apk` — 38,5 MB (inclui `libonnxruntime.so` 36,3 MB e os 2 modelos ONNX de 2,4 MB). O modelo `hey_jarvis` foi removido.
- Bibliotecas: ONNX Runtime Android 1.32.0 (AAR com sha1 conferido), modelos `melspectrogram.onnx` e `embedding_model.onnx` do openWakeWord v0.5.1.
- Build sem Gradle: `javac --release 11` → `d8` → `aapt2 link` (com `-A assets`) → zip em Python (`.so` sem compressão) → `zipalign` → `apksigner` com chave própria (`jarvis-app.jks`, **não** a do Termux).
- Pasta de testes `app/testes/` (scripts e saídas) e `logs/` (`ativacao.jsonl`, `bolha.log`, `fluxo.out`, `voz.jsonl`).

### 2.3 Permissões e configuração do sistema
- Manifest: SYSTEM_ALERT_WINDOW, FOREGROUND_SERVICE (+SPECIAL_USE, +MICROPHONE), POST_NOTIFICATIONS, PACKAGE_USAGE_STATS, INTERNET, VIBRATE, RECORD_AUDIO.
- Serviço exportado, protegido por `android.permission.DUMP` (só o shell/Shizuku tem), tipo `specialUse|microphone`.
- Medido: RECORD_AUDIO = `foreground` (permitido, em uso); SYSTEM_ALERT_WINDOW = permitido; app na whitelist do `deviceidle`.
- Observação: vários appops de dados pessoais (contatos, SMS, localização) estão em `ignore` — o app não os usa.

### 2.4 Rotas HTTP (127.0.0.1:8765, token em `X-Jarvis-Token`, comparação em tempo constante)
Pré-existentes (não alteradas): `/ping /status /mostrar /esconder /modo /estado /toast /eventos /parar`.
Adicionadas nesta fase:
| Rota | Função |
|---|---|
| `/escuta?ativa=0\|1` | pausa/retoma a escuta da palavra |
| `/escutar?modo=ondevice\|aiai\|padrao[&fixar=1]` | abre um reconhecimento do Google |
| `/config?limiar=&vad_fator=&vad_min=&calibracao=` | parâmetros (persistem no app, exceto `calibracao`) |
| `/scores[?reset=1]` | menor distância, contagem por limiar, CPU do pipeline |
| `/cadastro/iniciar[?limpar=1]`, `/fim`, `/status`, `/negativo?ativa=&zerar=`, `/calibrar` | cadastro da sua voz e calibração |

---

## 3. Arquitetura final

```
Microfone (AudioRecord 16 kHz mono, 20 ms por pedaço)
  └─ Filtro de energia (RMS vs. piso de ruído adaptativo)        ← só isto roda em silêncio
       └─ início de fala (2 pedaços acima do limite)
            └─ reaproveita 12 quadros (≈1 s) de pré-rolo → melspectrograma → embedding (96 dim, ONNX)
                 └─ a cada quadro de 80 ms: DTW (cosseno) da janela final × 11 modelos × 3 comprimentos
                      └─ distância ≤ limiar (0,349) e 3 s desde a última → DETECÇÃO

DETECÇÃO (no app)
  1. libera o AudioRecord          2. vibra 40 ms          3. bolha em "ouvindo"
  4. evento {"tipo":"ativacao","score":…,"auto":true} em /eventos
  5. abre SpeechRecognizer pt-BR no próprio app → evento {"tipo":"fala","texto":…,"erro":…}

PYTHON (main.py --voz --bolha → modo_ativacao)
  evento ativacao → atender_por_voz(ouvidor=ouvir_do_app, executor=executor_ativacao)
    ouvir_do_app espera o evento "fala" (até 20 s)
    executor_ativacao: "para de ouvir" → pausa; pedido de desbloqueio → recusa;
                       bloqueado (ou dúvida) e rota fora de {hora, wifi, mídia} → recusa por voz;
                       senão processar() (router/ações inalterados)
    falar() com estado "falando" (o app ignora a palavra nesse estado)
    estado "espera" → o app retoma a escuta depois de 3 s
    registro em logs/ativacao.jsonl
```

### 3.1 Detalhes do detector (constantes reais do código)
- Pedaço de áudio 20 ms (320 amostras); quadro do modelo 80 ms (1280); contexto 480 amostras.
- Piso de ruído: calibra 1,2 s no início; depois desce rápido (0,975/0,025) e sobe devagar (×1,001 por pedaço, nunca acima do RMS atual). Limite de fala = máx(`vad_min`, piso × `vad_fator`). Valores em uso: **fator 3,5, mínimo 150** (o padrão original era 5 / 250; baixei para pegar voz distante).
- Fim do trecho: 600 ms de silêncio; teto de 4 s de pipeline contínuo, depois 2 s de descanso.
- Modelo da palavra: 11 sequências de embeddings (4 a 24 quadros), padronizadas por dimensão com a média/desvio de toda a fala vista (positivos + negativos) e normalizadas; arquivo interno `jarvis_modelos.bin`. **Nenhum áudio é salvo.** O buffer de 2 s por ativação existe só em memória (`ultimoTrecho`) para a futura verificação de locutor.
- Avaliação online: a cada quadro compara a janela final (comprimentos L−2, L, L+2) com cada modelo; fica com a menor distância.
- Calibração: leave-one-out nos modelos + menor distância de cada trecho do negativo, calculada offline sobre embeddings guardados em memória. Regra: se p90(positivos) < mín(negativo), limiar = ponto médio; senão 0,97 × mín(negativo).

---

## 4. Cronologia dos testes e números

### 4.1 Reconhecimento pt-BR via Termux:API (Etapa 0 / Parte 1)
| Teste | Resultado |
|---|---|
| Etapa 0, 5 frases com o Josias (script com vibração) | Só 2 tentativas rodaram; ambas vazias (timeout 15 s). Você não sentiu a vibração (Termux:API não a entregou). |
| `termux-speech-to-text` isolado (25 s) | vazio, rc=124 |
| Parte 1, teste A: escuta do app pausada | vazio, rc=124, sem erro no logcat |
| Parte 1, teste B: "serviço parado" | **inválido** — o `parar()` não matou o serviço (pid ainda vivo) |
| Parte 1, teste C: app realmente parado (`force-stop`) | vazio, rc=124 |
| Inspeção do sistema | `voice_recognition_service` = `GoogleTTSRecognitionService`; serviços instalados: AiAi (`com.google.android.as`), Google TTS, app Claude. Nenhum `GoogleRecognitionService` do app Google. `com.termux.api` tem RECORD_AUDIO e o appop mostra gravação de 32 s no teste longo (ou seja, o microfone abriu). |
| **Conclusão** | Conflito de microfone **refutado**. Falha do caminho Termux:API/serviço padrão (causa exata inferida, não provada). |

### 4.2 Reconhecimento dentro do app (3 motores, voz do Josias, "Jarvis, que horas são")
Dois testes saíram **inválidos** por erro meu de ordem (o script rodava antes da pergunta chegar a você). O teste válido (3 rodadas com aviso falado e 3 s de espera):
| Motor | Texto | Tempo desde abrir até texto |
|---|---|---|
| `ondevice` | "Que horas são" | 4,6 s |
| `aiai` | "Que horas são" | 4,5 s |
| `padrao` | "Que horas são" | 5,5 s |

Ressalva: no código, `ondevice` cai silenciosamente para o reconhecedor padrão se `isOnDeviceRecognitionAvailable()` for falso. **Não verifiquei qual dos dois foi usado**, então não afirmo que o reconhecimento seja local. A palavra "Jarvis" sempre some do texto.

### 4.3 Palavra de ativação
**openWakeWord "hey_jarvis" (modelo inglês pronto):**
- Voz sintética (TTS): pontuação ~0 (2e-5); calibração por TTS inválida.
- Teste livre 5 min: 1 detecção 0,98 (sem linha de log, causa nunca esclarecida e hoje irrelevante), contador mostrou 1 por limiar.
- Teste dirigido (3× "hey Jarvis"): máx 0,26. Teste com 6× "hey Jarvis" + 3× "Jarvis": **máx 0,006**. Descartado.

**Detector próprio (voz do Josias):**
| Etapa | Resultado |
|---|---|
| 1ª versão, cosseno puro, 14 amostras | LOO 0,024–0,067, mas o negativo chegou a **0,0195** (menor que os positivos) e 212 janelas passaram do limiar → **não separava**. Causa: embeddings de qualquer fala são muito parecidos. |
| Correção: padronização por dimensão | funciona |
| Cadastro com ruído de fundo | só **3 amostras aceitas, 10 rejeitadas** (trechos >24 quadros; log do app já tinha rotacionado, causa provável: ruído). Corrigi com janela em torno do pico de energia. |
| Cadastro final (ar-condicionado + ruído de cozinha ao fundo) | **11 amostras, 0 rejeitadas** |
| Calibração final | LOO **11/11**, distâncias 0,174 / 0,174 / 0,190 / 0,190 / 0,190 / 0,193 / 0,193 / 0,194 / 0,194 / 0,213 / 0,249. Negativo: **só 2 trechos** (0,484 e 0,538). Limiar escolhido: **0,3486**. |
| Dois testes dirigidos de 20 "Jarvis" | **Sem resultado válido**: 1º com 0 quadros ativos (filtro não ligou ou você falou fora da janela); 2º com 120 quadros ativos e menor distância 0,43 (também desalinhado). Não tenho taxa de acerto das "20 tentativas". |
| Uso real no fluxo completo | 3 detecções atendidas (scores 0,73; 0,68; 0,65). |

**Alerta sobre falsos positivos (dado novo desta análise):**
- A 3ª detecção (score 0,65 ⇒ distância 0,347) caiu a 0,002 abaixo do limiar e o reconhecimento voltou **vazio (erro 7), ouvir_s 10,1 s** — compatível com disparo falso ou com você não ter falado.
- Contadores desde o reinício do app (~12 min de ambiente, 36.684 pedaços de 20 ms): menor distância **0,2696**; janelas distintas abaixo de 0,3 = **1**; abaixo de 0,4 = **26**. Isto mostra que o ambiente normal chega perto do limiar. No medidor de agora (60 s): menor 0,3468, duas janelas < 0,4.
- O negativo de calibração (2 trechos, ambiente quieto) subestimou muito o ruído real. **O limiar 0,349 está provavelmente frouxo demais.**

### 4.4 CPU, memória e bateria
| Medida | Valor | Condição |
|---|---|---|
| CPU escuta, 1º desenho (mel+embedding sempre) | 19,6 % → 17,7 % | 1 núcleo = 100 %, 60 s |
| CPU com filtro fator 5 | 10,6 % | idem |
| **CPU novo desenho, silêncio** | **2,8 %** (PSS 73 MB, pipeline 343 ms/60 s) | filtro 5/250, sem modelos |
| CPU agora, ambiente ativo | **10,1 %** (PSS 49,8 MB; RSS 152 MB) | filtro 3,5/150; 36 % dos pedaços ativos; pipeline 4,9 s/64 s ≈ 7,7 % |
| Pipeline no ambiente de 12 min | 54,7 s ≈ 7,5 % de um núcleo | 26 % dos pedaços ativos |
| Bateria (estimativa do Android, janela não controlada) | UID do app ≈ 35,9 mAh no período; "audio" 5,81 mAh em ~12 min de microfone | **não** é a medição de 1 h pedida |

Leitura: o filtro de energia dispara demais no seu ambiente (ruídos de cozinha/ar-condicionado), e cada disparo roda o pipeline. A meta de 3 % só foi atingida no teste silencioso, antes de afrouxar o filtro.

### 4.5 Fluxo completo (Python)
| Hora (Termux) | Evento | Resultado |
|---|---|---|
| 19:30 | "Jarvis" + "que horas são" | score 0,73, texto "Que horas são", resposta "Agora são 16:30", **17,2 s** no total (ouvir 4,05 s, executar 6,04 s, o restante é fala e fila) |
| 19:31 | "Jarvis" + "desliga o wifi" | score 0,68, texto "desligue o wi-fi" → **travou**: regex não casou, `[0.6B] falha ao classificar: timed out`, caiu no modelo grande |
| 19:38 | detecção sem fala | score 0,65, erro 7, "Não entendi" |

Problemas de infraestrutura medidos: o servidor do 0.6B (porta 8001) ficou com o slot preso (`is_processing`, tarefa 76) e travou toda classificação; reiniciei. Mesmo recém-subido, uma resposta de 5 tokens levou **18,4 s** com a máquina em repouso, e o aquecimento já deu timeout 3 vezes seguidas ("falha ao aquecer"). Os processos do Claude Code usam ~400 % de CPU, o que explica boa parte; **inferido**, não isolado.

Whisper (fluxo anterior, só para registro): `ouvir_s` de 36 a 45 s e "Não entendi" em 4 de 5 tentativas, com os servidores de LLM competindo por CPU. Foi o que motivou tirá-lo.

---

## 5. Problemas encontrados e como foram tratados

| # | Problema | Causa | Tratamento | Estado |
|---|---|---|---|---|
| 1 | Reconhecimento Termux:API vazio | serviço padrão (TTS) / caminho Termux:API | SpeechRecognizer no app | resolvido |
| 2 | Modelo inglês não reconhece "Jarvis" em pt | pronúncia/treino | detector por exemplos da sua voz | resolvido |
| 3 | Negativo mais próximo que positivo | cosseno de embeddings brutos | padronização por dimensão | resolvido |
| 4 | Cadastro rejeitava trechos | ruído → trechos longos | janela em torno do pico + contadores | resolvido |
| 5 | CPU 10–20 % | mel+embedding em tudo | pipeline só em fala + filtro | **parcial** (2,8 % quieto; 10 % no ambiente) |
| 6 | Microfone "cortava" ao atender | (a) checagem de bloqueio de 1,5–2 s antes de abrir o microfone do Python; (b) troca entre apps | checagem movida para depois; app passa a ouvir o comando no mesmo processo | resolvido (confirmado: 2 comandos ouvidos) |
| 7 | Frase cortada ("São") | gravação do Whisper começava tarde | idem 6, sem Whisper | resolvido |
| 8 | Classificador travado | 0.6B preso/lento; regex sem "desligue"/"wi-fi" | reiniciei o servidor | **aberto** |
| 9 | `pkill -f` matou meu próprio shell (2 vezes) | casou com o próprio comando | usar PID e `pgrep` ancorado | evitado |
| 10 | Testes inválidos por minha ordem de execução | script rodava antes da pergunta ao usuário | scripts agora disparam em segundo plano antes de pedir a fala | corrigido |
| 11 | Vibração/toast do Termux:API não chegam | limitação do Termux:API neste aparelho | vibração agora vem do próprio app (40 ms); toast é do app | parcial |

Erros meus de processo nesta fase (para transparência): rodei o fluxo com Whisper no comando mesmo você tendo pedido o Google; fiz 2 testes que não mediram nada por ordem errada; deixei o teste de "serviço parado" sem confirmar que parou.

---

## 6. Segurança e privacidade — auditoria

**Garantido pelo código:**
- Voz nunca desbloqueia: `executor_ativacao` recusa qualquer frase com desbloque/destranc/libera celular, e o desbloqueio continua exigindo o código no terminal.
- Bloqueado ou em dúvida (`esta_bloqueado()` None): só hora, Wi-Fi e mídia; o resto é recusado por voz. A checagem acontece depois de ouvir o comando.
- Nenhum áudio é salvo; só embeddings (modelos em arquivo interno, trechos negativos só em memória). O buffer de 2 s fica só em memória.
- Serviço protegido por DUMP + token em tempo constante; escuta só em 127.0.0.1.
- O indicador verde de microfone fica aceso enquanto o app escuta (por desenho, não escondido).

**Riscos reais:**
1. **Reconhecimento sem destinatário (novo, importante).** Ao detectar, o app abre o reconhecimento sozinho (`auto:true`) **mesmo que o Python não esteja rodando**. Num disparo falso, o áudio seguinte pode ir ao reconhecedor (e, se o motor não for realmente local, à nuvem do Google), e ninguém consome o resultado. Correção sugerida: o app só ouve o comando se o Python tiver feito contato recente (heartbeat em `/eventos`).
2. Se o motor `ondevice` caiu para o padrão (não verificado), o áudio do comando vai ao Google. O plano original aceitava isso só "quando o Google estiver em uso", mas isso precisa ser verificado e dito claramente.
3. O Python não trata SIGTERM no `modo_ativacao`: ao fechar, a escuta do app continua ligada e vibrando a cada detecção sem ninguém atendendo.
4. O comportamento de `--voz --bolha` mudou: agora entra em modo ativação por voz em vez de "Enter para falar". Voltar ao antigo exige `--sem-ativacao`. Digitar texto no terminal deixou de funcionar nesse modo (o loop não lê o teclado).
5. A verificação de locutor **não existe**: qualquer pessoa que diga "Jarvis" de forma parecida pode ativar, embora o detector seja treinado só com a sua voz (não medi o quão específico ele é; o negativo não incluiu outras pessoas).

---

## 7. O que ainda não foi testado (código existe)
- Celular bloqueado: "que horas são" responde / "abre a Netflix" recusa. (Observação: com bloqueado=true a bolha fica escondida e o aviso é só por voz, como pedido.)
- Toque longo (600 ms) pausa/retoma, estado visual "pausado" (núcleo cinza); comando de voz "para de ouvir".
- Auto-ativação (Jarvis falando "Jarvis"): o app ignora a palavra enquanto o estado é "falando", mas isso não foi provado com a voz do sistema.
- Taxa de acerto em 20 tentativas; falsos disparos em 1 h com TV/conversa; CPU com TV ligada; bateria em 1 h.
- Detecção a 1–2 m e com voz baixa; robustez a outras pessoas e a sotaque diferente.
- Reinício do app/celular: os modelos persistem (arquivo interno), mas não testei a recarga após reboot.

---

## 8. Recomendações priorizadas

**Alta prioridade**
1. **Recalibrar com ambiente real**: 10 min de negativo com TV/conversa/cozinha de verdade (hoje só 2 trechos). Meta: 0 disparos em 30 min e limiar abaixo de ~0,25–0,3. Considerar também cadastrar de 15 a 20 amostras em condições variadas (distância/volume).
2. **Heartbeat Python↔app**: sem o Python vivo, o app não abre reconhecimento nem vibra (fecha o risco 8.1).
3. **Classificador**: com seu aval, incluir "desligue" e "wi-fi" no router; investigar por que o 0.6B leva 18 s (competição de CPU) e adicionar timeout menor com resposta imediata de falha.
4. **Verificar o motor realmente usado** (`ondevice` vs. padrão) e registrá-lo no log; decidir a política de privacidade.

**Média**
5. Reduzir CPU em ambiente ruidoso: exigir um segundo critério de ativação (energia + duração 0,3–1,2 s da fala, ou razão espectral) antes de rodar o pipeline; voltar o filtro para 5/250 se o acerto a distância permitir; medir com TV.
6. Tratar SIGTERM e encerrar a escuta do app quando o Python sair; opção de `--sem-ativacao` documentada.
7. Rodar a bateria de 1 h (CPU e mAh) e os testes de bloqueio/pausa/auto-ativação.

**Baixa / futuro**
8. Verificação de locutor (ECAPA/WeSpeaker) usando o buffer de 2 s já preparado; modelo "Jarvis" com mais variedade (ou treino em PC); frase única ("Jarvis, que horas são" sem pausa).
9. Avaliar Vosk como motor alternativo apenas se o detector próprio não estabilizar.

---

## 9. Estado atual do aparelho
- Serviço do app rodando, escuta ligada (microfone aceso), limiar 0,3486, filtro 3,5/150, 11 modelos carregados, motor `ondevice` fixado.
- Python `main.py --voz --bolha` rodando em segundo plano (0.6B ainda lento/timeout no aquecimento).
- Arquivos de teste e scripts em `app/testes/`; nenhum áudio gravado foi guardado; nada a apagar da calibração além dos arquivos `.out`/`.json` de métricas.
