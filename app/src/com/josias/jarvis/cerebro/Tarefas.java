package com.josias.jarvis.cerebro;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lista de tarefas: roteiros passo a passo (com retomada) e recorrências. Porta de core/tarefas.py.
 *  Estado em memory/tarefas.json; coletas de notificações em memory/coletas/. */
public final class Tarefas {
    private Tarefas() { }

    static final int MAX_PASSOS = 8;
    static final int INTERVALO_MINIMO_S = 5 * 60;
    static final int ADIAR_SE_OCUPADO_S = 60;
    static final int CHECAR_A_CADA_S = 30;
    static final int FALHAS_PARA_PAUSAR = 5;
    static final int GUARDAR_POR_COLETA = 200;

    private static final Object TRAVA = new Object();
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    // ------------------------------------------------------------ persistência
    private static File arquivo() { return Armazem.memoria("tarefas.json"); }
    private static File dirColetas() { return Armazem.pasta("memory/coletas"); }

    static JSONObject vazio() {
        try { return new JSONObject().put("proximo_id", 1).put("tarefas", new JSONArray()); }
        catch (JSONException e) { throw new IllegalStateException(e); }
    }

    static JSONObject carregar() {
        synchronized (TRAVA) {
            File f = arquivo();
            if (!f.exists()) {
                JSONObject dados = vazio();
                criarColetasPadrao(dados);
                salvar(dados);
                return dados;
            }
            try {
                return new JSONObject(Armazem.ler(f));
            } catch (Exception e) {  // corrompido: guarda cópia e recomeça
                f.renameTo(new File(f.getPath() + ".corrompido-" + System.currentTimeMillis() / 1000));
                return vazio();
            }
        }
    }

    static void salvar(JSONObject dados) {
        synchronized (TRAVA) {
            try { Armazem.gravar(arquivo(), dados.toString(1)); } catch (JSONException e) { throw new IllegalStateException(e); }
        }
    }

    static String agora() { return LocalDateTime.now().format(ISO); }

    private static double epoch() { return System.currentTimeMillis() / 1000.0; }

    private static JSONObject nova(JSONObject dados, Object... campos) throws JSONException {
        JSONObject t = new JSONObject();
        int id = dados.getInt("proximo_id");
        t.put("id", id).put("criada", agora()).put("atualizada", agora());
        for (int i = 0; i < campos.length; i += 2) t.put((String) campos[i], campos[i + 1] == null ? JSONObject.NULL : campos[i + 1]);
        dados.put("proximo_id", id + 1);
        dados.getJSONArray("tarefas").put(t);
        return t;
    }

    private static JSONObject achar(JSONObject dados, int id) {
        JSONArray ts = dados.optJSONArray("tarefas");
        for (int i = 0; ts != null && i < ts.length(); i++) if (ts.optJSONObject(i).optInt("id") == id) return ts.optJSONObject(i);
        return null;
    }

    private static List<JSONObject> lista(JSONObject dados) {
        List<JSONObject> l = new ArrayList<>();
        JSONArray ts = dados.optJSONArray("tarefas");
        for (int i = 0; ts != null && i < ts.length(); i++) l.add(ts.optJSONObject(i));
        return l;
    }

    // ------------------------------------------------------------ texto
    private static final Map<String, Integer> NUMEROS = new HashMap<>();
    static {
        String[] n = {"um", "1", "uma", "1", "dois", "2", "duas", "2", "tres", "3", "quatro", "4", "cinco", "5", "seis", "6",
                "sete", "7", "oito", "8", "nove", "9", "dez", "10", "quinze", "15", "vinte", "20", "trinta", "30",
                "quarenta", "40", "cinquenta", "50", "meia", "30"};
        for (int i = 0; i < n.length; i += 2) NUMEROS.put(n[i], Integer.parseInt(n[i + 1]));
    }

    /** Como Texto.normalizar, mais "e-mail" -> "email". */
    static String normalizar(String texto) {
        String t = Texto.semAcento(texto);
        t = t.replaceAll("\\bwi[\\s-]*fi\\b", "wifi").replaceAll("\\be[\\s-]*mails?\\b", "email");
        t = t.replaceAll("[^\\w\\s]", " ");
        return t.replaceAll("\\s+", " ").trim();
    }

