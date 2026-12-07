# JARVIS para Android — Análise Técnica e Etapa 1 Implementada

**Projeto de referência:** `~/jarvis/openjarvis` (OpenJarvis)  
**Ambiente alvo:** Python 3.14.10 + Android 16 ARM64 (Termux)  
**Ponte existente:** `~/jarvis/core/android_bridge.py`  
**Núcleo adaptado:** `~/jarvis/openjarvis_adaptado/`  
**Data:** 01/12/2026

---

## Parte 1 — Análise Técnica do OpenJarvis

### 1. Visão Geral da Arquitetura do OpenJarvis

O OpenJarvis é um framework Python modular ("primitives-based") para assistentes pessoais locais-first. Sua arquitetura segue camadas bem definidas:

#### Camada de Núcleo (`core/`)
- **`config.py`** — Carregamento de TOML, detecção de hardware (CPU, GPU, RAM), recomendação de engine/modelo, perfis de segurança. Define `JarvisConfig` com centenas de dataclasses aninhadas.
- **`paths.py`** — Resolução env-aware do diretório raiz (`OPENJARVIS_HOME` > `XDG_DATA_HOME/openjarvis` > `~/.openjarvis`).
- **`registry.py`** — Registro por decorador (`@EngineRegistry.register`, `@AgentRegistry.register`, `@ToolRegistry.register`, etc.).
- **`types.py`** — Tipos canônicos: `Message`, `Conversation`, `ToolCall`, `ToolResult`, `Trace`, `ModelSpec`, `TelemetryRecord`, `RoutingContext`.
- **`events.py`** — Barramento de eventos pub/sub thread-safe (`EventBus`).

#### Camada de Inferência (`engine/`)
- **`_stubs.py`** — ABC `InferenceEngine` com `generate()`, `stream()`, `stream_full()`, `list_models()`, `health()`.
- **`ollama.py`** — Engine nativo Ollama (HTTP `/api/chat`).
- **`cloud.py`** — Engine multi-provedor nuvem (OpenAI, Anthropic, Google, DeepSeek, MiniMax, OpenRouter, Atlas Cloud, Codex).
- **`litellm.py`** — Engine LiteLLM (100+ provedores).
- **`openai_compat_engines.py`** — Geração dinâmica de engines OpenAI-compatíveis (vLLM, SGLang, llama.cpp, MLX, LM Studio, Exo, Nexa, Uzu, Apple FM, Lemonade).
- **`multi.py`** — `MultiEngine`: roteia requisições por nome do modelo para o engine certo (local vs cloud).
- **`_base.py`** — Utilitários compartilhados: `messages_to_dicts`, `estimate_prompt_tokens`, detecção de context-length error.

#### Camada de Agentes (`agents/`)
- **`_stubs.py`** — `BaseAgent` (ABC), `ToolUsingAgent` (com `ToolExecutor`, loop guard, taint), `AgentContext`, `AgentResult`.
- **`simple.py`** — Single-turn chat sem tools.
- **`native_react.py`** — ReAct (Thought-Action-Observação) com suporte a skills.
- **`orchestrator.py`** — Multi-turn com loop de function-calling, modo estruturado, execução paralela/sequencial de tools, governança.

#### Camada de Memória (`memory/`)
- **`store.py`** — `FactStore` ABC + `LocalFactStore` (JSONL com lock entre processos, dedupe, cap de 1000 facts).
- **`service.py`** — `MemoryService`: extração de fatos em thread de background, fila não-bloqueante.

#### Camada de Ferramentas (`tools/`)
- **`_stubs.py`** — `BaseTool` ABC, `ToolSpec`, `ToolExecutor` (dispatch com rate limit, capability policy, taint check).
- Exemplos: `shell_exec.py`, `file_read.py`, `file_write.py`, `web_search.py`, `http_request.py`, `calculator.py`.

#### Outras Camadas
- **`scheduler/`** — `TaskScheduler` com cron/interval/once.
- **`workflow/`** — Workflow engine com nós (AGENT, TOOL, CONDITION, PARALLEL, LOOP, TRANSFORM).
- **`system/`** — `JarvisSystem` (composition root), `SystemBuilder` (builder fluente).
- **`security/`** — Rate limiter, capabilities, boundary guard, taint, injection scanner.

