# Relatório: toque direto com mapa no "continua de onde parei" (05/12/2026)

Continuação de `relatorio_ajustes_de_tempo_2026-12-05.md`.

## Mudanças

- Mapa passou a guardar `item: {x, y}` (primeiro item da fileira).
- `continuar_assistindo_pelo_mapa(rolagens, item)`:
  - com `item`: espera 1s, rola, toca direto e confirma pelo foco `PlayerActivity` (limite de 8s), sem ler a tela;
  - sem `item` (mapa antigo): caminho anterior, com uma leitura;
  - sem confirmação: nova função `_voltar_para_inicio` (`KEYCODE_BACK` só enquanto não reconhecer a tela inicial), depois sobe ao topo, busca normal e atualiza o mapa;
  - se não voltar ao início ou sair da Netflix: cancela.

## Teste (Netflix fechada à força antes de cada execução)

| Execução | Modo | "Buscar a seção e tocar" | Total |
|---|---|---|---|
| Teste anterior | com leitura, saída perdida | 16,28s | 31,0s |
| Preparação | com leitura, sem perda (salvou `item` 186, 1167) | 11,78s | 26,3s |
| 1 | toque direto (abrir teve 1 tentativa vazia) | 8,96s | 27,1s |
| 2 | toque direto | 9,26s | 23,6s |

Nas execuções 1 e 2: `PlayerActivity`, mídia `PLAYING`, "Decepção, T1:E1". Rolagens cerca de 6,2s; toque e espera do player cerca de 2,9s.

## Estado do mapa

`netflix: {rolagens: 2, item: {x: 186, y: 1167}, perfil: {x: 225, y: 2003}}`

## Limitações e riscos

- `PlayerActivity` confirma que um player abriu, não que é o conteúdo certo. Se a tela for reorganizada, outro título pode ser reproduzido e contado como sucesso.
- A posição vertical da capa variou entre 1048 e 1167 conforme a rolagem; o valor salvo está no extremo inferior da faixa.
- O caminho de falha foi apenas simulado.
- Poucas medições: duas execuções com toque direto.

## Próximos passos

1. Avisar quando o título da sessão de mídia mudar em relação ao último salvo.
2. Juntar rolagens e toque em uma chamada (cerca de 2s).
3. Testar no celular o caminho de falha, com um mapa errado de propósito.
