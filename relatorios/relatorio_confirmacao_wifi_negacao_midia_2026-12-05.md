# Relatório: confirmação do wifi, negação e teste de mídia (05/12/2026)

Continuação de `relatorio_palavras_chave_wifi_midia_2026-12-05.md`.

## Mudanças

| Arquivo | Mudança |
|---|---|
| `core/android_bridge.py` | `toggle_wifi()` não decide pela saída do comando: lê `dumpsys wifi` (até 5 tentativas, 1s entre elas) e responde "confirmado", "continua ligado/desligado" ou "não consegui confirmar". |
| `core/camada_acoes.py` | Negação (não, nunca, nem, jamais) até 3 palavras antes da palavra-chave, na mesma oração, descarta a ação. Nova `comando_negado()`. |
| `core/router.py` | **Não estava no pedido:** "não desliga o wifi" casa com o regex, que executaria antes do 0.5B. Comando de wifi ou mídia negado agora vai direto para a conversa. |

## Wifi e negação (no celular)

| Frase | Resposta do Jarvis | Tempo | Estado real |
|---|---|---|---|
| corta o wi-fi um pouco | "Wifi desligado (confirmado)." | 11,78s | desligado ✅ |
| quero a rede wifi ativada | "Wifi ligado (confirmado)." | 8,82s | ligado ✅ |
| não desliga o wifi | nenhuma ação; foi para o 1.5B | 45,56s | continuou ligado ✅ |

A resposta do 1.5B à frase negada foi incorreta (disse que o Jarvis não consegue desligar o wifi).

Em simulação: saída perdida com estado correto dá sucesso; estado inalterado dá erro; estado ilegível dá "não consegui confirmar".

## Mídia no app YouTube Music (verificado por `dumpsys media_session`)

| Comando | Efeito real | Mensagem do Jarvis |
|---|---|---|
| tocar | ✅ PAUSED → PLAYING | correta |
| pausar | ✅ PLAYING → PAUSED | **falso erro** ("sem saída do comando") |
| tocar ("continua o som aí"), 1ª rodada | ❌ sem mudança em 8s (causa desconhecida) | disse enviado |
| tocar, repetição | ✅ PLAYING | correta |
| próxima (2 vezes) | ✅ trocou de faixa | uma com falso erro |
| anterior, faixa em 0s | ✅ voltou à faixa de trás | correta |
| anterior, faixa já andada | mesma faixa (reinício) | uma com falso erro |
| pausar | ✅ | correta |
| 2ª rodada, depois do erro do app | ❌ nenhum comando teve efeito | **disse que enviou** |

### Por que "anterior" reinicia no primeiro toque

É o comportamento comum dos players: com a faixa já andada, "anterior" volta ao começo; só um novo toque, logo em seguida, vai para a faixa de trás. Com a faixa em 0s, voltou de primeira. Como cada comando pelo Jarvis leva cerca de 5s, o segundo toque pode chegar tarde e apenas reiniciar de novo.

### Erro no YouTube Music

A sessão ficou em `ERROR` com a mensagem do próprio app: **"Faça upgrade da sua conta do YouTube para acessar este recurso"**. É uma restrição do Premium. A causa provável é o app ter ido para segundo plano (o foco estava no Termux), mas isso é inferência.

## Teste no Brave (pedido pelo usuário): não concluído

- Parei o app YouTube Music e abri `music.youtube.com` no Brave, com "Numb" (Linkin Park). A reprodução automática não começou.
- A leitura de tela (`uiautomator`) não mostrou o conteúdo da página; usei captura de tela (apagada do `/sdcard` depois).
- O primeiro toque no play só fechou o balão "Iniciar reprodução".
- A nova tentativa foi interrompida pelo usuário. **Nenhum comando de mídia foi testado no Brave.**

## Estado deixado

- Wifi ligado na última verificação.
- 0.5B no ar na porta 8001; 1.5B encerrado.
- Brave aberto na página da música; app YouTube Music fechado.

## Pendências

1. Testar tocar, pausar, próxima e anterior no Brave, em primeiro e segundo plano.
2. Confirmar a mídia pelo `dumpsys media_session`, como no wifi: hoje há falso erro e falso sucesso.
3. Opcional: fazer "volta a música anterior" enviar dois toques seguidos na mesma chamada quando a faixa já andou.