    static Integer numero(String p) {
        if (p == null) return null;
        if (p.matches("\\d+")) return Integer.parseInt(p);
        return NUMEROS.get(p);
    }

    /** O trecho do original que corresponde a normalizado[inicio:] (conta palavras). */
    static String restoOriginal(String original, String normalizado, int inicio) {
        String antes = normalizado.substring(0, inicio).trim();
        int pular = antes.isEmpty() ? 0 : antes.split("\\s+").length;
        String[] palavras = original.trim().split("\\s+");
        if (pular >= palavras.length) return "";
        return String.join(" ", Arrays.copyOfRange(palavras, pular, palavras.length)).replaceAll("^[ ,.:;!?]+|[ ,.:;!?]+$", "");
    }

    // ------------------------------------------------------------ roteiros
    static final String SISTEMA_ROTEIRO =
            "Você monta roteiros para o Jarvis, um assistente de voz no celular. Divida o pedido em passos curtos, "
            + "na ordem em que devem ser feitos. Cada passo é UMA ordem simples, escrita como o usuário falaria, por exemplo: "
            + "\"abre o Spotify\", \"liga o wifi\", \"pausa a música\", \"que horas são\", \"qual a previsão do tempo\", "
            + "\"continua a minha série\", ou uma pergunta curta. "
            + "No máximo " + MAX_PASSOS + " passos. Responda só com a lista numerada, um passo por linha, sem comentários.";
    private static final Pattern LINHA_NUMERADA = Pattern.compile("^\\s*(?:\\d+\\s*[.)\\-:]|[-*•])\\s*(.+?)\\s*$");
    private static final Pattern SEPARADORES = Pattern.compile(
            "\\s*(?:[;,]\\s*(?:e\\s+)?(?:depois\\s+|em seguida\\s+|então\\s+)?|\\s+e depois\\s+|\\s+depois\\s+|\\s+em seguida\\s+|\\s+e então\\s+"
            + "|\\s+e\\s+(?=(?:abre|abra|liga|ligue|desliga|desligue|toca|toque|pausa|pause|me diz|diz|fala|continua|verifica|olha)\\b))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static List<String> dividirSimples(String pedido) {
        List<String> out = new ArrayList<>();
        for (String p : SEPARADORES.split(pedido)) {
            p = p.replaceAll("^[ .!?]+|[ .!?]+$", "");
            if (!p.isEmpty() && out.size() < MAX_PASSOS) out.add(p);
        }
        return out;
    }

    /** Passos para o pedido, pelo modelo de conversa. Se falhar ou devolver lixo, cai na divisão simples. */
    static List<String> gerarRoteiro(String pedido) {
        StringBuilder resposta = new StringBuilder();
        try {
            List<JSONObject> msgs = new ArrayList<>();
            msgs.add(Conversa.msg("system", SISTEMA_ROTEIRO));
            msgs.add(Conversa.msg("user", "Pedido: " + pedido));
            Conversa.stream(msgs, true, resposta::append);
        } catch (Exception e) { resposta.setLength(0); }
        List<String> passos = new ArrayList<>();
        String r = resposta.toString();
        if (!r.startsWith("Erro") && !r.startsWith("Não consegui") && !r.startsWith("Escolha uma API")) {
            for (String linha : r.split("\n")) {
                Matcher m = LINHA_NUMERADA.matcher(linha);
                if (m.find()) {
                    String passo = m.group(1).replaceAll("^[ \"'.]+|[ \"'.]+$", "");
                    if (!passo.isEmpty()) passos.add(passo);
                }
            }
        }
        if (passos.size() > MAX_PASSOS) passos = passos.subList(0, MAX_PASSOS);
        if (!passos.isEmpty()) return passos;
        List<String> simples = dividirSimples(pedido);
        return simples.isEmpty() ? Arrays.asList(pedido.trim()) : simples;
    }

