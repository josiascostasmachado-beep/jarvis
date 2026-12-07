# Relatório: reconhecimento da tela inicial na recuperação (05/12/2026)

Continuação de `relatorio_espera_4s_2026-12-05.md`.

## Investigação

Estrutura das telas capturada no celular (`uiautomator`):

| Sinal | Início (topo) | Início (rolado) | Detalhes de título |
|---|---|---|---|
| Aba inferior "Início" selecionada (`tab_bar_item_Home`) | sim | sim | **sim** |
| Barra inferior com "Minha Netflix" | sim | sim | sim |
| Cabeçalho "Início" no alto | sim | sim | não |
| Filtros "Séries"/"Filmes" | sim | não | não |
| Botão "Para cima" | não | não | sim |
| "Minha lista" | sim | sim | sim |

A aba "Início" selecionada, sugerida como sinal, **não serve**: continua selecionada na página de detalhes. "Minha lista" também aparece nas duas.

## Mudança (`core/android_bridge.py`)

- Nova `_eh_tela_inicial(elementos)`: rejeita se houver "Para cima"; aceita com o cabeçalho "Início" ou os filtros "Séries" e "Filmes" com y < 500.
- `_voltar_para_inicio()` usa essa função; limite de voltas de 4 para 5. Depois disso, cancela.

Nas cinco capturas, a função classificou certo as três telas iniciais e as duas de detalhes.

## Teste no celular

Item errado `(1038, 1266)`, `rolagens: 1`, Netflix fechada à força. Abriu os detalhes de "O Mentalista".

| Passo | Tempo |
|---|---|
| Abrir e ler | 9,80s |
| Tocar no perfil e esperar | 4,35s |
| Rolagem + toque errado + espera (4,17s no aparelho) | 8,99s |
| Leitura: detalhes, rejeitada | 4,83s |
| `KEYCODE_BACK` (1) | 3,32s |
| Releitura do foco | 2,27s |
| Leitura: tela inicial, aceita | 5,37s |
| Toque na fileira visível (186, 616) + player | 3,33s |
| **Total até confirmar `PlayerActivity`** | **42,27s** |

- **`KEYCODE_BACK` necessários: 1.**
- Final: `PlayerActivity`, mídia `PLAYING`, "Decepção, T1:E1".
- Antes da correção, a mesma situação falhou depois de 98,24s.
- Depois de voltar, a fileira já estava visível, então tocou direto, sem subir nem buscar.
- O teste gravou `(186, 616)`; o mapa foi restaurado para `rolagens: 1, item: (186, 586)`.

## Simulação

Tela sempre de detalhes: 5 `KEYCODE_BACK` e retorno `None` (cancela).

## Não testado e riscos

- Subir e buscar depois do voltar, e o limite de 5 voltas, no celular.
- Várias páginas empilhadas.
- Se a leitura falhar na própria tela inicial (aconteceu na captura, no topo com banner animado), o fluxo aperta voltar, como já fazia, e pode sair da Netflix; nesse caso cancela.
- Os sinais dependem do idioma e do layout atual do app.
- Uma única execução.
