# Relatório: espera de 4s depois do toque (05/12/2026)

Continuação de `relatorio_recuperacao_otimizada_2026-12-05.md`.

## Mudança

`core/android_bridge.py`, `_tocar_player()`: `timeout 8` trocado por `timeout 4`. Uma linha.

A verificação do foco a cada 0,3s, saindo assim que `PlayerActivity` aparece, **já existia**. Por isso a mudança acelera a falha, não o acerto. Sem confirmação, o fluxo segue para a recuperação sem perguntar nada. O limite vale também para o toque da busca normal.

## Como foi medido

"No aparelho" é o tempo do toque até o fim da espera, pelo relógio do celular (instrumentação só no script de teste). "Chamada" inclui o `rish2` e as rolagens.

## Resultados (Netflix fechada à força antes de cada execução)

| Execução | No aparelho | Chamada do toque | Buscar a seção e tocar | Total | Final |
|---|---|---|---|---|---|
| Mapa antigo (2 rolagens, y=1167) | 4,17s (sem player) | 9,85s | 83,40s | 98,24s | **Falhou** |
| Preparação (busca normal) | 0,84s | 3,48s | 21,99s | 36,84s | `PlayerActivity` |
| Sucesso 1 (mapa novo) | 0,94s | 6,20s | 6,20s | 20,57s | `PlayerActivity`, `PLAYING` |
| Sucesso 2 (mapa novo) | 0,73s | 5,73s | 5,73s | 19,83s | `PlayerActivity`, `PLAYING` |
| Item errado (540, 150) | 4,11s (falha) e 0,77s (acerto) | 8,95s e 3,20s | 16,92s | 36,29s | `PlayerActivity`, `PLAYING` |

Nos acertos com sessão de mídia: "Decepção, T1:E1".

## Falha detectada

- Antes: limite de 8s no aparelho; chamada de 14,07s e 14,37s (com 2 rolagens).
- Depois: **4,11s no aparelho**; chamada de 8,95s (com 1 rolagem).
- A diferença entre as chamadas inclui uma rolagem a menos; o ganho do limite em si é de cerca de 4s.
- Recuperação no item errado: leitura de tela 4,77s e toque na fileira visível (186, 617), sem subir ao topo.
- Total 36,29s contra 45,66s antes: não é comparação direta (rolagens, perfil e abertura variaram).

## Incidente: a tela inicial mudou e a recuperação falhou

Na primeira execução, com o mapa que funcionava antes (2 rolagens, 186, 1167):

1. O toque abriu a **página de detalhes de "O Mentalista"**: a fileira tinha mudado de lugar. Nada foi reproduzido.
2. A página de detalhes usa o mesmo foco (`o.mMB`) e mostra a barra inferior com "Minha Netflix". `_voltar_para_inicio` a aceitou como tela inicial e **não apertou voltar**.
3. A busca rolou 5 vezes pela lista de episódios e desistiu. Total: 98,24s.
4. O mapa não foi alterado.

Não foi causado pelo limite de 4s: a tela lida depois era a de detalhes, não um player.

Para continuar o teste, removi `rolagens` e `item` do mapa e rodei a busca normal, que achou a fileira com 1 rolagem e salvou `(186, 586)`.

## Estado final

`netflix: {rolagens: 1, item: (186, 586), perfil: (225, 2003)}` (restaurado do backup após o teste de falha).

## Limitações e riscos

- Acertos no aparelho entre 0,73 e 0,94s, folga grande para 4s; com rede lenta o player pode passar disso, e a recuperação o fecharia e tocaria de novo.
- Poucas medições.
- `KEYCODE_BACK` continua sem ter sido exercitado no celular.

## Próximos passos (não aplicados)

1. **Corrigir o reconhecimento da tela inicial:** exigir algo exclusivo dela (por exemplo, a aba "Início" selecionada ou os filtros "Séries/Filmes") ou apertar voltar quando a leitura mostrar uma página de detalhes. É o problema mais importante.
2. Conferir o título pela sessão de mídia.
