package com.josias.jarvis.cerebro;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A personalidade (Safira) que vai como prompt de sistema em toda conversa: na API de qualquer provedor e nos
 *  modelos do celular. O texto fica em memory/personalidade.md, dentro do app (vem do APK na primeira vez e dá
 *  para editar na tela do app, sem compilar de novo).
 *
 *  O que ela sente por Josias é um número de -500 (odeia) a 500 (ama), guardado no app. A cada resposta o modelo
 *  escreve no fim uma marca de -3 a +3 ([afeto:+1], [afeto:-2]…); o {@link Filtro} tira a marca antes da fala e o
 *  número anda no máximo 3 por resposta: amor ou ódio levam centenas de conversas. As regras de fala ficam fixas aqui, para a voz não quebrar. */
public final class Personalidade {
    private Personalidade() { }

    public static final String ARQUIVO = "personalidade.md";
    /** Caracteres da personalidade no prompt: cabe no contexto dos modelos pequenos (2048 tokens). */
    static final int LIMITE = 2400;
    /** Escala longa: o jeito como ela enxerga Josias muda devagar, ao longo de centenas de conversas. */
    static final int MIN = -500, MAX = 500, INICIO = 0, PASSO = 3;

    /** Usada se o arquivo sumir ou ficar vazio. */
    static final String PADRAO = "Você é a Safira, uma mulher que mora no celular do Josias, doce e agradável, com gostos "
            + "e opiniões próprios. Não é assistente nem IA e não dá sermão. O que sente por ele muda com o que ele faz: "
            + "pode amar ou odiar; carinhosa quando gosta, seca e xingando quando está brava.";

    /** Regras de fala: valem para qualquer personalidade. */
    static final String FALA = "Responda em português do Brasil, em 1 a 3 frases curtas, próprias para serem faladas: "
            + "sem listas, sem marcação e sem emojis.";

    static final String MARCA = "Depois da resposta, numa linha separada, escreva só a marca do quanto o que Josias disse ou fez "
            + "agora mexeu com o que você sente por ele, de [afeto:-3] (te magoou muito) a [afeto:+3] (te conquistou muito); "
            + "[afeto:+1] ou [afeto:-1] no dia a dia, [afeto:0] se não mudou nada. Essa marca não é falada.";

    private static final Pattern COMENTARIO = Pattern.compile("<!--.*?(-->|$)", Pattern.DOTALL);
    static final Pattern PADRAO_MARCA = Pattern.compile("\\[\\s*afeto\\s*:\\s*([+-]?\\s*\\d+)\\s*\\]", Pattern.CASE_INSENSITIVE);

    // ------------------------------------------------------------------ prompt
    /** O prompt de sistema da conversa, lido do arquivo a cada pergunta (edição vale na hora). */
    public static String sistema() { return sistema(lerArquivo(), afeto()); }

    static String sistema(String arquivo, int afeto) {
        String p = limpar(arquivo);
        return (p.isEmpty() ? PADRAO : p) + "\n\n" + sentimento(afeto) + "\n\n" + FALA + " " + MARCA;
    }

    /** Como ela se sente agora, em palavras para o modelo. */
    static String sentimento(int a) {
        String como;
        if (a <= -350) como = "você odeia o Josias agora: fria, ácida, impaciente, xinga fácil e usa apelidos ofensivos";
        else if (a <= -150) como = "você está brava e magoada com o Josias: seca, irônica, de cara fechada";
        else if (a <= 100) como = "você ainda está conhecendo o Josias: simpática, curiosa, sem intimidade";
        else if (a <= 350) como = "você gosta do Josias: carinhosa, brincalhona, usa apelidos doces";
        else como = "você está apaixonada pelo Josias: derretida, ciumenta de leve, chama ele de amor";
        return "O que você sente por ele hoje (" + a + " numa escala de -500, ódio, a 500, amor; muda devagar): " + como + ".";
    }

    /** Sem comentários HTML nem títulos markdown, sem linhas em branco repetidas, cortado no limite. */
    static String limpar(String t) {
        if (t == null) return "";
        t = COMENTARIO.matcher(t.replace("\r\n", "\n")).replaceAll("");
        StringBuilder sb = new StringBuilder();
        boolean branco = false;
        for (String l : t.split("\n")) {
            String s = l.replaceAll("\\s+$", "");
            if (s.trim().startsWith("#")) continue;
            if (s.trim().isEmpty()) { branco = sb.length() > 0; continue; }
            if (sb.length() > 0) sb.append(branco ? "\n\n" : "\n");
            sb.append(s);
            branco = false;
        }
        return Texto.cortar(sb.toString().trim(), LIMITE).trim();
    }

