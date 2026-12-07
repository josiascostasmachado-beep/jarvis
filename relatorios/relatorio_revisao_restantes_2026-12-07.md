# Achados 2.4 a 2.7 — 2026-12-07

| Item | Situação | Commit |
|---|---|---|
| 2.4 eventos do app | feito e testado | `ac2205e` (main) |
| 2.5 trava no 0.6B | feito e testado | `5fbf421` (main) |
| 2.6 erros visíveis | feito, testado no aparelho e instalado | `16173f9` (main) |
| 2.7 engasgo na tela | **código pronto, não instalado nem medido** | branch `revisao-2.7-engasgo` |

## 2.4
- `core/bolha.py`: despachante com uma fila por tipo. `falar_app()` só retira `inicio_fala`/`fim_fala` da própria fala. `toque` e `arraste` também são guardados (máximo de 100 por tipo).
- Efeito colateral tratado: sem o descarte antigo, um comando velho ficaria na fila. Agora a fala é casada com a ativação (`t_det`), e `fala`/`ativacao` vencem em 30 s.
- Teste `app/testes/teste_eventos.py` (app simulado): 0 falhas. `falar_app` também retornou `True` no app real.

## 2.5
- `_falhas`, `_reinicio_em` e `_desde` só sob `_trava`. Com 8 threads e 16.000 falhas, a contagem deu 16.000.

## 2.6
- `/status` ganhou `palavra_erro`; toast "Palavra 'Jarvis' indisponível" uma vez por início do serviço (com a tela bloqueada, espera desbloquear).
- Log em arquivo no app (rotação em 200 KB), rota `/log?n=50` com token.
- `_bolha()` registra a exceção em `logs/bolha.log` e o loop segue.
- Teste `app/testes/teste_palavra_erro.py` (modelo renomeado numa cópia do build): `palavra_erro`, `/log`, toast e recusa sem token passaram. O toast foi conferido pelo log do app, não por imagem da tela.
- A restauração automática do teste falhou (o Xiaomi cancelou a instalação). O app normal foi reinstalado depois e conferido: `palavra_erro` vazio, escuta ligada, 11 amostras, limiar 0,3486.
- "Broken pipe" aparece no `/log` quando o Python é encerrado no meio de uma consulta. É esperado.

## 2.7 — pendente
**A causa não está confirmada.** Não consegui reproduzir nem medir: as instalações do APK de medição falharam com "Install canceled by user", sem você ver janela nenhuma. No log de uma tentativa, a janela de confirmação do Xiaomi é criada e o processo dela (`com.miui.securitycenter`) morre em menos de 1 s; cerca de 25 s depois o Android desiste. Observado em uma tentativa; não sei por que o sistema encerra o processo. Reiniciar o celular é a primeira coisa a tentar.

Na branch:
- `palavra.parar()`, `palavra.iniciar()`, `fechar()` e `sr.destroy()` vão para uma thread "audio" (a ordem entre parar e iniciar é mantida). O visual continua na thread principal.
- Na detecção, o reconhecedor só abre depois que o microfone foi solto.
- Risco a conferir: o Android pede que o `SpeechRecognizer` seja usado na thread principal. Se o `destroy()` em segundo plano der erro, aparece em `/log` como "destroy do reconhecedor".
- Compila; nunca rodou no aparelho.

Para terminar (tela desbloqueada; se aparecer a janela, tocar em "Instalar"):

```bash
cd ~/jarvis && git checkout revisao-2.7-engasgo && cd app
python3 testes/medir_engasgo.py montar main ~/antes.apk
python3 testes/medir_engasgo.py montar - ~/depois.apk
cat ~/antes.apk  | ../rish2 -c "/system/bin/pm install -r -S $(stat -c %s ~/antes.apk)"  && python3 testes/medir_engasgo.py medir
cat ~/depois.apk | ../rish2 -c "/system/bin/pm install -r -S $(stat -c %s ~/depois.apk)" && python3 testes/medir_engasgo.py medir
./build.sh && ./install.sh   # volta ao app sem a rota /simular
```

A medição simula o "Jarvis" por uma rota que só existe no APK de medição e mata um Python de mentira. Vale confirmar uma vez com a sua voz. Meta: zero quadros pulados na transição.

## Não mexido
Visual, limiar, cadastro e router. A recusa de desbloqueio por voz não mudou.
