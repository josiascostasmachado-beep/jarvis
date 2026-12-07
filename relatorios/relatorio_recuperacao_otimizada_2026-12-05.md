# Relatório: recuperação otimizada no caminho de falha (05/12/2026)

Continuação de `relatorio_caminho_de_falha_2026-12-05.md`.

## Mudanças (`core/android_bridge.py`)

1. **Foco reaproveitado:** o foco que vem na saída do toque segue até `_voltar_para_inicio()`. Só há releitura se a saída vier sem foco, ou depois de um `KEYCODE_BACK`. Nova função interna `_tocar_player()` retorna `(mensagem, foco)`; `_tocar_e_esperar_player()` continua retornando só a mensagem.
2. **Fileira visível:** `_voltar_para_inicio()` retorna os elementos da tela inicial (ou `None`). Se a fileira "Continuar assistindo" estiver nessa leitura, o item é tocado direto (`_item_continuar_assistindo()`). Se não estiver, sobe ao topo e busca como antes. Se o toque direto falhar, volta ao início e cai na busca; se não conseguir voltar, cancela.

## Teste no celular

Item errado `(540, 150)`, `rolagens: 2`, Netflix fechada à força. Mapa restaurado do backup depois, com `(186, 1167)`.

| Etapa | Antes | Depois |
|---|---|---|
| Abrir e ler | 12,56s | 10,67s |
| Tocar no perfil e esperar | 4,68s | 12,26s (saída do `rish2` perdida: releitura de foco e de tela) |
| Recuperação (do toque errado até o player) | 62,12s | 22,72s |
| **Total** | **79,37s** | **45,66s** |

Recuperação depois da mudança:

| Passo | Tempo |
|---|---|
| Rolagens + toque errado + espera de 8s | 14,37s |
| Leitura de tela em `_voltar_para_inicio` | 5,04s |
| Toque no item visível + player | 3,30s |

Sem releituras de foco, sem subir ao topo e sem nova busca. Com o perfil no tempo normal (cerca de 4,7s), o total ficaria perto de 38s (estimativa).

## Resultado

- Item tocado: "Reproduzir Cyberpunk: Mercenários, tempo restante: 9 minutos" (186, 1065). Foco `PlayerActivity` confirmado.
- O mapa foi gravado com `(186, 1065)` antes da restauração.
- A sessão de mídia não foi capturada: o player foi fechado cerca de 6s depois de abrir. **O usuário confirmou que saiu, porque precisava desligar o celular.** Pelos registros do Android, o encerramento foi às 11:50:01 e a ida ao Termux às 11:50:04.
- Não é uma falha do Jarvis. O conteúdo fica confirmado pelo nome do item tocado, não pela sessão de mídia.

## Simulação (sem celular)

Três ramos passaram: toque direto no item visível; leitura sem a fileira (cai na busca); toque direto sem player (volta ao início e cai na busca).

## Limitações e riscos

- `KEYCODE_BACK`, a busca do zero sem a fileira visível e a falha do toque direto não foram testados no celular.
- A releitura de foco removida dava alguns segundos extras a um player lento. Se ele abrir logo depois dos 8s, a recuperação pode fechá-lo com o voltar e tocar de novo.
- "Minha Netflix" fica na barra inferior: pelo código, outra aba com essa barra também é aceita como tela inicial.
- Um toque errado que abra o player de outro título conta como sucesso e grava o mapa errado.
- Uma única execução.

## Próximos passos

1. Testar com um item errado que abra a tela de detalhes, para exercitar o `KEYCODE_BACK`.
2. Conferir o título pela sessão de mídia e avisar se mudar em relação ao último salvo.
3. Reduzir o custo da espera de 8s no toque errado.
