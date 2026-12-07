# Relatório: loop interativo, ações no Android e leitura de tela (05/12/2026)

Continuação de `relatorio_corte_historico_3b_2026-12-05.md`.

## Mudanças

### `core/main.py`
- Loop interativo: roteia o texto; ações vão para `android_bridge`, o resto vai para o modelo (1_5b = 8081, 3b = 8080) e a troca é salva no histórico. `sair` encerra.
- Ligadas: abrir app, hora, Wi-Fi ("desliga" desliga) e mídia ("próxim" avança, senão play/pause).
- Nome do app limpo de "por favor", "aí", "pra mim" e similares no final.

### `core/router.py`
- Padrões de ação com borda de palavra.
- Mídia: `toca(r)`, `pausa(r)` e `próximo/a` somente com música, faixa, episódio ou vídeo.

### `core/android_bridge.py`
- `RISH` aponta para `rish2` (o `rish` falhava no proot: o teste de escrita do `.dex` sempre dava verdadeiro).
- Funções: `abrir_app`, `hora_atual`, `toggle_wifi`, `controle_midia`, `ler_tela`, `tocar_elemento`, `digitar_texto`, com os auxiliares `_rodar` e `_medir`.
- `ler_tela`: `dump && cat && rm` em uma chamada, até 8 tentativas, com tempos impressos.
- `tocar_elemento(texto, elementos=None)`: aceita uma leitura já feita.

## Resultados no celular

| Ação | Confirmação |
|---|---|
| Abrir Instagram | Confirmado pela tela em foco |
| Hora | Correta (-03) |
| Desligar Wi-Fi | Confirmado (`wifi_on = 0`); religado depois |
| Ligar Wi-Fi | Comando aceito; já estava ligado no teste |
| Play/pause | Comando aceito; não confirmado (sem sessão de mídia ativa) |
| Ler tela | 17 elementos nas Configurações |
| Tocar em "Wi-Fi" | Confirmado duas vezes (`WifiSettingsActivity`) |
| Digitar texto | Só a montagem do comando foi testada |

Uma primeira tentativa de toque não teve efeito. A causa não foi comprovada; a troca de app durante o teste é a hipótese mais provável.

## Desempenho (último teste)

| Etapa | Tempo |
|---|---|
| `ler_tela()` | 37,57s (8 tentativas de 4,5 a 4,9s) |
| `input tap` | 2,69s |
| Total leitura + toque | 40,25s |
| `rish2` só com `true` | 2,0 a 3,0s |
| `uiautomator dump` na tela do Wi-Fi | cerca de 14s, falha `could not get idle state` |

Tamanhos recebidos por tentativa: 20800, 28988, 28988, 20800, 40, 8232, 20800 (incompletas) e 37176 (completa).

## Problemas abertos
1. O `rish2` corta ou perde saída. Causa não investigada. A leitura só funcionou na última tentativa permitida.
2. Comandos sem repetição (Wi-Fi, mídia, toque) podem mostrar erro mesmo tendo sido executados. `abrir_app` tem o mesmo risco.
3. `uiautomator dump` pode falhar em telas que não ficam paradas.
4. `ler_tela` ignora `content-desc`.
5. `digitar_texto` pode não aceitar acentos.
6. "pausa" como substantivo ainda cai em controle de mídia.
7. Se `dump && cat && rm` falhar no meio, o arquivo pode ficar até a limpeza que roda após todas as tentativas.
8. A tela capturada pode conter dados pessoais.

## Próximos passos
1. Enviar o XML compactado (`gzip -c … | base64`) para reduzir o corte. Aguardando aprovação.
2. Incluir `content-desc` na leitura.
3. Investigar a perda de saída do `rish2`.

## Atualização: XML comprimido e `abrir_app` confirmado pela tela

- `ler_tela`: envia o XML com `gzip | base64` (com `>/dev/null` no dump), inclui `content-desc` e faz até 3 tentativas. Leitura em cerca de 5s.
- `abrir_app`: confirma pelo `mCurrentFocus` (`dumpsys window`), não mais pela saída do `monkey`.
- Netflix: confirmado pelo foco e pela leitura da tela ("Escolha o seu perfil"). 8,0s.
- WhatsApp: confirmado pelo foco (`HomeActivity`) e pela leitura (abas Conversas, Atualizações, Comunidades, Ligações). 6,5s.

### Pontos de atenção para depois (sem correção por decisão do usuário)
- `ler_tela` pode retornar elementos duplicados com o mesmo texto (visto nos stories do Instagram).
- `tocar_elemento` usa o primeiro texto que contém a busca, o que pode ser ambíguo. Revisitar se virar problema real.
