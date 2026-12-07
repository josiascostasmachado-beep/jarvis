# Relatório: motor genérico de receitas (06/12/2026)

## Mudanças
- `core/aprendizado.py` (novo): `executar_receita(chave, passos_lentos_fn, tela_base=None)`, `voltar_para_base()`, `TelaBase`, passos `esperar`/`rolar`/`tocar`, confirmação `foco_contem`.
- `core/android_bridge.py`: `continuar_assistindo_pelo_mapa()` usa o motor em `netflix:continuar`; nova `busca_normal_netflix()`; `_voltar_para_inicio` foi para o motor; `_tocar_player` virou `tocar_e_esperar_foco`.
- `core/main.py`: `continuar_netflix()` só chama `continuar_assistindo_pelo_mapa()`.
- Mapa antigo é convertido na primeira execução; o perfil continua em `netflix`.
- Removido o caminho do mapa com `rolagens` sem `item` (nada mais grava esse formato; agora cai na busca normal).
- O perfil novo passa a ser salvo logo após o toque confirmado.

## Simulação (sem celular): `python3 relatorios/sim_aprendizado.py <pasta core> <cenário>`
Código antigo e novo com os mesmos comandos, mapa final e mensagem final em 7 cenários:
ok, visivel, buscar, detalhe, cancela, semmapa, doisfalhos.

## Teste no celular (Netflix fechada à força antes de cada execução)

| Execução | Verificar bloqueio | Abrir e ler | Perfil | Buscar e tocar | Total |
|---|---|---|---|---|---|
| Rápida 1 (converteu o mapa) | 2,45s | 11,31s | 4,67s | 6,18s | 24,61s |
| Rápida 2 | 2,38s | 11,13s | 3,77s | 5,68s | 22,96s |
| Mapa errado (540, 150) | 4,77s | 11,01s | 3,99s | 16,68s | 36,46s |

As três: `PlayerActivity`, sessão `PLAYING`, "Decepção, T1:E1".
Falha: uma leitura de tela, toque na fileira visível (186, 621), receita regravada.
Mapa restaurado depois para (186, 586), no formato novo.
Referências anteriores: rápido 19,8 a 23,0s (buscar e tocar 5,7 a 6,4s); falha 36,29s (16,92s).
`memory/mapas_apps_backup.json` foi sobrescrito com o mapa convertido.

Backup anterior à mudança: `relatorios/backup_pre_aprendizado/`.
