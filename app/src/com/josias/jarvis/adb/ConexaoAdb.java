package com.josias.jarvis.adb;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;

/** Cliente ADB mínimo pela Depuração sem fio (o "adb connect" + "adb shell"), em uma conexão TCP com TLS.
 *  Protocolo (AOSP adb.h, adb.cpp): CNXN em claro, o adbd responde STLS, o cliente responde STLS e faz o TLS 1.3
 *  apresentando a chave pareada; depois o adbd manda o CNXN dele. Comandos: serviço "shell,v2,raw:" (saída, erro e
 *  código de saída separados) e "exec:" (sem shell, com entrada, para instalar APK).
 *  Um comando por vez (synchronized): o Jarvis não precisa de mais. */
public final class ConexaoAdb implements Closeable {
    static final int CNXN = 0x4e584e43, OPEN = 0x4e45504f, OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257,
            STLS = 0x534c5453, AUTH = 0x48545541;
    static final int VERSAO = 0x01000001, VERSAO_STLS = 0x01000000, MAX_DADOS = 256 * 1024;

    /** Resultado de um comando do shell. */
    public static final class Resultado {
        public final int codigo;
        public final String saida, erro;
        Resultado(int codigo, String saida, String erro) { this.codigo = codigo; this.saida = saida; this.erro = erro; }
        public boolean ok() { return codigo == 0; }
        @Override public String toString() { return "código " + codigo + (saida.isEmpty() ? "" : ", saída: " + saida.trim()) + (erro.isEmpty() ? "" : ", erro: " + erro.trim()); }
    }

    /** O adbd recusou a chave (não pareada, revogada, ou o adbd quer a autorização antiga do USB). */
    public static final class NaoAutorizado extends IOException {
        NaoAutorizado(String m) { super(m); }
    }

    private final Socket cru;
    private final SSLSocket tls;
    private final DataInputStream in;
    private final OutputStream out;
    private int proximoId = 1;
    private int maxDados = 4096;
    public final String banner;

    private ConexaoAdb(Socket cru, SSLSocket tls, String banner, int maxDados) throws IOException {
        this.cru = cru;
        this.tls = tls;
        this.in = new DataInputStream(tls.getInputStream());
        this.out = tls.getOutputStream();
        this.banner = banner;
        this.maxDados = Math.max(4096, Math.min(maxDados, MAX_DADOS));
    }

    public static ConexaoAdb conectar(String host, int porta, ChaveAdb chave) throws Exception {
        Socket cru = new Socket();
        try {
            cru.connect(new InetSocketAddress(host, porta), 5000);
            cru.setSoTimeout(15000);
            cru.setTcpNoDelay(true);
            DataInputStream ci = new DataInputStream(cru.getInputStream());
            OutputStream co = cru.getOutputStream();
            enviar(co, CNXN, VERSAO, MAX_DADOS, "host::features=shell_v2,cmd\0".getBytes(StandardCharsets.UTF_8));
            Msg m = receber(ci);
            if (m.cmd == AUTH) throw new NaoAutorizado("o adbd pediu a autorização do USB, não TLS: a porta não é a da Depuração sem fio");
            if (m.cmd != STLS) throw new IOException("resposta inesperada do adbd: " + nome(m.cmd));
            enviar(co, STLS, VERSAO_STLS, 0, new byte[0]);

            SSLContext ctx = SSLContext.getInstance("TLSv1.3");
            ctx.init(new KeyManager[]{chave.gerenteDeChave()}, new TrustManager[]{ChaveAdb.confiaEmTodos()}, new SecureRandom());
            SSLSocket s = (SSLSocket) ctx.getSocketFactory().createSocket(cru, host, porta, true);
            s.setUseClientMode(true);
            s.setEnabledProtocols(new String[]{"TLSv1.3"});
            try {
                s.startHandshake();
                // no TLS 1.3 a recusa do certificado do cliente só aparece na primeira leitura
                Msg c = receber(new DataInputStream(s.getInputStream()));
                if (c.cmd != CNXN) throw new IOException("depois do TLS o adbd mandou " + nome(c.cmd));
                return new ConexaoAdb(cru, s, new String(c.dados, StandardCharsets.UTF_8).trim(), c.a1);
            } catch (javax.net.ssl.SSLException | java.io.EOFException e) {
                throw new NaoAutorizado("o celular recusou a chave do Jarvis (pareie de novo): " + e.getMessage());
            }
        } catch (Exception e) {
            try { cru.close(); } catch (IOException ignorada) { }
            throw e;
        }
    }

    public boolean aberta() { return !tls.isClosed() && !cru.isClosed(); }

    @Override public void close() {
        try { tls.close(); } catch (IOException e) { }
        try { cru.close(); } catch (IOException e) { }
    }