---

### 2. Partes do OpenJarvis que Podemos Aproveitar

| Componente | Por que aproveitar |
|---|---|
| `core/types.py` | Tipos canônicos puros, sem dependências externas. |
| `core/registry.py` | Registro por decorador, genérico e isolado por tipo. |
| `core/events.py` | Event bus thread-safe, desacopla agentes, memória e ponte Android. |
| `core/paths.py` | Resolução de diretórios env-aware, adequada para Termux. |
| `agents/_stubs.py` | `BaseAgent`, `ToolUsingAgent`, `AgentContext`, `AgentResult`. |
| `agents/simple.py`, `native_react.py`, `orchestrator.py` | Implementações de agentes reutilizáveis. |
| `tools/_stubs.py` | `BaseTool`, `ToolSpec`, `ToolExecutor`. |
| `tools/shell_exec.py` | Modelo de execução de shell com sandbox, timeout. |
| `memory/store.py`, `memory/service.py` | Memória de fatos JSONL local, portável. |
| `scheduler/scheduler.py` | Agendamento cron/interval/once. |
| `workflow/types.py`, `workflow/engine.py` | Workflows declarativos. |
| `security/` | Rate limiter, capabilities, taint, injection scanner. |
| `engine/_stubs.py`, `engine/_base.py` | Abstração de engine e utilitários. |
| `engine/multi.py` | Roteador multi-engine (local ↔ cloud). |

---

### 3. Dependências Incompatíveis com Nosso Ambiente

Ambiente alvo: **Python 3.14.10 + Android 16 ARM64 (Termux)**.

O `pyproject.toml` do OpenJarvis declara `requires-python = ">=3.11,<3.14"`, ou seja, Python 3.14 já está fora do suporte declarado.

| Dependência | Motivo da incompatibilidade |
|---|---|
| `torch` | Sem wheel para Android ARM64 + Python 3.14; requer CUDA/ROCm/Metal. |
| `vllm` | Requer CUDA; não roda nativamente no Android. |
| `sentence-transformers` | Depende de torch; sem wheel Android. |
| `faiss-cpu` | Compilação nativa C++ complicada no Termux/ARM64. |
| `colbert-ai` | Depende de torch. |
| `psutil` | Algumas funções não disponíveis/restritas no Android. |
| `playwright` | Requer binários de navegador; indisponível no Termux. |
| `docker` | Não existe no Android/Termux. |
| `faster-whisper`, `av`, `onnxruntime`, `sounddevice`, `soundfile` | Áudio/mídia; wheels ARM64 Android ausentes. |
| `pynvml`, `amdsmi`, `zeus-apple-silicon` | Métricas de GPU desktop; não aplicáveis ao Android. |
| `mlx-lm`, `apple-fm-sdk` | Específicos da Apple Silicon/macOS. |
| `gemma_cpp` | Requer compilação C++ específica; não trivial no Termux. |
| `numpy >= 2.2` | Sem wheel cp314; problemático no Android. |
| `cryptography` | Requer dependências de sistema (libffi, openssl). |
| `posthog`, `wandb`, `gspread` | Opcionais; podem ser omitidos. |

---

### 4. Módulos que Precisaríamos Reescrever

1. **`~/jarvis/core/android_bridge.py`** — Substituir `subprocess` + `rish` por ponte real com Shizuku.
2. **`engine/`** — Criar engine de inferência local para Android (wrapper llama.cpp via HTTP).
3. **`core/config.py`** — Ajustar `detect_hardware()` para Android (sem nvidia-smi/rocm-smi/system_profiler).
4. **`tools/shell_exec.py`** — Adaptar para Termux (psutil pode não funcionar).
5. **`server/`** — FastAPI/uvicorn precisa de ajuste de binding (localhost apenas).

---

### 5. Integração com Shizuku

