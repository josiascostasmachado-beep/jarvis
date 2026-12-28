package com.josias.jarvis.cerebro;

import android.content.Context;
import android.content.SharedPreferences;

/** Quem responde no celular: a Safira (personalidade do Josias, com afeto, intimidade, lembranças e gostos) ou o
 *  Jarvis original (neutro, sem nada do Josias). Os dois usam o mesmo app; trocar não apaga nada: os dados da Safira
 *  ficam guardados para quando ela voltar.
 *
 *  Instalação nova começa no Jarvis original ({@link #decidirNaPrimeiraVez}); quem já usava a Safira continua nela.
 *  No modo Jarvis o dono do celular é só o nome que ele escrever no cartão Personalidade (pode ficar vazio). */
public final class Identidade {
    private Identidade() { }

    public static final String SAFIRA = "safira", JARVIS = "jarvis";
    /** O dono quando quem responde é a Safira. */
    static final String DONO_SAFIRA = "Josias";
    static final int NOME_MAX = 40;

    /** Só para os testes (sem Android): força o modo e o nome do dono. */
    static String modoTeste, donoTeste;

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("identidade", Context.MODE_PRIVATE); }

    /** "safira" ou "jarvis". Sem Android (testes), a Safira, como sempre foi. */
    public static String modo() {
        if (modoTeste != null) return modoTeste;
        Context c = Armazem.contexto();
        if (c == null) return SAFIRA;
        return JARVIS.equals(prefs(c).getString("modo", SAFIRA)) ? JARVIS : SAFIRA;
    }

    public static boolean safira() { return SAFIRA.equals(modo()); }

    public static boolean escolher(String modo) {
        Context c = Armazem.contexto();
        if (c == null || !(SAFIRA.equals(modo) || JARVIS.equals(modo))) return false;
        boolean ok = prefs(c).edit().putString("modo", modo).commit();
        RostoSafira.avisar();  // o rosto é da Safira: o Jarvis original volta ao orbe
        return ok;
    }

    /** Na primeira abertura depois desta versão: instalação nova vai para o Jarvis original, quem já tinha a Safira fica nela.
     *  Chamado pelo {@link Armazem#iniciar} antes de copiar os arquivos de partida. */
    static void decidirNaPrimeiraVez(Context c, boolean instalacaoNova) {
        SharedPreferences p = prefs(c);
        if (p.contains("modo")) return;
        p.edit().putString("modo", instalacaoNova ? JARVIS : SAFIRA).apply();
    }

    // ------------------------------------------------------------------ nomes
    /** O nome de quem responde: "Safira" ou "Jarvis". */
    public static String nome() { return safira() ? "Safira" : "Jarvis"; }

    /** "a Safira" ou "o Jarvis". */
    public static String oNome() { return safira() ? "a Safira" : "o Jarvis"; }

    /** "A Safira" ou "O Jarvis". */
    public static String ONome() { return safira() ? "A Safira" : "O Jarvis"; }

    /** "ela" ou "ele". */
    public static String ela() { return safira() ? "ela" : "ele"; }

    /** O nome do dono escrito no cartão (só no modo Jarvis; "" se não escreveu). */
    public static String nomeDono() {
        if (donoTeste != null) return donoTeste;
        Context c = Armazem.contexto();
        return c == null ? "" : limparNome(prefs(c).getString("dono", ""));
    }

    public static boolean salvarDono(String nome) {
        Context c = Armazem.contexto();
        return c != null && prefs(c).edit().putString("dono", limparNome(nome)).commit();
    }

    static String limparNome(String n) {
        if (n == null) return "";
        String t = n.replaceAll("[\\[\\]\\r\\n\\t(){}<>\"]", " ").replaceAll("\\s+", " ").trim();
        return t.length() > NOME_MAX ? t.substring(0, NOME_MAX).trim() : t;
    }

    /** O nome do dono para usar no meio da frase: "Josias" (Safira), o nome escrito no cartão, ou "" se não tem. */
    public static String dono() { return safira() ? DONO_SAFIRA : nomeDono(); }

    /** O dono numa frase, com um jeito de dizer quando não tem nome: dono("o usuário"). */
    public static String dono(String semNome) {
        String d = dono();
        return d.isEmpty() ? semNome : d;
    }

    /** Rótulo das falas dele numa transcrição ("Josias: ", "Pedro: " ou "Usuário: "). */
    public static String rotuloDono() { return dono("Usuário"); }
}
