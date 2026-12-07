# Otimização do classificador 0.5B (porta 8001) — 2026-12-07

## 1. Resultado

| | Antes | Depois | Meta |
|---|---|---|---|
| Classificação, mediana | 2,71 s | **0,69 s** | < 1 s ✓ |
| Classificação, pior das 20 frases | 3,74 s | 1,05 s (19 de 20 abaixo de 1 s) | |
| Aquecimento, partida normal | 33,7 s | **0,35 a 0,51 s** | < 10 s ✓ |
| Aquecimento, 1ª partida após mudar o prompt | 33,7 s | 26,7 s | acima da meta (só uma vez) |
| 1ª classificação depois de muito tempo parado | 3,45 s | **1,30 s** | acima de 1 s |
| Acerto do modelo (50 frases) | 40 | **46** | não cair ✓ |
| Frases fora do ajuste (35) | 25, com 2 ações indevidas | 32, com 0 | |
| `teste_router.py` | | 36/36 | |

Configuração final: 4 threads, `--slot-save-path`, `--load-mode mmap+mlock`, saída em código curto. O 8001 já está rodando assim.

## 2. Como foi medido
- **Termux nativo**, lançado pelo `termux-job-scheduler`, num servidor próprio (porta 8002), com o Claude Code só esperando. Medidor: `app/testes/bench_05b.py`.
- Tudo o que o Claude Code lança direto roda sob o proot. Os ensaios feitos assim (ajuste do prompt) valem só para **acerto**, que não depende do tempo (temperatura 0).
- Bateria entre 33 e 36 °C; pausas entre as rodadas.
- Os commits das etapas 2 a 4 foram feitos durante a janela de ociosidade do teste de memória (operações leves, sem medição de tempo em curso).
- Cada configuração foi medida uma vez, salvo onde indicado. Diferenças de ~0,1 s estão perto do ruído.

## 3. Etapa 1 — linha de base
Aquecimento 33,7 s; mediana 2,71 s; 50 de 50 frases acima de 1 s.

`free -m` antes: total 5641, usado 3756, disponível 1884, swap usado 2843. Depois: usado 3836, disponível 1804, swap 2953.

### Tempo por frase (segundos; ✓ = classificou certo)
| Frase | Antes | Depois |
|---|---|---|
| corta o wi-fi um pouco | 2,49 ✓ | 0,67 ✓ |
| quero a rede wifi ativada | 2,52 ✓ | 0,69 ✓ |
| dá um pause aí | 2,94 ✓ | 0,75 ✓ |
| solta o som | 3,26 ✓ | 0,70 ✓ |
| passa pra faixa seguinte | 3,25 ✓ | 0,78 ✓ |
| volta pra música anterior | 3,27 ✓ | 0,69 ✓ |
| que horas são | 2,31 ✗ | 0,52 ✓ |
| abre a netflix | 3,19 ✓ | 0,69 ✓ |
| abra o Spotify | 2,96 ✓ | 0,61 ✓ |
| abrir o chrome | 3,02 ✓ | 0,66 ✓ |
| qual a previsão do tempo | 3,74 ✓ | 0,73 ✓ |
| vai chover amanhã? | 2,57 ✗ | 0,81 ✓ |
| como tá o tempo em Florianópolis | 2,72 ✗ | 0,85 ✓ |
| tá frio agora? | 2,40 ✗ | 0,69 ✓ |
| quanto tempo falta pro almoço | 2,56 ✓ | 0,93 ✓ |
| há quanto tempo você existe | 2,43 ✓ | 0,85 ✓ |
| estou com frio | 2,41 ✓ | 0,69 ✓ |
| não desliga o wifi | 2,98 ✓ | 0,62 ✓ |
| qual a temperatura do forno pra assar bolo | 2,69 ✓ | 1,05 ✓ |
| continua o som aí | 3,27 ✓ | 0,74 ✓ |

## 4. Etapa 2 — núcleos e threads
Rápidos (A76): `cpu6` e `cpu7`, 2,2 GHz. Lentos (A55): `cpu0` a `cpu5`, 2,0 GHz. O grupo `background` do Android libera só `cpu0-3`.

| Configuração | Prompt antigo: mediana / aquec. | Prompt novo: mediana / aquec. |
|---|---|---|
| 2 threads só nos rápidos (`taskset c0`) | 2,03 s / 41,4 s | 0,66 s / 27,2 s |
| 4 threads (como era) | 2,71 e 2,98 s / 34 s | 0,69 e 0,72 s / 23 a 25 s |
| 6 threads | 2,38 s / 28,0 s | 0,51 a 0,59 s / 18 a 22 s |
| **4 threads presas nos 4 lentos** | 3,65 s / 63,0 s | 1,18 e 1,24 s / 46 a 52 s |
| **6 threads presas nos 4 lentos** | não medido | **10,6 e 10,3 s** / 63 a 68 s |

