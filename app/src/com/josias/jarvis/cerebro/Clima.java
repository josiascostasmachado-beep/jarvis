package com.josias.jarvis.cerebro;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Previsão do tempo pela Open-Meteo (sem chave). Porta de core/clima.py. */
public final class Clima {
    private Clima() { }

    static final String GEOCODING = "https://geocoding-api.open-meteo.com/v1/search";
    static final String PREVISAO = "https://api.open-meteo.com/v1/forecast";
    static final int TIMEOUT_MS = 6000;
    static final long CACHE_MS = 15 * 60 * 1000L;

    static final String CIDADE_PADRAO = "Içara";
    static final double LAT_PADRAO = -28.71333, LON_PADRAO = -49.3;

    static final String SEM_CONEXAO = "Não consegui ver a previsão agora, estou sem conexão.";
    static final String FORA_DO_ALCANCE = "Só consigo ver a previsão de hoje até os próximos sete dias, um dia de cada vez.";

    private static final String MOMENTO = "(?:hoje|agora|amanha|depois de amanha|la fora|em|no|na|pro|pra|para|"
            + "segunda|terca|quarta|quinta|sexta|sabado|domingo|nesse|neste|nessa|nesta|esse|essa)";

    private static final Pattern NAO_CLIMA = Pattern.compile(
            "\\bquanto tempo\\b|\\btempo todo\\b"
            + "|\\b(?:musica|faixa|video|serie|episodio|filme|playlist)\\b"
            + "|\\b(?:o que e|o que significa|explique|me explica|por que|como funciona)\\b"
            + "|\\bclima (?:organizacional|politico|economico|tenso|de (?:festa|natal|trabalho|tensao|romance))\\b"
            + "|\\bprevisao (?:\\w+ ){0,2}?(?:entrega|chegada|pedido|pagamento|vendas?|termino|lancamento|estreia|orcamento|gastos?)\\b"
            + "|\\btemperatura (?:\\w+ ){0,2}?(?:forno|corpo|corporal|agua|febre|cpu|processador|celular|bateria|geladeira|freezer|ideal)\\b"
            + "|\\b(?:assar|cozinhar|fritar|febre)\\b"
            + "|\\bcom (?:muito |muita )?(?:frio|calor|febre)\\b");

    private static final Pattern CLIMA = Pattern.compile(
            "\\bprevisao do (?:tempo|clima)\\b"
            + "|\\bprevisao\\b(?= " + MOMENTO + "\\b|$)"
            + "|\\bclima\\b"
            + "|\\bchov(?:e|er|endo|eu|a|era)\\b|\\bchuvas?\\b|\\bchuvisc|\\bchuvos"
            + "|\\btemperatura\\b"
            + "|\\bcomo (?:e que )?(?:ta|esta|vai estar|vai ficar|fica|estara|anda|vai ser) (?:o )?tempo\\b"
            + "|\\b(?:como|qual|ver|saber|diz|fala)\\b (?:\\w+ ){0,3}?o tempo " + MOMENTO + "\\b"
            + "|^(?:e )?(?:o )?tempo " + MOMENTO + "\\b"
            + "|\\b(?:vai fazer|vai estar|ta|esta|tem) (?:um )?(?:tempo (?:bom|ruim|feio)|sol)\\b"
            + "|\\b(?:ta|esta|estara|vai estar|vai fazer|vai ficar|vai ser|faz|fazendo|fara) (?:\\w+ ){0,2}?(?:frio|calor)\\b"
            + "|\\b(?:frio|calor) " + MOMENTO + "\\b"
            + "|^(?:ta|esta|vai ficar) (?:muito )?quente\\b"
            + "|\\bweather\\b|\\bforecast\\b|\\b(?:will it|is it going to|is it) (?:rain|raining|cold|hot)\\b");

    private static final Pattern VOCABULARIO = Pattern.compile(
            "\\b(?:tempo|clima|previsao|temperatura|frio|calor|quente|sol|nublado|vento|ventando|garoa|"
            + "casaco|agasalho|molhar|weather|rain|umbrella)\\b|chov|chuv");

    /** Regra fixa do router. q: texto já normalizado. */
    public static boolean ehPergunta(String q) {
        return CLIMA.matcher(q).find() && !NAO_CLIMA.matcher(q).find();
    }

