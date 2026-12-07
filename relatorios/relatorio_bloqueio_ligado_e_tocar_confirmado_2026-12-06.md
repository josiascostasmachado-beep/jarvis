# Relatório: bloqueio ligado na Netflix e "tocar" confirmado pelo estado (06/12/2026)

Continuação de `relatorio_celular_bloqueado_2026-12-05.md`.

## Mudanças
| Arquivo | Mudança |
|---|---|
| `core/android_bridge.py` | `recusa_por_bloqueio()`: aviso se bloqueado; se não der para ler o estado, também não mexe na tela. Para usar nas próximas ações que leiam ou toquem a tela. |
| `core/android_bridge.py` | `controle_midia("tocar")` não decide pela saída: lê o estado da sessão que recebe as teclas de mídia (até 5 leituras, 1s entre elas). |
| `core/main.py` | `continuar_netflix()` chama `recusa_por_bloqueio()` antes de tudo. |

`router.py` não mudou. Wifi, mídia e hora seguem sem checagem de bloqueio.

## Netflix
| Estado | Resultado | Tempo |
|---|---|---|
| Travado | "O celular está bloqueado, desbloqueia pra eu continuar." Netflix sem processo antes e depois; foco no keyguard | 3,62s |
| Desbloqueado, app fechado à força | `PlayerActivity`, sessão `PLAYING`, "Decepção, T1:E1"; mapa inalterado | 22,90s |

Sem regressão: antes 22,7s e 23,0s. A checagem custou 2,22s nesta execução; as outras etapas variam entre execuções.

## "tocar" travado, pelo `main.py` ("solta o som", "continua o som")
| Série | Chamadas | Mensagem | Estado real | Tempo |
|---|---|---|---|---|
| 1, rodadas 1 e 2 | 2 | "Música tocando (confirmado)." | PLAYING com áudio | cerca de 10,5s |
| 1, rodadas 3 a 6 e extra | 5 | "Erro ao tocar: não há sessão de mídia ativa." | sem sessão (erro verdadeiro) | 27 a 30s |
| 2, pausas curtas, 6 rodadas e extra já tocando | 7 | "Música tocando (confirmado)." | PLAYING com áudio | 9,3 a 18,3s |

14 de 14 mensagens corretas, nenhum falso erro.

## Brave encerrado na série 1
`dumpsys activity exit-info`: processo principal encerrado em 05/12 às 19:38:26, `LOW_MEMORY`, durante a pausa da rodada 3. Que a pausa em segundo plano o deixa desprotegido, e que o modelo do Jarvis aumenta a pressão de memória, são inferências.

## Limitações
- Frases que casam com o regex ("toca a música") viram **play/pause**, não `tocar`: continuam decidindo pela saída do comando. Não alterado.
- "pausar", "próxima" e "anterior" também decidem pela saída.
- Sessão `PLAYING` não garante som: no primeiro teste de tela desligada, em 05/12, havia sessão `PLAYING` sem saída de áudio.
- Leitura do estado perdida em 3 de 8 tentativas em um teste direto; por isso as repetições.
- Sem sessão de mídia, o erro demora quase 30s.
- A recusa por falha na leitura do bloqueio foi testada só em simulação.
- `abrir_app` não foi incluído na checagem (fora do pedido); travado, continua levando cerca de 30s para dar erro.
- Netflix desbloqueada: uma execução.
