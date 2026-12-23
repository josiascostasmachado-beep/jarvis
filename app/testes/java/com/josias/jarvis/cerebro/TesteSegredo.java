package com.josias.jarvis.cerebro;

import org.json.JSONObject;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Teste fora do celular da chave da API cifrada (com uma chave AES em memória no lugar do Keystore).
 *  Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteSegredo {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static final class Memoria implements Segredo.Cifra {
        final SecretKey k;
        boolean quebrada = false;
        Memoria() throws Exception { KeyGenerator g = KeyGenerator.getInstance("AES"); g.init(256); k = g.generateKey(); }
        public byte[][] cifrar(byte[] claro) throws Exception {
            if (quebrada) throw new IllegalStateException("keystore fora");
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, k);
            byte[] ct = c.doFinal(claro); return new byte[][]{c.getIV(), ct};
        }
        public byte[] abrir(byte[] iv, byte[] ct) throws Exception {
            if (quebrada) throw new IllegalStateException("keystore fora");
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, iv));
            return c.doFinal(ct);
        }
    }

    public static void main(String[] a) throws Exception {
        Memoria m = new Memoria();
        Segredo.cifra = m;
        String chave = "xpl_teste_1234567890";
        String g = Segredo.fechar(chave);
        confere(Segredo.cifrado(g) && !g.contains(chave), "guardada cifrada (o texto da chave não aparece)");
        confere(Segredo.abrir(g).equals(chave), "abre de volta igual");
        confere(!Segredo.fechar(chave).equals(g), "IV novo a cada gravação");
        confere(Segredo.fechar(g).equals(g), "cifrar de novo o que já está cifrado não muda nada");
        confere(Segredo.abrir(chave).equals(chave), "chave antiga em texto puro continua valendo");
        confere(Segredo.fechar("").isEmpty() && Segredo.fechar(null).isEmpty() && Segredo.abrir(null).isEmpty(), "vazio continua vazio");
        confere(Segredo.abrir(Segredo.PREFIXO + "lixo").isEmpty(), "cifrado estragado vira vazio (colar de novo), sem derrubar");

        String perfis = new JSONObject().put("Luna", new JSONObject().put("url", "https://x/v1").put("chave", chave))
                .put("Groq", new JSONObject().put("url", "https://y/v1").put("chave", "")).toString();
        String mig = Segredo.migrarPerfis(perfis);
        JSONObject pj = new JSONObject(mig);
        confere(!mig.contains(chave) && Segredo.abrir(pj.getJSONObject("Luna").getString("chave")).equals(chave), "perfis antigos: chave passa a ficar cifrada");
        confere(pj.getJSONObject("Groq").getString("chave").isEmpty(), "perfil sem chave fica sem chave");
        confere(Segredo.migrarPerfis(mig).equals(mig), "migrar duas vezes não muda nada");
        confere(Segredo.migrarPerfis("{quebrado").equals("{quebrado"), "JSON ruim fica como estava");

        Provedor p = Provedor.de("Luna", pj.getJSONObject("Luna"));
        confere(p.chave.equals(chave), "o provedor recebe a chave aberta");
        confere(!p.comoJson().toString().contains(chave), "perfil salvo pelo provedor vai cifrado");

        m.quebrada = true;  // Keystore com defeito: não pode perder a chave
        confere(Segredo.fechar(chave).equals(chave), "Keystore fora: guarda como veio, sem perder");
        confere(Segredo.abrir(g).isEmpty(), "Keystore fora: não abre, mas não derruba");

        System.out.println(falhas == 0 ? "TesteSegredo: tudo certo" : "TesteSegredo: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
