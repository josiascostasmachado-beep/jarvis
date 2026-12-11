package com.josias.jarvis.cerebro;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Utilidades de texto compartilhadas (porta de router.normalizar do Python). */
public final class Texto {
    private Texto() { }

    private static final Pattern MARCAS = Pattern.compile("\\p{M}+");
    private static final Pattern WIFI = Pattern.compile("\\bwi[\\s-]*fi\\b");
    private static final Pattern NAO_PALAVRA = Pattern.compile("[^\\w\\s]");
    private static final Pattern ESPACOS = Pattern.compile("\\s+");

    /** Minúsculas, sem acentos, "wi-fi"/"wi fi" -> "wifi", sem pontuação. */
    public static String normalizar(String texto) {
        String t = semAcento(texto);
        t = WIFI.matcher(t).replaceAll("wifi");
        t = NAO_PALAVRA.matcher(t).replaceAll(" ");
        return ESPACOS.matcher(t).replaceAll(" ").trim();
    }

    /** Minúsculas e sem acentos (sem mexer na pontuação). */
    public static String semAcento(String texto) {
        String t = Normalizer.normalize(texto.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD);
        return MARCAS.matcher(t).replaceAll("");
    }

    public static boolean acha(Pattern p, String texto) { return p.matcher(texto).find(); }

    public static Pattern re(String regex) { return Pattern.compile(regex); }

    public static String cortar(String s, int n) { return s.length() <= n ? s : s.substring(0, n); }
}
