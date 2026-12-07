# Relatório: teste do caminho de falha no celular (05/12/2026)

Continuação de `relatorio_rolagem_e_toque_unificados_2026-12-05.md`. Nenhum código de produção foi alterado (`md5sum` de `core/*.py` igual antes e depois).

## Método

- Backup: `memory/mapas_apps_backup.json`.
- Item errado de propósito: `(540, 150)`, no topo da tela; `rolagens: 2` mantido.
- Netflix fechada à força antes de cada execução.
- Script de observação fora do projeto, que chama `main.processar("continua de onde parei")` e registra tempos envolvendo as funções em memória. Os registros acrescentam impressão, não chamadas ao celular.

## Execução 1: mapa errado

| Etapa | Tempo |
|---|---|
| Abrir e ler | 12,56s |
| Tocar no perfil e esperar | 4,68s |
| Rolagens + toque errado + espera de 8s | 14,07s |
| Releitura do foco (dentro de `_tocar_e_esperar_player`) | 2,82s |
| Releitura do foco (antes de voltar) | 2,97s |
| `_voltar_para_inicio` (1 leitura de foco 2,80s + 1 de tela 5,48s) | 8,28s |
| Subir ao topo (3 rolagens) | 6,94s |
| Busca normal, incluindo o toque final | 27,03s |
| "Buscar a seção e tocar" (soma desde o toque errado) | 62,12s |
| **Total** | **79,37s** |

Dentro da busca: espera de 1s; leitura 4,82s; rolagem + leitura 6,75s e 6,99s; toque + player 7,44s (a saída do toque voltou vazia e o foco foi relido em 3,93s).

## Resultado de cada item do passo 4

| Item | Resultado |
|---|---|
| Toque errado não virou `PlayerActivity` em 8s | **Confirmado.** Foco `o.mMB` (tela inicial) na saída do comando e em duas releituras. |
| `_voltar_para_inicio` voltou à tela inicial | Retornou `True` em 8,28s com **0 `KEYCODE_BACK`**: o app não tinha saído da tela inicial. **O aperto de voltar não foi testado.** |
| Caiu na busca normal e achou a fileira | **Sim.** Duas rolagens, ambas "confirmadas", título "Continuar assistindo como Josias" em y=777. |
| Item certo tocado e `PlayerActivity` | **Sim.** "Reproduzir Cyberpunk: Mercenários, tempo restante: 9 minutos" (186, 1113). Mídia `PLAYING`, "Decepção, T1:E1". |
| Mapa atualizado | **Sim.** `rolagens: 2, item: (186, 1113), perfil: (225, 2003)`. |

## Execução 2: backup restaurado

Mapa restaurado para `item: (186, 1167)`. Isso descarta o `(186, 1113)` gravado pela execução 1.

| Etapa | Tempo |
|---|---|
| Abrir e ler | 10,87s |
| Tocar no perfil e esperar | 4,50s |
| Buscar a seção e tocar (toque direto) | 6,49s |
| **Total** | **21,88s** |

Voltou ao caminho rápido: sem busca e sem leitura de tela após o perfil. `PlayerActivity`, mídia `PLAYING`, "Decepção, T1:E1". Mapa final igual ao restaurado.

## Achados

1. **O caminho de falha funciona neste caso**, mas custa cerca de 58s a mais que o rápido (79,4s contra 21,9s).
2. **A fileira já estava visível após o toque errado:** a leitura de `_voltar_para_inicio` trazia "Continuar assistindo como Josi..." e "Reproduzir Cyberpunk...". Mesmo assim o fluxo subiu ao topo e buscou de novo (34s entre o início da subida e o fim da busca).
3. **Duas releituras de foco redundantes** (2,82s e 2,97s), seguidas de uma terceira dentro de `_voltar_para_inicio` (2,80s), embora a saída do toque já trouxesse o foco.
4. **"Minha Netflix" fica na barra inferior.** Pelo código, qualquer tela com essa barra é aceita como inicial, mesmo em outra aba.
5. A posição vertical do item variou de novo (1113 pela busca, 1167 salvo). O toque em 1167 acertou.

## Não testado

- `KEYCODE_BACK` (toque errado que abra outra tela, como detalhes de um título).
- Toque errado que abra o player de outro título: contaria como sucesso e gravaria o mapa errado.
- Apenas uma execução de cada modo.

## Sugestões (não aplicadas)

1. Usar a leitura de `_voltar_para_inicio` e tocar na fileira se ela já estiver visível.
2. Reaproveitar o foco da saída do toque em vez de reler.
3. Repetir o teste com um item errado que abra a tela de detalhes, para exercitar o voltar.
