# Alterações da Parte A (2026-12-06)

Backup dos arquivos antes das mudanças: `relatorios/backup_pre_parteA/`. APK recompilado e instalado (`app/build/jarvis.apk`). Não toquei no visual (`BolhaView`), no token, no `falar()`/`voz.py`, nem no limiar (0,3486) e no cadastro. Nenhuma rota existente mudou de comportamento; as adições são campos novos no JSON de `/status`, `/config`, `/scores`, `fala` e uma rota nova (`/python`).

## O que mudou

| Item | Mudança | Onde |
|---|---|---|
| **A1** | `modo_ativacao()` não chama mais `retomar_escuta`; só toque longo ou comando explícito retomam | `core/main.py:332` (a chamada foi removida) |
| **A2** | Heartbeat: `/eventos` grava o instante; a cada 1 s o app confere. Sem `/eventos` por 5 s → solta o microfone, bolha "pausado", `motivo:"sem_python"`. Python de volta → retoma sozinho, **a menos que a pausa seja manual** (`motivo:"manual"`, que tem prioridade). Também bloqueia `aoDetectar` (sem reconhecimento, vibração ou mudança de bolha), `tentarEscuta` e começa em "sem Python" ao subir o serviço. `/status` ganhou `motivo`; `pausada` agora é `true` nos dois casos | `JarvisService.java:112` (constante), `:503` (verificação), `:531` e `:547` (guardas), `:750` (`/eventos`) |
| **A2 (Python)** | O worker da bolha garante um `/eventos` a cada ≤ 2 s mesmo com fila de comandos | `core/bolha.py:115-127` |
| **A3** | SIGTERM/SIGINT no `modo_ativacao` → `KeyboardInterrupt` → `finally: bolha.sair()`. `sair()` põe a bolha em `espera`, para o worker e chama a rota nova `/python?vivo=0`, que solta o microfone na hora (sem gravar pausa manual). Sem essa chamada, o A2 solta em 5 s | `core/main.py:332-351`, `core/bolha.py:211`, `JarvisService.java:767` |
| **A4** | O evento `fala` e o log trazem `motor_pedido`, `motor_efetivo` (`ondevice`/`padrao`/`aiai`), `ondevice_disponivel` e `fim_fala_ms`. Política: ondevice se `isOnDeviceRecognitionAvailable`, senão o padrão do Google. Gravado em `logs/ativacao.jsonl` por comando. Fluxo só depois da palavra e com heartbeat válido (guarda em `aoDetectar`) | `JarvisService.java:435-450`, `:497`; `core/main.py:269`, `:301` |
| **A5** | Gate antes do pipeline: o áudio da fala fica em memória; ao fim da fala (240 ms de silêncio) confere duração 0,3–1,5 s e ZCR médio 0,03–0,35; só então reproduz o buffer no pipeline. Parâmetros por `/config`: `gate`, `dur_min`, `dur_max`, `zcr_min`, `zcr_max` (persistem). `/scores` ganhou `gate:{passou,rej_dur,rej_esp,ult_dur,ult_zcr}`. Cadastro e negativo não passam pelo gate | `PalavraAtivacao.java:38` (campos), `:197-236` (laço); `JarvisService.java:150`, `/config`, `/scores` |
| **A6** | `router.normalizar()`: minúsculas, sem acentos, `wi-fi`/`wi fi`→`wifi`, sem pontuação; os regex rodam sobre o texto normalizado e cobrem desliga/desligue/desligar, liga/ligue/ligar, abre/abra/abri/abrir, pausa/pause/pausar, toca/toque/tocar, próxima/proxima, anterior/volta (a música/faixa). A lógica das ações é a mesma; a decisão ligar/desligar e a ação de mídia viraram `_quer_ligar` e `_acao_midia` (usam o texto normalizado e agora também reconhecem "anterior" no regex) | `core/router.py:7`, `:26`; `core/main.py:130-141` |
| **A7** | Classificação do 0.6B com timeout de 4 s (o aquecimento segue com 60 s); estourou → segue o fluxo e registra em `logs/classificador.jsonl`. Watchdog: thread a cada 5 s lê `/slots`; `is_processing` por > 30 s, ou 3 falhas seguidas, reinicia **só** o servidor da porta 8001 (máx. 1×/min) e re-aquece o cache | `core/camada_acoes.py:14`, `:204`, `:222`, `:253`, `:269`; ligado em `main.py:332` |
| **A8** | `app/testes/latencia.sh` (+ `latencia.py`, `guia_comum.py`): recusa rodar com o Claude Code aberto; guia por voz os 5 comandos e grava `logs/latencia.jsonl` (detecção = 0, fim da fala, texto, motor, classificação, execução, início da resposta, total) | `app/testes/latencia.*` |
| **A9** | `app/testes/calibrar.sh` (+ `calibrar.py`): 20 amostras (perto/1–2 m, normal/baixa), a captura é armada **antes** do aviso (toast + vibração, sem TTS para não ser gravado), 10 min de negativo, mostra os números, sugere o limiar (0,98 × menor distância do negativo = máximo de acertos com 0 disparos) e **só aplica depois do `[s/N]`**. O app aplica o limiar no `calibrar`; o script volta ao antigo na hora e só muda se você confirmar | `app/testes/calibrar.*` |

