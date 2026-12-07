# Relatório: parâmetro de wifi e mídia por palavras-chave (05/12/2026)

Continuação de `relatorio_camada_0_6b_2026-12-05.md`.

## Mudanças

### `core/camada_acoes.py`
- Em `toggle_wifi` e `controle_midia`, o 0.5B decide só **se** é a ação; o parâmetro dele é ignorado.
- Nova `valor_por_palavras()`: ignora acentos e maiúsculas e trata "wi-fi" como "wifi". Se nenhum valor bater, ou mais de um, a ação é descartada e a frase segue como conversa.
- `interpretar()` passou a receber o texto original.
- Nova `aquecer()`: sobe o 0.5B e faz uma classificação descartável.

| Ação | Valor | Palavras |
|---|---|---|
| toggle_wifi | desligar | deslig, desativ, sem wifi, sem internet, corta |
| toggle_wifi | ligar | lig, ativ, conecta |
| controle_midia | pausar | paus, para a música, pera, segura |
| controle_midia | tocar | toca, solta o som, continua, despaus |
| controle_midia | proxima | próxim, pula, avança, seguinte |
| controle_midia | anterior | anterior, volta a música |

Ajustes em relação à lista pedida: "paus" no lugar de "pausa" (cobre "pause"); "volta para a música" não conta como "para a música".

### `core/main.py`
- Chama `aquecer()` ao iniciar e imprime o tempo. `start_model.sh` não mudou.

## Teste das 12 frases (nada executado no celular)

| Frase | Parâmetro do 0.5B | Decisão final | Tempo |
|---|---|---|---|
| ativar wifi | ligar | ligar ✅ | 2,11s |
| desativa o wi-fi | ligar | desligar ✅ | 2,19s |
| quero ficar sem wifi | ligar | desligar ✅ | 2,23s |
| conecta a internet sem fio | ligar | ligar ✅ | 2,33s |
| pode desligar a rede wifi | desligar | desligar ✅ | 2,42s |
| preciso do wifi ligado | ligar | ligar ✅ | 2,23s |
| dá um pause aí | pausar | pausar ✅ | 2,51s |
| passa pra faixa seguinte | proxima | proxima ✅ | 2,53s |
| volta pra música anterior | anterior | anterior ✅ | 2,35s |
| solta o som de novo | pausar | tocar ✅ | 2,68s |
| para a música | proxima | pausar ✅ | 2,38s |
| avança essa faixa | proxima | proxima ✅ | 2,38s |

**12/12** (antes 8/12). As quatro inversões sumiram.

## Aquecimento

| Medida | Tempo |
|---|---|
| Subir o servidor e aquecer, partindo de desligado | 33,25s |
| 1ª classificação real depois | 2,11s |
| Aquecer com o servidor já no ar | 1,81s |

## Teste real do wifi (`main.py`, estado por `dumpsys wifi`)

| Passo | Mensagem do Jarvis | Tempo | Estado 5s depois |
|---|---|---|---|
| Inicial | | | ligado (`wifi_on=1`) |
| "corta o wi-fi um pouco" | **"Erro ao desligar o wifi: sem saída do comando"** | 5,02s | desligado (`wifi_on=0`) |
| "quero a rede wifi ativada" | "Comando enviado para ligar o wifi." | 5,23s | ligado (`wifi_on=1`) |

Estado final: ligado. As duas frases não casam com o regex e são diferentes das testadas antes. O histórico de conversa não mudou.

## Limitações

- **Falso erro ao desligar:** o comando funcionou, mas a saída do `rish2` se perdeu.
- **Negação não é entendida:** "não desativa o wifi" resulta em desligar, se classificado como wifi.
- Frases sem nenhuma das palavras são descartadas mesmo sendo pedidos válidos.
- Os comandos de mídia não foram testados no celular.
- Os erros das outras ações (`abrir_app`, `continuar_netflix`) continuam como no relatório anterior.

## Próximos passos (não aplicados)

1. Confirmar o wifi pelo `dumpsys` em vez da saída do comando.
2. Descartar a ação quando a frase tiver negação.
3. Testar os comandos de mídia no celular.
