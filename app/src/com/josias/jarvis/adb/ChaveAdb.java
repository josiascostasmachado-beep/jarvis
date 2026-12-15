package com.josias.jarvis.adb;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAKeyGenParameterSpec;
import java.io.ByteArrayInputStream;
import java.text.SimpleDateFormat;
import java.util.Base64;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509ExtendedTrustManager;

/** A identidade do Jarvis como "computador" do ADB: chave RSA 2048 (a mesma ideia do ~/.android/adbkey),
 *  o certificado autoassinado que vai no TLS e a chave pública no formato que o adbd guarda em adb_keys. */
public final class ChaveAdb {
    public final PrivateKey privada;
    public final X509Certificate certificado;
    final RSAPublicKey publica;

    private ChaveAdb(PrivateKey privada, X509Certificate certificado) {
        this.privada = privada;
        this.certificado = certificado;
        this.publica = (RSAPublicKey) certificado.getPublicKey();
    }

    /** Chave nova (leva um ou dois segundos no celular). */
    public static ChaveAdb nova() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(new RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4));
        KeyPair kp = g.generateKeyPair();
        return new ChaveAdb(kp.getPrivate(), autoassinado(kp));
    }

    /** Recria a partir do que foi guardado ({@link #privadaPkcs8()} e {@link #certificadoDer()}). */
    public static ChaveAdb de(byte[] pkcs8, byte[] certDer) throws Exception {
        PrivateKey pk = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
        X509Certificate c = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(certDer));
        return new ChaveAdb(pk, c);
    }

    public byte[] privadaPkcs8() { return privada.getEncoded(); }

    public byte[] certificadoDer() throws Exception { return certificado.getEncoded(); }

    /** "BASE64 nome", como uma linha do adb_keys. É o que aparece em Dispositivos pareados. */
    public String chavePublicaAdb(String nome) {
        BigInteger n = publica.getModulus();
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        long n0inv = r32.subtract(n.mod(r32).modInverse(r32)).mod(r32).longValue();
        BigInteger rr = BigInteger.ONE.shiftLeft(4096).mod(n);
        byte[] b = new byte[4 + 4 + 256 + 256 + 4];
        le32(b, 0, 64);
        le32(b, 4, n0inv);
        System.arraycopy(Ed25519.paraLE(n, 256), 0, b, 8, 256);
        System.arraycopy(Ed25519.paraLE(rr, 256), 0, b, 264, 256);
        le32(b, 520, publica.getPublicExponent().longValue());
        return Base64.getEncoder().encodeToString(b) + " " + nome;
    }

    private static void le32(byte[] b, int o, long v) { for (int i = 0; i < 4; i++) b[o + i] = (byte) (v >>> (8 * i)); }

    // ------------------------------------------------------------------ TLS
    /** Apresenta sempre esta chave e este certificado (o adbd confere a chave pública com a que foi pareada). */
    X509ExtendedKeyManager gerenteDeChave() {
        final X509Certificate[] cadeia = {certificado};
        return new X509ExtendedKeyManager() {
            public String[] getClientAliases(String t, Principal[] i) { return new String[]{"jarvis"}; }
            public String chooseClientAlias(String[] t, Principal[] i, Socket s) { return "jarvis"; }
            public String chooseEngineClientAlias(String[] t, Principal[] i, SSLEngine e) { return "jarvis"; }
            public String[] getServerAliases(String t, Principal[] i) { return null; }
            public String chooseServerAlias(String t, Principal[] i, Socket s) { return null; }
            public X509Certificate[] getCertificateChain(String a) { return cadeia; }
            public PrivateKey getPrivateKey(String a) { return privada; }
        };
    }

    /** O certificado do adbd é autoassinado e muda; o ADB não confere (no pareamento quem garante é o SPAKE2;
     *  na conexão, o celular é este mesmo aparelho, em 127.0.0.1). */
    static X509ExtendedTrustManager confiaEmTodos() {
        return new X509ExtendedTrustManager() {
            public void checkClientTrusted(X509Certificate[] c, String a, Socket s) { }
            public void checkServerTrusted(X509Certificate[] c, String a, Socket s) { }
            public void checkClientTrusted(X509Certificate[] c, String a, SSLEngine e) { }
            public void checkServerTrusted(X509Certificate[] c, String a, SSLEngine e) { }
            public void checkClientTrusted(X509Certificate[] c, String a) { }
            public void checkServerTrusted(X509Certificate[] c, String a) { }
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
    }

    // ------------------------------------------------------------------ certificado X.509 mínimo (DER à mão)
    private static X509Certificate autoassinado(KeyPair kp) throws Exception {
        byte[] algSha256Rsa = seq(oid(new int[]{1, 2, 840, 113549, 1, 1, 11}), new byte[]{0x05, 0x00});
        byte[] nome = seq(set(seq(oid(new int[]{2, 5, 4, 3}), tlv(0x0c, "Jarvis".getBytes(StandardCharsets.UTF_8)))));
        SimpleDateFormat f = new SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        byte[] validade = seq(tlv(0x17, f.format(new Date(System.currentTimeMillis() - 86400000L)).getBytes(StandardCharsets.US_ASCII)),
                tlv(0x17, "491231235959Z".getBytes(StandardCharsets.US_ASCII)));
        byte[] tbs = seq(tlv(0xa0, tlv(0x02, new byte[]{2})),          // versão 3
                tlv(0x02, BigInteger.valueOf(System.currentTimeMillis()).toByteArray()),
                algSha256Rsa, nome, validade, nome, kp.getPublic().getEncoded());
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(kp.getPrivate());
        s.update(tbs);
        byte[] assinatura = s.sign();
        byte[] bits = new byte[assinatura.length + 1];
        System.arraycopy(assinatura, 0, bits, 1, assinatura.length);
        byte[] der = seq(tbs, algSha256Rsa, tlv(0x03, bits));
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(der));
    }

    private static byte[] tlv(int tag, byte[] v) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(tag);
        int n = v.length;
        if (n < 128) o.write(n);
        else if (n < 256) { o.write(0x81); o.write(n); }
        else if (n < 65536) { o.write(0x82); o.write(n >> 8); o.write(n); }
        else { o.write(0x83); o.write(n >> 16); o.write(n >> 8); o.write(n); }
        o.write(v, 0, v.length);
        return o.toByteArray();
    }

    private static byte[] juntar(byte[]... partes) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : partes) o.write(p, 0, p.length);
        return o.toByteArray();
    }

    private static byte[] seq(byte[]... partes) { return tlv(0x30, juntar(partes)); }

    private static byte[] set(byte[]... partes) { return tlv(0x31, juntar(partes)); }

    private static byte[] oid(int[] arcos) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(arcos[0] * 40 + arcos[1]);
        for (int i = 2; i < arcos.length; i++) {
            int v = arcos[i];
            byte[] t = new byte[5];
            int k = 0;
            do { t[k++] = (byte) (v & 0x7f); v >>>= 7; } while (v != 0);
            for (int j = k - 1; j >= 0; j--) o.write(t[j] | (j > 0 ? 0x80 : 0));
        }
        return tlv(0x06, o.toByteArray());
    }
}
