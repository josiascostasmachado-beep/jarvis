# Relatório: camada 0.6B (qwen2.5-0.5b) como classificador de ações (05/12/2026)

## Arquitetura

Fluxo do `router.classificar()`: regex (custo zero) → 0.5B → heurística 1.5B/3B.

| Arquivo | Mudança |
|---|---|
| `scripts/start_model.sh` | 0.5B na porta **8001**, ctx 2048, nunca derrubado pela troca. `3b`, `1_5b` e `stop` só derrubam 1.5B/3B. Novo `stop_all` derruba tudo. |
| `core/camada_acoes.py` (novo) | `classificar_acao(texto)` retorna `{"acao","parametros"}` ou `None`. `max_tokens` 40, temperatura 0, JSON forçado por esquema, 20 exemplos no prompt, limite de 60s. |
| `core/router.py` | Chama o 0.5B quando o regex não bate. A rota continua sendo o texto `acao:<nome>`, com o atributo `.parametros`. |
| `core/main.py` | Usa os parâmetros; sobe o 0.5B ao iniciar. |
| `core/llm_client.py` | Porta 8001 → `0_5b`. |
| `core/android_bridge.py` | `controle_midia` ganhou `tocar`, `pausar` e `anterior`. |

`scripts/start_servers.sh` não foi alterado e ainda sobe um 0.5B na porta 8082: **não use junto**.

## Tempos do 0.5B isolado

| Medida | Tempo |
|---|---|
| Subir o servidor | 7,1s |
| Chamada simples (sem o prompt de ações) | 1,59s na 1ª; 0,43s depois |
| 1ª classificação após subir o servidor | **29,26s** |
| Classificação aquecida | mediana **2,49s** (2,05 a 3,28s) |

## Reconhecimento (versão final; nenhuma ação executada)

Nenhuma das frases casa com o regex.

| Frase | Resultado |
|---|---|
| entra no instagram pra mim | ✅ abrir_app(instagram) |
| quero ver o whatsapp | ✅ abrir_app(whatsapp) |
| inicia o youtube | ✅ abrir_app(youtube) |
| pode me mostrar o gmail | ✅ abrir_app(gmail) |
| preciso do telegram agora | ❌ nenhuma |
| vai pro mapa do google | ❌ nenhuma |
| ativar wifi | ✅ ligar |
| desativa o wi-fi | ❌ **ligar (invertido)** |
| quero ficar sem wifi | ❌ **ligar (invertido)** |
| conecta a internet sem fio | ✅ ligar |
| pode desligar a rede wifi | ✅ desligar |
| preciso do wifi ligado | ✅ ligar |
| dá um pause aí | ✅ pausar |
| passa pra faixa seguinte | ✅ proxima |
| volta pra música anterior | ✅ anterior |
| solta o som de novo | ❌ pausar (esperado: tocar) |
| para a música | ❌ proxima (esperado: pausar) |
| avança essa faixa | ✅ proxima |
| me diz o horário agora | ✅ hora_atual |
| tá que horas aí? | ✅ hora_atual |
| qual é a hora certa? | ✅ hora_atual |
| preciso saber as horas | ✅ hora_atual |
| já passou do meio-dia? me fala a hora | ✅ hora_atual |
| quero voltar pro meu seriado | ✅ continuar_netflix |
| retoma o episódio que eu estava vendo | ✅ continuar_netflix |
| segue a série da netflix | ✅ continuar_netflix |
| bota de novo aquilo que eu tava assistindo na netflix | ❌ abrir_app(netflix) |
| vamos terminar de ver o episódio de ontem | ✅ continuar_netflix |

| Ação | Acertos |
|---|---|
| abrir_app | 4/6 |
| toggle_wifi | 4/6 |
| controle_midia | 4/6 |
| hora_atual | 5/5 |
| continuar_netflix | 4/5 |
| **Total de ações** | **21/28** |
| Conversa → `nenhuma` → `modelo:1_5b` | **10/10** |

Frases de conversa: inteligência artificial; pensar sobre carreira; curiosidade sobre o espaço; "como você está hoje?"; aprender violão; vírus e bactéria; conselho para dormir; filme de ontem; "o que é uma rede wifi?"; agradecimento.

## Ajuste do prompt

| Prompt | Frases originais (ações) | Frases novas (ações) | Conversa |
|---|---|---|---|
| 10 exemplos (inicial) | 9/28 | 3/15 | 16/16 |
| 20 exemplos (adotado) | 21/28 | 10/15 | 16/16 |

Os exemplos foram ampliados depois de ver os erros nas frases originais; nenhuma frase de teste está no prompt. As "frases novas" são o indicador menos enviesado: cerca de dois terços de acerto. Um terceiro prompt, com instrução extra, não foi melhor.

## Teste encadeado (`main.py` real)

| Passo | Tempo | Processos (RSS) | Swap usado |
|---|---|---|---|
| Antes | | 0.5B 599 MB | 2048 MB |
| "me diz o horário agora" (ação) | 6,2s | 0.5B 599 MB | 2047 MB |
| "me ajuda a pensar sobre minha carreira" (1.5B, carga fria) | 50,6s | 0.5B 273 + 1.5B 1111 MB | 2202 MB |
| "tá que horas aí?" (ação) | 7,6s | 0.5B 507 + 1.5B 1093 MB | 2304 MB |
| `start_model.sh 3b` | 17,5s | 0.5B 357 + 3B 1940 MB | 2991 MB |
| `start_model.sh 1_5b` | 10,6s | 0.5B 182 + 1.5B 1120 MB | 3064 MB |
| `start_model.sh stop` | 1,3s | 0.5B 182 MB | 3058 MB |

- O 0.5B manteve o mesmo processo (PID 19701) em todas as trocas; 1.5B e 3B nunca ficaram juntos.
- **Há disputa por RAM:** a memória residente do 0.5B caiu de 599 para 182 MB e o swap subiu cerca de 1 GB, sinal de que parte dele foi paginada. Nada falhou, mas a ação seguinte pode ficar mais lenta.
- O 3B foi carregado, mas não gerou resposta neste teste.
- O histórico de conversa foi restaurado depois do teste.

## Outras verificações (simuladas)

Os parâmetros chegam certos às funções (`pausar`, `proximo`, `anterior`, `tocar`, wifi, nome do app); as frases do regex não chamam o 0.5B; JSON inválido, `nenhuma` ou parâmetro ausente retornam `None`.

## Riscos e limitações

1. **Ações erradas são executadas sem confirmação.** O pior caso é o wifi invertido.
2. Toda frase fora do regex, inclusive conversa, paga cerca de 2,5s a mais.
3. A 1ª classificação leva cerca de 29s.
4. Os novos comandos de mídia não foram testados no celular.
5. `abrir_app` depende do nome estar em `MAPA_APPS`.

## Sugestões (não aplicadas)

1. Decidir o `estado` do wifi por palavras (deslig, desativ, sem, corta) e usar o 0.5B só para a ação.
2. Aquecer o 0.5B com uma classificação ao iniciar.
3. Confirmar com o usuário antes de desligar o wifi quando a ação vier do 0.5B.
