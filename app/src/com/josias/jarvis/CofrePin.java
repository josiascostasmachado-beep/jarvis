package com.josias.jarvis;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import com.josias.jarvis.cerebro.Desbloqueio;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** O PIN do celular cifrado com AES-GCM; a chave fica no Android Keystore (não sai do aparelho, não vai no backup).
 *  A chave não exige o celular desbloqueado: precisa abrir o PIN justamente com a tela bloqueada. */
final class CofrePin implements Desbloqueio.Cofre {
    private static final String ALIAS = "jarvis_pin_desbloqueio";
    private final SharedPreferences p;

    CofrePin(Context ctx) { p = ctx.getSharedPreferences("seguranca", Context.MODE_PRIVATE); }

    private static SecretKey chave() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return g.generateKey();
    }

    @Override public void guardar(String pin) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, chave());
        byte[] ct = c.doFinal(pin.getBytes(StandardCharsets.UTF_8));
        p.edit().putString("pin_iv", Base64.getEncoder().encodeToString(c.getIV()))
                .putString("pin_ct", Base64.getEncoder().encodeToString(ct)).commit();
    }

    @Override public String abrir() throws Exception {
        String iv = p.getString("pin_iv", null), ct = p.getString("pin_ct", null);
        if (iv == null || ct == null) return null;
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, chave(), new GCMParameterSpec(128, Base64.getDecoder().decode(iv)));
        return new String(c.doFinal(Base64.getDecoder().decode(ct)), StandardCharsets.UTF_8);
    }

    @Override public void apagar() {
        p.edit().remove("pin_iv").remove("pin_ct").commit();
        try { KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null); ks.deleteEntry(ALIAS); } catch (Exception e) { }
    }

    @Override public boolean tem() { return p.getString("pin_ct", null) != null; }

    /** Liga o desbloqueio por voz às preferências privadas "seguranca" e a este cofre. */
    static void usar(Context ctx) {
        final SharedPreferences s = ctx.getSharedPreferences("seguranca", Context.MODE_PRIVATE);
        Desbloqueio.usar(new com.josias.jarvis.cerebro.CodigoVoz.Guarda() {
            public String ler(String k) { return s.getString(k, null); }
            public void gravar(String k, String v) { if (v == null) s.edit().remove(k).commit(); else s.edit().putString(k, v).commit(); }
        }, new CofrePin(ctx));
    }
}