O Shizuku permite que apps rodem com privilégios de sistema/shell via ADB ou diretamente no dispositivo, expondo uma API Binder.

**Ponte Shizuku deve expor:**
- `executar(comando)` — shell comum (usuário do Termux).
- `executar_privilegiado(comando)` — via Shizuku com privilégios elevados.
- `obter_propriedade(prop)` — via `getprop`.
- `enviar_intent(acao, ...)` — disparar intents Android.
- `ler_notificacoes()` — via serviço de acessibilidade ou Shizuku.
- `tocar_notificacao(texto)` — TTS via media/tts.

**Tools Android (estilo BaseTool):**
| Tool | Função | Via Shizuku? |
|---|---|---|
| `android_shell` | Executar shell no Termux | Não |
| `android_shell_privileged` | Comandos de sistema (wi-fi, brilho, apps) | Sim |
| `android_getprop` | Ler propriedade do sistema | Sim |
| `android_notification` | Ler/criar notificações | Sim |
| `android_tts` | Falar texto em voz alta | Sim |
| `android_intent` | Lançar intents/apps | Sim |
| `android_battery` | Status da bateria | Sim |

---

### 6. Arquitetura Híbrida (IA Local + Nuvem)

```
┌─────────────────────────────────────────────────────────┐
│                   JARVIS Interface                      │
│         (Termux CLI / app Android / WebView local)      │
└─────────────────────────────────────────────────────────┘
                              │
┌─────────────────────────────────────────────────────────┐
│              Query Orchestrator (OpenJarvis)            │
└─────────────────────────────────────────────────────────┘
                              │
┌─────────────────────────────────────────────────────────┐
│              Hybrid Router (Local vs Cloud)             │
│  - Tarefas simples → Local                              │
│  - Tarefas complexas → Cloud                            │
│  - Sem internet → Local (fallback)                      │
└─────────────────────────────────────────────────────────┘
        ┌────────────────┐          ┌────────────────┐
        │   LOCAL        │          │    CLOUD       │
        │  llama.cpp     │          │  OpenAI,       │
        │  Qwen 0.6-1.5B │          │  Anthropic,    │
        │  GGUF Q4       │          │  Google...     │
        └────────────────┘          └────────────────┘
                              │
┌─────────────────────────────────────────────────────────┐
│              Android Bridge (Shizuku)                   │
└─────────────────────────────────────────────────────────┘
```

**Roteador híbrido:**
```python
def route(query: str, context: dict) -> str:
    if not tem_internet():
        return "local"
    if not engine_local.saude():
        return "cloud"
    complexidade = classificar_complexidade(query)
    if complexidade < 0.4:
        return "local"
    return "cloud"
```

---

### 7. Proposta de Estrutura de Diretórios

```
jarvis/
├── core/
│   └── android_bridge.py      # PONTE SHIZUKU (reescrever)
├── openjarvis_adaptado/       # Cópia adaptada do OpenJarvis
│   ├── core/                  # config, paths, registry, types, events
│   ├── engine/                # _stubs, android_local, multi, cloud
│   ├── agents/                # _stubs, simple, native_react, orchestrator
│   ├── tools/                 # _stubs, shell_exec, android_tools
│   ├── memory/                # store, service
│   ├── scheduler/             # cron, interval
│   ├── workflow/              # rotinas JARVIS
│   ├── security/              # partes puras
│   ├── system/                # core, builder
│   └── cli/                   # chat_cmd, ask
├── configs/
│   └── config.toml
├── models/                    # Modelos GGUF locais
├── data/                      # Dados do Termux
└── venv/                      # Ambiente virtual Python 3.14
```

---

## Parte 2 — Etapa 1 Implementada

### Objetivo da Etapa 1

Implementar a estrutura inicial do núcleo adaptado em `~/jarvis/openjarvis_adaptado`, com os componentes:

- `core/types`
- `core/registry`
- `core/events`
- `core/paths`
- Sistema básico de configuração Android (`core/config`)

### Requisitos Atendidos

