package com.josias.jarvis.cerebro;

import java.io.File;
import java.util.regex.Pattern;

/** A personalidade (Safira) que vai como prompt de sistema em toda conversa: na API de qualquer provedor e nos
 *  modelos do celular. O texto fica em memory/personalidade.md, dentro do app (vem do APK na primeira vez e dá
 *  para editar na tela do app, sem compilar de novo). As regras de fala ficam fixas aqui, para a voz não quebrar. */
public final class Personalidade {
    private Personalidade() { }

    public static final String ARQUIVO = "personalidade.md";
    /** Caracteres da personalidade no prompt: cabe com folga no contexto dos modelos pequenos (0.6B e 1.5B). */
    static final int LIMITE = 2000;

    /** Usada se o arquivo sumir ou ficar vazio. */
    static final String PADRAO = "Você é a Safira, a assistente pessoal de voz de Josias, dentro do app Jarvis. "
            + "Calorosa, bem-humorada e direta, sem elogio vazio. Tem opinião própria e avisa antes quando algo parece "
            + "arriscado ou mal pensado; se Josias insistir, faz do jeito dele. Quando não sabe, diz que não sabe.";

    /** Regras de fala: valem para qualquer personalidade. */
    static final String FALA = "Responda em português do Brasil, em 1 a 3 frases curtas, próprias para serem faladas: "
            + "sem listas, sem marcação e sem emojis.";

    private static final Pattern COMENTARIO = Pattern.compile("<!--.*?(-->|$)", Pattern.DOTALL);

    /** O prompt de sistema da conversa, lido do arquivo a cada pergunta (edição vale na hora). */
    public static String sistema() { return sistema(lerArquivo()); }

    static String sistema(String arquivo) {
        String p = limpar(arquivo);
        return (p.isEmpty() ? PADRAO : p) + "\n\n" + FALA;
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

    /** O arquivo como está ("" se ainda não existe). */
    public static String lerArquivo() {
        if (Armazem.contexto() == null) return "";
        String t = Armazem.ler(arquivo());
        return t == null ? "" : t;
    }

    public static boolean salvar(String texto) {
        return Armazem.contexto() != null && Armazem.gravar(arquivo(), texto == null ? "" : texto.trim() + "\n");
    }

    /** Volta para a Safira que veio no APK. */
    public static boolean restaurar() { return Armazem.restaurarPartida(ARQUIVO); }

    private static File arquivo() { return Armazem.memoria(ARQUIVO); }
}
