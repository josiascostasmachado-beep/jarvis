# Progresso e pendências do Jarvis/Safira

Ordem de impacto: robustez, segurança, modelo do celular assumir quando a Luna cair, recursos novos.
Marcação: `[x]` PR aberto (aguarda aprovação do Jorge), `[ ]` aberto, `[~]` já coberto por PR anterior.
Origem dos achados: auditoria do código em 2026-12-22 (arquivo:linha na época).

## 1. Robustez

### Início do serviço e crashes
- [x] R1 `JarvisService.onCreate`: chamar `startForeground` antes do trabalho pesado (risco de `ForegroundServiceDidNotStartInTimeException`) e proteger o fallback SPECIAL_USE (hoje pode lançar de dentro do catch); só gravar `ligado=true` se o foreground subiu.
- [x] R2 Thread "carregar-modelos" e `tentarEscuta` sem checar se o serviço ainda existe (microfone aberto em serviço morto); `palavra` sem `volatile`; `onDestroy` sem `sr.destroy()` nem soltar foco de áudio.
- [ ] R3 `JarvisNotificacoes`: `RejectedExecutionException` após `shutdown`, sem `requestRebind` quando o listener cai (HyperOS), `commit()` na thread principal.
- [ ] R4 `ChatActivity`: o laço `olhar` volta depois do `onPause` (bateria); limpar o Handler no `onDestroy`.
- [ ] R5 `JarvisAcessibilidade`: `conferirTela` na thread principal sem limite de nós; limpar Handler em `onUnbind`/`onDestroy`.

### Escuta da palavra "Safira" e corte da escuta
- [x] E1 `PalavraAtivacao.laco`: erro de leitura deixa AudioRecord aberto e `escutando()` falso; sem try/catch (thread morre calada); soltar `rec`/`eco` em `finally`.
- [x] E2 Sem vigia da escuta: se o microfone cai ou `iniciar()` falha, a palavra fica morta até algum evento. Religar pelo ciclo de 1 s com espera crescente (2 s até 30 s).
- [x] E3 `jarvis_modelos.bin` corrompido/truncado dá OutOfMemoryError e desliga a escuta em toda partida: validar tamanhos e gravar em arquivo temporário + rename.
- [x] E4 `startRecording()` sem conferir `RECORDING` (microfone ocupado vira "escuta ligada").
- [ ] E5 `parar()`/`iniciar()` `synchronized` bloqueiam a thread principal enquanto `calibrar()` roda (risco de ANR); `fio.join` zera a thread mesmo sem ela terminar (duas threads leem o mesmo estado).
- [ ] E6 Buffer do AudioRecord de ~320 ms estoura durante o gate (ONNX+DTW) e perde o áudio logo depois do nome; aumentar.
- [ ] E7 "Safira, que horas são" (nome e pedido na mesma frase) é rejeitado como "longo demais" (`durMax` 1,5 s): provável causa de "não ouviu Safira". Avaliar só o começo do trecho.
- [ ] E8 Intervalo surdo de calibração a cada religada da escuta (0,2 s a 1,2 s); com piso salvo, não calibrar.
- [ ] E9 Corte da escuta cedo: silêncio de 0,9 s fecha o pedido sem reabrir; piso do `FimDaFala` sobe durante fala contínua; `SOM_SEM_PALAVRA_MS` 3 s corta pedido legítimo em rede lenta.
- [ ] E10 `Gravador`: `catch` não cobre RuntimeException; piso inicial mede a própria fala; sem conferir estado de gravação.
- [ ] E11 `FimDaFala`/`Transcricao`: palavras de ligação ("um", "uma", "se") atrasam o fim; `juntar` descarta repetição legítima; "sua filha" no fim vira ", Safira".
- [ ] E12 Custo do `melhorDistancia` (recalcula `featSeq` a cada quadro): GC e bateria.
- [ ] E13 `negSeqs`/`negMins` sem lock (ConcurrentModificationException na calibração); `SessionOptions` e sessões ONNX sem `try/finally`.

