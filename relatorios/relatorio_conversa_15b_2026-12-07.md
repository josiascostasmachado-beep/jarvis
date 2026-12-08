# Conversa com o 1.5B (porta 8081): avaliação de uso diário — 2026-12-07/08

## Conclusão: **NÃO utilizável no dia a dia** (com o 1.5B atual e esta tecnologia)
- Primeira palavra falada: mediana **3,6 s** (meta 2 s). O primeiro token sai em 1,3 s, mas uma frase falável precisa de ~20 tokens a ~6 tokens/s.
- Resposta completa: mediana 4,6 s (ok), mas o pior caso chega a **17,6 s** (meta 8 s).
- Qualidade em pt-BR: **16/40** na nota cega, com erros factuais (“Pedro Álvares Cabo”, “hexágono: sete”). Factuais: 3/5 (linha de base antiga: 4/5).
- Fragilidade: se o Android prender o servidor nos núcleos lentos, a primeira frase passa de 13 s.
Nenhuma mudança de parâmetro, quantização ou decodificação especulativa melhorou isso de forma real. O ganho viria de um modelo de conversa na nuvem (o cálculo “complexa” segue registrado no log para esse critério).

## Como foi medido
Termux nativo, via `termux-job-scheduler` (`logs/conv15/rodar.sh`), servidor próprio na porta 8082, 0.5B (8001) no ar, Claude Code só esperando. Medidor: `app/testes/bench_conversa.py`; plano e resultados brutos em `logs/conv15/` (`plano.json`, `saida.jsonl`). 20 perguntas por configuração, 1 rodada cada, temperatura 0,7, seed 42. Diferenças de ~0,2 s e de 1 factual são ruído. “1ª frase” = tempo até o primeiro trecho falável. O 3B já tinha sido removido (commit “Remove o modelo 3B do celular”).

## Etapa 1/6 — linha de base e prompt de voz (Q4_K_M, 4 threads)
| Config | 1º token (med/pior) | 1ª frase (med/pior) | Total (med/pior) | tok/s geração | Factuais | RSS / swap do 1.5B |
|---|---|---|---|---|---|---|
| Antes (personalidade+perfil, 256 tokens) | 1,49 / 1,99 | 4,58 / 9,78 | 12,5 / 49,6 | 5,4 | 4/5 | 1057 / 67 MB |
| Voz (1–3 frases, 120 tokens, memória ≤500 tokens) | 1,33 / 1,63 | 3,67 / 7,23 | **4,6 / 17,6** | 5,9 | 3/5 | 1210 / 0 |
| Voz + cache do prompt salvo e restaurado do disco | 1,33 / 1,61 | 3,62 / 7,17 | 4,6 / 17,9 | 6,0 | 3/5 | restaurar: 0,2 s |
Prompt do 1.5B: só ~13 tokens novos por pergunta (o prefixo fixo vem do cache). A velocidade de “processamento de prompt” medida (~10 tok/s) é de lotes minúsculos e não representa o ritmo real.

## Etapa 2 — quantização (mesmo modelo)
| Arquivo | 1º token | 1ª frase | Total | tok/s | Factuais | RSS |
|---|---|---|---|---|---|---|
| Q4_K_M (atual) | 1,33 | 3,67 | 4,6 | 5,9 | 3/5 | 1210 |
| Q4_0 | 0,81 | 2,00 | — | 7,4 | 0/5 | 932 |
| IQ4_XS (no lugar do IQ4_NL) | 1,54 | 3,97 | 5,0 | 6,5 | 4/5 | 935 |
- **Q4_0 saiu mais rápido, mas gerou lixo** (sequências de símbolos em todas as 20 respostas, nota 0): inutilizável neste build.
- IQ4_NL não existe nos repositórios deste modelo (Qwen oficial e bartowski); usei IQ4_XS. Ganha ~275 MB de RAM, sem ganho de velocidade, pior caso de 1º token maior (4,45 s). Não troca.

