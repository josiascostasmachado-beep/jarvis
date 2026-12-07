# Correções da revisão independente (commit c8fcaa7) — 2026-12-07

Revisão: `relatorios/revisao_opencode_2026-12-06.md`. Um commit e push por item. Regra mantida: desbloqueio nunca por voz (nada tocado). Limiar, cadastro, visual e router (fora do item 1) intactos.

| Achado | Situação | Commit |
|---|---|---|
| 3 (2.2) Voz trava esperando modelo | **Corrigido e testado** | ea97bc5, 3b1027c |
| 5 (2.3) Bolha presa em "ouvindo" | **Corrigido, compilado; teste no aparelho pendente** | 423e33c |
| 1 (1.1/1.4) Token | **Corrigido** (rotação testada; remoção do `?token=` depende de instalar o APK) | f061858 |
| 4 (1.2) Limites do servidor HTTP | **Corrigido, compilado; teste no aparelho pendente** | fddbfe3 |
| 2 (2.1) Código morto `/chamada` | **Corrigido** | 30b0fdb |

## 1. Voz nunca trava
- 0.6B fora do ar: `classificar_acao` confere `/health` (1 s), segue na hora para regra fixa/heurística e sobe o 0.6B numa thread (`subir_em_segundo_plano`, uma subida por vez). Com o 0.6B no ar, o timeout de 4 s continua.
- Modelo de conversa (1.5B/3B): `main._conversar` roda a chamada numa thread. Aos 3 s fala "Deixa eu pensar..." (bolha em "pensando"); aos 45 s fala "Demorei demais, tenta de novo daqui a pouco." e volta à espera (a troca não é salva na memória). O modelo continua subindo em segundo plano. Só o atendimento por voz fala os avisos.
- `llm_client`: trava por porta (sem duas subidas simultâneas); timeout da conversa 300 → 120 s.
- **Teste** (0.6B e 1.5B desligados, "Jarvis, what time is it"): aviso falado em **3,1 s**, "Demorei demais" em 45,1 s. Não houve silêncio longo.
- Pedido adicional (0.6B independente do Python): `start_model.sh` agora usa `setsid nohup` (sessão própria). Testado: o servidor sobreviveu à saída do Python. O `main.py` só confere `/health` e sobe em segundo plano se faltar. O watchdog agora também sobe o servidor se ele cair (testado: subiu em 8 s depois de `pkill`), e o reinício por falhas seguidas roda em thread. README documenta. **Termux:Boot não está instalado**, então ficou só registrada a opção (script de exemplo no README).
- Ressalva: o `--chamar`/modo de voz ainda aquecem o 0.6B de forma bloqueante só se ele já estiver no ar (rápido).

## 5 (achado 2.3). Bolha em "ouvindo"
`entrarSemPython()` (usada pelo heartbeat e pelo aviso de saída do Python) zera `aguardandoPython`/`houveEstadoPython`, cancela e destrói o reconhecimento (`recSessao++` invalida callbacks atrasados), põe o estado em "espera", solta o microfone e redesenha ("pausado" se a pausa for manual, senão "semPython"). A bolha sai de "ouvindo" em até ~5 s do heartbeat (limite do `HEARTBEAT_MS`, já existente) ou na hora, se o Python avisar que saiu.
- **Não testado no aparelho**: a instalação do APK falhou com `INSTALL_FAILED_USER_RESTRICTED` (o Xiaomi pede aceite na tela). Teste a fazer após `app/install.sh`: dizer "Jarvis", matar o Python antes do comando e cronometrar. Atenção: o prazo "até 3 s" depende do `HEARTBEAT_MS`; se o Python for morto sem aviso, a detecção é pelo heartbeat (5 s) — pode passar de 3 s. Se for requisito estrito, é preciso reduzir o heartbeat.

## 3. Token
- Só pelo cabeçalho `X-Jarvis-Token`; `?token=` removido do servidor (código; vale após instalar o APK).
- Token novo a cada início do Python (`bolha.iniciar` sempre repassa um novo pelo `--es token`, mesmo com o serviço no ar). **Testado** no APK antigo: o token mudou e o anterior passou a dar "token invalido".
- `--es token` mantido; README explica por que é aceitável no Android 7+ (hidepid).

## 4. Limites do servidor HTTP
Linha de requisição ≤ 2 KB; ≤ 40 cabeçalhos de ≤ 1 KB (excedeu: conexão fechada sem processar); no máximo 4 conexões (semáforo + pool fixo de 4 threads; excedentes são fechadas na hora); leitura com prazo total de 2 s (também contra conexões lentas); backlog 8 → 4. Rotas intactas. Não testado no aparelho (APK não instalado). A 5ª conexão simultânea é recusada: o Python usa 2 (comandos e eventos).

## 2. Código morto
Removidos `modo_chamada_google`, `bolha.chamada` (método e função) e a referência a `/chamada`; "chamada" saiu dos filtros de evento. `--chamar` com Whisper foi **mantido**: carrega e roda sem erro (5 s de escuta em silêncio devolveu `None`), mas **não foi validado por voz**, e usa o microfone ao mesmo tempo que a palavra de ativação do app. Se não servir mais, pode sair numa próxima.

## Pendências
1. Aceitar a instalação do APK (`app/install.sh`) e rodar os testes dos itens 2 (bolha), 3 (`?token=` deve dar 403) e 4 (limites).
2. Outros achados (2.4, 2.5, 2.6, 1.3) não faziam parte do pedido: não alterados.
