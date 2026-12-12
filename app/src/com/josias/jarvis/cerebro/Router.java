package com.josias.jarvis.cerebro;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Decide o que fazer com a frase: ação no celular, tarefa ou conversa. Porta de core/router.py e da
 *  camada de ações (core/camada_acoes.py). O classificador de modelo 0.5B foi trocado por regras
 *  conservadoras: na dúvida, vai para a conversa (nunca executa ação por palpite). */
public final class Router {
    private Router() { }

    public static final class Rota {
        public final String nome;                       // "acao:abrir_app", "modelo:1_5b"...
        public final Map<String, String> parametros = new HashMap<>();
        public boolean complexa;
        Rota(String nome) { this.nome = nome; }
        @Override public String toString() { return nome; }
    }

    // aplicados ao texto já normalizado
    private static final Map<String, String> PADROES_ACAO = new LinkedHashMap<>();
    static {
        PADROES_ACAO.put("\\bcontinu[ae] (a )?(minha )?(serie|assistindo|de onde parei)", "continuar_netflix");
        PADROES_ACAO.put("\\b(?:abre|abra|abri|abrir)\\b (o |a )?(.+)", "abrir_app");
        PADROES_ACAO.put("\\b(?:liga|ligue|ligar|desliga|desligue|desligar)\\b (o |a )?wifi\\b", "toggle_wifi");
        PADROES_ACAO.put("\\b(?:toca|toque|tocar|pausa|pause|pausar)\\b|\\bproxim[oa]\\b|\\b(?:musica|faixa) anterior\\b|\\bvolta (?:a |para a |pra )?(?:musica|faixa)\\b", "controle_midia");
        PADROES_ACAO.put("\\bque horas sao\\b", "hora_atual");
    }

    private static final Pattern COMANDO = Pattern.compile(
            "\\b(?:abre|abra|abri|abrir|liga|ligue|ligar|desliga|desligue|desligar|toca|toque|tocar|pausa|pause|pausar|continua|continue)\\b");

    private static final String[] PALAVRAS_COMPLEXIDADE = {"compare", "explique", "por que", "analis", "codigo", "planeje",
            "escreva um", "resuma", "calcule"};

    // ---------------------------------------------------------------- negação e valores (camada_acoes)
    private static final java.util.Set<String> NEGACOES = new java.util.HashSet<>(java.util.Arrays.asList("nao", "nunca", "nem", "jamais"));

    private static final Map<String, Map<String, Pattern>> PALAVRAS = new HashMap<>();
    static {
        Map<String, Pattern> wifi = new LinkedHashMap<>();
        wifi.put("desligar", Pattern.compile("\\bdeslig|\\bdesativ|\\bsem (o )?(wifi|internet)\\b|\\bcorta"));
        wifi.put("ligar", Pattern.compile("\\blig|\\bativ|\\bconecta"));
        PALAVRAS.put("toggle_wifi", wifi);
        Map<String, Pattern> midia = new LinkedHashMap<>();
        midia.put("pausar", Pattern.compile("\\bpaus|(?<!volta )(?<!voltar )\\bpara a musica\\b|\\bpera\\b|\\bsegura\\b"));
        midia.put("tocar", Pattern.compile("\\btoca\\b|\\bsolta o som\\b|\\bcontinua|\\bdespaus"));
        midia.put("proxima", Pattern.compile("\\bproxim|\\bpula|\\bavanca|\\bseguinte\\b"));
        midia.put("anterior", Pattern.compile("\\banterior\\b|\\bvolta a musica\\b"));
        PALAVRAS.put("controle_midia", midia);
    }

    static String normalizarSimples(String texto) {
        return Texto.semAcento(texto).replaceAll("\\bwi[- ]fi\\b", "wifi");
    }

    private static boolean negado(String t, int inicio) {
        String[] oracoes = t.substring(0, inicio).split("[,.;:!?]", -1);
        String oracao = oracoes[oracoes.length - 1];
        Matcher w = Pattern.compile("\\w+").matcher(oracao);
        java.util.List<String> ps = new java.util.ArrayList<>();
        while (w.find()) ps.add(w.group());
        for (int i = Math.max(0, ps.size() - 3); i < ps.size(); i++) if (NEGACOES.contains(ps.get(i))) return true;
        return false;
    }

    /** O trecho que casa com o padrão vem negado? ("não desliga o wifi") */
    static boolean comandoNegado(String texto, String padrao) {
        String t = normalizarSimples(texto);
        Matcher m = Pattern.compile(normalizarSimples(padrao)).matcher(t);
        while (m.find()) if (negado(t, m.start())) return true;
        return false;
    }

    /** Valor do parâmetro pelas palavras-chave. null se nenhuma bater, se mais de um bater ou se vier negada. */
    static String valorPorPalavras(String acao, String texto) {
        String t = normalizarSimples(texto);
        java.util.List<String> achados = new java.util.ArrayList<>();
        for (Map.Entry<String, Pattern> e : PALAVRAS.get(acao).entrySet()) {
            Matcher m = e.getValue().matcher(t);
            boolean achou = false;
            while (m.find()) { achou = true; if (negado(t, m.start())) return null; }
            if (achou) achados.add(e.getKey());
        }
        return achados.size() == 1 ? achados.get(0) : null;
    }

