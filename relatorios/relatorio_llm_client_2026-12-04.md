# Relatório: cliente LLM, roteador e desempenho (04/12/2026)

## Arquivos

| Arquivo | Situação |
|---|---|
| `core/llm_client.py` | Já existia. Timeout alterado para 60s e depois para 300s (atual) |
| `core/router.py` | Já tinha a heurística de complexidade. Não editado |
| `scripts/start_model.sh` | Novo. Mantém um modelo carregado por vez |
| `android_bridge.py`, `main.py`, `memoria.py`, `start_servers.sh` | Não editados |

## Rota do llama-server

O `llama-server --help` filtrado não mostra o nome das rotas. No servidor rodando, `/v1/chat/completions` e `/completion` responderam 400 a um corpo vazio (não 404), então as duas existem. O cliente usa `/v1/chat/completions`.

## Testes

| Teste | Configuração | Resultado |
|---|---|---|
| "abre o Instagram" | roteador | `acao:abrir_app`, nenhum modelo chamado |
| "bom dia, tudo bem?" (1.5B) | 3 modelos carregados, timeout 60s | OK, 57,2s |
| Python vs Rust (3B) | 3 modelos carregados, timeout 60s | Falhou: timeout |
| Python vs Rust (3B) | 3 modelos carregados, timeout 300s | Falhou: timeout (300,1s) |
| Python vs Rust (3B) | só o 3B, ctx 2048, parallel 1, 4 threads | OK, 263,7s |
| "bom dia, tudo bem?" (1.5B) | só o 1.5B, mesmas opções | OK, 110s (não salvo no histórico) |

## Detalhe dos tempos

| Modelo | Leitura do prompt | Geração |
|---|---|---|
| 3B | 808 tokens em 197s (4,1 t/s) | 119 tokens em 67s (1,8 t/s) |
| 1.5B | 1000 tokens em 106s (9,4 t/s) | 15 tokens em 3,6s (3,9 t/s) |

A resposta do 3B foi rasa: repetiu "desempenho" e "performance" e não tratou de consumo de RAM ou flash.

## Conclusões

- O maior custo nos dois testes medidos é a leitura do prompt, formado principalmente pelo contexto de memória.
- Carregar um modelo por vez deixa menos peso na memória, mas não resolveu a lentidão. Os 110s e os 57s do 1.5B não são comparáveis: o histórico cresceu e o número de threads mudou.
- O 3B só concluiu isolado e com opções leves. Várias coisas mudaram juntas, então não se sabe qual fez a diferença.

## Riscos

- `carregar_contexto()` envia as últimas 10 linhas do histórico, inclusive erros e timestamps.
- Com contexto 2048 e até 256 tokens de resposta, o histórico crescendo pode estourar o limite.
- O 0.5B não foi testado com chamadas.

## Uso do script novo

```bash
~/jarvis/scripts/start_model.sh 3b|1_5b|0_5b|stop
```

Carga medida: 1.5B em 14s; troca para o 3B em 17s. O script ainda não é chamado automaticamente pelo cliente.

## Próximos passos

1. Reduzir o contexto: últimas 2 ou 3 trocas, sem erros e sem timestamps.
2. Enviar a personalidade como mensagem `system`.
3. Troca automática de modelo: `classificar()` → `start_model.sh` → `chamar_modelo()`.
4. Resposta em streaming.

Ao fim dos testes, nenhum servidor ficou rodando.