## Etapa 3 — parâmetros do servidor (um de cada vez, sobre “Voz”)
| Config | 1ª frase med/pior | Total med/pior | tok/s | Obs. |
|---|---|---|---|---|
| 4 threads (base) | 3,67 / 7,23 | 4,6 / 17,6 | 5,9 | |
| 6 threads | 3,74 / 42,8 | 4,55 / 51,5 | 5,85 | sem ganho, pior caso ruim |
| 4 threads, presos nos núcleos lentos (`taskset 0f`) | 13,4 / 28,5 | 17,7 / 69 | 1,5 | o risco existe |
| 6 threads, presos nos lentos | 70,7 / 257,7 | 115 / 723 | 0,3 | catastrófico |
| 2 threads só nos rápidos (`taskset c0`) | 4,69 / 8,25 | 5,7 / 20,8 | 5,4 | pior que 4 |
| `-fa on` | 4,32 / 8,47 | 5,6 / 21,1 | 5,0 | pior |
| `-fa on` + KV q8_0 | 5,12 / 7,5 | 5,65 / 28,5 | 5,0 | pior, 4/5 factuais (ruído) |
| `--ctx-size 1024` | 4,45 / 8,76 | 5,5 / 20,4 | 5,0 | sem ganho |
| `-b/-ub 256` | 4,01 / 7,84 | 5,0 / 19,2 | 5,5 | ruído |
| `-b/-ub 1024` | 4,03 / 7,86 | 5,05 / 19,2 | 5,5 | ruído |
| `--load-mode mmap+mlock` | 3,96 / 7,87 | 5,06 / 19,1 | 5,5 | ruído; swap 0 |
`--parallel 1` já era o padrão do script. As diferenças entre as linhas de 4 threads ficam dentro da variação entre rodadas (as mais recentes saíram um pouco mais lentas que a primeira, provavelmente por temperatura). **Decisão: manter 4 threads**, como no 0.5B; nenhum parâmetro tem ganho real. A geração (~6 tok/s) está limitada pela banda de memória do aparelho.

## Etapa 4 — decodificação especulativa (0.5B como rascunho)
`-md qwen2.5-0.5b…`: tokenizador compatível, o servidor carregou o rascunho, mas **sem ganho** (5,5 tok/s, 1ª frase 3,96 s, total 5,0 s) e os contadores de rascunho não foram reportados. Com amostragem a 0,7 e memória já apertada, **descartada**. Segue o 0.5B só como classificador.

## Etapa 5 — modelos de porte parecido (nota cega 0–2 por resposta; máx. 40)
Respostas embaralhadas e sem nome (A–E), avaliadas antes de abrir a chave (`logs/conv15/chave_cega.json`).
| Modelo | 1º token | 1ª frase | Total med/pior | tok/s | Factuais | Nota cega | RSS / swap |
|---|---|---|---|---|---|---|---|
| Qwen2.5-1.5B Q4_K_M (atual) | 1,33 | 3,67 | 4,6 / 17,6 | 5,9 | 3/5 | **16** | 1210 / 0 |
| Qwen3-1.7B (sem raciocínio) | 2,05 | 5,5 | 7,3 / 13,6 | 5,1 | 4/5 | **28** | 1352 / 0 |
| Gemma 3 1B | 6,2 | 8,0 | 12,1 / 15,8 | 7,6 | 5/5 | **26** | 976 / 15 |
| Llama 3.2 1B | 1,08 | 3,74 | 9,95 / 22,9 | 6,8 | 4/5 | 11 | 822 / 143 |
- **Qwen3-1.7B** dá o salto de qualidade (28 contra 16, respostas coerentes e curtas), mas é ~1,8 s mais lento na primeira frase. Nenhum modelo é “claramente melhor em velocidade e qualidade”, então **não troquei**. Se a qualidade pesar mais que ~2 s, a troca recomendada é o Qwen3-1.7B (arquivo em `models/ensaio/`).
- Gemma 3 1B: boa qualidade, mas o 1º token demora 6 s (não aproveita o cache do prompt fixo).
- Llama 3.2 1B: rápido no 1º token, qualidade fraca em pt-BR.

## Etapa 8 — configuração final e resultado
Configuração aplicada (já em `scripts/start_model.sh` e `core/conversa.py`): Qwen2.5-1.5B Q4_K_M, 4 threads, `--parallel 1`, ctx 2048, `--slot-save-path` (cache do prefixo fixo), prompt de 1 a 3 frases, `max_tokens` 120, memória ≤500 tokens depois do prefixo, fala em streaming frase a frase. Nenhuma das variações testadas melhorou isso, então não houve commit de configuração nesta rodada.

| Meta | Resultado | |
|---|---|---|
| Primeira palavra falada ≤ 2 s | 3,6 s (mediana) | ✗ |
| Resposta curta completa ≤ 8 s | 4,6 s mediana; 17,6 s pior | mediana ✓ / pior ✗ |
| Factuais não piores que a linha de base | 3/5 contra 4/5 | ✗ |
| 0.5B e conversa juntos, sem expulsar um ao outro | 1.5B 1210 MB RSS/0 swap; 0.5B 496 MB/53 MB swap; classificação 0,8 s (0,69 s sozinho) | ✓ (RAM disponível ~1,6 GB) |

## Pendências
- A medição “primeira palavra falada” aqui chega até o primeiro trecho de texto pronto; o `/falar` do app soma ainda a síntese de voz.
- Cada configuração rodou uma vez; 1 factual de diferença (3/5 contra 4/5) é ruído estatístico, mas o erro “Cabo” é real.