    static JSONObject criarRoteiro(String pedido, List<String> passos) {
        synchronized (TRAVA) {
            try {
                JSONObject dados = carregar();
                JSONArray ps = new JSONArray();
                for (String p : passos) ps.put(new JSONObject().put("texto", p).put("estado", "pendente")
                        .put("resultado", JSONObject.NULL).put("ts", JSONObject.NULL));
                JSONObject t = nova(dados, "tipo", "roteiro", "titulo", Texto.cortar(pedido, 80), "pedido", pedido,
                        "estado", "ativa", "passos", ps);
                salvar(dados);
                return t;
            } catch (JSONException e) { throw new IllegalStateException(e); }
        }
    }

    private static final Pattern FALHOU = Pattern.compile("^(Erro|Não |Nao |O celular está bloqueado|Demorei|App não|\\[ação reconhecida)");

    static boolean passoFalhou(String resposta) {
        return resposta == null || resposta.isEmpty() || FALHOU.matcher(resposta).find();
    }

    /** Roda os passos pendentes em ordem; para no primeiro que falhar (a tarefa fica pausada). */
    static String executar(int id, Function<String, String> executor) {
        JSONObject tarefa;
        try {
            synchronized (TRAVA) {
                JSONObject dados = carregar();
                tarefa = achar(dados, id);
                if (tarefa == null || !"roteiro".equals(tarefa.optString("tipo"))) return "Não achei a tarefa " + id + ".";
                String estado = tarefa.getString("estado");
                if (estado.equals("concluida") || estado.equals("cancelada"))
                    return "A tarefa " + id + " já está " + estado.replace("concluida", "concluída") + ".";
                tarefa.put("estado", "ativa");
                salvar(dados);
            }
            JSONArray passos = tarefa.getJSONArray("passos");
            int feitos = 0;
            for (int indice = 0; indice < passos.length(); indice++) {
                JSONObject passo = passos.getJSONObject(indice);
                if ("feito".equals(passo.getString("estado"))) continue;
                String texto = passo.getString("texto");
                android.util.Log.i("Tarefas", "tarefa " + id + " passo " + (indice + 1) + "/" + passos.length() + ": " + texto);
                String resposta;
                if (ehComando(texto)) resposta = "Não executo comando de tarefa dentro de uma tarefa.";
                else {
                    try { resposta = executor.apply(texto); } catch (Exception e) { resposta = "Erro: " + e.getMessage(); }
                }
                synchronized (TRAVA) {
                    JSONObject dados = carregar();
                    tarefa = achar(dados, id);
                    if (tarefa == null || "cancelada".equals(tarefa.getString("estado"))) return "A tarefa " + id + " foi cancelada no meio.";
                    JSONObject atual = tarefa.getJSONArray("passos").getJSONObject(indice);
                    atual.put("resultado", Texto.cortar(String.valueOf(resposta), 300)).put("ts", agora())
                            .put("estado", passoFalhou(resposta) ? "falhou" : "feito");
                    tarefa.put("atualizada", agora());
                    if ("falhou".equals(atual.getString("estado"))) {
                        tarefa.put("estado", "pausada");
                        salvar(dados);
                        return "Parei no passo " + (indice + 1) + " da tarefa " + id + ", " + texto + ": " + resposta
                                + " Quando quiser, diga continua a tarefa " + id + ".";
                    }
                    salvar(dados);
                }
                feitos++;
            }
            synchronized (TRAVA) {
                JSONObject dados = carregar();
                JSONObject t = achar(dados, id);
                if (t != null) { t.put("estado", "concluida").put("atualizada", agora()); salvar(dados); }
            }
            return "Tarefa " + id + " concluída, " + feitos + " passo" + (feitos != 1 ? "s" : "") + " feito" + (feitos != 1 ? "s" : "") + ".";
        } catch (JSONException e) {
            return "Erro: " + e.getMessage();
        }
    }

