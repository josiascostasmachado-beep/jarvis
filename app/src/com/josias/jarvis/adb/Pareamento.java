package com.josias.jarvis.adb;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;

/** "Parear o dispositivo com um código de pareamento" da Depuração sem fio, feito pelo próprio Jarvis.
 *  Segue o adb do AOSP (pairing_connection.cpp, pairing_auth.cpp, aes_128_gcm.cpp):
 *  TLS 1.3; senha = código de 6 dígitos + 64 bytes exportados do TLS (rótulo "adb-label\0");
 *  SPAKE2 (cliente = alice); AES-128-GCM com chave HKDF-SHA256 ("adb pairing_auth aes-128-gcm key");
 *  troca de PeerInfo de 8192 bytes (o nosso leva a chave pública; o do celular, o GUID dele). */
public final class Pareamento {
    /** Exporta material de chave do TLS (RFC 5705). No Android: android.net.ssl.SSLSockets (API 29+). */
    public interface Exportador { byte[] exportar(SSLSocket s, String rotulo, int tamanho) throws Exception; }

    public static final class CodigoErrado extends IOException {
        CodigoErrado() { super("código de pareamento errado (ou o celular fechou a janela do código)"); }
    }

    static final int TAM_PEER_INFO = 8192;
    private static final byte[] NOME_CLIENTE = "adb pair client\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] NOME_SERVIDOR = "adb pair server\0".getBytes(StandardCharsets.US_ASCII);

    private Pareamento() { }

    /** Pareia e devolve o GUID do celular (ex.: "adb-XXXX-yyyy"). Lança {@link CodigoErrado} se o código não confere. */
    public static String parear(String host, int porta, String codigo, ChaveAdb chave, String nome, Exportador exp) throws Exception {
        try (Socket cru = new Socket()) {
            cru.connect(new InetSocketAddress(host, porta), 10000);
            cru.setSoTimeout(20000);
            SSLContext ctx = SSLContext.getInstance("TLSv1.3");
            ctx.init(new KeyManager[]{chave.gerenteDeChave()}, new TrustManager[]{ChaveAdb.confiaEmTodos()}, new SecureRandom());
            try (SSLSocket s = (SSLSocket) ctx.getSocketFactory().createSocket(cru, host, porta, true)) {
                s.setUseClientMode(true);
                s.setEnabledProtocols(new String[]{"TLSv1.3"});
                s.startHandshake();
                byte[] ekm = exp.exportar(s, "adb-label\0", 64);
                byte[] cod = codigo.trim().getBytes(StandardCharsets.UTF_8);
                byte[] senha = new byte[cod.length + ekm.length];
                System.arraycopy(cod, 0, senha, 0, cod.length);
                System.arraycopy(ekm, 0, senha, cod.length, ekm.length);

                OutputStream out = s.getOutputStream();
                DataInputStream in = new DataInputStream(s.getInputStream());

                Spake2 sp = new Spake2(true, NOME_CLIENTE, NOME_SERVIDOR);
                escrever(out, 0, sp.gerar(senha, new SecureRandom()));
                byte[] dele = ler(in, 0);
                byte[] k;
                try { k = sp.processar(dele); } catch (IllegalArgumentException e) { throw new CodigoErrado(); }
                SecretKeySpec aes = new SecretKeySpec(hkdf(k, "adb pairing_auth aes-128-gcm key".getBytes(StandardCharsets.US_ASCII), 16), "AES");

                byte[] info = new byte[TAM_PEER_INFO];
                info[0] = 0;  // ADB_RSA_PUB_KEY
                byte[] pub = chave.chavePublicaAdb(nome).getBytes(StandardCharsets.UTF_8);
                if (pub.length > TAM_PEER_INFO - 2) throw new IOException("chave pública grande demais");
                System.arraycopy(pub, 0, info, 1, pub.length);
                escrever(out, 1, gcm(Cipher.ENCRYPT_MODE, aes, info));

                byte[] cifrado = ler(in, 1);
                byte[] claro;
                try { claro = gcm(Cipher.DECRYPT_MODE, aes, cifrado); } catch (javax.crypto.AEADBadTagException e) { throw new CodigoErrado(); }
                if (claro.length != TAM_PEER_INFO) throw new IOException("resposta do celular com tamanho estranho: " + claro.length);
                int fim = 1;
                while (fim < claro.length && claro[fim] != 0) fim++;
                return new String(claro, 1, fim - 1, StandardCharsets.UTF_8);
            }
        } catch (java.io.EOFException e) {
            // o adbd fecha a conexão quando o SPAKE2 dele não fecha com o nosso: quase sempre é o código
            throw new CodigoErrado();
        }
    }

    /** Cabeçalho: versão (1), tipo (0 = SPAKE2, 1 = PeerInfo), tamanho em 4 bytes big-endian. */
    private static void escrever(OutputStream out, int tipo, byte[] dados) throws IOException {
        int n = dados.length;
        out.write(new byte[]{1, (byte) tipo, (byte) (n >>> 24), (byte) (n >>> 16), (byte) (n >>> 8), (byte) n});
        out.write(dados);
        out.flush();
    }

    private static byte[] ler(DataInputStream in, int tipoEsperado) throws IOException {
        byte[] h = new byte[6];
        in.readFully(h);
        if (h[0] != 1) throw new IOException("versão do pareamento desconhecida: " + h[0]);
        if (h[1] != tipoEsperado) throw new IOException("pacote de pareamento inesperado: " + h[1]);
        int n = ((h[2] & 0xff) << 24) | ((h[3] & 0xff) << 16) | ((h[4] & 0xff) << 8) | (h[5] & 0xff);
        if (n <= 0 || n > 2 * TAM_PEER_INFO) throw new IOException("tamanho de pacote fora do normal: " + n);
        byte[] d = new byte[n];
        in.readFully(d);
        return d;
    }

    /** Uma chave, uma mensagem para cada lado: o nonce é o contador (0) em little-endian, 12 bytes. */
    private static byte[] gcm(int modo, SecretKeySpec chave, byte[] dados) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(modo, chave, new GCMParameterSpec(128, new byte[12]));
        return c.doFinal(dados);
    }

    /** HKDF-SHA256 sem sal (RFC 5869). Sal vazio no HMAC = 32 zeros. */
    static byte[] hkdf(byte[] ikm, byte[] info, int tam) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(new byte[32], "HmacSHA256"));
        byte[] prk = m.doFinal(ikm);
        m.init(new SecretKeySpec(prk, "HmacSHA256"));
        byte[] out = new byte[tam], t = new byte[0];
        int feito = 0;
        for (int i = 1; feito < tam; i++) {
            m.update(t);
            m.update(info);
            m.update((byte) i);
            t = m.doFinal();
            int n = Math.min(t.length, tam - feito);
            System.arraycopy(t, 0, out, feito, n);
            feito += n;
        }
        return out;
    }

}