    // ---------------------------------------------------------------- rotas
    public static Rota classificar(String query) {
        String q = Texto.normalizar(query);

        // lista de tarefas antes de tudo: "cria uma tarefa de abrir o Spotify" não é "abrir_app"
        if (Tarefas.ehComando(query)) return new Rota("acao:tarefa");

        // clima vem antes: "vai chover no próximo sábado" casaria com o "próximo" da mídia
        if (!COMANDO.matcher(q).find() && Clima.ehPergunta(q)) return new Rota("acao:clima");

        boolean negou = false;
        for (Map.Entry<String, String> e : PADROES_ACAO.entrySet()) {
            if (Pattern.compile(e.getKey()).matcher(q).find()) {
                if (PALAVRAS.containsKey(e.getValue()) && comandoNegado(query, e.getKey())) { negou = true; break; }
                return new Rota("acao:" + e.getValue());
            }
        }

        if (!negou) {
            Rota r = classificarAcaoPorRegras(query.trim());
            if (r != null) return r;
        }

        int numPalavras = q.isEmpty() ? 0 : q.split(" ").length;
        boolean complexa = numPalavras > 25;
        for (String p : PALAVRAS_COMPLEXIDADE) if (q.contains(p)) complexa = true;
        Rota conversa = new Rota("modelo:1_5b");
        conversa.complexa = complexa;
        return conversa;
    }

    // ---------------------------------------------------------------- ação em linguagem natural (sem modelo)
    private static final Pattern VERBO_APP = Pattern.compile(
            "\\b(?:abr\\w+|entrar (?:no|na|em)|acessar|usar|mostra(?:r)?|inicia(?:r)?)\\s+(?:(?:o|a)\\s+)?(.+)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern CONTEXTO_MIDIA = Pattern.compile("\\b(?:musica|som|faixa|cancao|video|podcast|episodio|player|spotify|youtube)\\b");
    private static final Pattern PERGUNTA_HORA = Pattern.compile("\\b(?:que horas?|as horas|horario|me (?:diz|fala|informa) (?:a |as )?hora)");
    private static final Pattern FALA_NETFLIX = Pattern.compile("serie|seriado|episodio|capitulo|netflix");
    private static final Pattern VERBO_CONTINUAR = Pattern.compile("continu|retom|\\bparei\\b|\\bver\\b|\\bvendo\\b|assist");

    /** Nome do app citado na frase ("" se não der para saber). */
    static String nomeDoApp(String texto) {
        String t = normalizarSimples(texto);
        for (String nome : Ponte.MAPA_APPS.keySet()) if (Pattern.compile("\\b" + nome + "\\b").matcher(t).find()) return nome;
        Matcher m = VERBO_APP.matcher(texto);
        String nome = m.find() ? m.group(1).replaceAll("^[ ,.!?]+|[ ,.!?]+$", "") : "";
        nome = nome.replaceAll("(?i)(?:[\\s,]+(?:por favor|pra mim|para mim|aí))+$", "");
        return nome.split("\\s+").length <= 3 ? nome : "";
    }

    private static Rota classificarAcaoPorRegras(String texto) {
        String q = Texto.normalizar(texto);
        String t = normalizarSimples(texto);
        boolean temVerboAbrir = Pattern.compile("\\babr(?:e|a|i|ir)\\b").matcher(t).find();
        // wifi: precisa falar de wifi
        if (q.contains("wifi") || q.contains("rede sem fio") || q.contains("internet sem fio")) {
            String v = valorPorPalavras("toggle_wifi", texto);
            if (v != null) { Rota r = new Rota("acao:toggle_wifi"); r.parametros.put("estado", v); return r; }
        }
        // mídia: precisa falar de música/som/faixa
        if (CONTEXTO_MIDIA.matcher(q).find()) {
            String v = valorPorPalavras("controle_midia", texto);
            if (v != null) { Rota r = new Rota("acao:controle_midia"); r.parametros.put("acao", v); return r; }
        }
        if (PERGUNTA_HORA.matcher(q).find()) return new Rota("acao:hora_atual");
        if (FALA_NETFLIX.matcher(q).find() && VERBO_CONTINUAR.matcher(q).find() && !temVerboAbrir) return new Rota("acao:continuar_netflix");
        if (Clima.plausivel(texto) && Clima.ehPergunta(q)) {
            Rota r = new Rota("acao:clima");
            String quando = Clima.extrairQuando(q), cidade = Clima.extrairCidade(texto);
            if (!quando.isEmpty()) r.parametros.put("quando", quando);
            if (!cidade.isEmpty()) r.parametros.put("cidade", cidade);
            return r;
        }
        // "quero entrar no spotify", "acessa o chrome": só com app conhecido (nome livre fica para "abre ...")
        if (Pattern.compile("\\b(?:entrar (?:no|na|em)|acessar|usar|mostra(?:r)?|inicia(?:r)?)\\b").matcher(t).find()) {
            String nome = nomeDoApp(texto);
            if (!nome.isEmpty() && Ponte.MAPA_APPS.containsKey(nome)) { Rota r = new Rota("acao:abrir_app"); r.parametros.put("nome_app", nome); return r; }
        }
        return null;
    }
}