| Requisito | Status |
|---|---|
| Compatibilidade com Python 3.14 | ✅ |
| Execução no Termux | ✅ |
| Não instalar dependências externas desnecessárias | ✅ (apenas stdlib) |
| Preservar integralmente o OpenJarvis original | ✅ (não modificado) |
| Não alterar a ponte Shizuku existente | ✅ (intocada) |
| Não implementar funcionalidades fictícias | ✅ |
| Criar testes básicos para cada módulo | ✅ (47 testes) |
| Documentar o que foi reaproveitado e reescrito | ✅ |

---

### 8. Arquivos Criados

| Arquivo | Tipo | Origem | Status |
|---|---|---|---|
| `openjarvis_adaptado/core/__init__.py` | Pacote | Reescrito | Documenta a estrutura |
| `openjarvis_adaptado/core/types.py` | Módulo | Reaproveitado (OpenJarvis) | Tipos canônicos inalterados |
| `openjarvis_adaptado/core/registry.py` | Módulo | Reaproveitado (OpenJarvis) | Registro por decorador inalterado |
| `openjarvis_adaptado/core/events.py` | Módulo | Reaproveitado (OpenJarvis) | Event bus pub/sub inalterado |
| `openjarvis_adaptado/core/paths.py` | Módulo | Adaptado (OpenJarvis) | Diretório `.jarvis_adaptado`, env `JARVIS_ADAPTADO_HOME` |
| `openjarvis_adaptado/core/config.py` | Módulo | Reescrito | Config Android com tomllib (stdlib) |
| `openjarvis_adaptado/core/tests/test_types.py` | Teste | Novo | 11 testes |
| `openjarvis_adaptado/core/tests/test_registry.py` | Teste | Novo | 6 testes |
| `openjarvis_adaptado/core/tests/test_events.py` | Teste | Novo | 8 testes |
| `openjarvis_adaptado/core/tests/test_paths.py` | Teste | Novo | 8 testes |
| `openjarvis_adaptado/core/tests/test_config.py` | Teste | Novo | 14 testes |
| `openjarvis_adaptado/core/tests/__init__.py` | Pacote | Novo | — |

---

### 9. O que foi Reaproveitado (sem alteração de lógica)

| Componente | Fonte no OpenJarvis original |
|---|---|
| `core/types.py` | `src/openjarvis/core/types.py` — `Message`, `ToolCall`, `ToolResult`, `ModelSpec`, `Trace`, `TraceStep`, `Role`, `Quantization`, `StepType`, `RoutingContext`, `TelemetryRecord`, `Conversation` |
| `core/registry.py` | `src/openjarvis/core/registry.py` — `RegistryBase` + `AgentRegistry`, `EngineRegistry`, `ToolRegistry`, `MemoryRegistry`, `FactStoreRegistry`, etc. |
| `core/events.py` | `src/openjarvis/core/events.py` — `EventBus`, `EventType`, `Event`, `Subscriber`, singleton `get_event_bus`/`reset_event_bus` |

---

### 10. O que foi Reescrito (adaptado para Android/Termux)

#### `core/paths.py`
- Diretório padrão `.jarvis_adaptado` (em vez de `.openjarvis`).
- Variável de ambiente `JARVIS_ADAPTADO_HOME` (em vez de `OPENJARVIS_HOME`).
- Subdiretório XDG `jarvis_adaptado`.
- Proteção contra source tree mantida.

#### `core/config.py`
- Reescrito do zero usando **apenas stdlib Python 3.14** (`tomllib`, `dataclasses`, `subprocess`, `pathlib`, `platform`, `os`).
- Detecção de hardware Android via `/proc/cpuinfo`, `/proc/meminfo`, `getprop`.
- Recomendação de engine local (`llamacpp`) por padrão.
- `JarvisConfig` com seções `engine`, `intelligence`, `storage`, `security`, `server`.
- `load_config()` lê `config.toml` com fallback seguro para defaults.
- Aceita tanto `str` quanto `Path` como `config_path`.

---

### 11. Resultados dos Testes

#### Execução dos 47 testes

```
Ran 47 tests in 0.273s

OK
```

