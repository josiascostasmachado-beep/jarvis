# Relatório: o que o Jarvis faz com o celular bloqueado (05/12/2026)

Celular travado (tela segura, `deviceLocked=1`), tela apagada (`Dozing`) salvo onde indicado, música tocando no YouTube Music pelo Brave. Efeitos conferidos por `dumpsys`/`settings`.

## Mudança no código
`core/android_bridge.py`: nova `esta_bloqueado()` (True/False/None), lendo `isKeyguardShowing` do `dumpsys window`, com até 4 tentativas. Não existia antes. Ainda não é usada por nenhum comando.

## Tabela
| Ação | Travado | Como foi confirmado |
|---|---|---|
| Shell (rish2/Shizuku) | Funciona, com perdas de saída | `echo ok`: 8/10 e depois 10/10 |
| `esta_bloqueado()`, tela apagada | Correto (True, 4,07s) | keyguard `showing=true`, `deviceLocked=1` |
| `esta_bloqueado()`, tela acesa no keyguard | Correto (True, 3,93s) | idem, `screenState=ON` |
| `esta_bloqueado()`, desbloqueado | Correto (False 3/3; 2,32 a 4,57s) | `isKeyguardShowing=false`, `deviceLocked=0` |
| hora_atual | Funciona (2,15s) | resposta 19:08 |
| Wifi desligar | Funciona (11,84s) | `dumpsys wifi` disabled, `wifi_on=0` |
| Wifi ligar | Funciona (7,84s) | enabled, `wifi_on=1` |
| Mídia: pausar | Funciona | sessão PAUSED, áudio do Brave `stopped` |
| Mídia: tocar | Funciona (uma vez com **falso erro**) | PLAYING, áudio `started` |
| Mídia: play/pause | Funciona (2/2) | estado alternou |
| Mídia: próxima | Funciona | título mudou |
| Mídia: anterior, 1 toque | Funciona como no player: reinicia a faixa | inferido pelas posições; a sessão sumiu na leitura logo depois |
| Mídia: anterior, 2 toques seguidos | Funciona: voltou de faixa | título voltou a "Stronger" |
| abrir_app (Netflix) | Bloqueia | erro em 30s; foco no keyguard; depois sem processo e fora dos recentes (motivo desconhecido) |
| Abrir app (Calculadora, `am start`) | Inicia por trás; **não vem à frente nem após o desbloqueio** | `Status: ok`; o usuário desbloqueou e viu o app só em segundo plano; está nos recentes, não em foco |
| ler_tela, tela apagada | Não enxerga nada | 0 elementos |
| ler_tela, tela acesa | Só o keyguard | 4 elementos: hora, clima, bateria. Nada do app de trás |
| Volume (keyevent) | Funciona | STREAM_MUSIC 2 → 1 → 2 |
| Lanterna (broadcast MIUI) | Funciona | `torch_state` 0 → 1 → 0 e registro da câmera |
| Brilho (`settings`) | Valor é aceito; efeito visual não observado | 3 → 2 (pedi 1), restaurado em 3; brilho automático ligado, tela apagada |

## Fronteira
- **Roda travado:** comandos de sistema e de mídia (hora, wifi, mídia, volume, lanterna, gravação de ajustes).
- **Pedido de abrir app feito travado não fica na fila:** depois de desbloquear, é preciso abrir de novo.
- **Depende de desbloqueio:** tudo que precisa de um app na frente ou da tela dele: abrir app com uso, ler tela, tocar em elementos, `continuar_netflix` (não executado; depende dos três).
- Com a tela acesa no keyguard, o que estava visível na leitura era só o próprio bloqueio. Notificações com texto não foram testadas especificamente (nenhuma apareceu).

## Estabilidade do shell
- O Shizuku não caiu.
- Comando simples, travado: 3,2 a 3,9s na primeira série; média 3,24s (3,06 a 3,69) na segunda.
- Comando simples, desbloqueado: média 2,89s (2,11 a 4,99).
- Saída perdida: travado 2/10 e 0/10; desbloqueado 2/10. As perdas **não são específicas do bloqueio**. Travado causou um falso erro em "tocar".
- A diferença de tempo é pequena, com poucas amostras; não dá para atribuí-la ao bloqueio.
- Consequência: nunca decidir sucesso pela saída. O wifi já confirma pelo estado; a mídia ainda não.

## Sobre o teste anterior de tela desligada
Desta vez havia áudio real do Brave (AAudio `started`, sessão com próxima/anterior). No teste anterior não havia saída de áudio. A falha de antes provavelmente veio disso, não da tela.

## Estado deixado
Wifi ligado, lanterna apagada, volume e brilho originais, música tocando. Calculadora ficou nos recentes.

## Limitações
Uma execução por item. Extras testados fora do Jarvis (não há essas ações nele). O wifi foi testado pela função, não por frase no `main.py`.