    static List<JSONObject> pendentes() {
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject t : lista(carregar()))
            if ("roteiro".equals(t.optString("tipo")) && (t.optString("estado").equals("ativa") || t.optString("estado").equals("pausada"))) out.add(t);
        return out;
    }

    // ------------------------------------------------------------ recorrências
    private static final Map<String, Integer> UNIDADES = new HashMap<>();
    static {
        for (String u : new String[]{"minuto", "minutos", "min"}) UNIDADES.put(u, 60);
        for (String u : new String[]{"hora", "horas", "h"}) UNIDADES.put(u, 3600);
        for (String u : new String[]{"dia", "dias"}) UNIDADES.put(u, 86400);
    }
    private static final String S_A_CADA = "\\ba cada (?:(\\w+) )?(minutos?|min|horas?|h|dias?)\\b";
    private static final String S_DE_HORA = "\\b(?:de hora em hora|toda hora|todas as horas)\\b";
    private static final String S_DIARIO = "\\b(?:todo dia|todos os dias|diariamente|toda manha|toda noite)\\b";
    private static final Pattern A_CADA = Pattern.compile(S_A_CADA);
    private static final Pattern DE_HORA = Pattern.compile(S_DE_HORA);
    private static final Pattern DIARIO = Pattern.compile(S_DIARIO);
    private static final Pattern HORARIO = Pattern.compile("\\b(?:as|a) (\\d{1,2})(?: ?h| horas?)?(?: e)?(?: (\\d{2}))?\\b");
    private static final Pattern QUANDO = Pattern.compile("(?:" + S_A_CADA + "|" + S_DE_HORA + "|" + S_DIARIO
            + ")(?: (?:as|a) \\d{1,2}(?: ?h| horas?)?(?: e)?(?: \\d{2})?\\b)?");
    private static final Pattern COLETA = Pattern.compile(
            "\\b(?:colet|verific|chec|olh|le|ler|ve|ver|busc|pega)\\w*\\b.*\\b(whatsapp|zap|email|notificac\\w*)\\b"
            + "|\\b(?:mensagens|novidades) do (whatsapp|zap|email)\\b");

    static final class Recorrencia {
        long intervaloS; String horario; JSONObject acao;
    }

    static Recorrencia interpretarRecorrencia(String texto) {
        String q = normalizar(texto);
        Long intervalo = null; String horario = null;
        Matcher m = A_CADA.matcher(q);
        if (m.find()) {
            Integer n = m.group(1) != null ? numero(m.group(1)) : Integer.valueOf(1);
            if (n == null) return null;
            intervalo = (long) n * UNIDADES.get(m.group(2));
        } else if (DE_HORA.matcher(q).find()) {
            intervalo = 3600L;
        } else if (DIARIO.matcher(q).find()) {
            intervalo = 86400L;
            Matcher h = HORARIO.matcher(q);
            if (h.find()) {
                int hora = Integer.parseInt(h.group(1)), minuto = h.group(2) != null ? Integer.parseInt(h.group(2)) : 0;
                if (hora < 24 && minuto < 60) horario = String.format("%02d:%02d", hora, minuto);
            }
        }
        if (intervalo == null) return null;
        intervalo = Math.max(intervalo, (long) INTERVALO_MINIMO_S);

        String semQuando = QUANDO.matcher(q).replaceAll(" ");
        semQuando = semQuando.replaceFirst("^\\s*(?:cri\\w*|nov\\w*|adiciona\\w*|coloca\\w*|agenda\\w*)?\\s*(?:uma )?"
                + "(?:recorrencia|tarefa recorrente|rotina)?\\s*(?:de |pra |para )?", "");
        String comando = semQuando.replaceAll("\\s+", " ").trim();
        if (comando.isEmpty()) return null;
        Recorrencia r = new Recorrencia();
        r.intervaloS = intervalo; r.horario = horario;
        try {
            Matcher c = COLETA.matcher(comando);
            if (c.find()) {
                String alvo = (c.group(1) != null ? c.group(1) : c.group(2)).replace("zap", "whatsapp");
                r.acao = new JSONObject().put("coletor", alvo.startsWith("notificac") ? "notificacoes" : alvo);
            } else r.acao = new JSONObject().put("comando", comando);
        } catch (JSONException e) { return null; }
        return r;
    }

    static double proxima(long intervaloS, String horario, Double depoisDe) {
        double base = depoisDe != null ? depoisDe : epoch();
        if (horario != null) {
            String[] hm = horario.split(":");
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTimeInMillis((long) (base * 1000));
            c.set(java.util.Calendar.HOUR_OF_DAY, Integer.parseInt(hm[0])); c.set(java.util.Calendar.MINUTE, Integer.parseInt(hm[1]));
            c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0);
            if (c.getTimeInMillis() / 1000.0 <= base) c.add(java.util.Calendar.DAY_OF_YEAR, 1);
            return c.getTimeInMillis() / 1000.0;
        }
        return base + intervaloS;
    }

    static JSONObject criarRecorrencia(String titulo, long intervaloS, JSONObject acao, String horario, JSONObject dadosExistentes, boolean imediata) {
        synchronized (TRAVA) {
            try {
                JSONObject dados = dadosExistentes != null ? dadosExistentes : carregar();
                JSONObject t = nova(dados, "tipo", "recorrente", "titulo", Texto.cortar(titulo, 80), "estado", "ativa", "acao", acao,
                        "intervalo_s", intervaloS, "horario", horario,
                        "proxima", imediata ? epoch() + 60 : proxima(intervaloS, horario, null),
                        "ultima", null, "ultima_resposta", null, "falhas", 0);
                if (dadosExistentes == null) salvar(dados);
                return t;
            } catch (JSONException e) { throw new IllegalStateException(e); }
        }
    }

    private static void criarColetasPadrao(JSONObject dados) {
        try {
            for (String alvo : new String[]{"whatsapp", "email"})
                criarRecorrencia("coletar " + alvo, 15 * 60, new JSONObject().put("coletor", alvo), null, dados, true);
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    static List<JSONObject> recorrencias() {
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject t : lista(carregar()))
            if ("recorrente".equals(t.optString("tipo")) && "ativa".equals(t.optString("estado"))) out.add(t);
        return out;
    }

    static String descreverIntervalo(JSONObject t) {
        String h = t.isNull("horario") ? null : t.optString("horario", null);
        if (h != null) return "todo dia às " + h;
        long s = t.optLong("intervalo_s");
        long n; String u;
        if (s % 86400 == 0) { n = s / 86400; u = "dia"; }
        else if (s % 3600 == 0) { n = s / 3600; u = "hora"; }
        else { n = s / 60; u = "minuto"; }
        return n == 1 ? "a cada " + u : "a cada " + n + " " + u + "s";
    }

    // ------------------------------------------------------------ coletores
    private static final Map<String, List<String>> PACOTES = new HashMap<>();
    static {
        PACOTES.put("whatsapp", Arrays.asList("com.whatsapp", "com.whatsapp.w4b"));
        PACOTES.put("email", Arrays.asList("com.google.android.gm", "com.microsoft.office.outlook", "com.samsung.android.email.provider",
                "com.android.email", "com.yahoo.mobile.client.android.mail", "ch.protonmail.android"));
    }

    /** Lê as notificações da fonte e guarda as novas em memory/coletas/<fonte>.jsonl. Devolve quantas novas. */
    static int coletar(String fonte) {
        List<String> pacotes = PACOTES.get(fonte);
        List<JSONObject> itens = new ArrayList<>();
        for (JSONObject n : Notificacoes.atuais()) if (pacotes == null || pacotes.contains(n.optString("packageName"))) itens.add(n);
        File arq = new File(dirColetas(), fonte + ".jsonl");
        List<JSONObject> antigos = lerJsonl(arq, Integer.MAX_VALUE);
        java.util.Set<String> vistos = new java.util.HashSet<>();
        for (JSONObject a : antigos) vistos.add(a.opt("key") + "|" + a.opt("when") + "|" + a.opt("content"));
        List<JSONObject> novos = new ArrayList<>();
        try {
            for (JSONObject n : itens) {
                JSONObject item = new JSONObject().put("key", n.opt("key")).put("when", n.opt("when")).put("app", n.opt("packageName"))
                        .put("titulo", n.opt("title")).put("content", n.opt("content")).put("coletado", agora());
                if (vistos.add(item.opt("key") + "|" + item.opt("when") + "|" + item.opt("content"))) novos.add(item);
            }
        } catch (JSONException e) { return 0; }
        if (!novos.isEmpty()) {
            List<JSONObject> todos = new ArrayList<>(antigos);
            todos.addAll(novos);
            if (todos.size() > GUARDAR_POR_COLETA) todos = todos.subList(todos.size() - GUARDAR_POR_COLETA, todos.size());
            StringBuilder sb = new StringBuilder();
            for (JSONObject o : todos) sb.append(o.toString()).append('\n');
            Armazem.gravar(arq, sb.toString());
        }
        return novos.size();
    }

    private static List<JSONObject> lerJsonl(File arq, int ultimas) {
        List<JSONObject> out = new ArrayList<>();
        String t = arq.exists() ? Armazem.ler(arq) : null;
        if (t == null) return out;
        String[] linhas = t.split("\n");
        for (int i = Math.max(0, linhas.length - ultimas); i < linhas.length; i++) {
            try { out.add(new JSONObject(linhas[i])); } catch (JSONException e) { /* ignora */ }
        }
        return out;
    }

    static List<JSONObject> ultimosColetados(String fonte, int n) {
        return lerJsonl(new File(dirColetas(), fonte + ".jsonl"), n);
    }

    private static String campo(JSONObject o, String k, String padrao) {
        return o.isNull(k) || o.optString(k, "").isEmpty() ? padrao : o.optString(k);
    }

    /** Texto curto com as últimas mensagens coletadas, para dar contexto à conversa. */
    public static String resumoColetas() {
        List<String> partes = new ArrayList<>();
        for (String fonte : new String[]{"whatsapp", "email"}) {
            List<JSONObject> itens = ultimosColetados(fonte, 3);
            if (itens.isEmpty()) continue;
            List<String> ls = new ArrayList<>();
            for (JSONObject i : itens) ls.add(campo(i, "titulo", "?") + ": " + Texto.cortar(campo(i, "content", ""), 80));
            partes.add(fonte + ": " + String.join("; ", ls));
        }
        return Texto.cortar(String.join(" | ", partes), 400);
    }

    private static String falarColeta(String fonte) {
        List<JSONObject> itens = ultimosColetados(fonte, 3);
        String nome = fonte.equals("email") ? "e-mail" : fonte;
        if (itens.isEmpty()) return "Ainda não coletei nada do " + nome + ".";
        List<String> ls = new ArrayList<>();
        for (JSONObject i : itens) ls.add(campo(i, "titulo", "sem título") + ", " + Texto.cortar(campo(i, "content", ""), 80));
        return "Últimas do " + nome + ": " + String.join("; ", ls);
    }

    // ------------------------------------------------------------ agendador
    /** Uma passada: roda o que venceu e reagenda. {@code ocupado}: trava do atendimento (comando só roda com ela livre). */
    public static void checarAgora(Function<String, String> executor, Lock ocupado) {
        double agora = epoch();
        for (JSONObject tarefa : recorrencias()) {
            if (tarefa.optDouble("proxima") > agora) continue;
            String resposta; boolean rodou = true; boolean erro = false;
            try {
                JSONObject acao = tarefa.getJSONObject("acao");
                if (acao.has("coletor")) {
                    resposta = coletar(acao.getString("coletor")) + " novas";
                } else if (ocupado != null && !ocupado.tryLock()) {
                    resposta = null; rodou = false;
                } else {
                    try { resposta = executor.apply(acao.getString("comando")); }
                    finally { if (ocupado != null) ocupado.unlock(); }
                }
            } catch (Exception e) { resposta = "Erro: " + e.getMessage(); erro = true; }
            synchronized (TRAVA) {
                try {
                    JSONObject dados = carregar();
                    JSONObject atual = achar(dados, tarefa.getInt("id"));
                    if (atual == null || !"ativa".equals(atual.getString("estado"))) continue;
                    if (!rodou) atual.put("proxima", agora + ADIAR_SE_OCUPADO_S);
                    else {
                        atual.put("ultima", agora()).put("ultima_resposta", Texto.cortar(String.valueOf(resposta), 300));
                        atual.put("falhas", erro || passoFalhou(resposta) ? atual.optInt("falhas", 0) + 1 : 0);
                        if (atual.getInt("falhas") >= FALHAS_PARA_PAUSAR) atual.put("estado", "pausada");
                        atual.put("proxima", proxima(atual.getLong("intervalo_s"), atual.isNull("horario") ? null : atual.optString("horario", null), agora));
                    }
                    atual.put("atualizada", agora());
                    salvar(dados);
                } catch (JSONException e) { android.util.Log.w("Tarefas", "agendador: " + e); }
            }
        }
    }

    // ------------------------------------------------------------ comandos falados
    private static final Pattern CRIAR = Pattern.compile("\\b(?:cri[ae]r?|nova|novo|mont[ae]r?|fa[cz]a?|prepar[ae]r?)\\b (?:uma |um )?(?:nova )?(?:tarefa|roteiro|lista de tarefas)\\b(?: (?:pra|para|de|que))?");
    private static final Pattern LISTAR = Pattern.compile("\\b(?:lista|listar|liste|quais (?:sao )?(?:as |os )?|mostr[ae]r?|le|ler|minhas|meus)\\b.*\\b(tarefas|roteiros|recorrencias|rotinas)\\b");
    private static final Pattern CONTINUAR = Pattern.compile("\\b(?:continu\\w*|retom\\w*|segue|seguir)\\b (?:a |o )?(?:tarefa|roteiro)\\b(?: (?:numero )?(\\w+))?");
    private static final Pattern CANCELAR = Pattern.compile("\\b(?:cancel\\w*|apag\\w*|remov\\w*|exclu\\w*|tir\\w*|par\\w*)\\b (?:a |o )?(tarefa|roteiro|recorrencia|rotina)\\b(?: (?:numero )?(\\w+))?");
    private static final Pattern CRIAR_RECORRENCIA = Pattern.compile("\\b(?:recorrencia|rotina|tarefa recorrente)\\b|^(?:" + S_A_CADA + "|" + S_DE_HORA + "|" + S_DIARIO + ")");
    private static final Pattern PERGUNTA_COLETA = Pattern.compile("\\b(?:o que (?:chegou|tem)|novidades|mensagens|ultim\\w*)\\b.*\\b(whatsapp|zap|email)\\b");

    /** O texto é um comando da lista de tarefas? (o roteador consulta antes das outras ações) */
    public static boolean ehComando(String texto) { return interpretar(texto) != null; }

    static final class Comando {
        final String nome; final String texto; final String tipo; final Integer id;
        Comando(String nome, String texto, String tipo, Integer id) { this.nome = nome; this.texto = texto; this.tipo = tipo; this.id = id; }
    }

    static Comando interpretar(String texto) {
        String q = normalizar(texto);
        Matcher m;
        if ((m = CANCELAR.matcher(q)).find()) return new Comando("cancelar", null, m.group(1), m.group(2) != null ? numero(m.group(2)) : null);
        if ((m = CONTINUAR.matcher(q)).find()) return new Comando("continuar", null, null, m.group(1) != null ? numero(m.group(1)) : null);
        if ((m = LISTAR.matcher(q)).find()) return new Comando("listar", null, m.group(1).equals("recorrencias") || m.group(1).equals("rotinas") ? "recorrencias" : "tarefas", null);
        if (CRIAR_RECORRENCIA.matcher(q).find() && interpretarRecorrencia(texto) != null) return new Comando("recorrencia", texto, null, null);
        if ((m = CRIAR.matcher(q)).find()) return new Comando("nova", restoOriginal(texto, q, m.end()), null, null);
        if ((m = PERGUNTA_COLETA.matcher(q)).find()) return new Comando("coleta", null, m.group(1).replace("zap", "whatsapp"), null);
        return null;
    }

    private static String listar(String tipo) {
        JSONObject dados = carregar();
        List<String> ps = new ArrayList<>();
        if (tipo.equals("recorrencias")) {
            for (JSONObject t : lista(dados))
                if ("recorrente".equals(t.optString("tipo")) && (t.optString("estado").equals("ativa") || t.optString("estado").equals("pausada")))
                    ps.add(t.optInt("id") + ", " + t.optString("titulo") + ", " + descreverIntervalo(t) + ("pausada".equals(t.optString("estado")) ? " (pausada)" : ""));
            return ps.isEmpty() ? "Nenhuma recorrência ativa." : "Recorrências: " + String.join("; ", ps) + ".";
        }
        for (JSONObject t : lista(dados)) {
            if (!"roteiro".equals(t.optString("tipo")) || !(t.optString("estado").equals("ativa") || t.optString("estado").equals("pausada"))) continue;
            JSONArray passos = t.optJSONArray("passos");
            int feitos = 0;
            for (int i = 0; passos != null && i < passos.length(); i++) if ("feito".equals(passos.optJSONObject(i).optString("estado"))) feitos++;
            ps.add(t.optInt("id") + ", " + t.optString("titulo") + ", " + feitos + " de " + (passos == null ? 0 : passos.length()) + " passos"
                    + ("pausada".equals(t.optString("estado")) ? ", pausada" : ""));
        }
        return ps.isEmpty() ? "Nenhuma tarefa em andamento." : "Tarefas: " + String.join("; ", ps) + ".";
    }

    private static String cancelar(String tipo, Integer id) {
        boolean rec = tipo.equals("recorrencia") || tipo.equals("rotina");
        String tipoJson = rec ? "recorrente" : "roteiro";
        synchronized (TRAVA) {
            try {
                JSONObject dados = carregar();
                List<JSONObject> cand = new ArrayList<>();
                for (JSONObject t : lista(dados))
                    if (tipoJson.equals(t.optString("tipo")) && (t.optString("estado").equals("ativa") || t.optString("estado").equals("pausada"))) cand.add(t);
                JSONObject tarefa = null;
                if (id == null) {
                    if (cand.size() != 1) return "Qual número? " + listar(rec ? "recorrencias" : "tarefas");
                    tarefa = cand.get(0);
                } else {
                    for (JSONObject t : cand) if (t.optInt("id") == id) tarefa = t;
                    if (tarefa == null) return "Não achei " + (rec ? "a recorrência" : "a tarefa") + " " + id + ".";
                }
                tarefa.put("estado", "cancelada").put("atualizada", agora());
                salvar(dados);
                return "Cancelei " + (rec ? "a recorrência" : "a tarefa") + " " + tarefa.optInt("id") + ", " + tarefa.optString("titulo") + ".";
            } catch (JSONException e) { return "Erro: " + e.getMessage(); }
        }
    }

    /** Atende um comando da lista de tarefas. {@code executor} roda cada passo (o mesmo caminho de um comando falado). */
    public static String responder(String texto, Function<String, String> executor) {
        Comando c = interpretar(texto);
        if (c == null) return "Não entendi o comando de tarefa.";
        switch (c.nome) {
            case "listar": return listar(c.tipo);
            case "cancelar": return cancelar(c.tipo, c.id);
            case "coleta": return falarColeta(c.tipo);
            case "continuar": {
                Integer id = c.id;
                if (id == null) {
                    List<JSONObject> abertas = pendentes();
                    if (abertas.isEmpty()) return "Nenhuma tarefa para continuar.";
                    id = abertas.get(abertas.size() - 1).optInt("id");
                }
                return executar(id, executor);
            }
            case "recorrencia": {
                Recorrencia r = interpretarRecorrencia(c.texto);
                String titulo = r.acao.has("coletor") ? "coletar " + r.acao.optString("coletor") : r.acao.optString("comando");
                JSONObject t = criarRecorrencia(titulo, r.intervaloS, r.acao, r.horario, null, false);
                return "Recorrência " + t.optInt("id") + " criada: " + titulo + ", " + descreverIntervalo(t) + ".";
            }
            default: {  // nova
                if (c.texto == null || c.texto.isEmpty())
                    return "Me diga o que a tarefa deve fazer, por exemplo: cria uma tarefa de abrir o Spotify e tocar música.";
                List<String> passos = gerarRoteiro(c.texto);
                JSONObject t = criarRoteiro(c.texto, passos);
                int n = passos.size();
                return "Montei a tarefa " + t.optInt("id") + " com " + n + " passo" + (n != 1 ? "s" : "") + ". " + executar(t.optInt("id"), executor);
            }
        }
    }
}