### Bateria
- [ ] B1 `acessibilidade.xml` assina `typeWindowContentChanged` de todos os apps; restringir (só com as ordens do Claude ligadas) e subir o timeout.
- [ ] B2 Ciclo de 1 s roda com a tela apagada; pausar no `SCREEN_OFF`.
- [ ] B3 `mostrarJanela` repete `addView` com exceção a cada 1 s sem permissão de sobreposição.

### Permissões
- [ ] P1 `ConfiguracaoActivity`: sem `onRequestPermissionsResult` (depois de conceder, o serviço não liga); microfone e sobreposição pedidos ao mesmo tempo.
- [ ] P2 Aviso "toque para ligar" depois do boot engolido sem `POST_NOTIFICATIONS`; avisar na tela.
- [ ] P3 Alarme depende só da notificação (canal silenciado, sem permissão, sem tela cheia = não toca); tocar som por `Ringtone` USAGE_ALARM de reserva.
- [ ] P4 `InicioReceiver` com `exported="true"` desnecessário.
- [ ] P5 `ConfiguracaoActivity` exportada aceita extras `ligar` e `atualizar` de qualquer app.
- [ ] P6 `VigiaJob`/`ReconexaoJob`: aviso falso quando a restauração ainda roda; sem retentativa.

## 2. Segurança
- [~] S1 Chave da API cifrada no Keystore: PR 69 (`claude/chave-api-cifrada`), cobre a chave ativa e os perfis.
- [ ] S2 `Provedor`: `setInstanceFollowRedirects(false)` (chave em cabeçalho/URL num redirecionamento); remover a chave das mensagens de erro (SSLException/UnknownHost chegam ao chat).
- [ ] S3 `Armazem.importarZip` sem limite de tamanho (zip bomb derruba o app).
- [ ] S4 Rota `/api` devolve a chave em claro (depende do S1; remover o campo se o Python legado não usar).
- [ ] S5 `Tarefas.java:216` grava o texto do passo no log; `Cerebro` e `registrarErro` gravam exceções completas.
- [ ] S6 `DepuracaoSemFio.java:282` monta shell por concatenação; validar com regex.
- [ ] S7 `JarvisService` aceita trocar o token a qualquer `start` com extra.

## 3. Modelo do celular assume quando a Luna cai
- [~] M1 PR 70 (`claude/luna-caiu-modelo-celular`): pausa de 2 a 10 min, conexão em 10 s.
- [ ] M2 Depois dos PRs 69 e 70: conferir o fluxo ponta a ponta (resumos, agente de tela, chat por texto) e mostrar na tela "API fora, usando o modelo do celular".

## 4. Recursos novos
- [ ] N1 Etapa 6 do plano de independência (apagar `core/*.py`, `scripts/`, `rish`): só depois de o Jorge validar no celular.

## 5. Cobertura de testes (faltam)
Alta: `Atualizacao.conferir`, `DepuracaoSemFio` (montagem dos comandos), rota HTTP/`tokenOk`/`intentUrl` do `JarvisService`, `ApiMidia`, `Clima` (JSON), `Armazem.importarZip` malicioso.
Média: `JarvisNotificacoes`, `ControleAcessibilidade`, `Aprendizado`, `Mapas`, `Despertador`, receivers.

## Precisa do Jorge (só testável no Redmi Note 14 4G ou depende de decisão)
- R1: ligar o Jarvis logo depois de reiniciar, com o celular sob carga; ver no logcat se aparece `ForegroundServiceDidNotStartInTimeException`.
- P2/P3: negar notificações, reiniciar e ver se o aviso "toque para ligar" aparece; silenciar o canal "alarmes" e ver se o alarme ainda toca.
- B1: medir bateria de um dia de uso com a mudança da acessibilidade.
- E-tudo: dizer "Safira" sozinha e "Safira, que horas são", com tela apagada, com TV ligada; ver se ouve e se não corta o pedido no meio.
- P5: decidir se o shell precisa seguir abrindo a Configuração por `am start` com `ligar`/`atualizar`.
- Aprovar e testar os PRs 69 (voltar a APK antigo deixa a chave ilegível) e 70.
- Etapa 6 do plano: decidir quando apagar o Python/Termux.
