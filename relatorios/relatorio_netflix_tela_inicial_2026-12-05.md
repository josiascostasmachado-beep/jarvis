# Relatório: fluxo da Netflix até a tela inicial (05/12/2026)

## Mudança

`core/android_bridge.py`: nova função `esperar_e_tocar(texto_busca, max_tentativas=6, intervalo=0.5)`. Relê a tela até o texto aparecer e toca nele. Se esgotar, retorna `Elemento não encontrado: <texto>`.

## Fluxo testado (a partir da tela inicial do Android)

| Etapa | Tempo | Resultado |
|---|---|---|
| `abrir_app("netflix")` | 7,10s | Aberto e confirmado pelo foco |
| `esperar_e_tocar("Josias")` | 7,20s | Achado na 1ª leitura; toque em (225, 2003) |
| Espera | 3s | Foco mudou para `o.mMB` |
| `ler_tela()` | 4,67s | 30 elementos |
| Total do script, incluindo conferências | 37,4s | |

Nada foi tocado na tela inicial. As repetições de `esperar_e_tocar` e o caso "não encontrado" não foram exercitados.

## Elementos da tela inicial

| # | Texto | x | y | Origem |
|---|---|---|---|---|
| 1 | Jujutsu Kaisen | 540 | 1181 | content-desc |
| 2 | Série • Imaginativo • Sombrio • Fantasia • Demônios | 540 | 1517 | text |
| 3 | Assistir à série | 585 | 1642 | text |
| 4 | Minha lista | 586 | 1801 | text |
| 5 | Minha lista | 341 | 1990 | text |
| 6 | Ver tudo | 877 | 1990 | text |
| 7 | Tougen Anki | 186 | 2219 | content-desc |
| 8 | JoJo's Bizarre Adventure | 507 | 2219 | content-desc |
| 9 | Shangri-La Frontier | 828 | 2219 | content-desc |
| 10 | Jujutsu Kaisen | 1038 | 2219 | content-desc |
| 11 | Início | 489 | 183 | text |
| 12 | Consulte e gerencie seus downloads. | 894 | 183 | content-desc |
| 13 | 4 novas notificações. Consulte e gerencie suas notificações. | 1018 | 183 | content-desc |
| 14 | 4 | 1041 | 152 | text |
| 15 | Séries | 141 | 347 | content-desc |
| 16 | Séries | 141 | 347 | text |
| 17 | Filmes | 353 | 347 | content-desc |
| 18 | Filmes | 353 | 347 | text |
| 19 | Jogos | 565 | 347 | content-desc |
| 20 | Jogos | 565 | 347 | text |
| 21 | Festas de Fim de Ano | 879 | 347 | content-desc |
| 22 | Festas de Fim de Ano | 899 | 347 | text |
| 23 | Início | 210 | 2286 | content-desc |
| 24 | Início | 210 | 2326 | text |
| 25 | Clipes | 430 | 2286 | content-desc |
| 26 | Clipes | 430 | 2326 | text |
| 27 | Buscar | 650 | 2286 | content-desc |
| 28 | Buscar | 650 | 2326 | text |
| 29 | Minha Netflix | 870 | 2286 | content-desc |
| 30 | Minha Netflix | 870 | 2326 | text |

## Estrutura observada

- Fileira: título em `text` com "Ver tudo" ao lado; capas abaixo, só com `content-desc` (nome da obra), id `BackgroundImage`.
- Roláveis: `lolomo_scrollable_column` [0,0][1080,2400] (vertical), `PinotCarouselSection…` [0,2039][1080,2400] (fileira), `content_bar_lazy_row` [0,279][1080,415] (categorias).
- "Continuar assistindo" não apareceu na parte visível. Provavelmente está mais abaixo (não confirmado).

## Pontos de atenção

1. As capas ficam atrás da barra inferior: centro em y=2219, borda da barra entre 2219 e 2354. Um toque pode acionar "Início". Rolar antes de tocar.
2. Busca ambígua agora é relevante: "Minha lista" (botão do destaque antes do título da fileira) e "Jujutsu Kaisen" (destaque e capa).
3. Cada leitura leva cerca de 5s; 6 tentativas podem passar de 30s.

## Próximos passos

1. Criar `rolar(direcao)` e ler a tela até aparecer "Continuar assistindo" (aguardando aprovação).
2. Tratar a busca ambígua (por exemplo, correspondência exata primeiro, ou filtrar pela posição).
3. Evitar toques em elementos sob a barra inferior.