    /** O classificador disse "clima": só vale se a frase falar disso. */
    public static boolean plausivel(String texto) {
        String q = Texto.normalizar(texto);
        return VOCABULARIO.matcher(q).find() && !NAO_CLIMA.matcher(q).find();
    }

    // ---- quando ----
    private static final Map<String, Integer> DIAS = new LinkedHashMap<>();
    static {
        String[] pt = {"segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo"};
        String[] en = {"monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"};
        for (int i = 0; i < 7; i++) { DIAS.put(pt[i], i); }
        for (int i = 0; i < 7; i++) { DIAS.put(en[i], i); }
    }
    private static final String[] NOMES_DIAS = {"segunda", "terça", "quarta", "quinta", "sexta", "sábado", "domingo"};
    private static final Pattern NAO_ATENDIDO = Pattern.compile(
            "\\b(?:ontem|anteontem|fim de semana|final de semana|semana que vem|proxima semana|"
            + "mes que vem|daqui|dia \\d+|yesterday|weekend|next week)\\b");

    /** "agora", "hoje", "amanha", "depois_de_amanha", um dia ("sabado"), "fora" (não atendido) ou "". */
    public static String extrairQuando(String q) {
        if (NAO_ATENDIDO.matcher(q).find()) return "fora";
        if (Pattern.compile("\\bdepois de amanha\\b|\\bday after tomorrow\\b").matcher(q).find()) return "depois_de_amanha";
        if (Pattern.compile("\\bamanha\\b|\\btomorrow\\b").matcher(q).find()) return "amanha";
        for (String dia : DIAS.keySet()) if (Pattern.compile("\\b" + dia + "\\b").matcher(q).find()) return dia;
        if (Pattern.compile("\\bagora\\b|\\bneste momento\\b|\\bnesse momento\\b|\\bright now\\b|\\bnow\\b").matcher(q).find()) return "agora";
        if (Pattern.compile("\\bhoje\\b|\\btoday\\b|\\btonight\\b").matcher(q).find()) return "hoje";
        return "";
    }

    private static String periodo(String q) {
        String[][] ps = {
                {"de madrugada", "\\bmadrugada\\b"},
                {"de manhã", "\\b(?:de|pela|a) manha\\b|\\bmorning\\b"},
                {"à tarde", "\\b(?:a|de|na|pela) tarde\\b|\\bafternoon\\b"},
                {"à noite", "\\b(?:a|de|na|pela|esta|essa) noite\\b|\\btonight\\b|\\bevening\\b"}};
        for (String[] p : ps) if (Pattern.compile(p[1]).matcher(q).find()) return p[0];
        return "";
    }

    private static String graus(int n) { return Math.abs(n) == 1 ? n + " grau" : n + " graus"; }

    private static int indice(String quando, LocalDate hoje, String q) {
        if (quando.equals("amanha")) return 1;
        if (quando.equals("depois_de_amanha")) return 2;
        if (DIAS.containsKey(quando)) {
            int falta = Math.floorMod(DIAS.get(quando) - (hoje.getDayOfWeek().getValue() - 1), 7);
            if (falta == 0 && Pattern.compile("\\bque vem\\b|\\bproxim[oa]\\b|\\bnext\\b").matcher(q).find()) return 7;
            return falta;
        }
        return 0;
    }