Comando utilizado:
```bash
PYTHONPATH=/data/data/com.termux/files/home/jarvis \
  python3 -m unittest discover -s core/tests -v
```

#### Detalhe por módulo de teste

| Arquivo de teste | Testes | Status |
|---|---|---|
| `test_types.py` | 11 | ✅ OK |
| `test_registry.py` | 6 | ✅ OK |
| `test_events.py` | 8 | ✅ OK |
| `test_paths.py` | 8 | ✅ OK |
| `test_config.py` | 14 | ✅ OK |

#### Teste de integração funcional

Todos os seguintes cenários foram validados com sucesso:

1. **Registro de componentes**: `@AgentRegistry.register`, `@EngineRegistry.register`, `@ToolRegistry.register`; instânciação via `Registry.create()`; isolamento entre registries; detecção de duplicatas.
2. **Sistema de eventos**: subscribe/publish/unsubscribe; histórico com `record_history`; subscriber com exceção não derruba o publisher; singleton `get_event_bus`/`reset_event_bus`.
3. **Configuração**: `load_config()` com defaults, leitura de TOML, detecção de hardware Android (platform=android, cpu=8, ram=5.5GB), recomendação de engine (`llamacpp`) e modelo (`qwen3.5:0.6b`), aceita `str` e `Path`.
4. **Tipos canônicos**: `Message`, `ToolCall`, `ToolResult`, `Conversation` (sliding window).

---

### 12. Ponte Shizuku Original — Verificação

| Verificação | Resultado |
|---|---|
| Importação do módulo | ✅ Sem erro |
| Arquivo modificado | ❌ Não foi modificado (intocado) |
| Funções `executar()`, `obter_modelo()`, `obter_android()` | ✅ Respondem (timeout esperado — Shizuku app não autorizado neste ambiente de teste) |

O arquivo `~/jarvis/core/android_bridge.py` permanece **completamente intocado**, conforme requisito.

---

### 13. Erro Encontrado e Corrigido

| Arquivo | Linha | Problema | Correção |
|---|---|---|---|
| `core/config.py` | 295 | `load_config()` aceitava `Optional[Path]` mas recebeu uma `str`; `path.exists()` falhou em `str` | Alterado type hint para `Optional[str \| Path]` e conversão `Path(config_path)` quando não é `None` |

---

### 14. Dependências Externas

**Nenhuma dependência externa foi instalada.** Todos os módulos usam apenas stdlib Python 3.14:

- `tomllib` (TOML parsing, Python 3.11+)
- `dataclasses`, `enum`, `typing`, `uuid`
- `subprocess`, `pathlib`, `platform`, `os`
- `threading`, `logging`, `time`

---

### 15. Limitações da Etapa 1

1. **Sem dependências externas:** Funcionalidades que exigem `httpx`, `fastapi`, `ollama`, `llama.cpp` bindings, etc., ainda não estão disponíveis — serão adicionadas em etapas posteriores.
2. **Ponte Shizuku não tocada:** O arquivo original foi preservado intocada.
3. **OpenJarvis original não modificado:** Nenhum arquivo em `~/jarvis/openjarvis/` foi alterado.
4. **Inferência ainda não implementada:** O `core/config.py` recomenda `llamacpp` como engine padrão, mas o engine em si ainda não existe nesta etapa.
5. **PYTHONPATH necessário:** Para importar `openjarvis_adaptado`, é necessário definir `PYTHONPATH=/data/data/com.termux/files/home/jarvis`.

---

### 16. Próxima Etapa Sugerida

Implementar a camada de **inferência local para Android**:

- `engine/_stubs.py` — ABC `InferenceEngine` adaptado.
- `engine/android_local.py` — Wrapper HTTP para `llama.cpp` rodando em Termux.
- `engine/multi.py` — Roteador híbrido local ↔ nuvem.
- Integração com a ponte Shizuku (`android_bridge.py` reescrito).

---

**Fim do documento.**  
Todas as informações estão consolidadas neste arquivo. O arquivo MD anterior (`ANALISE_TECNICA_OPENJARVIS_ANDROID.md`) foi removido.