# Relatório: rolagem e toque em uma única chamada (05/12/2026)

Continuação de `relatorio_toque_direto_mapa_2026-12-05.md`.

## Mudanças (`core/android_bridge.py`)

- `continuar_assistindo_pelo_mapa()` com `item`: espera, rolagens, toque e espera do player em uma chamada ao `rish2` (antes eram duas).
- `_tocar_e_esperar_player(elemento, antes=())`: novo parâmetro opcional com os comandos executados antes do toque.
- Pausa entre rolagens reduzida de 1s para 0,5s; 1s no total entre a última rolagem e o toque, para a lista parar.
- Confirmação (foco `PlayerActivity`, 8s) e recuperação (voltar ao início e busca normal) sem mudança de lógica.

```
sleep 1; input swipe ...; sleep 0.5; input swipe ...; sleep 0.5; sleep 0.5;
input tap 186 1167; timeout 8 sh -c 'até o foco ser PlayerActivity'; foco
```

## Teste (Netflix fechada à força antes de cada execução)

| Etapa | Antes, exec. 1 | Antes, exec. 2 | Depois, exec. 1 | Depois, exec. 2 |
|---|---|---|---|---|
| Abrir e ler | não registrado aqui | não registrado aqui | 12,22s | 9,11s |
| Tocar no perfil e esperar | não registrado aqui | não registrado aqui | 4,08s | 3,91s |
| Buscar a seção e tocar | 8,96s | 9,26s | 6,42s | 9,98s |
| Total | 27,1s | 23,6s | 22,7s | 23,0s |

Nas duas execuções novas: foco `PlayerActivity`, mídia `PLAYING`, "Decepção, T1:E1". Mapa inalterado: `rolagens: 2, item: (186, 1167), perfil: (225, 2003)`.

## Análise

- A chamada única levou 6,42s e 6,53s. Sem perda de saída, o ganho na etapa é de cerca de 2,5 a 2,8s.
- Execução 2: a etapa levou 3,45s além da chamada. Pelo código, é a segunda leitura do foco, feita quando a saída volta sem `PlayerActivity`. Essa leitura não imprime tempo, então a causa é inferida. O toque não é repetido.
- A diferença nos totais inclui a variação de "abrir e ler", que não mudou.

## Limitações e riscos

- `PlayerActivity` confirma que um player abriu, não que é o conteúdo certo. No teste, o episódio foi conferido pela sessão de mídia, fora do fluxo do Jarvis.
- O caminho de falha continua sem teste no celular.
- A chamada precisa caber nos 20s do `executar()`. Com 2 rolagens há folga; com 5 ficaria no limite se o player não abrisse.
- Apenas duas execuções.

## Próximos passos

1. Imprimir o tempo da segunda leitura do foco.
2. Avisar quando o título da sessão de mídia mudar em relação ao último salvo.
3. Testar no celular o caminho de falha, com um mapa errado de propósito.
