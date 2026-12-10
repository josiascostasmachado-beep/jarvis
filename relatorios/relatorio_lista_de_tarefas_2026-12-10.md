# Lista de tarefas com roteiro e recorrências (10/12/2026)

## O que foi feito
- `core/tarefas.py` (novo): roteiros passo a passo e recorrências, salvos em `memory/tarefas.json` (fora do git, escrita atômica).
- `core/router.py`: comandos de tarefa são reconhecidos antes das outras ações (`acao:tarefa`).
- `core/main.py`: `processar` passa por uma trava reentrante (`OCUPADO`); ao subir, lista tarefas pela metade e liga o agendador.
- `core/conversa.py`: quando a pergunta fala de WhatsApp, e-mail ou mensagens, as últimas notificações coletadas entram no contexto.
- `app/testes/teste_tarefas.py`: 41 conferências, sem modelo e sem aparelho.

## Como falar
| Fala | Efeito |
|---|---|
| "cria uma tarefa: abre o Spotify, toca música e depois me diz que horas são" | o 1.5B monta os passos (até 8) e executa um a um |
| "continua a tarefa" / "continua a tarefa 3" | retoma do passo que falhou, também depois de reiniciar |
| "lista as tarefas" / "quais são as minhas recorrências" | lista com número, progresso e intervalo |
| "cancela a tarefa 2" / "cancela a recorrência 4" | cancela |
| "a cada 30 minutos verifica o WhatsApp" | recorrência de coleta |
| "todo dia às 8 horas me diz a previsão do tempo" | recorrência de comando, diária |
| "o que chegou no WhatsApp" | lê as últimas coletadas |

Terminal: `python3 core/tarefas.py lista | nova "..." | recorrencia "..." | cancelar N | coletar whatsapp`.

## Regras
- Passo que responde "Erro…", "Não…", "O celular está bloqueado…" etc. conta como falha: a tarefa pausa ali.
- Se o 1.5B estiver fora do ar, o pedido é cortado nas vírgulas e em "e depois"/"em seguida".
- Recorrência de comando só roda com o Jarvis livre (senão adia 1 min); intervalo mínimo de 5 min; 5 falhas seguidas pausam.
- Na primeira execução são criadas duas recorrências de coleta (WhatsApp e e-mail, a cada 15 min). Dá para cancelar.

## WhatsApp e e-mail
Não há integração direta com WhatsApp ou e-mail no projeto. A coleta lê as **notificações** do Android com
`termux-notification-list` (pacote `termux-api`) e filtra pelos apps (WhatsApp, Gmail, Outlook…), guardando em
`memory/coletas/<fonte>.jsonl`. Para funcionar, o Termux:API precisa de **Acesso a notificações**
(Configurações > Apps > Acesso especial > Acesso a notificações). Sem isso a coleta falha e, após 5 falhas, pausa.
Só vê o que aparece na notificação (remetente e prévia), não o histórico das conversas.

## Não testado no aparelho
Todo o teste foi fora do celular. Falta conferir no Termux: o roteiro gerado pelo 1.5B, a coleta real de notificações e o
agendador rodando junto do modo de ativação.
