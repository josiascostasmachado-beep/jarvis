package com.josias.jarvis.cerebro;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lembretes e alarmes por voz: "me lembra de ligar pro fornecedor às 18h", "me acorda às 7", "timer de 5 minutos",
 * "quais são meus alarmes", "cancela o alarme das 7" (pergunta antes de apagar; responde-se "sim" ou "não" por voz).
 *
 * Aqui só fica o que dá para testar fora do celular: entender a frase, calcular a hora, guardar em
 * memory/lembretes.json e montar as falas. Quem marca no AlarmManager do Android, toca o alarme e mostra a
 * notificação é o {@link Agenda} ({@code com.josias.jarvis.Despertador}). Ações de lista fechada: criar, listar,
 * cancelar e adiar; o modelo de conversa não participa.
 */
public final class Lembretes {
    private Lembretes() { }

    /** O lado Android: marca e desmarca no AlarmManager. */
    public interface Agenda {
        /** Marca o disparo do item {@code id}; true se ficou exato (false: o Android pode atrasar uns minutos). */
        boolean agendar(int id, boolean alarme, long quandoMs);
        void cancelar(int id);
    }

    private static volatile Agenda agenda;
    public static void usar(Agenda a) { agenda = a; }

    static final String DONO = "Josias";
    static final long PENDENTE_MS = 60_000;          // pergunta de "que horas?" / "apago?" vale 1 minuto
    public static final int SONECA_MIN = 10;
    static final long ULTIMO_VALE_MS = 3 * 3600_000L;   // "me lembra de novo daqui 10 minutos" usa o último que tocou
    public static final long ATRASO_AVISA_MS = 12 * 3600_000L;  // celular desligado na hora: avisa se faz menos de 12 h
    static final long INTERVALO_MIN_S = 5 * 60;
    static final int MAX_LISTA = 5;
    static final int MAX_TITULO = 120;

    static File arquivoTeste;
    static ZoneId zonaTeste;
    static ZoneId zona() { return zonaTeste != null ? zonaTeste : ZoneId.systemDefault(); }

    private static final Object TRAVA = new Object();

    // ================================================================== persistência
    private static File arquivo() { return arquivoTeste != null ? arquivoTeste : Armazem.memoria("lembretes.json"); }

    private static JSONObject vazio() {
        try { return new JSONObject().put("proximo_id", 1).put("itens", new JSONArray()); }
        catch (JSONException e) { throw new IllegalStateException(e); }
    }

    private static String ultimoBom;  // o último conteúdo lido ou gravado com sucesso

    static JSONObject carregar() {
        synchronized (TRAVA) {
            File f = arquivo();
            if (f.exists()) {
                String s = Armazem.ler(f);
                if (s == null) {
                    // falha de leitura (não é arquivo estragado): não renomeia nem recomeça do zero, senão os alarmes marcados
                    // perderiam o id e o próximo salvar apagaria tudo. Usa o último conteúdo bom.
                    try { if (ultimoBom != null) return new JSONObject(ultimoBom); } catch (JSONException e) { /* cai no vazio */ }
                    return vazio();
                }
                try {
                    JSONObject d = new JSONObject(s);
                    if (d.optJSONArray("itens") != null) { ultimoBom = s; return d; }
                } catch (JSONException e) { /* corrompido */ }
                f.renameTo(new File(f.getPath() + ".corrompido-" + System.currentTimeMillis() / 1000));
            }
            return vazio();
        }
    }

    private static void salvar(JSONObject d) {
        synchronized (TRAVA) {
            try { String t = d.toString(1); if (Armazem.gravar(arquivo(), t)) ultimoBom = t; } catch (JSONException e) { throw new IllegalStateException(e); }
        }
    }

    static List<JSONObject> itens(JSONObject d) {
        List<JSONObject> l = new ArrayList<>();
        JSONArray a = d.optJSONArray("itens");
        for (int i = 0; a != null && i < a.length(); i++) if (a.optJSONObject(i) != null) l.add(a.optJSONObject(i));
        Collections.sort(l, (x, y) -> Long.compare(x.optLong("quando"), y.optLong("quando")));
        return l;
    }

