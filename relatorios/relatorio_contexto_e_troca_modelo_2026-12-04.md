# Relatório: contexto reduzido e troca automática de modelo (04/12/2026)

Continuação de `relatorio_llm_client_2026-12-04.md`.

## Alterações

### `core/memoria.py`
- `carregar_contexto()` envia só as 2 últimas trocas válidas (antes, 10 linhas cruas).
- Nova função `ultimas_trocas(n)`: ignora linhas inválidas e respostas que começam com `Erro:` ou `Erro ao `.
- Formato enviado: `Usuário: …` / `Jarvis: …`, sem timestamps nem nome do modelo.
- `historico.jsonl` continua guardando tudo. `salvar_troca()` não mudou.

### `core/llm_client.py`
- O contexto (personalidade, perfil e histórico) vai na mensagem `system`; a pergunta vai como `user`.
- Antes de chamar, consulta `/health` na porta. Se não responder, roda `scripts/start_model.sh` com o modelo certo (8080 = 3b, 8081 = 1_5b, 8082 = 0_5b).
- Timeout de 300s para a resposta e para subir o modelo. `max_tokens` 256.
- Não usa arquivo de estado.
- O chamador precisa passar `memoria.carregar_contexto()`; sem contexto, vai só a pergunta.

Não editados nesta etapa: `android_bridge.py`, `main.py`, `router.py`, `start_servers.sh`.

## Teste do zero: "bom dia, tudo bem?"

Nenhum servidor rodando antes. Roteado para `modelo:1_5b`.

| Etapa | Tempo |
|---|---|
| Subir o modelo e outros custos (total menos o pedido) | cerca de 12s |
| Ler o prompt (387 tokens, 8,6 t/s) | 44,8s |
| Gerar a resposta (19 tokens, 3,8 t/s) | 4,8s |
| **Total** | **61,6s** |

Resposta: "Olá Josias! Como você está hoje? Estou tudo bem, obrigado!"

## Comparação com o teste anterior (1.5B sozinho)

| Medida | Antes | Agora |
|---|---|---|
| Tokens no prompt | 1000 | 387 |
| Tempo do pedido ao modelo | 110s | 49,6s |

É uma medição de cada, então os números podem variar entre execuções.

## Pontos de atenção
- A resposta longa sobre Python vs Rust ainda está entre as 2 últimas trocas e ocupa boa parte do prompt.
- Com `start_servers.sh`, os três modelos sobem e o cliente usa o que estiver no ar, sem derrubar os outros.
- O 3B não foi testado com o cliente novo.
- A troca desta etapa não foi salva no histórico. O servidor foi parado ao final.
- `perfil_usuario.md` ainda não tem dados além do título.

## Próximos passos sugeridos
1. Cortar cada resposta antiga em cerca de 200 caracteres.
2. Testar o 3B do zero com o cliente novo.
3. Ligar roteador, memória e cliente em um ponto de entrada único.
4. Resposta em streaming.

## Backups
Em `/tmp/claude-0/-data-data-com-termux-files-home-jarvis/51ee0624-a76c-48cb-b1f0-e868584a1ab0/scratchpad/` (temporário): `memoria.py.bak` e `llm_client.py.v2.bak`.
