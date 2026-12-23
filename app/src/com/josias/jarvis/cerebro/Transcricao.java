package com.josias.jarvis.cerebro;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** O que o reconhecedor de voz do Google devolve, ajustado antes de virar pedido:
 *  <ul>
 *  <li>palavrão sem censura: o Google troca "porra" por "p****"; a primeira letra e o número de asteriscos dizem qual
 *      era (só nos casos sem dúvida; os outros ficam como vieram);</li>
 *  <li>entre as alternativas do reconhecedor, fica a que tem os nomes que ele usa (Safira, Luna...);</li>
 *  <li>"seu filha" / "sua filha" chamando por ela no começo ou no fim da frase vira "Safira".</li>
 *  </ul>
 *  Sem Android: testado em TesteTranscricao. */
public final class Transcricao {
    private Transcricao() { }

    /** Palavras para o reconhecedor puxar (EXTRA_BIASING_STRINGS, Android 13+) e para escolher entre as alternativas. */
    public static final List<String> VOCABULARIO = Arrays.asList(
            "Safira", "Jarvis", "Luna", "API", "Josias",
            "WhatsApp", "Mercado Livre", "Shopee", "YouTube", "Spotify", "Brave", "Instagram", "Netflix", "Bling", "Claude", "Claude Duet");

    /** "Cláudio Duarte", "Cláudio Dua", "Cloud Duet" -> "Claude Duet"; "Cloud" solto -> "Claude" (o app de IA dele). Caso real
     *  22/12: virou contato e ela procurou "Cláudio Duarte" no WhatsApp em loop. Endereços ("cloud.algo") ficam. */
    private static final Pattern CLAUDE_DUET = Pattern.compile(
            "\\b(?:cl[aá]udio|cloud|clouds|clode|claude)\\s+(?:duarte|duet|dueto|duete|dua|duo)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern CLOUD = Pattern.compile("\\b(?:cloud|clouds|clode)\\b(?![.\\w])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Acerta o nome do Claude na fala. */
    public static String nomeDoClaude(String texto) {
        if (texto == null) return null;
        return CLOUD.matcher(CLAUDE_DUET.matcher(texto).replaceAll("Claude Duet")).replaceAll("Claude");
    }

    // primeira letra + tamanho -> palavra; só o que não deixa dúvida (c5 cuzão/corno, b6 babaca/buceta, p7 punheta/putaria ficam)
    private static final Map<String, String> PALAVRAO = new HashMap<>();
    static {
        String[] lista = {"puta", "porra", "piroca", "cu", "cacete", "caralho", "merda", "foda", "foder", "fodido",
                "bosta", "viado", "arrombado", "desgraça", "fdp"};
        for (String p : lista) PALAVRAO.put(p.charAt(0) + "" + p.length(), p);
    }

    /** Letra seguida de asteriscos (o que o Google põe no lugar do palavrão). */
    private static final Pattern MASCARA = Pattern.compile("(?<![\\p{L}\\d*])(\\p{L})(\\*+)(?![\\p{L}\\d*])");
    private static final Pattern VAI_SE = Pattern.compile("(?:\\bvai\\s+(?:se|te)|\\bv[aá]\\s+se|\\bpra\\s+se)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SE_ANTES = Pattern.compile("\\b(?:se|me|te|nos)\\s*$", Pattern.CASE_INSENSITIVE);

    /** Tira a censura do Google: "p**** de c******" -> "porra de caralho". */
    public static String desmascarar(String texto) {
        if (texto == null || texto.indexOf('*') < 0) return texto;
        Matcher m = MASCARA.matcher(texto);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String letra = m.group(1);
            int n = 1 + m.group(2).length();
            String antes = texto.substring(0, m.start());
            String palavra = PALAVRAO.get(letra.toLowerCase(Locale.ROOT) + n);
            if ("foder".equals(palavra) && !VAI_SE.matcher(antes).find() && SE_ANTES.matcher(antes).find()) palavra = "fodeu";
            String troca = palavra == null ? m.group() : letra + palavra.substring(1);
            m.appendReplacement(sb, Matcher.quoteReplacement(troca));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static final Pattern FILHA_COMECO = Pattern.compile("^\\s*(?:seu|sua)\\s+filha\\b[,!?.]?", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern FILHA_FIM = Pattern.compile(",?\\s+(?:seu|sua)\\s+filha\\s*([!?.]?)\\s*$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SEU_FILHA = Pattern.compile("\\bseu\\s+filha\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** "o que aconteceu sua filha" -> "o que aconteceu, Safira": chamando por ela no começo ou no fim, e "seu filha"
     *  (que não existe em português) em qualquer lugar. */
    public static String nomeDela(String texto) {
        if (texto == null) return null;
        if (!Identidade.safira()) return texto;  // o Jarvis original não se chama Safira
        String t = FILHA_FIM.matcher(texto).replaceFirst(", Safira$1");
        t = FILHA_COMECO.matcher(t).replaceFirst("Safira,");
        t = SEU_FILHA.matcher(t).replaceAll("Safira");
        return t;
    }

    /** Desmascara e acerta o nome dela. */
    public static String corrigir(String texto) {
        if (texto == null) return null;
        return nomeDoClaude(nomeDela(desmascarar(texto))).trim();
    }

    /** Das alternativas do reconhecedor (a primeira é a mais provável), a que tem mais palavras do vocabulário;
     *  empate fica com a mais provável. Depois, {@link #corrigir}. */
    public static String escolher(List<String> alternativas) {
        if (alternativas == null || alternativas.isEmpty()) return null;
        String melhor = null; int nota = -1;
        for (String a : alternativas) {
            if (a == null || a.trim().isEmpty()) continue;
            int n = acertos(a);
            if (n > nota) { nota = n; melhor = a; }
        }
        return melhor == null ? null : corrigir(melhor);
    }

    static int acertos(String texto) {
        String t = " " + Texto.normalizar(texto) + " ";
        int n = 0;
        for (String v : lista()) if (t.contains(" " + Texto.normalizar(v) + " ")) n++;
        return n;
    }

    /** O vocabulário para o EXTRA_BIASING_STRINGS. */
    public static ArrayList<String> vocabulario() { return lista(); }

    /** O vocabulário de quem responde agora: no Jarvis original, sem "Safira" e sem o nome do Josias (entra o do dono, se tem). */
    static ArrayList<String> lista() {
        ArrayList<String> l = new ArrayList<>(VOCABULARIO);
        if (!Identidade.safira()) {
            l.remove("Safira");
            l.remove(Identidade.DONO_SAFIRA);
            String d = Identidade.nomeDono();
            if (!d.isEmpty()) l.add(d);
        }
        return l;
    }
}
