package com.josias.jarvis.cerebro;

import android.content.SharedPreferences;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Base64;
import java.util.Iterator;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** A chave da API (e a dos perfis salvos) guardada cifrada nas preferências: AES-GCM com a chave no Android Keystore,
 *  que não sai do celular. Valor guardado: "cofre1:" + iv + ":" + cifrado (base64). Um valor sem o prefixo é de
 *  antes (texto puro) e continua valendo até ser regravado. Se o Keystore falhar, nunca perde a chave: guarda como
 *  veio e tenta de novo depois. */
public final class Segredo {
    private Segredo() { }
    static final String PREFIXO = "cofre1:";
    private static final String TAG = "JarvisSegredo";

    /** Cifra de verdade no app (Keystore); nos testes, uma chave em memória. */
    public interface Cifra {
        /** Devolve {iv, cifrado}. */
        byte[][] cifrar(byte[] claro) throws Exception;
        byte[] abrir(byte[] iv, byte[] cifrado) throws Exception;
    }

    static final class CifraKeystore implements Cifra {
        private static final String ALIAS = "jarvis_chave_api";
        private static SecretKey chave() throws Exception {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
            KeyGenerator g = KeyGenerator.getInstance("AES", "AndroidKeyStore");
            g.init(new android.security.keystore.KeyGenParameterSpec.Builder(ALIAS,
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT | android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build());
            return g.generateKey();
        }
        public byte[][] cifrar(byte[] claro) throws Exception {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, chave());
            byte[] ct = c.doFinal(claro);
            return new byte[][]{c.getIV(), ct};
        }
        public byte[] abrir(byte[] iv, byte[] ct) throws Exception {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, chave(), new GCMParameterSpec(128, iv));
            return c.doFinal(ct);
        }
    }

    static volatile Cifra cifra = new CifraKeystore();

    public static boolean cifrado(String guardado) { return guardado != null && guardado.startsWith(PREFIXO); }

    /** Para guardar: o valor cifrado (ou, se o Keystore falhar, o próprio valor, para não perder a chave). */
    public static String fechar(String claro) {
        if (claro == null || claro.isEmpty() || cifrado(claro)) return claro == null ? "" : claro;
        try {
            byte[][] r = cifra.cifrar(claro.getBytes(StandardCharsets.UTF_8));
            Base64.Encoder b = Base64.getEncoder();
            return PREFIXO + b.encodeToString(r[0]) + ":" + b.encodeToString(r[1]);
        } catch (Throwable e) {
            log("não consegui cifrar a chave (fica como está): " + e.getClass().getSimpleName());
            return claro;
        }
    }

    /** Para usar: o valor aberto. Valor antigo em texto puro passa igual; cifrado que não abre vira "" (colar de novo). */
    public static String abrir(String guardado) {
        if (guardado == null) return "";
        if (!cifrado(guardado)) return guardado;
        try {
            String resto = guardado.substring(PREFIXO.length());
            int i = resto.indexOf(':');
            if (i < 0) return "";
            Base64.Decoder d = Base64.getDecoder();
            return new String(cifra.abrir(d.decode(resto.substring(0, i)), d.decode(resto.substring(i + 1))), StandardCharsets.UTF_8);
        } catch (Throwable e) {
            log("não consegui abrir a chave guardada: " + e.getClass().getSimpleName());
            return "";
        }
    }

    /** Regrava cifradas a chave da API e as dos perfis que ainda estão em texto puro (versões antigas do app). */
    public static void migrar(SharedPreferences api) {
        try {
            SharedPreferences.Editor ed = api.edit();
            boolean mudou = false;
            String c = api.getString("chave", "");
            String f = fechar(c);
            if (!f.equals(c)) { ed.putString("chave", f); mudou = true; }
            String ps = api.getString("perfis", "");
            if (!ps.isEmpty()) {
                String novo = migrarPerfis(ps);
                if (!novo.equals(ps)) { ed.putString("perfis", novo); mudou = true; }
            }
            if (mudou) ed.apply();
        } catch (Throwable e) { log("migrar: " + e.getClass().getSimpleName()); }  // nunca derrubar o app por isso
    }

    /** O JSON dos perfis com cada "chave" cifrada; devolve o mesmo texto se nada mudou ou se não deu para ler. */
    static String migrarPerfis(String json) {
        try {
            JSONObject perfis = new JSONObject(json);
            boolean mudou = false;
            for (Iterator<String> k = perfis.keys(); k.hasNext(); ) {
                JSONObject p = perfis.optJSONObject(k.next());
                if (p == null) continue;
                String c = p.optString("chave", ""), f = fechar(c);
                if (!f.equals(c)) { p.put("chave", f); mudou = true; }
            }
            return mudou ? perfis.toString() : json;
        } catch (Exception e) { return json; }
    }

    private static void log(String m) { try { android.util.Log.w(TAG, m); } catch (Throwable t) { System.err.println(TAG + ": " + m); } }
}
