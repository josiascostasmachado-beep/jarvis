# Relatório: ajustes de tempo no "continua de onde parei" (05/12/2026)

Continuação de `relatorio_mapa_apps_2026-12-05.md`.

## Mudanças

1. Toque no perfil e espera da tela inicial no mesmo comando (foco muda; `timeout 2`). Substitui a espera fixa de 3s. Nova função `tocar_perfil_e_esperar`.
2. Espera fixa de 1s antes de rolar, com e sem mapa.
3. Toque final confirmado pelo foco virar `PlayerActivity` (`timeout 8`), sem leitura de tela. Nova função `_tocar_e_esperar_player`.
4. Rolagens e leitura em uma chamada (`_rolar_varias_e_ler`). Se a saída se perder, relê sem repetir as rolagens.

## Teste: duas execuções, Netflix fechada à força antes de cada uma

`mapas_apps.json` foi voltado para `{}` antes da 1ª.

| Etapa | 1ª (sem mapa) | 2ª (com mapa) |
|---|---|---|
| Abrir e ler | 10,68s | 10,74s |
| Tocar no perfil e esperar | 4,03s | 3,95s |
| Buscar a seção e tocar | 25,77s | 16,28s |
| Toque final + player (incluso acima) | 3,00s | 2,96s |
| **Total** | **40,5s** | **31,0s** |

| Fluxo | Antes | Agora |
|---|---|---|
| Sem mapa | 60,9s (com uma tentativa perdida de cerca de 12s) | 40,5s |
| Com mapa | 40,2s | 31,0s |

## Confirmação

- Nas duas: `PlayerActivity`, "Cyberpunk: Mercenários", "Decepção, T1:E1".
- Mídia: `PLAYING` na 1ª; `PAUSED` na 2ª. Causa desconhecida; play/pause não é controlado, por decisão do usuário.

## Problemas

- A chamada combinada de rolagem e leitura entregou a saída em 1 de 3 vezes; cada perda custou cerca de 5s. Estimativa sem perda, com mapa: cerca de 26s.
- A perda de saída do `rish2` continua sem causa identificada.
- Recuperação quando a fileira muda: só simulada.
- Uma medição por fluxo.

## Próximos passos

1. Testar se o Termux lê arquivos gravados em `/sdcard`, para não depender da saída do `rish2`.
2. Investigar os cerca de 11s de "abrir e ler".
3. Testar a recuperação no celular com um mapa errado de propósito.
