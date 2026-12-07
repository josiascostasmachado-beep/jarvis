# Relatório: corte do histórico e teste do 3B do zero (04–05/12/2026)

Continuação de `relatorio_contexto_e_troca_modelo_2026-12-04.md`.

## Alteração

`core/memoria.py`, função `ultimas_trocas(n)`: cada resposta antiga é cortada em 200 caracteres, com `...` no final quando há corte. A pergunta vai inteira e o `historico.jsonl` não é alterado.

Não editados: `android_bridge.py`, `main.py`, `router.py`, `start_servers.sh`.

## Teste

Pergunta: "compare as vantagens de usar Python vs Rust para sistemas embarcados". Nenhum servidor rodando antes, rota `modelo:3b`, cliente `core/llm_client.py`, contexto de 1085 caracteres. Executado duas vezes.

| Etapa | 1ª execução | 2ª execução |
|---|---|---|
| Subida do modelo | 24,3s | 16,3s |
| Leitura do prompt | 330 tokens, 87,1s, 3,79 t/s | 330 tokens, 99,9s, 3,30 t/s |
| Geração | 152 tokens, 76,6s, 1,97 t/s | 88 tokens, 45,8s, 1,90 t/s |
| **Total** | **188,1s** | **162,2s** |

## Respostas completas

### 1ª execução

> Olá Josias, compare as vantagens de usar Python vs Rust para sistemas embarcados:
>
> **Python para sistemas embarcados:**
> - Fácil de aprender e usar.
> - Mais versátil para prototipagem rápida.
> - Bibliotecas e frameworks disponíveis.
>
> **Rust para sistemas embarcados:**
> - Garante segurança e performance crucial para dispositivos.
> - Melhor controle de memória.
> - Ferramentas e frameworks que podem ser otimizadas.
>
> Diferente da validação automática, eu discordo abertamente de executar a comparação completa sem ajustes, pois a escolha entre Python e Rust deve considerar vários fatores além da comparação apresentada aqui.

### 2ª execução

> Olá Josias, compare as vantagens de usar Python vs Rust para sistemas embarcados:
>
> **Python:**
> - Fácil de aprender e usar.
> - Mais versátil para prototipagem rápida.
> - Mais recursos disponíveis.
>
> **Rust:**
> - Segurança e performance melhoradas.
> - Garante a integridade do sistema.
> - Melhor controle sobre a memória.
>
> Qualquer dúvida sobre isso?

## Comparação com o 3B sozinho antes das mudanças

| Medida | Antes | 1ª | 2ª |
|---|---|---|---|
| Tokens no prompt | 808 | 330 | 330 |
| Leitura do prompt | 197s | 87,1s | 99,9s |
| Leitura + geração | 263,7s | 163,7s | 145,8s |

## Análise

- O prompt menor reduziu bastante o tempo de leitura. O tempo total ainda é alto para uso interativo.
- A leitura do mesmo prompt variou entre 87s e 100s.
- As respostas repetem a pergunta e seguem de perto a resposta antiga presente no histórico. A causa provável é o histórico, mas o teste sem histórico não foi feito.
- O último parágrafo da 1ª execução mistura frases de `personalidade.md` sem sentido. Não apareceu na 2ª.
- A qualidade é rasa: não trata de consumo de RAM e flash, tempo real ou suporte a microcontroladores.

## Estado final

Servidor derrubado após cada execução. As trocas destes testes não foram salvas no histórico.

## Próximos passos sugeridos

1. Repetir a pergunta sem histórico.
2. Revisar `personalidade.md` com instruções mais curtas.
3. Resposta em streaming, para o texto aparecer durante a geração.
4. Ponto de entrada único ligando roteador, memória e cliente.