    private static void remover(JSONObject d, Set<Integer> ids) {
        JSONArray a = d.optJSONArray("itens"), nova = new JSONArray();
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && !ids.contains(x.optInt("id"))) nova.put(x);
        }
        try { d.put("itens", nova); } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    private static JSONObject achar(JSONObject d, int id) {
        for (JSONObject x : itens(d)) if (x.optInt("id") == id) return x;
        return null;
    }

    /** Todos os marcados, do mais próximo para o mais longe (cópia). */
    public static List<JSONObject> todos() { synchronized (TRAVA) { return itens(carregar()); } }

    // ================================================================== texto
    private static final Map<String, Integer> NUM = new HashMap<>();
    static {
        String[] n = {"zero", "0", "um", "1", "uma", "1", "dois", "2", "duas", "2", "tres", "3", "quatro", "4", "cinco", "5",
                "seis", "6", "sete", "7", "oito", "8", "nove", "9", "dez", "10", "onze", "11", "doze", "12", "treze", "13",
                "catorze", "14", "quatorze", "14", "quinze", "15", "dezesseis", "16", "dezeseis", "16", "dezessete", "17",
                "dezesete", "17", "dezoito", "18", "dezenove", "19", "vinte", "20", "trinta", "30", "quarenta", "40", "cinquenta", "50"};
        for (int i = 0; i < n.length; i += 2) NUM.put(n[i], Integer.parseInt(n[i + 1]));
    }

    private static final Set<String> U_MIN = new HashSet<>(Arrays.asList("min", "mins", "minuto", "minutos"));
    private static final Set<String> U_HORA = new HashSet<>(Arrays.asList("h", "hs", "hrs", "hora", "horas"));
    private static final Set<String> U_SEG = new HashSet<>(Arrays.asList("seg", "segundo", "segundos"));
    /** O que pode vir logo depois de uma hora ("às 3 fotos" não é hora). */
    private static final Set<String> SEGUE = new HashSet<>(Arrays.asList("de", "da", "do", "das", "dos", "pra", "para", "pro", "pros",
            "que", "e", "hoje", "amanha", "depois", "na", "no", "nessa", "nesse", "nesta", "neste", "proxima", "proximo", "toda", "todo",
            "todos", "todas", "por", "favor", "safira", "jarvis", "me", "te", "em", "certinho", "certo", "ok", "ai", "ta", "viu", "a", "o",
            "dia", "segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo", "lembra", "lembre", "acorda", "avisa", "avise",
            "com", "sem", "tambem", "aqui", "agora", "mim", "eu", "vou", "tenho", "preciso", "sim", "isso", "beleza", "tipo", "mais", "menos",
            "certinha", "pontual", "exato", "exatamente", "fala", "chama", "toca", "desperta", "porque", "pois", "so", "mas", "ou"));
    private static final Set<String> PERIODOS = new HashSet<>(Arrays.asList("manha", "tarde", "noite", "madrugada"));
    private static final String[] DIAS = {"segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo"};
    private static final String[] DIAS_FALA = {"segunda", "terça", "quarta", "quinta", "sexta", "sábado", "domingo"};
    private static final String[] MESES = {"janeiro", "fevereiro", "março", "abril", "maio", "junho", "julho", "agosto", "setembro",
            "outubro", "novembro", "dezembro"};

    static List<String> tokens(String texto) {
        String t = Texto.normalizar(texto == null ? "" : texto);
        t = t.replaceAll("(\\d+)(hrs|hs|h|mins|min)(?=\\d|\\b)", "$1 $2 ").replaceAll("\\s+", " ").trim();
        // nome de chamada no começo ("Safira, me acorda às 7")
        t = t.replaceFirst("^(?:ei |oi )?" + Cerebro.NOMES + "\\b\\s*", "");
        List<String> l = new ArrayList<>();
        if (!t.isEmpty()) l.addAll(Arrays.asList(t.split(" ")));
        return l;
    }

    private static boolean eq(List<String> t, int i, String s) { return i >= 0 && i < t.size() && t.get(i).equals(s); }

    private static boolean em(List<String> t, int i, Set<String> s) { return i >= 0 && i < t.size() && s.contains(t.get(i)); }

    private static boolean em(List<String> t, int i, String... s) { return i >= 0 && i < t.size() && Arrays.asList(s).contains(t.get(i)); }

    private static boolean livre(boolean[] u, int de, int ate) {
        for (int k = de; k < ate; k++) if (k >= u.length || u[k]) return false;
        return true;
    }

    private static void marcar(boolean[] u, int de, int ate) { for (int k = Math.max(0, de); k < ate && k < u.length; k++) u[k] = true; }

    /** {valor, quantos tokens}: "18", "sete", "vinte e três". */
    static int[] numero(List<String> t, int i) {
        if (i < 0 || i >= t.size()) return null;
        String p = t.get(i);
        if (p.matches("\\d{1,4}")) return new int[]{Integer.parseInt(p), 1};
        Integer v = NUM.get(p);
        if (v == null) return null;
        if (v >= 20 && v % 10 == 0 && i + 2 < t.size() && t.get(i + 1).equals("e")) {
            Integer u = NUM.get(t.get(i + 2));
            if (u != null && u >= 1 && u <= 9) return new int[]{v + u, 3};
        }
        return new int[]{v, 1};
    }

    static int diaDaSemana(String p) {
        for (int k = 0; k < DIAS.length; k++) if (p.equals(DIAS[k]) || p.equals(DIAS[k] + "s")) return k + 1;
        return 0;
    }

    // ================================================================== análise da frase
    static final class Hora {
        int h, m; String periodo; boolean fixa, h24; int fim;
    }

    static final class Analise {
        List<String> t; boolean[] usado;
        String op;                 // criar, listar, cancelar
        boolean alarme, acordar, timer, deNovo, todos, exigeQuando;
        Long relS, intervaloS;
        Hora hora; String periodo;
        Integer diaOffset, diaSemana, diaMes;
        Set<Integer> dias;
        String filtro;             // "alarme", "lembrete" ou null (listar/cancelar)
        String titulo = "", conector = "";
        int inicioGatilho = -1;

        boolean temQuando() { return relS != null || hora != null || intervaloS != null; }
        boolean temDia() { return diaOffset != null || diaSemana != null || diaMes != null || dias != null; }
    }

    private static final String VERBO_CRIAR = "(?:cri[ae]r?|crie|coloc[ae]r?|coloque|bot[ae]r?|bote|poe|ponha|por|marc[ae]r?|marque|agend[ae]r?|agende|"
            + "program[ae]r?|programe|defin[ae]r?|defina|faz|faca|fazer|anot[ae]r?|anote|adicion[ae]r?|adicione|salv[ae]r?|salve|seta|setar|"
            + "configur[ae]r?|configure|liga|ligar|ativa|ativar|quero|queria|preciso de|tem como|da pra|inicia|iniciar|comeca|disparar?)";
    private static final String TIPO_ALARME = "(?:alarmes?|despertador(?:es)?|timers?|temporizador(?:es)?|cronometros?)";
    private static final Pattern G_LEMBRA = Pattern.compile("\\bme (?:lembr[ae]r?|lembre|avis[ae]r?|avise|cobr[ae]r?|cobre)\\b|\\blembr[ae] me\\b");
    private static final Pattern G_NAO_ESQUECER = Pattern.compile("\\bnao (?:me )?deix[ae]r? (?:eu )?esquecer\\b");
    private static final Pattern G_CRIA_LEMBRETE = Pattern.compile("\\b" + VERBO_CRIAR + "(?: (?:um|uma|o|a|novo|nova|ai|outro|outra))* lembretes?\\b|^lembretes?\\b");
    private static final Pattern G_ACORDA = Pattern.compile("\\bme (?:acord[ae]r?|acorde|despert[ae]r?|desperte|levant[ae]r?|levante)\\b|\\b(?:acord[ae]|despert[ae]) eu\\b");
    private static final Pattern G_CRIA_ALARME = Pattern.compile("\\b" + VERBO_CRIAR + "(?: (?:um|uma|o|a|novo|nova|ai|outro|outra|meu))* " + TIPO_ALARME + "\\b"
            + "|^" + TIPO_ALARME + "\\b|\\b(?:timer|temporizador|cronometro) (?:de|pra|para|por)\\b");
    private static final Pattern G_ADIAR = Pattern.compile("^(?:adia|adiar|adie|soneca|posterga)\\b");
    private static final Pattern G_CANCELA = Pattern.compile("\\b(?:cancel\\w*|apag\\w*|remov\\w*|tir[ae]r?|tire|desmarc\\w*|exclu\\w*|delet\\w*|desativ\\w*|"
            + "deslig\\w*|esquec\\w*|limp[ae]\\w*)\\b(?: \\w+){0,4}? (lembretes?|" + TIPO_ALARME + ")\\b");
    private static final Pattern G_NAO_PRECISA = Pattern.compile("\\bnao (?:precisa(?: mais)?|quero mais|quero que|precisa mais) (?:me )?(lembr\\w*|avis\\w*|acord\\w*|despert\\w*)\\b");
    private static final Pattern G_LISTA = Pattern.compile("\\b(?:quais|qual|que|lista\\w*|mostr\\w*|le|ler|leia|fala|diz|ve|ver|veja|tenho|tem|existe|quantos|quantas|"
            + "confere|confira|repete)\\b(?: \\w+){0,4}? (lembretes?|" + TIPO_ALARME + ")\\b"
            + "|\\bo que (?:eu )?tenho (?:marcado|agendado|pra lembrar)\\b|\\b(?:a que|que) horas? (?:e|eh|ta|esta|vai tocar|toca)\\b(?: \\w+){0,2}? (?:alarme|despertador)\\b");
    /** "para de me avisar até amanhã" (é dos avisos sozinhos), "não me lembra disso": não é pedido de lembrete. */
    private static final Pattern NEGA = Pattern.compile("\\b(?:para|pare|parar|chega|deixa|deixe|pode parar) de me (?:avis|lembr|cobr|acord)\\w*"
            + "|\\bnao me (?:avis|lembr|cobr|acord)\\w*");
    private static final Pattern INFINITIVO = Pattern.compile("^(?:\\w+(?:ar|er|ir|or)|por)$");
    private static final Pattern MODO_ALARME = Pattern.compile("\\b" + TIPO_ALARME + "\\b");
    private static final Pattern MODO_LEMBRETE = Pattern.compile("\\blembretes?\\b");

    private static int indiceToken(String q, int pos) {
        int n = 0;
        for (int k = 0; k < pos && k < q.length(); k++) if (q.charAt(k) == ' ') n++;
        return n;
    }

    private static void marcarMatch(Analise a, String q, Matcher m) {
        int ini = indiceToken(q, m.start()), fim = indiceToken(q, m.end()) + 1;
        if (m.end() > 0 && m.end() <= q.length() && q.charAt(m.end() - 1) == ' ') fim--;
        marcar(a.usado, ini, fim);
    }

    /** Analisa a frase. {@code resposta}: é a resposta a "que horas?" (aceita só o número, "sete e meia"). */
    static Analise analisar(String texto, boolean resposta) {
        Analise a = new Analise();
        a.t = tokens(texto);
        a.usado = new boolean[a.t.size()];
        String q = String.join(" ", a.t);
        // ---- o pedido
        Matcher mLembra = G_LEMBRA.matcher(q), mNaoEsq = G_NAO_ESQUECER.matcher(q), mCriaL = G_CRIA_LEMBRETE.matcher(q),
                mAcorda = G_ACORDA.matcher(q), mCriaA = G_CRIA_ALARME.matcher(q), mCancela = G_CANCELA.matcher(q),
                mNaoPrecisa = G_NAO_PRECISA.matcher(q), mAdiar = G_ADIAR.matcher(q);
        int melhor = Integer.MAX_VALUE; Matcher escolhido = null; String qual = null;
        Object[][] cands = {{mNaoEsq, "lembrete"}, {mLembra, "lembra"}, {mCriaL, "lembrete"}, {mAcorda, "acorda"}, {mCriaA, "alarme"},
                {mCancela, "cancela"}, {mNaoPrecisa, "naoprecisa"}, {mAdiar, "adiar"}};
        for (Object[] c : cands) {
            Matcher m = (Matcher) c[0];
            if (m.find() && m.start() < melhor) { melhor = m.start(); escolhido = m; qual = (String) c[1]; }
        }
        if (escolhido != null) {
            a.inicioGatilho = indiceToken(q, escolhido.start());
            switch (qual) {
                case "cancela":
                    a.op = "cancelar";
                    a.filtro = escolhido.group(1).startsWith("lembrete") ? "lembrete" : "alarme";
                    marcarMatch(a, q, escolhido);
                    break;
                case "naoprecisa":
                    a.op = "cancelar";
                    a.filtro = escolhido.group(1).startsWith("acord") || escolhido.group(1).startsWith("despert") ? "alarme" : "lembrete";
                    marcarMatch(a, q, escolhido);
                    break;
                case "acorda":
                    a.op = "criar"; a.alarme = true; a.acordar = true; marcarMatch(a, q, escolhido); break;
                case "alarme":
                    a.op = "criar"; a.alarme = true;
                    a.timer = Pattern.compile("\\b(?:timers?|temporizador\\w*|cronometros?)\\b").matcher(escolhido.group()).find();
                    marcarMatch(a, q, escolhido); break;
                case "adiar":
                    a.op = "criar"; a.deNovo = true; a.exigeQuando = true; marcarMatch(a, q, escolhido); break;
                case "lembra":
                    a.op = "criar"; a.exigeQuando = true; marcarMatch(a, q, escolhido); break;
                default:
                    a.op = "criar"; marcarMatch(a, q, escolhido);
            }
        } else if (G_LISTA.matcher(q).find()) {
            a.op = "listar";
        }
        if (a.op != null && !a.op.equals("criar")) {
            boolean al = MODO_ALARME.matcher(q).find(), le = MODO_LEMBRETE.matcher(q).find();
            if (a.op.equals("listar")) a.filtro = al && !le ? "alarme" : le && !al ? "lembrete" : null;
        }
        boolean selecao = a.op != null && a.op.equals("cancelar");
        // ---- quando
        repeticao(a);
        relativo(a);
        dia(a);
        horaAbsoluta(a, selecao, resposta);
        periodoSolto(a);
        // ---- "de novo", "todos"
        for (int i = 0; i < a.t.size(); i++) {
            if (em(a.t, i, "todos", "todas", "tudo", "ambos", "ambas") || (eq(a.t, i, "os") && em(a.t, i + 1, "dois", "tres"))) a.todos = true;
            if (a.usado[i]) continue;
            if ((eq(a.t, i, "de") && eq(a.t, i + 1, "novo")) || (eq(a.t, i, "outra") && eq(a.t, i + 1, "vez"))) {
                a.deNovo = true; marcar(a.usado, i, i + 2);
            } else if (eq(a.t, i, "novamente")) { a.deNovo = true; marcar(a.usado, i, i + 1); }
            else if (em(a.t, i, "todos", "todas", "tudo", "ambos", "ambas") || (eq(a.t, i, "os") && em(a.t, i + 1, "dois", "tres"))) a.todos = true;
        }
        titulo(a);
        return a;
    }

    // ---- repetição: "todo dia", "de segunda a sexta", "toda segunda e quarta", "a cada 2 horas"
    private static void repeticao(Analise a) {
        List<String> t = a.t;
        for (int i = 0; i < t.size(); i++) {
            if (a.usado[i]) continue;
            int fim = -1;
            Set<Integer> dias = null; Long intervalo = null; String per = null;
            if (em(t, i, "todo", "toda") && em(t, i + 1, "dia", "manha", "noite", "tarde")) {
                dias = semana(1, 7); fim = i + 2; if (!eq(t, i + 1, "dia")) per = t.get(i + 1);
            } else if (em(t, i, "todos", "todas") && eq(t, i + 1, "os") && em(t, i + 2, "dias")) { dias = semana(1, 7); fim = i + 3; }
            else if (eq(t, i, "diariamente")) { dias = semana(1, 7); fim = i + 1; }
            else if (eq(t, i, "dias") && em(t, i + 1, "uteis")) { dias = semana(1, 5); fim = i + 2; }
            else if (eq(t, i, "dia") && em(t, i + 1, "util")) { dias = semana(1, 5); fim = i + 2; }
            else if (em(t, i, "dia", "dias") && eq(t, i + 1, "de") && eq(t, i + 2, "semana")) { dias = semana(1, 5); fim = i + 3; }
            else if (eq(t, i, "durante") && eq(t, i + 1, "a") && eq(t, i + 2, "semana")) { dias = semana(1, 5); fim = i + 3; }
            else if (eq(t, i, "de") && eq(t, i + 1, "segunda") && eq(t, i + 2, "a") && eq(t, i + 3, "sexta")) {
                dias = semana(1, 5); fim = i + 4; if (eq(t, fim, "feira")) fim++;
            } else if ((em(t, i, "todo", "nos") && em(t, i + 1, "fim", "fins") && eq(t, i + 2, "de") && eq(t, i + 3, "semana"))) {
                dias = semana(6, 7); fim = i + 4;
            } else if (em(t, i, "todos") && eq(t, i + 1, "os") && eq(t, i + 2, "fins") && eq(t, i + 3, "de") && eq(t, i + 4, "semana")) {
                dias = semana(6, 7); fim = i + 5;
            } else if (em(t, i, "todo", "toda", "todos", "todas")) {
                int j = i + 1;
                if (em(t, j, "as", "os")) j++;
                Set<Integer> ds = new TreeSet<>();
                while (j < t.size()) {
                    int d = diaDaSemana(t.get(j));
                    if (d == 0) break;
                    ds.add(d); j++;
                    if (em(t, j, "feira", "feiras")) j++;
                    if (em(t, j, "e") && j + 1 < t.size() && diaDaSemana(t.get(j + 1)) != 0) j++;
                    else if (em(t, j, "e") && em(t, j + 1, "toda", "todo") && j + 2 < t.size() && diaDaSemana(t.get(j + 2)) != 0) j += 2;
                    else break;
                }
                if (!ds.isEmpty()) { dias = ds; fim = j; }
            } else if (eq(t, i, "a") && eq(t, i + 1, "cada")) {
                int j = i + 2;
                if (eq(t, j, "meia") && eq(t, j + 1, "hora")) { intervalo = 1800L; fim = j + 2; }
                else {
                    int[] n = numero(t, j);
                    int qt = 1;
                    if (n != null) { qt = n[0]; j += n[1]; }
                    if (em(t, j, U_MIN)) { intervalo = qt * 60L; fim = j + 1; }
                    else if (em(t, j, U_HORA)) { intervalo = qt * 3600L; fim = j + 1; }
                }
            } else if (eq(t, i, "de") && eq(t, i + 1, "hora") && eq(t, i + 2, "em") && eq(t, i + 3, "hora")) { intervalo = 3600L; fim = i + 4; }
            else if (eq(t, i, "de")) {
                int[] n = numero(t, i + 1);
                if (n != null && eq(t, i + 1 + n[1], "em")) {
                    int[] n2 = numero(t, i + 2 + n[1]);
                    int j = i + 2 + n[1] + (n2 == null ? 0 : n2[1]);
                    if (n2 != null && n2[0] == n[0]) {
                        if (em(t, j, U_MIN)) { intervalo = n[0] * 60L; fim = j + 1; }
                        else if (em(t, j, U_HORA)) { intervalo = n[0] * 3600L; fim = j + 1; }
                    }
                }
            }
            if (fim > 0 && livre(a.usado, i, fim)) {
                if (dias != null) { a.dias = dias; if (per != null) a.periodo = per; }
                if (intervalo != null) a.intervaloS = Math.max(INTERVALO_MIN_S, intervalo);
                marcar(a.usado, i, fim);
                i = fim - 1;
            }
        }
    }

    private static Set<Integer> semana(int de, int ate) {
        Set<Integer> s = new TreeSet<>();
        for (int k = de; k <= ate; k++) s.add(k);
        return s;
    }

    // ---- "daqui a 10 minutos", "em meia hora", "daqui uma hora e meia", "timer de 5 minutos"
    private static void relativo(Analise a) {
        List<String> t = a.t;
        for (int i = 0; i < t.size(); i++) {
            if (a.usado[i]) continue;
            int j;
            if (eq(t, i, "daqui")) { j = i + 1; if (em(t, j, "a", "uns", "umas")) j++; }
            else if (eq(t, i, "dentro") && eq(t, i + 1, "de")) j = i + 2;
            else if (eq(t, i, "em")) j = i + 1;
            else if (em(t, i, "de", "por", "pra", "para") && a.alarme) j = i + 1;
            else continue;
            if (em(t, j, "uns", "umas")) j++;
            long s; int fim;
            if (eq(t, j, "meia") && eq(t, j + 1, "hora")) { s = 1800; fim = j + 2; }
            else {
                int[] n = numero(t, j);
                if (n == null || n[0] <= 0) continue;
                int k = j + n[1];
                if (em(t, k, U_MIN)) { s = n[0] * 60L; fim = k + 1; }
                else if (em(t, k, U_SEG)) { s = n[0]; fim = k + 1; }
                else if (em(t, k, U_HORA)) {
                    s = n[0] * 3600L; fim = k + 1;
                    if (eq(t, fim, "e") && eq(t, fim + 1, "meia")) { s += 1800; fim += 2; }
                    else if (eq(t, fim, "e")) {
                        int[] m = numero(t, fim + 1);
                        if (m != null && m[0] < 60 && em(t, fim + 1 + m[1], U_MIN)) { s += m[0] * 60L; fim += 2 + m[1]; }
                    }
                } else continue;
            }
            if (!livre(a.usado, i, fim)) continue;
            if (eq(t, fim, "e") && eq(t, fim + 1, "meia") && s % 3600 == 0) { s += 1800; fim += 2; }
            a.relS = s;
            marcar(a.usado, i, fim);
            return;
        }
    }

    // ---- "hoje", "amanhã", "depois de amanhã", "na sexta", "sábado", "dia 20"
    private static void dia(Analise a) {
        List<String> t = a.t;
        for (int i = 0; i < t.size(); i++) {
            if (a.usado[i]) continue;
            if (eq(t, i, "depois") && eq(t, i + 1, "de") && eq(t, i + 2, "amanha")) { a.diaOffset = 2; marcar(a.usado, i, i + 3); continue; }
            if (eq(t, i, "amanha")) {
                // "amanhã de manhã" fica o período; "de manhã" sozinho não é "amanhã"
                a.diaOffset = 1; marcar(a.usado, i, i + 1); continue;
            }
            if (eq(t, i, "hoje")) { a.diaOffset = 0; marcar(a.usado, i, i + 1); continue; }
            int artigo = em(t, i, "na", "no", "nessa", "nesse", "nesta", "neste", "essa", "esse", "esta", "este", "proxima", "proximo", "pra", "pro", "para") ? 1 : 0;
            int j = i + artigo;
            if (artigo == 1 && em(t, j, "proxima", "proximo")) j++;
            if (j < t.size() && !a.usado[j]) {
                int d = diaDaSemana(t.get(j));
                boolean feira = eq(t, j + 1, "feira");
                if (d != 0 && (artigo == 1 || feira || d >= 6)) {
                    a.diaSemana = d; marcar(a.usado, i, j + 1 + (feira ? 1 : 0)); i = j; continue;
                }
            }
            if (eq(t, i, "dia") && !a.usado[i]) {
                int[] n = numero(t, i + 1);
                if (n != null && n[0] >= 1 && n[0] <= 31 && livre(a.usado, i, i + 1 + n[1])) {
                    int ini = em(t, i - 1, "no", "pro", "pra") && !a.usado[i - 1] ? i - 1 : i;
                    a.diaMes = n[0]; marcar(a.usado, ini, i + 1 + n[1]); i += n[1];
                }
            }
        }
    }

    private static Hora lerHora(List<String> t, boolean[] u, int i, boolean exigeSufixo, boolean qualquerDepois) {
        if (i >= t.size() || u[i]) return null;
        Hora r = new Hora();
        int j;
        if (eq(t, i, "meio") && eq(t, i + 1, "dia")) { r.h = 12; r.fixa = true; j = i + 2; }
        else if (eq(t, i, "meia") && eq(t, i + 1, "noite")) { r.h = 0; r.fixa = true; j = i + 2; }
        else {
            int[] n = numero(t, i);
            if (n == null || n[0] > 24) return null;
            r.h = n[0] == 24 ? 0 : n[0];
            r.h24 = n[0] >= 13 || (t.get(i).length() == 2 && t.get(i).startsWith("0"));
            j = i + n[1];
            boolean sufixo = false;
            if (em(t, j, U_HORA)) { j++; sufixo = true; }
            if (eq(t, j, "e") && eq(t, j + 1, "meia")) { r.m = 30; j += 2; sufixo = true; }
            else if (eq(t, j, "e") && numero(t, j + 1) != null && numero(t, j + 1)[0] < 60 && !em(t, j + 1 + numero(t, j + 1)[1], U_HORA)) {
                int[] m = numero(t, j + 1);
                r.m = m[0]; j += 1 + m[1]; sufixo = true;
                if (em(t, j, U_MIN)) j++;
            } else if (j < t.size() && t.get(j).matches("\\d{2}") && Integer.parseInt(t.get(j)) < 60) {
                r.m = Integer.parseInt(t.get(j)); j++; sufixo = true;
                if (em(t, j, U_MIN)) j++;
            }
            if (exigeSufixo && !sufixo && !(em(t, j, "da", "de") && em(t, j + 1, PERIODOS))) return null;
        }
        if (eq(t, j, "em") && eq(t, j + 1, "ponto")) j += 2;
        if (em(t, j, "da", "de", "pela") && em(t, j + 1, PERIODOS)) {
            if (!r.fixa) r.periodo = t.get(j + 1);
            j += 2;
        }
        if (j < t.size() && !qualquerDepois && !SEGUE.contains(t.get(j))) return null;
        for (int k = i; k < j; k++) if (u[k]) return null;
        r.fim = j;
        return r;
    }

    // ---- "às 18h", "às sete e meia da noite", "pras 7", "ao meio-dia", "18:30", "7h"
    private static void horaAbsoluta(Analise a, boolean selecao, boolean resposta) {
        List<String> t = a.t;
        Set<String> prefixos = new HashSet<>(Arrays.asList("as", "a", "pras", "pelas", "ao", "ate"));
        if (selecao) prefixos.addAll(Arrays.asList("das", "da", "de", "do"));
        for (int i = 0; i < t.size(); i++) {
            if (a.usado[i]) continue;
            int ini = i, h;
            if (em(t, i, "pra", "para") && eq(t, i + 1, "as")) h = i + 2;
            else if (eq(t, i, "la") && eq(t, i + 1, "pelas")) h = i + 2;
            else if (em(t, i, "pra", "para") && (a.alarme || selecao)) h = i + 1;
            else if (prefixos.contains(t.get(i))) h = i + 1;
            else continue;
            if (eq(t, i, "ate")) continue;  // "até as 18h" não marca nada
            Hora r = lerHora(t, a.usado, h, false, a.op != null);
            if (r == null) continue;
            a.hora = r; marcar(a.usado, ini, r.fim);
            return;
        }
        // sem "às": "7h", "18:30", "sete horas", "meio-dia"; na resposta a "que horas?", também "sete", "sete e meia"
        for (int i = 0; i < t.size(); i++) {
            if (a.usado[i]) continue;
            Hora r = lerHora(t, a.usado, i, !(resposta && i <= 1), false);
            if (r == null) continue;
            if (!(r.fixa || r.h <= 23)) continue;
            a.hora = r; marcar(a.usado, i, r.fim);
            return;
        }
    }

    // ---- "de manhã", "à noite", "hoje à noite" sem número junto
    private static void periodoSolto(Analise a) {
        List<String> t = a.t;
        for (int i = 0; i < t.size(); i++) {
            if (a.usado[i]) continue;
            if (em(t, i, "de", "a", "pela", "da") && em(t, i + 1, PERIODOS) && livre(a.usado, i, i + 2)) {
                if (a.periodo == null) a.periodo = t.get(i + 1);
                marcar(a.usado, i, i + 2);
            }
        }
    }

    private static final Set<String> RETIRAR_COMECO = new HashSet<>(Arrays.asList("pra", "para", "pro", "sobre", "e", "a", "o", "me", "te",
            "por", "favor", "ai", "safira", "jarvis", "eu", "ta", "entao", "tipo", "pfv", "que", "de", "da", "do", "das", "dos", "um", "uma",
            "lembrete", "lembretes", "alarme", "despertador", "timer", "cronometro", "temporizador", "com", "certinho", "certo", "viu", "ok", "valeu"));
    private static final Set<String> RETIRAR_FIM = new HashSet<>(Arrays.asList("e", "de", "da", "do", "pra", "para", "pro", "por", "favor",
            "ai", "ta", "viu", "ok", "safira", "jarvis", "mim", "que", "a", "o", "certinho", "certo", "pfv", "beleza", "tambem", "isso", "ein", "hein",
            "com", "no", "na", "em", "ponto", "as", "pelas", "pras", "ao", "obrigado", "obrigada", "valeu"));
    private static final Set<String> CONECTORES = new HashSet<>(Arrays.asList("de", "da", "do", "das", "dos", "que"));

    /** O que sobrou da frase vira o título ("ligar pro fornecedor"), com os acentos e maiúsculas do original. */
    private static void titulo(Analise a) {
        if (a.op == null || !a.op.equals("criar")) return;
        List<String> t = a.t;
        List<String> resto = new ArrayList<>();
        int comeco = a.inicioGatilho >= 0 ? 0 : 0;
        for (int i = comeco; i < t.size(); i++) if (!a.usado[i]) resto.add(t.get(i));
        // "por favor" e "pra mim" no meio também saem
        String s = (" " + String.join(" ", resto) + " ").replace(" por favor ", " ").replace(" pra mim ", " ").replace(" para mim ", " ").trim();
        List<String> l = new ArrayList<>(s.isEmpty() ? Collections.emptyList() : Arrays.asList(s.split(" ")));
        String conector = "";
        while (!l.isEmpty() && RETIRAR_COMECO.contains(l.get(0))) {
            String p = l.remove(0);
            if (CONECTORES.contains(p)) conector = p;
            if (p.equals("que")) break;  // "que eu tenho dentista": o resto é a frase
        }
        while (!l.isEmpty() && RETIRAR_FIM.contains(l.get(l.size() - 1))) l.remove(l.size() - 1);
        if (l.isEmpty()) { a.titulo = ""; a.conector = ""; return; }
        a.titulo = String.join(" ", l);
        a.conector = conector;
    }

    /** Acentos e maiúsculas do jeito que foi dito: troca cada palavra normalizada pela original. */
    static String comOriginal(String titulo, String original) {
        if (titulo.isEmpty() || original == null) return titulo;
        Map<String, String> m = new HashMap<>();
        for (String w : original.trim().split("\\s+")) {
            String limpa = w.replaceAll("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$", "");
            String n = Texto.normalizar(limpa);
            if (!n.isEmpty() && !n.contains(" ") && !m.containsKey(n)) m.put(n, limpa);
        }
        StringBuilder sb = new StringBuilder();
        for (String w : titulo.split(" ")) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(m.getOrDefault(w, w));
        }
        return sb.toString();
    }

    // ================================================================== rota
    /** Pedido de lembrete ou alarme? (o roteador consulta antes das outras ações). null se não for. */
    public static Router.Rota rota(String texto) {
        Analise a = analisar(texto, false);
        if (a.op == null) return null;
        if (a.op.equals("criar") && NEGA.matcher(String.join(" ", a.t)).find()) return null;
        if (a.op.equals("criar") && a.exigeQuando && !a.temQuando() && !a.temDia()) {
            // "me lembra de ligar pro João" sem hora: só se vier verbo ("de comprar"); "me lembra o nome da música" é conversa.
            // "adia 10 minutos" sem tempo também não é daqui.
            if (!a.deNovo && a.conector.equals("de") && !a.titulo.isEmpty()
                    && INFINITIVO.matcher(a.titulo.split(" ")[0]).find() && G_LEMBRA.matcher(String.join(" ", a.t)).find()
                    && !String.join(" ", a.t).matches(".*\\bme (?:avis|cobr)\\w*.*")) {
                // segue: vai perguntar a hora
            } else return null;
        }
        Router.Rota r = new Router.Rota("acao:lembrete");
        r.parametros.put("op", a.op);
        return r;
    }

    /** Responde ao pedido (criar, listar, cancelar). */
    public static String responder(String texto, long agora) {
        Analise a = analisar(texto, false);
        if (a.op == null) return "Não entendi o lembrete.";
        a.titulo = comOriginal(a.titulo, texto);
        switch (a.op) {
            case "listar": return listar(a.filtro, agora);
            case "cancelar": return cancelar(a, agora);
            default: return criar(a, agora);
        }
    }

    /** "Fechado!", "Pronto"... a bolha mostra como feito. */
    public static boolean feito(String resposta) {
        return resposta != null && resposta.matches("(?s)^(?:Fechado|Pode deixar|Combinado|Pronto|Alarme marcado|Timer de).*");
    }

    // ================================================================== hora
    static long ms(ZonedDateTime z) { return z.toInstant().toEpochMilli(); }

    static ZonedDateTime quando(long ms) { return Instant.ofEpochMilli(ms).atZone(zona()); }

    /** Próximo horário h:m num dos dias (1 = segunda ... 7 = domingo), depois de {@code depois}. */
    static long proximoNosDias(ZonedDateTime depois, LocalTime hm, Set<Integer> dias) {
        LocalDate d = depois.toLocalDate();
        for (int k = 0; k < 9; k++) {
            LocalDate x = d.plusDays(k);
            ZonedDateTime z = x.atTime(hm).atZone(zona());
            if (dias.contains(x.getDayOfWeek().getValue()) && z.isAfter(depois)) return ms(z);
        }
        return ms(d.plusDays(1).atTime(hm).atZone(zona()));
    }

    private static int horaComPeriodo(int h, String per) {
        if (per == null) return h;
        switch (per) {
            case "tarde": case "noite": return h < 12 ? (h == 0 ? 0 : h + 12) : h == 12 && per.equals("noite") ? 0 : h;
            case "madrugada": return h == 12 ? 0 : h;
            default: return h;  // manhã
        }
    }

    /** Hora em que vai tocar (ms) ou null se faltar a hora; Long.MIN_VALUE se a data não existe ou já passou. */
    static Long resolver(Analise a, long agora) {
        ZonedDateTime now = quando(agora);
        if (a.relS != null) return agora + a.relS * 1000;
        if (a.hora == null) return a.intervaloS != null ? agora + a.intervaloS * 1000 : null;
        String per = a.hora.periodo != null ? a.hora.periodo : a.periodo;
        int h = a.hora.fixa ? a.hora.h : horaComPeriodo(a.hora.h, per);
        int m = a.hora.m;
        boolean ambigua = !a.hora.fixa && per == null && !a.hora.h24 && h >= 1 && h <= 11;
        if (ambigua && !a.alarme && h <= 5) { h += 12; ambigua = false; }  // "me lembra às 3": 15h
        boolean podeTarde = ambigua && !a.acordar;
        LocalTime hm = LocalTime.of(h, m);
        if (a.dias != null) return proximoNosDias(now, hm, a.dias);
        LocalDate hoje = now.toLocalDate();
        LocalDate d = null;
        if (a.diaOffset != null) d = hoje.plusDays(a.diaOffset);
        else if (a.diaSemana != null) {
            for (int k = 0; k < 8; k++) {
                LocalDate x = hoje.plusDays(k);
                if (x.getDayOfWeek().getValue() == a.diaSemana && x.atTime(hm).atZone(zona()).isAfter(now)) { d = x; break; }
            }
        } else if (a.diaMes != null) {
            for (int k = 0; k < 13 && d == null; k++) {
                LocalDate mes = hoje.withDayOfMonth(1).plusMonths(k);
                if (a.diaMes > mes.lengthOfMonth()) continue;
                LocalDate x = mes.withDayOfMonth(a.diaMes);
                if (x.atTime(hm).atZone(zona()).isAfter(now)) d = x;
            }
            if (d == null) return Long.MIN_VALUE;
        }
        if (d != null) {
            ZonedDateTime z = d.atTime(hm).atZone(zona());
            if (!z.isAfter(now) && podeTarde && d.equals(hoje)) {
                ZonedDateTime z2 = d.atTime(h + 12, m).atZone(zona());
                if (z2.isAfter(now)) return ms(z2);
            }
            if (!z.isAfter(now)) return d.equals(hoje) ? ms(z.plusDays(1)) : Long.MIN_VALUE;
            return ms(z);
        }
        ZonedDateTime z = hoje.atTime(hm).atZone(zona());
        if (z.isAfter(now)) return ms(z);
        if (podeTarde) {
            ZonedDateTime z2 = hoje.atTime(h + 12, m).atZone(zona());
            if (z2.isAfter(now)) return ms(z2);
        }
        return ms(hoje.plusDays(1).atTime(hm).atZone(zona()));
    }

    // ================================================================== falas
    static String horaFala(int h, int m) {
        if (h == 12 && m == 0) return "ao meio-dia";
        if (h == 0 && m == 0) return "à meia-noite";
        String hh = m == 0 ? h + "h" : String.format("%d:%02d", h, m);
        return (h == 1 ? "à " : "às ") + hh;
    }

    /** "hoje às 18h", "amanhã às 7h", "na sexta às 9h", "dia 20 às 10h". {@code de}: "de hoje", "de sexta", "do dia 20". */
    static String quandoFala(long ms, long agora, boolean de) {
        ZonedDateTime z = quando(ms), now = quando(agora);
        long dd = ChronoUnit.DAYS.between(now.toLocalDate(), z.toLocalDate());
        String dia;
        if (dd == 0) dia = de ? "de hoje" : "hoje";
        else if (dd == 1) dia = de ? "de amanhã" : "amanhã";
        else if (dd == 2) dia = de ? "de depois de amanhã" : "depois de amanhã";
        else if (dd > 2 && dd < 7) {
            int k = z.getDayOfWeek().getValue() - 1;
            dia = (de ? "de " : (k >= 5 ? "no " : "na ")) + DIAS_FALA[k];
        } else {
            dia = (de ? "do dia " : "dia ") + z.getDayOfMonth()
                    + (z.getMonthValue() != now.getMonthValue() || z.getYear() != now.getYear() ? " de " + MESES[z.getMonthValue() - 1] : "");
        }
        return dia + " " + horaFala(z.getHour(), z.getMinute());
    }

    static String repeticaoFala(JSONObject it) {
        long iv = it.optLong("intervalo_s", 0);
        if (iv > 0) {
            if (iv == 1800) return "a cada meia hora";
            if (iv % 3600 == 0) return iv == 3600 ? "a cada hora" : "a cada " + iv / 3600 + " horas";
            return iv == 60 ? "a cada minuto" : "a cada " + iv / 60 + " minutos";
        }
        JSONArray ds = it.optJSONArray("dias");
        if (ds == null || ds.length() == 0) return null;
        Set<Integer> s = new TreeSet<>();
        for (int i = 0; i < ds.length(); i++) s.add(ds.optInt(i));
        String hm = horaFala(it.optInt("h"), it.optInt("m"));
        if (s.size() == 7) return "todo dia " + hm;
        if (s.equals(semana(1, 5))) return "de segunda a sexta " + hm;
        if (s.equals(semana(6, 7))) return "no fim de semana " + hm;
        List<String> nomes = new ArrayList<>();
        for (int d : s) nomes.add(DIAS_FALA[d - 1]);
        String lista = nomes.size() == 1 ? nomes.get(0) : String.join(", ", nomes.subList(0, nomes.size() - 1)) + " e " + nomes.get(nomes.size() - 1);
        return (s.iterator().next() >= 6 ? "todo " : "toda ") + lista + " " + hm;
    }

    private static final Map<String, String> PARA_VOCE = new HashMap<>();
    static {
        String[] p = {"eu", "você", "meu", "seu", "minha", "sua", "meus", "seus", "minhas", "suas", "tenho", "tem", "preciso", "precisa",
                "vou", "vai", "estou", "está", "tô", "tá", "to", "tá", "sou", "é", "posso", "pode", "devo", "deve", "quero", "quer",
                "comigo", "com você", "mim", "você", "fiz", "fez", "marquei", "marcou", "combinei", "combinou", "prometi", "prometeu"};
        for (int i = 0; i < p.length; i += 2) PARA_VOCE.put(p[i], p[i + 1]);
    }

    /** "tenho dentista" -> "você tem dentista" na fala dela. */
    static String paraVoce(String titulo) {
        StringBuilder sb = new StringBuilder();
        for (String w : titulo.split(" ")) {
            if (sb.length() > 0) sb.append(' ');
            String r = PARA_VOCE.get(Texto.semAcento(w));
            sb.append(r != null && !w.isEmpty() ? r : w);
        }
        return sb.toString();
    }

    private static String maiuscula(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    /** " de ligar pro fornecedor", " que você tem dentista", ": comprar pão" ou "". */
    private static String complemento(JSONObject it) {
        String titulo = it.optString("titulo"), con = it.optString("conector");
        if (titulo.isEmpty()) return "";
        if (CONECTORES.contains(con)) return " " + con + " " + paraVoce(titulo);
        return ": " + paraVoce(titulo);
    }

    private static boolean repete(JSONObject it) {
        JSONArray ds = it.optJSONArray("dias");
        return it.optLong("intervalo_s", 0) > 0 || (ds != null && ds.length() > 0);
    }

    /** "alarme de amanhã às 7h", "lembrete de hoje às 18h, ligar pro fornecedor", "alarme de segunda a sexta às 6:30". */
    static String descricao(JSONObject it, long agora, boolean comTitulo) {
        String tipo = it.optBoolean("alarme") ? "alarme" : "lembrete";
        String q = repete(it) ? repeticaoFala(it) : quandoFala(it.optLong("quando"), agora, true);
        String titulo = it.optString("titulo");
        return tipo + " " + q + (comTitulo && !titulo.isEmpty() ? ", " + paraVoce(titulo) : "");
    }

    /** "Ei, Josias!" (ou "Ei!" no Jarvis original sem o nome do dono). */
    static String vocativo(String oi, String fim) {
        String d = Identidade.safira() ? DONO : Identidade.nomeDono();
        return d.isEmpty() ? oi + fim : oi + ", " + d + fim;
    }

    /** O que ela fala quando o lembrete toca. */
    public static String fraseDisparo(JSONObject it) {
        String titulo = it.optString("titulo"), con = it.optString("conector");
        String ei = vocativo("Ei", "!");
        if (titulo.isEmpty()) return ei + " Deu a hora que você me pediu pra te chamar.";
        if (con.equals("de") || con.equals("da") || con.equals("do") || con.equals("das") || con.equals("dos"))
            return ei + " Tá na hora " + con + " " + paraVoce(titulo) + ".";
        return ei + " Lembrete: " + paraVoce(titulo) + ".";
    }

    /** O que ela fala depois que ele desliga o alarme. */
    public static String fraseAlarmeDesligado(String titulo, long agora) {
        int h = quando(agora).getHour();
        String oi = h >= 4 && h < 12 ? vocativo("Bom dia", "!") : vocativo("Tá na hora", ".");
        return titulo == null || titulo.isEmpty() ? oi : oi + " Era pra " + paraVoce(titulo) + ".";
    }

    /** Título da notificação/tela do alarme: "Alarme · 07:00". */
    public static String horaCurta(long ms) {
        ZonedDateTime z = quando(ms);
        return String.format("%02d:%02d", z.getHour(), z.getMinute());
    }

    // ================================================================== criar
    private static JSONObject novoItem(JSONObject d, boolean alarme, String titulo, String conector, long quandoMs) throws JSONException {
        int id = d.optInt("proximo_id", 1);
        JSONObject it = new JSONObject().put("id", id).put("alarme", alarme).put("titulo", Texto.cortar(titulo, MAX_TITULO))
                .put("conector", conector).put("quando", quandoMs).put("criado", System.currentTimeMillis());
        d.put("proximo_id", id + 1);
        d.getJSONArray("itens").put(it);
        return it;
    }

    private static boolean agendar(JSONObject it) {
        Agenda ag = agenda;
        if (ag == null) return true;
        try { return ag.agendar(it.optInt("id"), it.optBoolean("alarme"), it.optLong("quando")); }
        catch (RuntimeException e) { return false; }
    }

    private static void desagendar(int id) {
        Agenda ag = agenda;
        if (ag != null) try { ag.cancelar(id); } catch (RuntimeException e) { /* nada */ }
    }

    private static final String[] ABERTURAS = {"Fechado!", "Pode deixar!", "Combinado!"};

    static String criar(Analise a, long agora) {
        if (a.deNovo && a.titulo.isEmpty()) {
            JSONObject u = carregar().optJSONObject("ultimo");
            if (u != null && agora - u.optLong("quando") < ULTIMO_VALE_MS) {
                a.titulo = u.optString("titulo"); a.conector = u.optString("conector");
                if (!a.alarme && !a.acordar && !a.timer && u.optBoolean("alarme") && a.relS != null) a.alarme = true;
            } else if (a.relS == null) return "De novo o quê? Não tem lembrete recente.";
        }
        Long q = resolver(a, agora);
        if (q == null) {
            synchronized (Lembretes.class) { pendente = a; pendenteTipo = "criar"; pendenteEm = agora; pendenteIds = null; }
            String diaTxt = a.diaOffset != null ? (a.diaOffset == 0 ? " hoje" : a.diaOffset == 1 ? " amanhã" : " depois de amanhã")
                    : a.diaSemana != null ? (a.diaSemana >= 6 ? " no " : " na ") + DIAS_FALA[a.diaSemana - 1]
                    : a.diaMes != null ? " no dia " + a.diaMes : "";
            if (a.acordar) return "Te acordo que horas" + diaTxt + "?";
            if (a.alarme) return "Pra que horas" + diaTxt + "?";
            JSONObject f = new JSONObject();
            try { f.put("titulo", a.titulo).put("conector", a.conector); } catch (JSONException e) { /* nada */ }
            return "Que horas" + diaTxt + " eu te lembro" + complemento(f) + "?";
        }
        if (q == Long.MIN_VALUE) return "Esse dia não deu certo. Me fala de novo o dia e a hora?";
        JSONObject it;
        boolean exato;
        synchronized (TRAVA) {
            try {
                JSONObject d = carregar();
                // o mesmo já marcado?
                for (JSONObject x : itens(d)) {
                    if (x.optBoolean("alarme") == a.alarme && Math.abs(x.optLong("quando") - q) < 60_000
                            && Texto.normalizar(x.optString("titulo")).equals(Texto.normalizar(a.titulo)))
                        return "Esse já tava marcado: " + descricao(x, agora, true) + ".";
                }
                it = novoItem(d, a.alarme, a.titulo, a.conector, q);
                if (a.dias != null) {
                    ZonedDateTime z = quando(q);
                    it.put("dias", new JSONArray(a.dias)).put("h", z.getHour()).put("m", z.getMinute());
                } else if (a.intervaloS != null) it.put("intervalo_s", a.intervaloS);
                if (a.timer) it.put("timer", true);
                salvar(d);
            } catch (JSONException e) { return "Não consegui guardar o lembrete."; }
            exato = agendar(it);
        }
        String quandoTxt;
        if (repete(it)) quandoTxt = repeticaoFala(it);
        else if (a.relS != null && a.relS < 3600) quandoTxt = "daqui a " + duracaoFala(a.relS);
        else quandoTxt = quandoFala(q, agora, false);
        String fala;
        if (a.timer) fala = "Timer de " + duracaoFala(a.relS != null ? a.relS : (q - agora) / 1000) + " valendo.";
        else if (a.acordar) fala = "Pode deixar, te acordo " + quandoTxt + ".";
        else if (a.alarme) fala = "Alarme marcado " + (a.relS != null && a.relS < 3600 ? "" : "pra ") + quandoTxt
                + (a.titulo.isEmpty() ? "" : ": " + paraVoce(a.titulo)) + ".";
        else {
            String comp = complemento(it);
            fala = ABERTURAS[it.optInt("id") % ABERTURAS.length] + " " + maiuscula(quandoTxt) + " eu te "
                    + (comp.isEmpty() ? "chamo" : "lembro" + comp) + ".";
        }
        if (!exato) fala += " Só que o Android não liberou alarme exato, então pode atrasar uns minutinhos.";
        return fala;
    }

    static String duracaoFala(long s) {
        if (s < 60) return s + " segundos";
        long min = Math.round(s / 60.0);
        if (min < 60) return min == 1 ? "1 minuto" : min + " minutos";
        long h = min / 60, r = min % 60;
        String hs = h == 1 ? "1 hora" : h + " horas";
        return r == 0 ? hs : r == 30 ? hs + " e meia" : hs + " e " + r + " minutos";
    }

    // ================================================================== listar
    static String listar(String filtro, long agora) {
        List<JSONObject> l = new ArrayList<>();
        for (JSONObject x : todos()) if (filtro == null || (filtro.equals("alarme") == x.optBoolean("alarme"))) l.add(x);
        if (l.isEmpty()) return filtro == null ? "Não tem nada marcado." : filtro.equals("alarme") ? "Não tem nenhum alarme marcado." : "Não tem nenhum lembrete marcado.";
        List<String> ps = new ArrayList<>();
        for (int i = 0; i < l.size() && i < MAX_LISTA; i++) ps.add(descricaoLista(l.get(i), agora));
        String resto = l.size() > MAX_LISTA ? "; e mais " + (l.size() - MAX_LISTA) : "";
        if (l.size() == 1) return "Só um: " + ps.get(0) + ".";
        return "Tem " + l.size() + ": " + String.join("; ", ps) + resto + ".";
    }

    private static String descricaoLista(JSONObject it, long agora) {
        String tipo = it.optBoolean("alarme") ? "alarme" : "lembrete";
        String q = repete(it) ? repeticaoFala(it) : quandoFala(it.optLong("quando"), agora, false);
        String titulo = it.optString("titulo");
        return tipo + " " + q + (titulo.isEmpty() ? "" : ", " + paraVoce(titulo));
    }

    // ================================================================== cancelar (sempre pergunta antes)
    private static final Set<String> NAO_E_PALAVRA = new HashSet<>(Arrays.asList("lembrete", "lembretes", "alarme", "alarmes", "despertador",
            "despertadores", "timer", "timers", "meu", "meus", "minha", "minhas", "esse", "essa", "aquele", "aquela", "todos", "todas", "tudo",
            "por", "favor", "pra", "para", "pro", "que", "de", "da", "do", "das", "dos", "o", "a", "os", "as", "um", "uma", "mim", "ai", "ta",
            "safira", "jarvis", "marcado", "marcados", "nao", "mais", "precisa", "quero", "me", "te", "agora", "ja"));

    /** Itens que batem com o que foi dito (hora, dia, palavras do título). */
    static List<JSONObject> combinam(Analise a, List<JSONObject> cand, long agora) {
        List<JSONObject> l = new ArrayList<>(cand);
        if (a.hora != null) {
            List<JSONObject> f = new ArrayList<>();
            String per = a.hora.periodo != null ? a.hora.periodo : a.periodo;
            int h = a.hora.fixa ? a.hora.h : horaComPeriodo(a.hora.h, per);
            boolean amb = !a.hora.fixa && per == null && !a.hora.h24 && h >= 1 && h <= 11;
            for (JSONObject x : l) {
                ZonedDateTime z = quando(x.optLong("quando"));
                if (z.getMinute() == a.hora.m && (z.getHour() == h || (amb && z.getHour() == h + 12))) f.add(x);
            }
            l = f;
        }
        if (a.diaOffset != null || a.diaSemana != null) {
            List<JSONObject> f = new ArrayList<>();
            LocalDate hoje = quando(agora).toLocalDate();
            for (JSONObject x : l) {
                LocalDate d = quando(x.optLong("quando")).toLocalDate();
                if ((a.diaOffset != null && d.equals(hoje.plusDays(a.diaOffset))) || (a.diaSemana != null && d.getDayOfWeek() == DayOfWeek.of(a.diaSemana))) f.add(x);
            }
            l = f;
        }
        List<String> palavras = new ArrayList<>();
        for (int i = 0; i < a.t.size(); i++) {
            String p = a.t.get(i);
            if (!a.usado[i] && p.length() >= 3 && !NAO_E_PALAVRA.contains(p) && !p.matches("\\d+")) palavras.add(p);
        }
        if (!palavras.isEmpty()) {
            int melhor = 0; List<JSONObject> f = new ArrayList<>();
            for (JSONObject x : l) {
                Set<String> ws = new HashSet<>(Arrays.asList(Texto.normalizar(x.optString("titulo")).split(" ")));
                int n = 0;
                for (String p : palavras) for (String w : ws) if (w.length() >= 3 && (w.equals(p) || (p.length() >= 4 && (w.startsWith(p) || p.startsWith(w) && w.length() >= 4)))) { n++; break; }
                if (n > melhor) { melhor = n; f.clear(); }
                if (n == melhor && n > 0) f.add(x);
            }
            if (melhor > 0 || a.hora == null) l = f;
        }
        return l;
    }

    private static String cancelar(Analise a, long agora) {
        List<JSONObject> cand = new ArrayList<>();
        for (JSONObject x : todos()) if (a.filtro == null || a.filtro.equals("alarme") == x.optBoolean("alarme")) cand.add(x);
        String nome = a.filtro == null ? "lembrete nem alarme" : a.filtro;
        if (cand.isEmpty()) return "Não tem nenhum " + nome + " marcado pra apagar.";
        boolean temFiltro = a.hora != null || a.diaOffset != null || a.diaSemana != null || temPalavra(a);
        List<JSONObject> l = a.todos && !temFiltro ? cand : temFiltro ? combinam(a, cand, agora) : cand;
        if (l.isEmpty()) return "Não achei esse " + nome + ". " + listar(a.filtro, agora);
        if (l.size() == 1 || a.todos) return perguntarApagar(l, agora);
        // vários: pergunta qual (a escolha já é a confirmação)
        synchronized (Lembretes.class) { pendente = a; pendenteTipo = "escolher"; pendenteEm = agora; pendenteIds = ids(l); }
        String plural = a.filtro == null ? "marcados" : a.filtro.equals("alarme") ? "alarmes" : "lembretes";
        if (l.size() > MAX_LISTA) return "Tem " + l.size() + " " + plural + ". Me fala o horário ou do que é, que eu apago.";
        String[] ord = {"o primeiro", "o segundo", "o terceiro", "o quarto", "o quinto"};
        List<String> ps = new ArrayList<>();
        for (int i = 0; i < l.size(); i++) ps.add(ord[i] + ", " + descricao(l.get(i), agora, true));
        return "Tem " + l.size() + " " + plural + ": " + String.join("; ", ps) + ". Qual eu apago?";
    }

    private static boolean temPalavra(Analise a) {
        for (int i = 0; i < a.t.size(); i++) {
            String p = a.t.get(i);
            if (!a.usado[i] && p.length() >= 3 && !NAO_E_PALAVRA.contains(p) && !p.matches("\\d+")) return true;
        }
        return false;
    }

    private static Set<Integer> ids(List<JSONObject> l) {
        Set<Integer> s = new java.util.LinkedHashSet<>();
        for (JSONObject x : l) s.add(x.optInt("id"));
        return s;
    }

    private static String perguntarApagar(List<JSONObject> l, long agora) {
        synchronized (Lembretes.class) { pendente = null; pendenteTipo = "apagar"; pendenteEm = agora; pendenteIds = ids(l); }
        if (l.size() == 1) return "Apago o " + descricao(l.get(0), agora, true) + "? Fala sim ou não.";
        boolean al = true, le = true;
        for (JSONObject x : l) { if (x.optBoolean("alarme")) le = false; else al = false; }
        return "Apago " + (al ? "os " + l.size() + " alarmes" : le ? "os " + l.size() + " lembretes" : "todos os " + l.size()) + "? Fala sim ou não.";
    }

    /** Apaga de verdade (depois do "sim" ou da escolha). */
    private static String apagar(Set<Integer> ids, long agora) {
        List<JSONObject> apagados = new ArrayList<>();
        synchronized (TRAVA) {
            JSONObject d = carregar();
            for (JSONObject x : itens(d)) if (ids.contains(x.optInt("id"))) apagados.add(x);
            if (apagados.isEmpty()) return "Esse já não tava mais marcado.";
            remover(d, ids);
            salvar(d);
        }
        for (JSONObject x : apagados) desagendar(x.optInt("id"));
        if (apagados.size() == 1) return "Pronto, apaguei o " + descricao(apagados.get(0), agora, false) + ".";
        return "Pronto, apaguei os " + apagados.size() + ".";
    }

    // ================================================================== perguntas pendentes ("que horas?", "apago?", "qual?")
    private static Analise pendente;
    private static String pendenteTipo;
    private static long pendenteEm;
    private static Set<Integer> pendenteIds;

    static final Pattern SIM = Pattern.compile("^(?:sim|s|pode|pode sim|pode apagar|apaga|apague|apaga sim|isso|isso mesmo|confirma|confirmo|claro|com certeza|"
            + "aham|uhum|exato|manda ver|pode ser|bora|ok|okay|certo|ta bom|ta|beleza|quero|positivo)\\b");
    static final Pattern NAO = Pattern.compile("^(?:nao|n|deixa|deixa quieto|deixa pra la|melhor nao|esquece|cancela|para|nada|negativo|nem|nenhum|nenhuma|"
            + "nao precisa|mudei de ideia)\\b");

    private static synchronized void limparPendente() { pendente = null; pendenteTipo = null; pendenteIds = null; }

    /** Há "que horas?" esperando e a fala responde (com hora ou com "não")? O cérebro deixa passar mesmo bloqueado. */
    public static synchronized boolean respondeHora(String texto, long agora) {
        if (!"criar".equals(pendenteTipo) || agora - pendenteEm > PENDENTE_MS) return false;
        String q = String.join(" ", tokens(texto));
        if (NAO.matcher(q).find()) return true;
        Analise r = analisar(texto, true);
        return r.op == null && r.temQuando();
    }

    /** Resposta a uma pergunta dela (hora, sim/não, qual). null se não houver pergunta ou se a fala for outra coisa. */
    public static String atenderPendente(String texto, long agora) {
        String tipo; Analise a; Set<Integer> ids;
        synchronized (Lembretes.class) {
            if (pendenteTipo == null) return null;
            if (agora - pendenteEm > PENDENTE_MS) { limparPendente(); return null; }
            tipo = pendenteTipo; a = pendente; ids = pendenteIds;
            limparPendente();
        }
        String q = String.join(" ", tokens(texto));
        switch (tipo) {
            case "apagar":
                if (NAO.matcher(q).find()) return "Beleza, deixei como estava.";
                if (SIM.matcher(q).find()) return apagar(ids, agora);
                return null;
            case "escolher": {
                if (NAO.matcher(q).find()) return "Beleza, não apaguei nada.";
                List<JSONObject> cand = new ArrayList<>();
                for (JSONObject x : todos()) if (ids.contains(x.optInt("id"))) cand.add(x);
                List<JSONObject> l = escolher(q, texto, cand, agora);
                if (l == null || l.isEmpty()) return null;
                return apagar(ids(l), agora);
            }
            default: {  // criar: faltava a hora
                if (NAO.matcher(q).find()) return "Tá bom, deixei pra lá.";
                Analise r = analisar(texto, true);
                if (r.op != null || !r.temQuando()) return null;
                if (r.relS != null) a.relS = r.relS;
                if (r.hora != null) a.hora = r.hora;
                if (r.periodo != null) a.periodo = r.periodo;
                if (r.diaOffset != null) { a.diaOffset = r.diaOffset; a.diaSemana = null; a.diaMes = null; }
                if (r.diaSemana != null) { a.diaSemana = r.diaSemana; a.diaOffset = null; a.diaMes = null; }
                if (r.diaMes != null) { a.diaMes = r.diaMes; a.diaOffset = null; a.diaSemana = null; }
                if (r.dias != null) a.dias = r.dias;
                if (r.intervaloS != null) a.intervaloS = r.intervaloS;
                return criar(a, agora);
            }
        }
    }

    /** "o primeiro", "o das 7", "o do fornecedor", "os dois". */
    private static List<JSONObject> escolher(String q, String texto, List<JSONObject> cand, long agora) {
        if (q.matches(".*\\b(?:todos|todas|tudo|ambos|ambas|os dois|as duas|os tres|as tres)\\b.*")) return cand;
        Analise a = analisar(texto, false);
        a.op = "cancelar";
        // hora com "das"/"de" e ordinais
        Analise sel = analisarSelecao(texto);
        if (sel.hora != null || sel.diaOffset != null || sel.diaSemana != null || temPalavra(sel)) {
            List<JSONObject> l = combinam(sel, cand, agora);
            if (!l.isEmpty()) return l;
        }
        String[][] ord = {{"primeiro", "primeira", "1", "um", "uma"}, {"segundo", "segunda", "2", "dois", "duas"}, {"terceiro", "terceira", "3", "tres"},
                {"quarto", "quarta", "4", "quatro"}, {"quinto", "quinta", "5", "cinco"}};
        List<String> t = tokens(texto);
        for (String p : t) {
            if (p.equals("ultimo") || p.equals("ultima")) return Collections.singletonList(cand.get(cand.size() - 1));
            for (int k = 0; k < ord.length && k < cand.size(); k++) if (Arrays.asList(ord[k]).contains(p)) return Collections.singletonList(cand.get(k));
        }
        return null;
    }

    private static Analise analisarSelecao(String texto) {
        Analise a = new Analise();
        a.t = tokens(texto);
        a.usado = new boolean[a.t.size()];
        a.op = "cancelar";
        dia(a);
        horaAbsoluta(a, true, false);
        periodoSolto(a);
        return a;
    }

    // ================================================================== disparo, soneca e religar
    /** Chegou a hora do item: tira da lista (ou passa para a próxima vez, se repete) e devolve a cópia para tocar/falar. */
    public static JSONObject disparar(int id, long agora) {
        JSONObject copia;
        synchronized (TRAVA) {
            JSONObject d = carregar();
            JSONObject it = achar(d, id);
            if (it == null) return null;
            try {
                copia = new JSONObject(it.toString());
                if (repete(it)) {
                    it.put("quando", proximaVez(it, Math.max(agora, it.optLong("quando"))));
                    agendar(it);
                } else remover(d, Collections.singleton(id));
                d.put("ultimo", new JSONObject().put("titulo", it.optString("titulo")).put("conector", it.optString("conector"))
                        .put("alarme", it.optBoolean("alarme")).put("quando", agora));
                salvar(d);
            } catch (JSONException e) { return null; }
        }
        return copia;
    }

    static long proximaVez(JSONObject it, long depoisDe) {
        long iv = it.optLong("intervalo_s", 0);
        if (iv > 0) {
            long q = it.optLong("quando");
            while (q <= depoisDe) q += iv * 1000;
            return q;
        }
        JSONArray ds = it.optJSONArray("dias");
        Set<Integer> s = new TreeSet<>();
        for (int i = 0; ds != null && i < ds.length(); i++) s.add(ds.optInt(i));
        return proximoNosDias(quando(depoisDe), LocalTime.of(it.optInt("h"), it.optInt("m")), s);
    }

    /** Soneca do alarme ou "mais 10 minutos" no lembrete: um novo, só uma vez. */
    public static JSONObject adiar(boolean alarme, String titulo, String conector, int minutos, long agora) {
        JSONObject it;
        synchronized (TRAVA) {
            try {
                JSONObject d = carregar();
                it = novoItem(d, alarme, titulo == null ? "" : titulo, conector == null ? "" : conector, agora + minutos * 60_000L);
                salvar(d);
            } catch (JSONException e) { return null; }
        }
        agendar(it);
        return it;
    }

    /** Depois de reiniciar o celular, atualizar o app ou ligar o serviço: marca tudo de novo no Android. Devolve os que
     *  passaram da hora com o celular desligado (para avisar), já tirados da lista ou passados para a próxima vez. */
    public static List<JSONObject> reagendar(long agora) {
        List<JSONObject> atrasados = new ArrayList<>();
        List<JSONObject> marcar = new ArrayList<>();
        synchronized (TRAVA) {
            JSONObject d = carregar();
            Set<Integer> sair = new HashSet<>();
            boolean mudou = false;
            for (JSONObject it : itens(d)) {
                long q = it.optLong("quando");
                if (q > agora - 60_000) { marcar.add(it); continue; }  // acabou de dar a hora: o AlarmManager entrega já
                try {
                    if (agora - q < ATRASO_AVISA_MS) atrasados.add(new JSONObject(it.toString()));
                    if (repete(it)) { it.put("quando", proximaVez(it, agora)); marcar.add(it); }
                    else sair.add(it.optInt("id"));
                    mudou = true;
                } catch (JSONException e) { /* nada */ }
            }
            if (!sair.isEmpty()) remover(d, sair);
            if (mudou) salvar(d);
        }
        for (JSONObject it : marcar) agendar(it);
        return atrasados;
    }

    /** Para os testes. */
    static void limparTudo() { synchronized (TRAVA) { salvar(vazio()); } limparPendente(); }
}
