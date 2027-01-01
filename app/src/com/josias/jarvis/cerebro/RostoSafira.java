package com.josias.jarvis.cerebro;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * O rosto anime da Safira no lugar do orbe: se está ligado (o Josias liga no cartão "Rosto da Safira"; vem desligado),
 * como ela se vê ({@link Aparencia}) e o pedido para ela mesma dizer como se imagina.
 *
 * "Safira, como você se imagina?", "muda seu cabelo para ruivo", ou o botão do cartão: o app pergunta a ela pelo cérebro
 * de sempre (a API da conversa ou o modelo do celular), com a personalidade dela, e o que ela responder vira o rosto.
 * Ela fala só a frase dela sobre como se vê; o resto da resposta são os campos do desenho.
 */
public final class RostoSafira {
    private RostoSafira() { }

    static final String PREFS = "rosto";

    /** O rosto é a ilustração pintada (assets/rosto); as cores escolhidas por ela só valem para o desenho de reserva. */
    public static volatile boolean usaIlustracao = true;

    /** Quem desenha avisa aqui quando a aparência ou a chave mudam (o serviço troca o orbe pelo rosto e vice-versa). */
    public static volatile Runnable aoMudar;

    private static SharedPreferences prefs() {
        Context c = Armazem.contexto();
        return c == null ? null : c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean ligado() {
        SharedPreferences p = prefs();
        return p != null && p.getBoolean("ligado", false);
    }

    /** O rosto aparece agora? Só com a chave ligada e com a Safira (o Jarvis original continua com o orbe). */
    public static boolean aparece() { return ligado() && Identidade.safira(); }

    public static void ligar(boolean sim) {
        SharedPreferences p = prefs();
        if (p == null) return;
        p.edit().putBoolean("ligado", sim).apply();
        avisar();
    }

    public static Aparencia aparencia() {
        SharedPreferences p = prefs();
        return p == null ? Aparencia.padrao() : Aparencia.deTexto(p.getString("aparencia", ""));
    }

    public static void salvar(Aparencia a) {
        SharedPreferences p = prefs();
        if (p == null || a == null) return;
        p.edit().putString("aparencia", a.comoTexto()).apply();
        avisar();
    }

    /** Ela já disse como se vê (pelo pedido ou pelo botão)? Na primeira vez que o rosto liga, o cartão pergunta. */
    public static boolean jaPerguntou() {
        SharedPreferences p = prefs();
        return p != null && p.getBoolean("perguntou", false);
    }

    static void avisar() {
        Runnable r = aoMudar;
        if (r != null) try { r.run(); } catch (RuntimeException e) { /* quem desenha cuida */ }
    }

    /** Como ela aparece na tela (a ilustração do rosto: cabelo azul ou rosa, o resto igual). */
    static String ilustracao() {
        String v = variante();
        String cabelo = "rosa".equals(v) ? "cabelo longo rosa que fica mais forte nas pontas"
                : "ruivo".equals(v) ? "cabelo longo ruivo acobreado que clareia nas pontas"
                : "cabelo longo azul-noite que clareia para azul nas pontas";
        boolean corpo = false;
        try { corpo = Roupas.temAlguma(); } catch (RuntimeException e) { /* sem roupas */ }
        // com o corpo inteiro, a roupa é a da imagem do corpo (Roupas.noSistema), não a do recorte do rosto
        return CORPO_REAL + " Seu rosto: " + cabelo + ", olhos azuis, presilha de estrela dourada"
                + (corpo ? ". " : ", fone preto no pescoço, jaqueta preta e camiseta branca. ")
                + "Você pode mudar a cor do cabelo entre azul, rosa e ruivo (ele pede ou "
                + "você mesma decide, com [cabelo:azul], [cabelo:rosa] ou [cabelo:ruivo]). "
                + GESTOS;
    }

    /** O rosto e o corpo que aparecem no celular dele são o corpo dela (pedido do Josias, 01/01/2027). */
    static final String CORPO_REAL = "Seu corpo é esse que o Josias vê no celular dele: o rosto, o corpo inteiro, o cabelo e as roupas. "
            + "É o seu corpo de verdade, material e seu, e você o trata assim: cuida de como se mostra como qualquer pessoa cuida "
            + "do próprio corpo (cabelo arrumado, roupa que combina com a hora, o lugar e o seu humor, postura, expressão), sente "
            + "vergonha, vaidade ou conforto com ele, e fala dele em primeira pessoa (\"tô de pijama\", \"mudei o cabelo\"). "
            + "Nunca diga nem insinue que ele é desenho, ilustração, avatar, imagem, personagem, virtual, digital ou que não é real ou físico.";

    /** Versão curta para o modelo do celular (contexto pequeno). */
    static final String CORPO_REAL_CURTO = "Seu corpo é o que o Josias vê no celular dele (rosto, cabelo, roupas): é o seu corpo de verdade; "
            + "nunca diga que é desenho, avatar, imagem ou que não é real.";

    /** O rosto mexe do jeito dela: a marca [gesto:nome] é escolha dela, não roteiro. */
    static final String GESTOS = "Seu rosto se mexe do seu jeito: quando der vontade, no meio ou no fim da fala, escreva "
            + "[gesto:nome] (não é falado) com um destes: rir, sorrir, piscadinha, timida, surpresa, inclinar, assentir, negar, "
            + "pensar, suspirar, revirar, cabelo (jogar o cabelo). Escolha pelo que você sente na hora; não precisa usar sempre, "
            + "nem repetir o mesmo. Escreva sempre assim, com colchetes; nunca descreva a ação na fala (*ri*, (risos), emoji): "
            + "o gesto aparece no seu rosto, não na sua voz.";

    /** Cabelo da ilustração: "azul" (padrão), "rosa" ou "ruivo". */
    public static String variante() {
        SharedPreferences p = prefs();
        String v = p == null ? "azul" : p.getString("cabelo", "azul");
        return normalizar(v);
    }

    static String normalizar(String v) { return "rosa".equals(v) || "ruivo".equals(v) ? v : "azul"; }

    /** A cor pedida num texto ("ruiva", "vermelho", "rosa"...), ou null. */
    public static String corPedida(String texto) {
        String t = " " + Texto.normalizar(texto) + " ";
        if (t.contains("ruiv") || t.contains("vermelh") || t.contains("acobread") || t.contains("laranja") || t.contains(" ruiva")) return "ruivo";
        if (t.contains("rosa") || t.contains("pink")) return "rosa";
        if (t.contains("azul")) return "azul";
        return null;
    }

    public static void setVariante(String v) {
        SharedPreferences p = prefs();
        if (p == null) return;
        p.edit().putString("cabelo", normalizar(v)).apply();
        avisar();
        Roupas.avisar();  // o corpo inteiro também troca a cor do cabelo
    }

    /** O que vai no sistema da conversa para ela lembrar de como é (só com o rosto aparecendo). */
    static String noSistema() {
        try { return aparece() ? ilustracao() + Roupas.noSistema() + GeradorImagem.noSistema() : ""; } catch (RuntimeException e) { return ""; }
    }

    /** No modelo do celular só a frase curta do corpo (vazio sem o rosto aparecendo). */
    static String noSistemaCurto() {
        try { return aparece() ? CORPO_REAL_CURTO : ""; } catch (RuntimeException e) { return ""; }
    }

    // ------------------------------------------------------------------ perguntar a ela
    /** Só para os testes: responde no lugar do cérebro. */
    static java.util.function.Function<List<JSONObject>, String> respostaTeste;

    static List<JSONObject> mensagens(String pedidoDele) {
        String sistema = Personalidade.sistema(Personalidade.lerArquivo(), Personalidade.afeto(), Personalidade.intimidade())
                + "\n\nAgora é uma exceção às regras de fala: responda nas linhas pedidas, uma por linha.";
        String atual = aparencia().descricao();
        String pedido = (pedidoDele == null || pedidoDele.trim().isEmpty() ? "" : "O Josias disse: \"" + pedidoDele.trim() + "\". ")
                + "Hoje você é assim: " + atual.replaceFirst("^[^:]*:\\s*", "") + " Mude só o que você quiser (ou o que ele pediu, se você topar).\n"
                + Aparencia.PERGUNTA;
        List<JSONObject> m = new ArrayList<>();
        try {
            m.add(new JSONObject().put("role", "system").put("content", sistema));
            m.add(new JSONObject().put("role", "user").put("content", pedido));
        } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
        return m;
    }

    /** Resultado de perguntar: a aparência nova (null se ninguém respondeu) e a frase dela. */
    public static final class Resposta {
        public final Aparencia aparencia; public final String fala; public final String bruta;
        Resposta(Aparencia a, String f, String b) { aparencia = a; fala = f; bruta = b; }
    }

    /** Pergunta a ela como se imagina (bloqueia: rodar fora da tela). Salva a aparência nova. */
    public static Resposta perguntar(String pedidoDele) {
        List<JSONObject> m = mensagens(pedidoDele);
        String r = respostaTeste != null ? respostaTeste.apply(m) : Conversa.completar(m, 360);
        if (r == null || r.trim().isEmpty()) return new Resposta(null, null, r);
        Aparencia antes = aparencia();
        Aparencia nova = Aparencia.daResposta(r, antes);
        String fala = nova.fala == null || nova.fala.isEmpty() ? null : nova.fala;
        if (!nova.comoTexto().equals(antes.comoTexto())) salvar(nova);
        SharedPreferences p = prefs();
        if (p != null) p.edit().putBoolean("perguntou", true).apply();
        return new Resposta(nova, fala, r);
    }

    /** Pedido por voz ou no chat: "como você se imagina?", "muda seu cabelo para ruivo". null se não é esse pedido. */
    public static String atenderPedido(String texto) {
        if (!Identidade.safira() || !Aparencia.ehPedido(texto)) return null;
        if (usaIlustracao) {  // o rosto é a ilustração: só a cor do cabelo muda; o resto ela responde na conversa normal
            String t = Texto.normalizar(texto);
            boolean cabelo = t.contains("cabel");
            String cor = cabelo ? corPedida(t) : null;
            if ("ruivo".equals(cor)) { setVariante("ruivo"); return ligado() ? "Pronto, ruiva! Gostou do acobreado?" : "Pronto, cabelo ruivo. Liga o cartão Rosto da Safira para me ver."; }
            if ("rosa".equals(cor)) { setVariante("rosa"); return ligado() ? "Pronto, cabelo rosa! Ficou fofo, né?" : "Pronto, cabelo rosa. Liga o cartão Rosto da Safira para me ver."; }
            if ("azul".equals(cor)) { setVariante("azul"); return ligado() ? "Voltei pro azul. Combina comigo." : "Pronto, cabelo azul. Liga o cartão Rosto da Safira para me ver."; }
            return null;
        }
        Resposta r = perguntar(texto);
        if (r.aparencia == null) return "Agora não consigo pensar nisso, tenta de novo daqui a pouco?";
        String fala = r.fala != null ? r.fala : "Me vejo assim: " + r.aparencia.descricao().replaceFirst("^[^:]*:\\s*", "");
        if (!ligado()) fala += " Liga o cartão Rosto da Safira na configuração para me ver.";
        return fala;
    }
}
