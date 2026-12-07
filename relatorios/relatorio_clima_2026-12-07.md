# Ação "clima" — 2026-12-07

## O que mudou
- `core/clima.py` (novo): Open-Meteo (geocoding + forecast), cidade padrão Içara/SC, hoje, agora, amanhã, depois de amanhã, dias da semana e parte do dia ("amanhã de manhã"), cidade citada, respostas curtas para fala.
- `core/router.py`: regra fixa para clima, com o `normalizar()` existente. Fica antes da mídia, senão "próximo sábado" viraria "próxima música".
- `core/camada_acoes.py`: ação `clima` (`quando`, `cidade`) em `ACOES`, `ESQUEMA`, descrição e 2 exemplos; `max_tokens` 40 → 60. Palpite de clima do 0.6B só vale se a frase falar de tempo/chuva/temperatura; `quando` e `cidade` são conferidos contra o texto.
- `core/main.py`: executa `acao:clima`; incluída em `PERMITIDAS_BLOQUEADO`. A recusa de desbloqueio por voz não mudou.
- `app/testes/teste_router.py`: 13 casos novos.

## Testes no modo texto (`python3 main.py`)
| Frase | Resposta real |
|---|---|
| qual a previsão do tempo | Hoje em Içara: máxima de 28, mínima de 19, com 6% de chance de chuva. |
| vai chover amanhã? | Não deve chover amanhã em Içara: a chance é de 18%. |
| como tá o tempo em Florianópolis | Agora em Florianópolis: 25 graus, com sensação de 26, sol entre nuvens. Hoje a máxima é de 28 e a chance de chuva é de 18%. |
| tá frio agora? | Não está frio em Içara: 26 graus, com sensação de 28. |
| previsão pro sábado | No sábado em Içara: máxima de 25, mínima de 20, com 71% de chance de chuva à tarde. |
| what's the weather tomorrow | Amanhã em Içara: máxima de 26, mínima de 19, com 18% de chance de chuva. |
| quanto tempo falta pro almoço | Não virou clima: foi para o modelo de conversa, que estourou os 45 s ("Demorei demais, tenta de novo daqui a pouco."). |
| que horas são | Agora são 17:41. |
| sem conexão: qual a previsão do tempo | Não consegui ver a previsão agora, estou sem conexão. |
| sem conexão: vai chover em Florianópolis? | Não consegui ver a previsão agora, estou sem conexão. |

No teste sem conexão desliguei **Wi-Fi e dados móveis** (há chip Claro; só o Wi-Fi não deixaria sem internet). Os dois foram religados em seguida.

`teste_router.py`: 36/36 com o limite de classificação do 0.6B relaxado para 40 s (mede só o acerto). Com o limite normal de 4 s houve estouros, ver abaixo.

## Decisões
- Resposta sempre em português, mesmo para pergunta em inglês (a voz é pt-BR).
- Cache de 15 min por cidade e dia da consulta; uma consulta traz 8 dias.
- "Fim de semana", "semana que vem", "ontem" e "dia 15": o Jarvis diz que não atende, em vez de responder sobre outro dia.
- Sem dia citado, "tá …?" e "qual a temperatura?" valem para agora; o resto, para hoje.

## Pendências e riscos
1. **0.6B mais lento.** O prompt foi de ~830 para ~940 tokens. Nas medições alternadas a classificação ficou de 0 a 30% mais lenta, e o aparelho oscilou muito (aquecimento). O limite de 4 s já era apertado: o prompt antigo também estourou em até 11 de 16 chamadas com o aparelho quente. Não mudei o limite. Quando estoura, a frase vai para o modelo de conversa. As perguntas de clima comuns não dependem do 0.6B (regra fixa).
2. **Watchdog x aquecimento (já existia).** Aquecer o 0.6B do zero levou 42 s com o prompt antigo, acima dos 30 s em que o watchdog declara o slot preso e reinicia o servidor. Isso pode virar laço de reinícios. Nos testes aqueci em partes. Vale corrigir à parte.
3. O 0.5B quase não reconhece clima em frases indiretas ("levo um casaco amanhã?", "vai ventar muito hoje?").
4. **Reinicie o Jarvis** para valer o código novo.