Refatoração auxiliar: o corpo do `modo_ativacao` virou `atender_ativacao(ev, latencia=False)` (`core/main.py:301`), usado também pelo `latencia.sh`; o registro de voz ganhou `t_texto`, `t_exec_fim`, `t_resposta_ini`.

## Resultado dos testes automáticos

| Teste | Resultado | Status |
|---|---|---|
| Compilação + instalação | `build.sh` ok (javac/d8/aapt2/apksigner), `install.sh` "Success" | medido |
| Heartbeat sem Python: serviço recém-iniciado | `escuta:false, motivo:"sem_python"`, microfone solto | medido |
| Com `/eventos` a cada 2 s | `escuta:true, motivo:""`, microfone aberto | medido |
| Heartbeat para (~9 s) | volta a `sem_python`, microfone solto; ao voltar, retoma sozinho | medido |
| `/python?vivo=0` | solta na hora; volta a retomar com o heartbeat | medido |
| Pausa manual + Python some e volta | continua `manual`, microfone solto | medido |
| **A1** com `modo_ativacao` real, app em pausa manual | continuou `manual`, microfone solto após 9 s | medido |
| **A3** SIGTERM no `modo_ativacao` (antes e depois da refatoração) | em ≤ 3 s: estado `espera`, `sem_python`, microfone solto, saída com código 0 | medido |
| **A4** `/escutar?modo=ondevice` e `modo=padrao` | evento com `motor_efetivo` `ondevice`/`padrao`, `ondevice_disponivel:true` | medido |
| **A5** gate ao vivo | rejeitou falas longas (`rej_dur:4`, `ult_dur:1.52`); com parâmetros largos, 7 segmentos passaram, o replay no pipeline rodou sem erro (1367 ms de CPU, ≈195 ms/segmento) e calculou distâncias; limiar e config voltaram aos padrões | medido |
| **A5** detecção real de "Jarvis" com o gate | precisa da sua voz | não testado |
| **A6** 18 frases pelo regex (as 4 de mídia/hora/abrir das 12 + 8 novas: desligue/liga/ligue/desligar o wi-fi, abra/abrir, pause/toque, próxima/proxima, "Que horas são?") | 18/18 ok (rota e decisão ligar/desligar, mídia) | medido |
| **A6** 5 frases em linguagem natural das 12 ("corta o wi-fi um pouco", "quero a rede wifi ativada", "solta o som", "passa pra faixa seguinte", "continua o som aí") | falharam por **timeout do 0.6B** (ver abaixo), não por regex. "não desliga o wifi" → `modelo:1_5b` ok | não verificado |
| **A7** timeout de 4 s + 3 falhas seguidas | disparou o reinício da porta 8001 (log `logs/classificador.jsonl`) | medido |
| **A7** detecção de slot preso (> PRESO_S) | lógica testada com servidor simulado (conta, zera ao liberar) | inferido (sem travar o llama-server real) |
| **A8/A9** sintaxe, `conectar`, toast, `falar` | ok | medido |
| **A8/A9** execução completa | exigem sua voz (e o A9 substitui o cadastro) | não testado |

## Problemas e riscos encontrados

1. **0.6B degradado no aparelho durante a sessão** (`nproc` = 2; 3,8 s/token; 16 s para 5 tokens). Com 4 s de timeout toda classificação falha e o watchdog reinicia o 8001 a cada minuto, em loop, enquanto o aparelho estiver nesse estado. O fluxo continua (cai na heurística/1.5B). Convém re-rodar `app/testes/teste_router.py` com o aparelho normal. Se o 0.6B normal levar > 4 s na 1ª chamada após o reinício, o aquecimento já é refeito pelo watchdog.
2. **Gate com defaults sem calibração**: duração 0,3–1,5 s e ZCR 0,03–0,35 são amplos de propósito. Pode rejeitar "Jarvis" falado devagar (> 1,5 s). Acompanhar `/scores` (`rej_dur`, `rej_esp`) no teste 5 e ajustar por `/config` ou desligar com `gate=0`.
3. **Latência do gate**: a detecção agora ocorre depois do fim da fala (+240 ms de silêncio + ≈195 ms de pipeline), em troca de menos CPU em ruído.
4. **Calibração**: o gate não se aplica ao negativo/cadastro, então o negativo é conservador. O limiar sugerido vem de 10 min; o teste dos 30 min (B5) é que confirma.
5. `/escutar` (rota existente, usada em testes) não exige heartbeat; só o fluxo pós-palavra (`aoDetectar`) exige.
6. Meu primeiro `pkill -f` casou com o próprio shell e derrubou uma execução de teste; o padrão do código ficou ancorado (`^llama-server .*--port 8001`).

## Estado deixado
Serviço instalado e rodando, **sem o Python**: o app está em `sem_python` (microfone solto, bolha cinza) até você subir o `main.py --voz --bolha`. Sem pausa manual gravada. Servidor 8001 no ar (lento).

## Ficou para a Parte B
Ver `checklist_testes_2026-12-06.md`: heartbeat com voz real, indicador verde, `calibrar.sh`, 20 "Jarvis" / 30 min, `latencia.sh`, bloqueado, auto-ativação, "para de ouvir" por voz, CPU silêncio/TV. E re-rodar `teste_router.py` com o aparelho normal para as 5 frases do 0.6B.
