# Relatório: mapa de apps no fluxo "continua de onde parei" (05/12/2026)

## Mudanças

- `core/mapas.py` (novo): `carregar_mapa(app)` e `salvar_mapa(app, dados)` (grava por arquivo temporário).
- `memory/mapas_apps.json` (novo): criado com `{}`; após o teste, `netflix: {rolagens: 2, perfil: {x: 225, y: 2003}}`.
- `core/android_bridge.py`: `tocar_coordenadas`, `rolar_varias` (várias rolagens em uma chamada) e `continuar_assistindo_pelo_mapa`.
- `core/main.py`, `continuar_netflix()`:
  - com mapa, toca no perfil pelas coordenadas, desde que "Josias" continue nelas na leitura já feita;
  - rola o número salvo, lê uma vez e toca no primeiro item;
  - se a fileira não estiver lá, sobe ao topo, faz a busca normal e atualiza o mapa;
  - grava o mapa só com o toque final confirmado.

## Teste: duas execuções, Netflix fechada à força antes de cada uma

| Etapa | 1ª (sem mapa) | 2ª (com mapa) |
|---|---|---|
| Abrir e ler | 19,96s (1 tentativa vazia) | 10,79s |
| Tocar no perfil | 10,03s | 5,88s |
| Espera da tela inicial | 3,00s | 3,00s |
| Achar a seção e tocar | 27,89s | 20,47s |
| **Total** | **60,9s** | **40,2s** |

Nas duas: `PlayerActivity`, mídia `PLAYING`, "Decepção, T1:E1".

## Análise

- Diferença bruta: 20,7s, inflada pela tentativa perdida na 1ª (cerca de 12s).
- Ganho atribuível ao mapa: cerca de 7s, das rolagens sem leitura intermediária.
- Toque direto no perfil não economiza de forma relevante: a tela já estava lida.
- Contra a execução anterior sem tentativa perdida (51,1s): cerca de 11s a menos.
- Uma medição de cada; os tempos do `rish2` variam.

## Limitações

- O caminho de recuperação (fileira mudou) foi apenas simulado.
- O toque final da 2ª execução precisou de uma leitura extra para confirmar (cerca de 5s).
- O mapa guarda coordenadas e rolagens desta tela (1080x2400, retrato) e deste perfil.

## Próximos passos

1. Confirmar o toque final esperando o `PlayerActivity` pelo foco.
2. Juntar rolagens e leitura em uma única chamada.
3. Trocar a espera fixa de 3s por espera dentro do comando até a tela inicial aparecer.
4. Testar a recuperação no celular, alterando o mapa para um número de rolagens errado.
