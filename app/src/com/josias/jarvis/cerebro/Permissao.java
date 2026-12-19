package com.josias.jarvis.cerebro;

import java.util.List;
import java.util.regex.Pattern;

/** Permissão dada por ele na conversa ("te dou qualquer permissão", "pode mexer no que precisar"): por
 *  {@link #JANELA_MS} depois disso, a marca [tela:...] da conversa vale mesmo sem pedido claro na mensagem atual,
 *  para ela cumprir a meta que ele deu. "Não mexe no celular" tira na hora. As confirmações do agente de tela
 *  (conta, senha, pagamento, apagar, banco) continuam valendo. */
public final class Permissao {
    private Permissao() { }

    static final long JANELA_MS = 30 * 60 * 1000L;

    static final Pattern AUTORIZA = Pattern.compile(
            "\\b(?:te|lhe|vou te|vou lhe)\\s+(?:dou|do|darei|dar)\\s+(?:a\\s+)?(?:qualquer|toda|total|todas as|plena|minha)\\s+permiss"
            + "|\\b(?:voce\\s+)?(?:tem|tens)\\s+(?:a\\s+)?(?:minha\\s+permissao|permissao\\s+(?:total|pra|para|de))"
            + "|\\b(?:pode|podes)\\s+mexer\\b|\\bautorizo\\b|\\besta\\s+autorizada?\\b|\\b(?:liberado|libero)\\s+(?:pra |para )?mexer\\b"
            + "|\\bfa(?:z|ca|ze)\\s+o\\s+que\\s+(?:for\\s+)?(?:precis|necessari)"
            + "|\\bpode\\s+(?:fazer|usar)\\s+(?:o\\s+que|tudo\\s+(?:o\\s+)?que|qualquer coisa)\\s+(?:que\\s+)?(?:for\\s+)?(?:precis|necessari)");
    static final Pattern REVOGA = Pattern.compile(
            "\\bnao\\s+(?:\\w+\\s+)?(?:mexe|mexa|mexer|pode mexer|quero que (?:voce )?mexa)\\b|\\bpara de mexer\\b|\\bsem mexer\\b"
            + "|\\b(?:tiro|tira|retiro)\\s+(?:a\\s+)?(?:sua\\s+)?permissao\\b|\\bnao\\s+(?:te\\s+)?(?:dou|do)\\s+permiss");

    /** 1: a fala dá permissão; -1: tira; 0: nada. */
    static int fala(String texto) {
        if (texto == null) return 0;
        String t = Texto.normalizar(texto);
        if (REVOGA.matcher(t).find()) return -1;
        return AUTORIZA.matcher(t).find() ? 1 : 0;
    }

    /** Ele deu permissão nesta mensagem ou nos últimos 30 min (e não tirou depois)? {@code recentes} na ordem do histórico. */
    static boolean autorizado(List<Memoria.Troca> recentes, String texto, long agora) {
        int f = fala(texto);
        if (f != 0) return f > 0;
        if (recentes == null) return false;
        for (int i = recentes.size() - 1; i >= 0; i--) {
            Memoria.Troca t = recentes.get(i);
            if (t.rotina()) continue;  // só o que ele mesmo falou
            if (t.quando <= 0 || agora - t.quando > JANELA_MS) break;
            int g = fala(t.pergunta);
            if (g != 0) return g > 0;
        }
        return false;
    }

    /** Com o histórico de verdade (no celular). */
    public static boolean autorizadoAgora(String texto) {
        List<Memoria.Troca> r;
        try { r = Memoria.trocas(30); } catch (RuntimeException e) { r = null; }
        return autorizado(r, texto, System.currentTimeMillis());
    }

    static final String AVISO = "(Ele te deu permissão há pouco para mexer no celular no que for preciso para cumprir o que pediu: "
            + "se para isso você precisa ver ou fazer algo no celular, faça agora com [tela:], sem pedir de novo. "
            + "Conversa solta continua sem ação.)";
}
