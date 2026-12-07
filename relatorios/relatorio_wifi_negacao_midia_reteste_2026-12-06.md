# Reteste: wifi, negação e mídia no Brave (06/12/2026)

Nenhum código alterado: a confirmação do wifi por `dumpsys wifi` e o descarte por negação já existiam (05/12).

| Frase | Mensagem | Estado real | Tempo |
|---|---|---|---|
| corta o wi-fi um pouco | Wifi desligado (confirmado) | disabled, wifi_on=0 | 8,51s |
| quero a rede wifi ativada | Wifi ligado (confirmado) | enabled, wifi_on=1 | 7,83s |
| não desliga o wifi | nenhum `svc wifi`; rota modelo:1_5b | enabled | 44,65s |
| dá um pause aí (Brave) | pausada | PAUSED | 13,57s |
| solta o som | tocando | PLAYING | 11,02s |
| passa pra faixa seguinte | próxima faixa | Numb -> Pushing Me Away | 10,33s |
| volta pra música anterior | faixa anterior | Pushing Me Away -> Numb | 13,86s |
| dá um pause aí | pausada | ver nota | 10,72s |

Nota: a leitura independente logo após o último pause se perdeu; foi repetida depois.
Brave em primeiro plano. Segundo plano não testado.
O histórico de conversa foi restaurado após a frase negada.