    // ---- cidade ----
    private static final Set<String> FIM_CIDADE = new HashSet<>(Arrays.asList(
            "hoje", "agora", "amanha", "depois", "ontem", "segunda", "terca", "quarta", "quinta", "sexta",
            "sabado", "domingo", "feira", "fim", "final", "semana", "dia", "daqui", "que", "vem", "vai", "ta",
            "esta", "estara", "sera", "tem", "como", "qual", "chove", "chover", "chovendo", "faz", "fazer",
            "fica", "ficar", "por", "favor", "ai", "hein", "ne", "e", "ou", "mais", "tarde", "noite", "manha",
            "madrugada", "frio", "calor", "chuva", "quente", "today", "tomorrow", "now", "right", "tonight",
            "please", "next", "this", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"));
    private static final Set<String> NAO_CIDADE = new HashSet<>(FIM_CIDADE);
    static {
        NAO_CIDADE.addAll(Arrays.asList("o", "a", "os", "as", "um", "uma", "de", "do", "da", "tempo", "clima",
                "previsao", "temperatura", "casa", "rua", "geral", "momento", "hora", "proximo", "proxima", "esse",
                "essa", "este", "esta", "nesse", "neste", "nessa", "nesta", "mim", "gente", "nos", "trabalho",
                "praia", "cidade", "aqui", "the", "morning", "afternoon", "evening", "night", "week", "day"));
    }
    private static final Map<String, String> UFS = new HashMap<>();
    static {
        String[] u = {"ac", "Acre", "al", "Alagoas", "ap", "Amapá", "am", "Amazonas", "ba", "Bahia", "ce", "Ceará",
                "df", "Distrito Federal", "es", "Espírito Santo", "go", "Goiás", "ma", "Maranhão", "mt", "Mato Grosso",
                "ms", "Mato Grosso do Sul", "mg", "Minas Gerais", "pa", "Pará", "pb", "Paraíba", "pr", "Paraná",
                "pe", "Pernambuco", "pi", "Piauí", "rj", "Rio de Janeiro", "rn", "Rio Grande do Norte",
                "rs", "Rio Grande do Sul", "ro", "Rondônia", "rr", "Roraima", "sc", "Santa Catarina",
                "sp", "São Paulo", "se", "Sergipe", "to", "Tocantins"};
        for (int i = 0; i < u.length; i += 2) UFS.put(u[i], u[i + 1]);
    }
    private static final Pattern PREPOSICAO = Pattern.compile(
            "\\b(?:em|in|no|na|pro|pra|para|(?:previsao|clima|temperatura) (?:de|do|da)|tempo (?:de|do|da))\\b"
            + "(?: (?:a |o )?cidade de)?");
    private static final Pattern PALAVRA = Pattern.compile("[\\p{L}\\p{N}_]+");

    /** Cidade citada na frase ("em Florianópolis"), com os acentos originais; "" se não citou. */
    public static String extrairCidade(String texto) {
        List<String> palavras = new ArrayList<>(), normais = new ArrayList<>();
        Matcher w = PALAVRA.matcher(texto);
        while (w.find()) { palavras.add(w.group()); normais.add(Texto.normalizar(w.group())); }
        String q = String.join(" ", normais);
        Matcher m = PREPOSICAO.matcher(q);
        while (m.find()) {
            String antes = q.substring(0, m.end()).trim();
            int i = antes.isEmpty() ? 0 : antes.split(" ").length;
            if (i >= normais.size() || NAO_CIDADE.contains(normais.get(i))) continue;
            int j = i;
            while (j < normais.size() && j - i < 6 && !FIM_CIDADE.contains(normais.get(j))) j++;
            return String.join(" ", palavras.subList(i, j));
        }
        return "";
    }

    // ---- API ----
    private static final class Previsao { long quando; String nome; JSONObject dados; }
    private static final Map<String, Previsao> CACHE = new HashMap<>();

    private static JSONObject baixar(String url, String... par) throws IOException, JSONException {
        StringBuilder q = new StringBuilder();
        for (int i = 0; i < par.length; i += 2) {
            if (i > 0) q.append('&');
            q.append(URLEncoder.encode(par[i], "UTF-8")).append('=').append(URLEncoder.encode(par[i + 1], "UTF-8"));
        }
        HttpURLConnection c = (HttpURLConnection) new URL(url + "?" + q).openConnection();
        c.setConnectTimeout(TIMEOUT_MS); c.setReadTimeout(TIMEOUT_MS);
        try {
            if (c.getResponseCode() / 100 != 2) throw new IOException("HTTP " + c.getResponseCode());
            return new JSONObject(new String(Armazem.lerTudo(c.getInputStream()), "UTF-8"));
        } finally { c.disconnect(); }
    }

    /** {nome, lat, lon} ou null se a cidade não existe. */
    static JSONObject geocodificar(String cidade) throws IOException, JSONException {
        String estado = null;
        String[] partes = cidade.split(" ");
        if (partes.length > 1 && UFS.containsKey(partes[partes.length - 1].toLowerCase())) {
            estado = UFS.get(partes[partes.length - 1].toLowerCase());
            cidade = String.join(" ", Arrays.copyOf(partes, partes.length - 1));
        }
        JSONArray res = baixar(GEOCODING, "name", cidade, "count", "10", "language", "pt").optJSONArray("results");
        List<JSONObject> achados = new ArrayList<>();
        if (res != null) for (int i = 0; i < res.length(); i++) {
            JSONObject r = res.getJSONObject(i);
            if (estado == null || estado.equals(r.optString("admin1"))) achados.add(r);
        }
        if (achados.isEmpty()) return null;
        String nome = Texto.semAcento(cidade);
        JSONObject escolhido = achados.get(0);
        for (JSONObject r : achados) {  // cidade brasileira de mesmo nome vence, desde que não seja povoado
            if ("BR".equals(r.optString("country_code")) && Texto.semAcento(r.getString("name")).equals(nome)
                    && r.optInt("population", 0) >= 5000) { escolhido = r; break; }
        }
        return new JSONObject().put("nome", escolhido.getString("name")).put("lat", escolhido.getDouble("latitude"))
                .put("lon", escolhido.getDouble("longitude"));
    }

    /** (nome, dados) da cidade ("" = padrão), com cache de 15 minutos. null = cidade não achada. */
    private static Previsao obter(String cidade) throws IOException, JSONException {
        String chave = Texto.normalizar(cidade.isEmpty() ? CIDADE_PADRAO : cidade) + "|" + LocalDate.now();
        synchronized (CACHE) {
            Previsao g = CACHE.get(chave);
            if (g != null && System.currentTimeMillis() - g.quando < CACHE_MS) return g;
        }
        String nome = CIDADE_PADRAO;
        double lat = LAT_PADRAO, lon = LON_PADRAO;
        if (!cidade.isEmpty()) {
            JSONObject local = geocodificar(cidade);
            if (local == null) return null;
            nome = local.getString("nome"); lat = local.getDouble("lat"); lon = local.getDouble("lon");
        }
        Previsao p = new Previsao();
        p.nome = nome;
        p.dados = baixar(PREVISAO, "latitude", String.valueOf(lat), "longitude", String.valueOf(lon),
                "timezone", "auto", "forecast_days", "8",
                "current", "temperature_2m,apparent_temperature,precipitation,weather_code",
                "hourly", "precipitation_probability",
                "daily", "temperature_2m_max,temperature_2m_min,precipitation_probability_max,weather_code");
        p.quando = System.currentTimeMillis();
        synchronized (CACHE) { CACHE.put(chave, p); }
        return p;
    }

    // ---- resposta ----
    private static final Object[][] PERIODOS = {{"de madrugada", 0, 6}, {"de manhã", 6, 12}, {"à tarde", 12, 18}, {"à noite", 18, 24}};

    private static String ceu(int codigo) {
        if (codigo == 0) return "céu limpo";
        if (codigo == 1 || codigo == 2) return "sol entre nuvens";
        if (codigo == 3) return "céu nublado";
        if (codigo == 45 || codigo == 48) return "neblina";
        if (codigo >= 51 && codigo <= 57) return "garoa";
        if ((codigo >= 61 && codigo <= 67) || (codigo >= 80 && codigo <= 82)) return "chuva";
        if ((codigo >= 71 && codigo <= 77) || codigo == 85 || codigo == 86) return "neve";
        if (codigo >= 95) return "temporal";
        return "";
    }

    private static final class Chuva { Integer chance; String periodo; }

    /** Chance (%) e período mais provável do dia i; hoje conta só as horas que faltam. */
    private static Chuva chuvaDoDia(JSONObject dados, int i, String pedido) throws JSONException {
        String dia = dados.getJSONObject("daily").getJSONArray("time").getString(i);
        String desde = i == 0 ? dados.getJSONObject("current").getString("time").substring(0, 13) : dia;
        JSONObject h = dados.getJSONObject("hourly");
        JSONArray tempos = h.getJSONArray("time"), probs = h.getJSONArray("precipitation_probability");
        List<int[]> horas = new ArrayList<>();
        for (int k = 0; k < tempos.length(); k++) {
            String t = tempos.getString(k);
            if (t.startsWith(dia) && t.substring(0, 13).compareTo(desde) >= 0 && !probs.isNull(k))
                horas.add(new int[]{Integer.parseInt(t.substring(11, 13)), (int) Math.round(probs.getDouble(k))});
        }
        Chuva r = new Chuva();
        if (!pedido.isEmpty()) {
            int de = 0, ate = 24;
            for (Object[] p : PERIODOS) if (p[0].equals(pedido)) { de = (Integer) p[1]; ate = (Integer) p[2]; }
            Integer max = null;
            for (int[] x : horas) if (x[0] >= de && x[0] < ate && (max == null || x[1] > max)) max = x[1];
            r.chance = max; r.periodo = pedido;
            return r;
        }
        double chance;
        if (i == 0 && !horas.isEmpty()) {
            chance = 0;
            for (int[] x : horas) chance = Math.max(chance, x[1]);
        } else {
            JSONArray pm = dados.getJSONObject("daily").getJSONArray("precipitation_probability_max");
            if (pm.isNull(i)) throw new JSONException("sem chance de chuva na resposta");
            chance = pm.getDouble(i);
        }
        r.chance = (int) Math.round(chance);
        if (horas.isEmpty()) { r.periodo = ""; return r; }
        int[] pico = horas.get(0);
        for (int[] x : horas) if (x[1] > pico[1]) pico = x;
        r.periodo = "";
        for (Object[] p : PERIODOS) if (pico[0] >= (Integer) p[1] && pico[0] < (Integer) p[2]) { r.periodo = (String) p[0]; break; }
        return r;
    }

    private static String rotulo(int i, String dia) {
        if (i < 3) return new String[]{"Hoje", "Amanhã", "Depois de amanhã"}[i];
        DayOfWeek d = LocalDate.parse(dia).getDayOfWeek();
        int semana = d.getValue() - 1;
        return (semana >= 5 ? "No " : "Na ") + NOMES_DIAS[semana];
    }

    private static String assunto(String q) {
        if (Pattern.compile("\\bchov|\\bchuv|\\bguarda chuva\\b|\\bmolhar\\b|\\brain|\\bumbrella\\b").matcher(q).find()) return "chuva";
        if (Pattern.compile("\\bfrio\\b|\\bcasaco\\b|\\bagasalho\\b|\\bcold\\b").matcher(q).find()) return "frio";
        if (Pattern.compile("\\bcalor\\b|\\bquente\\b|\\bhot\\b").matcher(q).find()) return "calor";
        if (Pattern.compile("\\btemperatura\\b|\\bgraus\\b|\\btemperature\\b").matcher(q).find()) return "temperatura";
        return "geral";
    }

    static String montar(JSONObject dados, String cidade, String quando, String q) throws JSONException {
        String assunto = assunto(q);
        JSONObject atual = dados.getJSONObject("current"), diario = dados.getJSONObject("daily");
        LocalDate hoje = LocalDate.parse(diario.getJSONArray("time").getString(0));
        int i = indice(quando, hoje, q);
        String pedido = periodo(q);
        if (!pedido.isEmpty() && (quando.isEmpty() || quando.equals("agora"))) quando = "hoje";

        if (quando.isEmpty() && (Pattern.compile("\\b(?:ta|esta|fazendo|faz|is it)\\b").matcher(q).find() || assunto.equals("temperatura"))) {
            if (!Pattern.compile("\\bvai\\b|\\bwill\\b|\\bgoing to\\b").matcher(q).find()) quando = "agora";
        }

        if (quando.equals("agora")) {
            int g = (int) Math.round(atual.getDouble("temperature_2m"));
            int sensacao = (int) Math.round(atual.getDouble("apparent_temperature"));
            String detalhe = graus(g) + (sensacao != g ? ", com sensação de " + sensacao : "");
            String ceu = ceu(atual.getInt("weather_code"));
            if (assunto.equals("chuva")) {
                Chuva c = chuvaDoDia(dados, 0, "");
                if (atual.getDouble("precipitation") > 0)
                    return "Sim, está " + (ceu.equals("garoa") ? "garoando" : "chovendo") + " agora em " + cidade + ".";
                return "Não está chovendo agora em " + cidade + ". No resto do dia a chance é de " + c.chance + "%.";
            }
            if (assunto.equals("frio")) {
                String ini = sensacao <= 16 ? "Sim, está frio" : sensacao <= 20 ? "Mais ou menos, está fresco" : "Não está frio";
                return ini + " em " + cidade + ": " + detalhe + ".";
            }
            if (assunto.equals("calor")) {
                String ini = sensacao >= 27 ? "Sim, está calor" : sensacao >= 23 ? "Mais ou menos, está agradável" : "Não está calor";
                return ini + " em " + cidade + ": " + detalhe + ".";
            }
            if (assunto.equals("temperatura") || ceu.isEmpty()) return "Agora em " + cidade + " faz " + detalhe + ".";
            Chuva c = chuvaDoDia(dados, 0, "");
            return "Agora em " + cidade + ": " + detalhe + ", " + ceu + ". Hoje a máxima é de "
                    + Math.round(diario.getJSONArray("temperature_2m_max").getDouble(0)) + " e a chance de chuva é de " + c.chance + "%.";
        }

        int maxima = (int) Math.round(diario.getJSONArray("temperature_2m_max").getDouble(i));
        int minima = (int) Math.round(diario.getJSONArray("temperature_2m_min").getDouble(i));
        Chuva ch = chuvaDoDia(dados, i, pedido);
        if (ch.chance == null) return "Esse período de hoje já passou em " + cidade + ".";
        int chance = ch.chance;
        String periodo = ch.periodo;
        String rot = rotulo(i, diario.getJSONArray("time").getString(i));
        if (!pedido.isEmpty()) rot += " " + pedido;
        String quandoFalado = Character.toLowerCase(rot.charAt(0)) + rot.substring(1);
        String quandoChove = !periodo.isEmpty() && chance >= 30 && pedido.isEmpty() ? " " + periodo : "";
        String temperaturas = "máxima de " + maxima + ", mínima de " + minima;

        if (assunto.equals("chuva")) {
            String mais = !periodo.isEmpty() && pedido.isEmpty() ? ", principalmente " + periodo : "";
            if (chance >= 60) return "Sim, deve chover " + quandoFalado + " em " + cidade + ": " + chance + "% de chance" + mais + ".";
            if (chance >= 40) return "Talvez. " + rot + " em " + cidade + " a chance de chuva é de " + chance + "%" + mais + ".";
            return "Não deve chover " + quandoFalado + " em " + cidade + ": a chance é de " + chance + "%.";
        }
        if (assunto.equals("frio")) {
            String ini = maxima <= 19 ? "Sim, vai fazer frio" : minima <= 15 ? "Só nas horas mais frias" : "Não deve fazer frio";
            return ini + " " + quandoFalado + " em " + cidade + ": " + temperaturas + ".";
        }
        if (assunto.equals("calor")) {
            String ini = maxima >= 27 ? "Sim, vai fazer calor" : maxima >= 23 ? "Não muito" : "Não deve fazer calor";
            return ini + " " + quandoFalado + " em " + cidade + ": " + temperaturas + ".";
        }
        if (assunto.equals("temperatura")) return rot + " em " + cidade + ": " + temperaturas + ".";
        return rot + " em " + cidade + ": " + temperaturas + ", com " + chance + "% de chance de chuva" + quandoChove + ".";
    }

    /** Resposta falada para a pergunta. parametros: {"quando","cidade"} do classificador (o texto manda). */
    public static String responder(String texto, Map<String, String> parametros) {
        String q = Texto.normalizar(texto);
        String quando = extrairQuando(q);
        if (quando.isEmpty() && parametros != null && parametros.containsKey("quando")) quando = parametros.get("quando");
        if (quando.equals("fora")) return FORA_DO_ALCANCE;
        String cidade = extrairCidade(texto);
        if (cidade.isEmpty() && parametros != null && parametros.containsKey("cidade")) cidade = parametros.get("cidade");
        try {
            Previsao p = obter(cidade);
            if (p == null) return "Não encontrei a cidade " + cidade + ".";
            return montar(p.dados, p.nome, quando, q);
        } catch (Exception e) {
            android.util.Log.w("Clima", "falha: " + e);
            return SEM_CONEXAO;
        }
    }
}