    /** Roda um comando no shell do celular (usuário "shell", o mesmo do adb e do Shizuku). */
    public synchronized Resultado shell(String comando, int timeoutMs) throws IOException {
        byte[] bruto = abrirEColetar("shell,v2,raw:" + comando, null, timeoutMs);
        ByteArrayOutputStream saida = new ByteArrayOutputStream(), erro = new ByteArrayOutputStream();
        int codigo = -1, i = 0;
        while (i + 5 <= bruto.length) {
            int id = bruto[i];
            int n = (bruto[i + 1] & 0xff) | ((bruto[i + 2] & 0xff) << 8) | ((bruto[i + 3] & 0xff) << 16) | ((bruto[i + 4] & 0xff) << 24);
            i += 5;
            if (n < 0 || i + n > bruto.length) break;
            if (id == 1) saida.write(bruto, i, n);
            else if (id == 2) erro.write(bruto, i, n);
            else if (id == 3 && n >= 1) codigo = bruto[i] & 0xff;
            i += n;
        }
        return new Resultado(codigo, saida.toString("UTF-8"), erro.toString("UTF-8"));
    }

    /** Roda um programa sem shell, mandando {@code entrada} (ex.: o APK para "cmd package install -S tamanho"). */
    public synchronized String exec(String comando, InputStream entrada, int timeoutMs) throws IOException {
        return new String(abrirEColetar("exec:" + comando, entrada, timeoutMs), StandardCharsets.UTF_8);
    }

    private byte[] abrirEColetar(String servico, InputStream entrada, int timeoutMs) throws IOException {
        int meu = proximoId++;
        tls.setSoTimeout(timeoutMs);
        enviar(out, OPEN, meu, 0, (servico + "\0").getBytes(StandardCharsets.UTF_8));
        int dele = 0;
        // espera o OKAY do OPEN
        while (true) {
            Msg m = receberTls();
            if (m.a1 != meu) continue;  // sobras de comandos anteriores
            if (m.cmd == OKAY) { dele = m.a0; break; }
            if (m.cmd == CLSE) throw new IOException("o adbd recusou o serviço \"" + servico + "\"");
        }
        if (entrada != null) {
            byte[] buf = new byte[maxDados];
            int r;
            while ((r = entrada.read(buf)) > 0) {
                byte[] pedaco = new byte[r];
                System.arraycopy(buf, 0, pedaco, 0, r);
                enviar(out, WRTE, meu, dele, pedaco);
                // controle de fluxo: espera o OKAY antes do próximo pedaço (respondendo o que chegar no caminho)
                while (true) {
                    Msg m = receberTls();
                    if (m.a1 != meu) continue;
                    if (m.cmd == OKAY) break;
                    if (m.cmd == WRTE) { enviar(out, OKAY, meu, dele, new byte[0]); continue; }
                    if (m.cmd == CLSE) throw new IOException("o adbd fechou antes de receber tudo");
                }
            }
        }
        ByteArrayOutputStream tudo = new ByteArrayOutputStream();
        try {
            while (true) {
                Msg m = receberTls();
                if (m.a1 != meu) continue;
                if (m.cmd == WRTE) {
                    tudo.write(m.dados, 0, m.dados.length);
                    enviar(out, OKAY, meu, dele, new byte[0]);
                } else if (m.cmd == CLSE) {
                    enviar(out, CLSE, meu, dele, new byte[0]);
                    break;
                }
            }
        } catch (SocketTimeoutException e) {
            try { enviar(out, CLSE, meu, dele, new byte[0]); } catch (IOException ignorada) { }
            throw new IOException("o comando passou de " + (timeoutMs / 1000) + " s");
        }
        return tudo.toByteArray();
    }

    private Msg receberTls() throws IOException { return receber(in); }

    // ------------------------------------------------------------------ mensagens (24 bytes, little-endian)
    static final class Msg {
        int cmd, a0, a1;
        byte[] dados;
    }

    static void enviar(OutputStream o, int cmd, int a0, int a1, byte[] dados) throws IOException {
        int soma = 0;
        for (byte b : dados) soma += b & 0xff;
        byte[] h = new byte[24 + dados.length];
        int[] campos = {cmd, a0, a1, dados.length, soma, ~cmd};
        for (int i = 0; i < 6; i++) for (int j = 0; j < 4; j++) h[4 * i + j] = (byte) (campos[i] >>> (8 * j));
        System.arraycopy(dados, 0, h, 24, dados.length);
        synchronized (o) { o.write(h); o.flush(); }
    }

    static Msg receber(DataInputStream i) throws IOException {
        byte[] h = new byte[24];
        i.readFully(h);
        int[] c = new int[6];
        for (int k = 0; k < 6; k++) c[k] = (h[4 * k] & 0xff) | ((h[4 * k + 1] & 0xff) << 8) | ((h[4 * k + 2] & 0xff) << 16) | ((h[4 * k + 3] & 0xff) << 24);
        if (c[5] != ~c[0]) throw new IOException("mensagem do adbd corrompida");
        if (c[3] < 0 || c[3] > 16 * 1024 * 1024) throw new IOException("mensagem grande demais: " + c[3]);
        Msg m = new Msg();
        m.cmd = c[0]; m.a0 = c[1]; m.a1 = c[2];
        m.dados = new byte[c[3]];
        i.readFully(m.dados);
        return m;
    }

    static String nome(int cmd) {
        byte[] b = {(byte) cmd, (byte) (cmd >>> 8), (byte) (cmd >>> 16), (byte) (cmd >>> 24)};
        return new String(b, StandardCharsets.US_ASCII);
    }
}