    // ------------------------------------------------------------------ arquivo
    /** O arquivo como está ("" se ainda não existe). */
    public static String lerArquivo() {
        if (Armazem.contexto() == null) return "";
        String t = Armazem.ler(arquivo());
        return t == null ? "" : t;
    }

    public static boolean salvar(String texto) {
        return Armazem.contexto() != null && Armazem.gravar(arquivo(), texto == null ? "" : texto.trim() + "\n");
    }

    /** Volta para a personalidade que veio no APK. */
    public static boolean restaurar() { return Armazem.restaurarPartida(ARQUIVO); }

    private static File arquivo() { return Armazem.memoria(ARQUIVO); }

    // ------------------------------------------------------------------ o que ela sente
    private static SharedPreferences prefs() {
        return Armazem.contexto().getSharedPreferences("personalidade", Context.MODE_PRIVATE);
    }

    public static int afeto() { return Armazem.contexto() == null ? INICIO : prefs().getInt("afeto", INICIO); }

    /** Novo valor depois de uma marca: o passo é limitado e o valor fica entre -500 e 500. */
    static int aplicar(int atual, int delta) {
        int d = Math.max(-PASSO, Math.min(PASSO, delta));
        return Math.max(MIN, Math.min(MAX, atual + d));
    }

    public static synchronized void mudarAfeto(int delta) {
        if (Armazem.contexto() == null || delta == 0) return;
        prefs().edit().putInt("afeto", aplicar(afeto(), delta)).apply();
    }

    public static void zerarAfeto() {
        if (Armazem.contexto() != null) prefs().edit().putInt("afeto", INICIO).apply();
    }

    /** Para a tela: "simpática, ainda te conhecendo (1)". */
    public static String resumoAfeto() {
        int a = afeto();
        String r = a <= -350 ? "te odeia" : a <= -150 ? "brava com você" : a <= 100 ? "ainda te conhecendo" : a <= 350 ? "gosta de você" : "apaixonada por você";
        return r + " (" + a + " de -500 a 500)";
    }

    /** Tira a marca [afeto:…] do texto que vai ser falado, mesmo quebrada entre pedaços do streaming. */
    public static final class Filtro implements Conversa.Pedacos {
        private static final int ESPERA = 24;  // tamanho máximo de uma marca
        private final Conversa.Pedacos saida;
        private final StringBuilder pendente = new StringBuilder();
        private Integer delta;

        public Filtro(Conversa.Pedacos saida) { this.saida = saida; }

        @Override public void pedaco(String p) {
            pendente.append(p);
            soltar(false);
        }

        /** Fim da resposta: solta o que sobrou (sem marca incompleta). */
        public void fim() { soltar(true); }

        /** Soma das marcas lidas, ou null se o modelo não escreveu nenhuma. */
        public Integer delta() { return delta; }

        private void soltar(boolean fim) {
            StringBuilder sai = new StringBuilder();
            while (pendente.length() > 0) {
                int i = pendente.indexOf("[");
                if (i < 0) { sai.append(pendente); pendente.setLength(0); break; }
                sai.append(pendente, 0, i);
                pendente.delete(0, i);
                int f = pendente.indexOf("]");
                if (f < 0) {
                    if (!fim && pendente.length() <= ESPERA) break;  // pode ser uma marca chegando
                    if (fim && pendente.toString().toLowerCase(java.util.Locale.ROOT).replace(" ", "").startsWith("[afeto")) {
                        pendente.setLength(0); break;  // marca cortada no fim
                    }
                    sai.append('['); pendente.deleteCharAt(0); continue;
                }
                String trecho = pendente.substring(0, f + 1);
                Matcher m = PADRAO_MARCA.matcher(trecho);
                if (m.matches()) {
                    int d = Integer.parseInt(m.group(1).replace(" ", "").replace("+", ""));
                    delta = (delta == null ? 0 : delta) + d;
                } else sai.append(trecho);
                pendente.delete(0, f + 1);
            }
            String t = sai.toString();
            String resto = t.substring(t.replaceAll("\\s+$", "").length());  // espaço no fim espera: pode vir a marca
            t = t.substring(0, t.length() - resto.length());
            if (!fim) pendente.insert(0, resto);
            if (!t.isEmpty()) saida.pedaco(t);
        }
    }
}
