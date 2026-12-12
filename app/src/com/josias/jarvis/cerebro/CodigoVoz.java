package com.josias.jarvis.cerebro;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Código de voz: uma senha falada ("código" + a senha) que confirma só o envio de mensagens.
 * Pagar, pix, comprar e apagar continuam exigindo o toque em "Confirmar", porque quem estiver
 * perto pode ouvir a senha e repetir.
 *
 * A senha nunca é guardada: só um hash PBKDF2 com sal, nas preferências privadas do app (fora da
 * pasta memory/, que vai para o backup). Três erros seguidos travam o código até cadastrar outro.
 */
public final class CodigoVoz {
    public enum Resultado { CERTO, ERRADO, TRAVADO, SEM_CODIGO }

    /** Onde guardar sal, hash e erros. No celular são as preferências privadas; no teste, um mapa. */
    public interface Guarda {
        String ler(String chave);
        void gravar(String chave, String valor);  // valor null apaga
    }

    public static final int MAX_ERROS = 3;
    private static final int ITERACOES = 60_000;
    private static Guarda guarda;

    private CodigoVoz() { }

    public static synchronized void usar(Guarda g) { guarda = g; }

    /** Preferências privadas "seguranca" do app. */
    public static void usar(Context ctx) {
        final SharedPreferences p = ctx.getSharedPreferences("seguranca", Context.MODE_PRIVATE);
        usar(new Guarda() {
            public String ler(String chave) { return p.getString(chave, null); }
            public void gravar(String chave, String valor) {
                if (valor == null) p.edit().remove(chave).commit(); else p.edit().putString(chave, valor).commit();
            }
        });
    }

    /** O que a pessoa fala é comparado sem acento, sem pontuação e sem diferença de maiúsculas. */
    static String normalizar(String falado) { return Texto.normalizar(falado == null ? "" : falado); }

    /** Cadastra (ou troca) o código. Devolve o motivo da recusa, ou null se ficou salvo. */
    public static synchronized String definir(String codigo) {
        if (guarda == null) return "Não consegui guardar o código agora.";
        String n = normalizar(codigo);
        if (n.replace(" ", "").length() < 6) return "Use pelo menos 6 letras, de preferência duas palavras.";
        if (Cerebro.SIM_POR_VOZ.matcher(n).find() || Cerebro.CANCELAR_PEDIDO.matcher(n).find())
            return "Escolha palavras que você não fala no dia a dia com o Jarvis.";
        byte[] sal = new byte[16];
        new SecureRandom().nextBytes(sal);
        guarda.gravar("sal", Base64.getEncoder().encodeToString(sal));
        guarda.gravar("hash", Base64.getEncoder().encodeToString(hash(n, sal)));
        guarda.gravar("erros", "0");
        return null;
    }

    public static synchronized void apagar() {
        if (guarda == null) return;
        guarda.gravar("sal", null); guarda.gravar("hash", null); guarda.gravar("erros", null);
    }

    public static synchronized boolean ativo() { return guarda != null && guarda.ler("hash") != null; }

    public static synchronized boolean travado() { return ativo() && erros() >= MAX_ERROS; }

    public static synchronized int restantes() { return Math.max(0, MAX_ERROS - erros()); }

    private static int erros() {
        try { return Integer.parseInt(guarda.ler("erros")); } catch (RuntimeException e) { return 0; }
    }

    /** Confere o código falado. Cada erro conta; no terceiro, trava até cadastrar outro. */
    public static synchronized Resultado conferir(String falado) {
        if (!ativo()) return Resultado.SEM_CODIGO;
        if (travado()) return Resultado.TRAVADO;
        byte[] sal = Base64.getDecoder().decode(guarda.ler("sal"));
        byte[] certo = Base64.getDecoder().decode(guarda.ler("hash"));
        if (MessageDigest.isEqual(certo, hash(normalizar(falado), sal))) {
            guarda.gravar("erros", "0");
            return Resultado.CERTO;
        }
        guarda.gravar("erros", String.valueOf(erros() + 1));
        return travado() ? Resultado.TRAVADO : Resultado.ERRADO;
    }

    private static byte[] hash(String n, byte[] sal) {
        try {
            SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return f.generateSecret(new PBEKeySpec(n.toCharArray(), sal, ITERACOES, 256)).getEncoded();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("PBKDF2 indisponível", e);
        }
    }
}