**Decisão: ficam 4 threads. Isso contraria o "fique com a mais rápida".** 6 threads ganha 0,1 a 0,2 s, mas se o Android prender o processo nos núcleos lentos cada frase passa de 10 s e estoura o limite de 4 s. Desligar a espera ativa (`--poll 0`) não resolveu (10,3 s). Não vi o servidor ser preso assim no uso real (esteve sempre em `/foreground` ou `/top-app`); é uma proteção. Para usar 6, trocar `--threads 4` em `scripts/start_model.sh`.

2 threads nos rápidos não compensa com o prompt novo: aquece mais devagar e classifica igual.

## 5. Etapa 3 — saída curta
O modelo responde uma palavra de uma lista fechada, imposta por gramática: `hora`, `wifi`, `midia`, `abrir`, `netflix`, `clima`, `nenhuma`.

Parâmetros por regra: wifi e mídia por `valor_por_palavras`; nome do app pela lista `MAPA_APPS` ou pela palavra depois do verbo; cidade e dia por `clima.py`. Hora e netflix passaram a ser **conferidas contra o texto**, e "abre a netflix" continua sendo só abrir.

O formato curto sozinho **piorou** o acerto, e precisou de ajuste:

| Variação | Acerto (50) |
|---|---|
| Classificador antigo (JSON) | 40 |
| Código curto, mesmos exemplos | 33 |
| + instrução detalhada | 34 |
| + 4 exemplos e ordem | 39 a 40 |
| + 8 exemplos (30 no total) | 43 a 44 |
| **+ desconto de -1 no "nenhuma" (adotado)** | **46** |

O modelo pende para "nenhuma"; o desconto (`logit_bias`) compensa. Para não inflar o número, nenhuma frase de teste entrou nos exemplos. O conjunto de 35 frases foi usado para escolher entre 3 variações, então não é totalmente independente.

**Erros que restam:** "toque a música", "proxima faixa", "qual a temperatura?" e "preciso levar guarda-chuva?". As quatro são resolvidas pela regra fixa do router antes de chegar ao modelo.

## 6. Etapa 4 — aquecimento pelo disco
A versão do llama.cpp suporta. Depois do primeiro aquecimento, o estado do prompt é salvo em `models/cache_05b/` (8,4 MB) e restaurado nas partidas seguintes. O nome do arquivo muda junto com o prompt ou o modelo; arquivo ausente ou estragado só faz reprocessar.

| | Aquecimento |
|---|---|
| Antes | 33,7 s |
| Prompt novo, sem cache | 18,3 s (6 threads), 26,7 s (4 threads) |
| Prompt novo, com cache | **0,35 a 0,51 s** |

Isso também tira, no uso normal, o laço em que o watchdog (30 s) matava um aquecimento de ~40 s.

## 7. Etapa 5 — memória
Não há `--mlock` nem `--no-mmap` nesta versão; o equivalente é `--load-mode`.

| Modo | RSS | Travado | Observação |
|---|---|---|---|
| `mmap` (padrão) | 562 MB | 0 | |
| `none` (sem mmap) | 556 MB | 0 | carga um pouco mais lenta (2,6 contra 2,1 s) |
| `mlock` | 558 MB | 323 MB | falha no buffer principal de 339 MB: "Out of memory" |
| **`mmap+mlock`** | 557 MB | 325 MB | sem aviso, sem root |
| `mlock` + `--cache-ram 0` | 556 MB | 323 MB | sem diferença |

Um teste de pressão (outro processo tomando 800 MB) **não** despejou o servidor em nenhum modo. O que despeja é o tempo parado:

| Servidor parado | RSS / swap antes da frase | 1ª frase | 2ª frase |
|---|---|---|---|
| O 8001 antigo, horas parado | 3 / 268 MB | 3,45 s | 1,83 s |
| Novo, 30 min, `mmap` | 328 / 257 MB | 3,55 s | 1,58 s |
| Novo, 30 min, `mmap+mlock` | 328 / 254 MB | **1,30 s** | 0,83 s |

A trava não impede o swap do restante do processo (~250 MB). É uma amostra por modo.

**Custo:** 325 MB de RAM ficam presos o tempo todo. Com o modelo 3B carregado, isso reduz a folga.

## 8. Commits (todos em `main`, com push)
| Commit | Conteúdo |
|---|---|
| `0c05f0f` | etapa 2: medidor (e as 6 threads, depois revertidas) |
| `3376084` | etapa 3: código curto |
| `0c5c131` | etapa 4: cache em disco |
| `0132f7f` | etapa 5: `mmap+mlock` |
| `c0e51c4` | volta a 4 threads |

## 9. Pendências
1. **1ª frase depois de muito tempo parado: 1,30 s.** Uma classificação de manutenção a cada poucos minutos talvez resolva, ao custo de bateria. Não implementei nem medi.
2. **Primeira partida depois de mudar o prompt:** 27 s. Se o processo estiver restrito aos núcleos lentos, passa de 50 s e o watchdog pode reiniciar antes de o cache ser salvo. O cache atual já está salvo.
3. A medição foi com o `main.py` parado. **Inicie o Jarvis** e vale conferir com voz.
