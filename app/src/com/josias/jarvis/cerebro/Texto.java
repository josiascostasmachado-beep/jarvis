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

    private static final java.util.regex.Pattern SENSIVEL = java.util.regex.Pattern.compile("\\b(codigo|senha|pin)\\b");

    /** A fala tem código, senha ou PIN? Então não pode ir para o log nem para o diagnóstico da tela. */
    public static boolean sensivel(String texto) {
        return texto != null && SENSIVEL.matcher(normalizar(texto)).find();
    }

    /** Fala para o logcat (que outros apps com acesso ao log e o "adb logcat" leem): só o tamanho, nunca o conteúdo
     *  de mensagens, códigos ou senhas. Com {@code mostrar} falso (ex.: mensagem de outra pessoa) também só o tamanho. */
    public static String paraLog(String texto, boolean mostrar) {
        if (texto == null || texto.isEmpty()) return "(vazio)";
        if (!mostrar || sensivel(texto)) return "(" + texto.length() + " letras, escondido)";
        return "\"" + texto + "\"";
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
