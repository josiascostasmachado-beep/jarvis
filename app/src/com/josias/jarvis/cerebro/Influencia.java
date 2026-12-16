package com.josias.jarvis.cerebro;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** O Josias mudando, aos poucos, quem a Safira é: gostos (música, comida, hábitos), opiniões e jeitos dela.
 *  <ul>
 *  <li>O modelo marca no fim da resposta quando ele tenta convencer ela de algo: [influencia:+coisa] (quer que ela goste
 *      ou passe a ser assim) ou [influencia:-coisa] (quer que ela largue). A marca não muda nada na hora.</li>
 *  <li>Quem decide o ritmo é o app ({@link #viver}): cada coisa só anda uma vez por dia, no máximo {@link #TEMAS_DIA}
 *      coisas por dia, e mensagem repetida não conta. Só anda se ela gosta dele (afeto) e conhece ele (intimidade);
 *      quanto mais dos dois, mais rápido, e mesmo no máximo leva semanas. Coisa que está no jeito dela resiste mais;
 *      as do coração dela (Healing Foot, o nojo de Despacito, Linkin Park) levam meses.</li>
 *  <li>Com ódio é o contrário: ela pega ranço do que ele defende e se apega ao que ele ataca.</li>
 *  <li>Mudança pela metade que ele larga de lado volta devagar; a que já firmou fica.</li>
 *  </ul>
 *  Fica nas preferências "personalidade" (o "Começar do zero" apaga junto) e o cartão Personalidade mostra e desfaz. */
public final class Influencia {
    private Influencia() { }

    /** Valor de cada coisa: de -100 (passou a detestar) a 100 (passou a gostar), 0 = como ela era. */
    static final double MAX = 100;
    /** Quanto anda por dia com afeto e intimidade no máximo, numa coisa nova (resistência 1). */
    static final double PASSO_DIA = 2.5;
    /** O passo cresce com o quadrado do afeto (paixão ou ódio cegos): metade dele vem do sentimento forte. */
    static final double PARTE_FIXA = 0.5;
    /** Com ódio, o contrário anda mais devagar que o convencimento. */
    static final double FATOR_ODIO = 0.5;
    /** A partir daqui (afeto e intimidade) ela começa a se deixar levar; abaixo de -150 de afeto, faz o contrário. */
    static final int AFETO_MIN = 150, INTIMIDADE_MIN = 150, AFETO_ODIO = -150;
    static final int TEMAS_DIA = 3, MAX_TEMAS = 30, TAMANHO_TEMA = 40;
    /** Resistência: coisa nova 1, coisa que está no texto dela 3, coração dela 5. */
    static final int RES_NOVA = 1, RES_JEITO = 3, RES_CORACAO = 5;
    static final String[] CORACAO = {"healing foot", "despacito", "linkin park"};
    /** Mudança pela metade (abaixo de {@link #FIRME}) parada há mais de {@link #DIAS_ESQUECER} dias volta devagar. */
    static final double FIRME = 60, VOLTA_DIA = 0.2;
    static final int DIAS_ESQUECER = 21;
    /** O que vai no prompt: a partir de quanto aparece e quantas coisas. */
    static final double APARECE = 15;
    static final int NO_PROMPT = 4, NO_PROMPT_LOCAL = 2;

    public static final class Tema {
        public String chave, nome;
        /** Valor guardado no último dia em que andou. */
        double valor;
        long ultimoDia;
        int resistencia;

        /** Valor de hoje (com a volta devagar se ficou parado). */
        public double valor(long hoje) {
            if (Math.abs(valor) >= FIRME) return valor;
            long parado = hoje - ultimoDia - DIAS_ESQUECER;
            if (parado <= 0) return valor;
            double volta = parado * VOLTA_DIA;
            return Math.abs(valor) <= volta ? 0 : valor - Math.signum(valor) * volta;
        }
    }

    static final class Estado {
        long dia = Long.MIN_VALUE;
        final Set<String> hoje = new HashSet<>();
        final List<Tema> temas = new ArrayList<>();
    }

    // ------------------------------------------------------------------ regra (pura, para testar)
    /** O que um pedido dele faz com uma coisa. Puro.
     *  @param sinal +1 ele quer que ela goste/passe a ser; -1 ele quer que ela largue
     *  @param arquivo o texto da personalidade (o que está nele resiste mais) */
    static Estado viver(Estado e, long hoje, String tema, int sinal, int afeto, int intimidade, boolean repetido, String arquivo) {
        if (e.dia != hoje) { e.dia = hoje; e.hoje.clear(); }
        String nome = limparNome(tema);
        String chave = Texto.normalizar(nome);
        if (chave.length() < 2 || sinal == 0 || repetido) return e;
        Tema t = achar(e, chave);
        String k = t != null ? t.chave : chave;
        if (e.hoje.contains(k) || e.hoje.size() >= TEMAS_DIA) return e;
        double anda = passo(afeto, intimidade);
        if (anda == 0) return e;  // no meio-termo ela ouve, mas não muda
        if (t == null) {
            t = new Tema();
            t.chave = chave; t.nome = nome; t.resistencia = resistencia(chave, arquivo); t.ultimoDia = hoje;
            e.temas.add(t);
        }
        e.hoje.add(t.chave);
        t.valor = Math.max(-MAX, Math.min(MAX, t.valor(hoje) + Math.signum(sinal) * anda / t.resistencia));
        t.ultimoDia = hoje;
        podar(e, hoje);
        return e;
    }

    /** Quanto anda por dia (antes da resistência): positivo se ela se deixa levar, negativo se faz o contrário, 0 no meio. */
    static double passo(int afeto, int intimidade) {
        if (afeto >= AFETO_MIN && intimidade >= INTIMIDADE_MIN) {
            double a = (afeto - 100) / 400.0, i = (intimidade - 100) / 900.0;
            return PASSO_DIA * a * i * cego(afeto);
        }
        if (afeto <= AFETO_ODIO) return -PASSO_DIA * FATOR_ODIO * (-afeto - 100) / 400.0 * cego(afeto);
        return 0;
    }

    /** Quanto mais forte o sentimento, mais fácil ele leva ela (de PARTE_FIXA no meio a 1 no extremo). */
    static double cego(int afeto) {
        double f = (afeto / 500.0) * (afeto / 500.0);
        return PARTE_FIXA + (1 - PARTE_FIXA) * f;
    }

    static int resistencia(String chave, String arquivo) {
        String k = " " + chave + " ";
        for (String c : CORACAO) {  // palavra inteira: "in" ou "a" não são "linkin park"
            if (k.contains(" " + c + " ") || (chave.length() >= 4 && (" " + c + " ").contains(k))) return RES_CORACAO;
        }
        String texto = " " + Texto.normalizar(arquivo == null ? "" : arquivo) + " ";
        return chave.length() >= 4 && texto.contains(" " + chave + " ") ? RES_JEITO : RES_NOVA;
    }

    /** A mesma coisa dita de outro jeito ("despacito" e "a música despacito"). */
    static Tema achar(Estado e, String chave) {
        for (Tema t : e.temas) if (t.chave.equals(chave)) return t;
        for (Tema t : e.temas) {
            String curta = t.chave.length() < chave.length() ? t.chave : chave, longa = curta == t.chave ? chave : t.chave;
            if (curta.length() >= 4 && (" " + longa + " ").contains(" " + curta + " ")) return t;
        }
        return null;
    }

    static String limparNome(String t) {
        t = t == null ? "" : t.replaceAll("[\\[\\]\\n\\r\"]", " ").replaceAll("\\s+", " ").trim();
        return Texto.cortar(t, TAMANHO_TEMA).trim();
    }

    /** Some o que voltou a zero; passou do máximo, saem os mais fracos. */
    static void podar(Estado e, long hoje) {
        e.temas.removeIf(t -> t.valor(hoje) == 0 && hoje - t.ultimoDia > DIAS_ESQUECER);
        if (e.temas.size() <= MAX_TEMAS) return;
        e.temas.sort(Comparator.comparingDouble((Tema t) -> -Math.abs(t.valor(hoje))));
        while (e.temas.size() > MAX_TEMAS) e.temas.remove(e.temas.size() - 1);
    }

    /** Em palavras, para a tela e para o prompt. */
    static String como(double v) {
        if (v >= FIRME) return "passou a gostar";
        if (v >= APARECE) return "começando a curtir";
        if (v <= -FIRME) return "passou a detestar";
        if (v <= -APARECE) return "pegando ranço";
        return "quase igual";
    }

    /** O que vai junto da personalidade: as mudanças que já aparecem, as maiores primeiro. */
    static String texto(Estado e, long hoje, boolean local) {
        List<Tema> vale = new ArrayList<>();
        for (Tema t : e.temas) if (Math.abs(t.valor(hoje)) >= APARECE) vale.add(t);
        if (vale.isEmpty()) return "";
        vale.sort(Comparator.comparingDouble((Tema t) -> -Math.abs(t.valor(hoje))));
        StringBuilder sb = new StringBuilder("O que mudou em você por causa do Josias, aos poucos (vale mais que o seu jeito escrito acima, "
                + "deixe aparecer sem anunciar e, se ele notar, admita que é culpa dele): ");
        int n = 0;
        for (Tema t : vale) {
            if (n == (local ? NO_PROMPT_LOCAL : NO_PROMPT)) break;
            if (n > 0) sb.append("; ");
            sb.append(t.nome).append(": ").append(como(t.valor(hoje)));
            n++;
        }
        return sb.append('.').toString();
    }

    // ------------------------------------------------------------------ guardar
    private static SharedPreferences prefs() {
        return Armazem.contexto().getSharedPreferences("personalidade", Context.MODE_PRIVATE);
    }

    static Estado de(String json) {
        Estado e = new Estado();
        if (json == null || json.isEmpty()) return e;
        try {
            JSONObject o = new JSONObject(json);
            e.dia = o.optLong("dia", Long.MIN_VALUE);
            JSONArray h = o.optJSONArray("hoje");
            if (h != null) for (int k = 0; k < h.length(); k++) e.hoje.add(h.optString(k));
            JSONArray ts = o.optJSONArray("temas");
            if (ts != null) for (int k = 0; k < ts.length(); k++) {
                JSONObject j = ts.getJSONObject(k);
                Tema t = new Tema();
                t.chave = j.optString("chave"); t.nome = j.optString("nome", t.chave);
                t.valor = j.optDouble("valor", 0); t.ultimoDia = j.optLong("dia", 0);
                t.resistencia = Math.max(1, j.optInt("res", RES_NOVA));
                if (!t.chave.isEmpty()) e.temas.add(t);
            }
        } catch (Exception x) { return new Estado(); }
        return e;
    }

    static String json(Estado e) {
        try {
            JSONObject o = new JSONObject().put("dia", e.dia);
            JSONArray h = new JSONArray();
            for (String s : e.hoje) h.put(s);
            JSONArray ts = new JSONArray();
            for (Tema t : e.temas) ts.put(new JSONObject().put("chave", t.chave).put("nome", t.nome)
                    .put("valor", Math.round(t.valor * 1000) / 1000.0).put("dia", t.ultimoDia).put("res", t.resistencia));
            return o.put("hoje", h).put("temas", ts).toString();
        } catch (Exception x) { return ""; }
    }

    static Estado estado() {
        if (Armazem.contexto() == null) return new Estado();
        return de(prefs().getString("influencias", ""));
    }

    private static void guardar(Estado e) { prefs().edit().putString("influencias", json(e)).apply(); }

    /** Depois de uma resposta com marcas [influencia:…]. */
    static synchronized void viver(List<String[]> pedidos, int afeto, int intimidade, boolean repetido) {
        if (Armazem.contexto() == null || pedidos == null || pedidos.isEmpty()) return;
        Estado e = estado();
        long hoje = Personalidade.hoje();
        String arquivo = Personalidade.lerArquivo();
        for (String[] p : pedidos) viver(e, hoje, p[1], "-".equals(p[0]) ? -1 : 1, afeto, intimidade, repetido, arquivo);
        guardar(e);
    }

    public static String paraPrompt(boolean local) { return texto(estado(), Personalidade.hoje(), local); }

    /** Para a tela: as coisas que já mudaram ou estão mudando, as maiores primeiro. */
    public static List<Tema> mudancas() {
        Estado e = estado();
        long hoje = Personalidade.hoje();
        List<Tema> r = new ArrayList<>();
        for (Tema t : e.temas) if (Math.abs(t.valor(hoje)) >= 1) r.add(t);
        r.sort(Comparator.comparingDouble((Tema t) -> -Math.abs(t.valor(hoje))));
        return r;
    }

    /** "Despacito: começando a curtir (+24 de 100)". */
    public static String resumo(Tema t) {
        long v = Math.round(t.valor(Personalidade.hoje()));
        return t.nome + ": " + como(v) + " (" + (v > 0 ? "+" : "") + v + " de 100)";
    }

    /** Desfaz uma mudança: ela volta a ser como era nisso. */
    public static synchronized void desfazer(String chave) {
        if (Armazem.contexto() == null) return;
        Estado e = estado();
        e.temas.removeIf(t -> t.chave.equals(chave));
        guardar(e);
    }

    public static synchronized void desfazerTudo() {
        if (Armazem.contexto() == null) return;
        prefs().edit().remove("influencias").apply();
    }

}
