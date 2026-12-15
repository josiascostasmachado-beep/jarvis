package com.josias.jarvis.adb;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.Provider;
import java.security.Security;
import java.util.Arrays;

import javax.net.ssl.SSLSocket;

/** Teste fora do celular do cliente ADB da Depuração sem fio (pareamento por código e conexão com shell).
 *  O outro lado é um adbd de mentira feito com o BoringSSL e o pairing_auth.cpp do AOSP (app/testes/adb/servidor.cc),
 *  então o SPAKE2, o HKDF, o AES-GCM e o formato dos pacotes são conferidos contra o código de verdade.
 *  Rodar: app/testes/teste_adb.sh (compila o servidor e baixa o Conscrypt, que exporta o material de chave do TLS no PC). */
public class TesteAdb {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static Process servidor;
    static BufferedReader saidaServidor;

    static void subir(String... args) throws Exception {
        servidor = new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        saidaServidor = new BufferedReader(new InputStreamReader(servidor.getInputStream(), StandardCharsets.UTF_8));
        String l = saidaServidor.readLine();
        if (!"PRONTO".equals(l)) throw new RuntimeException("servidor não subiu: " + l);
    }

    static String resposta() throws Exception {
        String l = saidaServidor.readLine();
        servidor.waitFor();
        return l;
    }

    public static void main(String[] a) throws Exception {
        String bin = a[0], cert = a[1], chavePem = a[2];
        // TLS com exportação de material de chave: no Android é o Conscrypt do sistema; aqui, o conscrypt-openjdk
        Provider conscrypt = (Provider) Class.forName("org.conscrypt.Conscrypt").getMethod("newProvider").invoke(null);
        Security.insertProviderAt(conscrypt, 1);
        Method exportar = Class.forName("org.conscrypt.Conscrypt").getMethod("exportKeyingMaterial", SSLSocket.class, String.class, byte[].class, int.class);
        Pareamento.Exportador exp = (s, rotulo, n) -> (byte[]) exportar.invoke(null, s, rotulo, null, n);

        // ---- matemática
        confere(Arrays.equals(Ed25519.codificar(Ed25519.BASE), Spake2.hex("5866666666666666666666666666666666666666666666666666666666666666")), "ponto base");
        confere(Ed25519.iguais(Ed25519.multiplicar(Ed25519.BASE, Ed25519.L), Ed25519.ZERO), "L·B = 0");
        confere(Ed25519.decodificar(Spake2.M).x.toString().equals("31406539342727633121250288103050113562375374900226415211311216773867585644232"), "ponto M do BoringSSL");
        confere(Ed25519.decodificar(Spake2.N).y.toString().equals("54629554431565467720832445949441049581317094546788069926228343916274969994000"), "ponto N do BoringSSL");
        // HKDF-SHA256, caso 3 da RFC 5869 (sem sal, sem info)
        byte[] okm = Pareamento.hkdf(Spake2.hex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"), new byte[0], 42);
        confere(Arrays.equals(okm, Spake2.hex("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8")), "HKDF (RFC 5869 caso 3)");

        ChaveAdb chave = ChaveAdb.nova();
        ChaveAdb volta = ChaveAdb.de(chave.privadaPkcs8(), chave.certificadoDer());
        confere(volta.chavePublicaAdb("x").equals(chave.chavePublicaAdb("x")), "chave guardada e recarregada é a mesma");
        chave.certificado.verify(chave.certificado.getPublicKey());
        confere(chave.certificado.getSubjectX500Principal().getName().contains("Jarvis"), "certificado autoassinado válido");

        int porta = 47000 + (int) (Math.random() * 1000);
        // ---- pareamento com o código certo
        subir(bin, "pareamento", "" + porta, "482913", cert, chavePem);
        String guid = Pareamento.parear("127.0.0.1", porta, "482913", chave, "jarvis@teste", exp);
        String r = resposta();
        confere("adb-TESTE123-AbCdEf".equals(guid), "pareou e recebeu o GUID do celular: " + guid);
        confere(r != null && r.startsWith("PAREADO tipo=0 ") && r.endsWith(" jarvis@teste"), "o celular recebeu a chave pública");
        String pub = r == null ? "" : r.substring("PAREADO tipo=0 ".length());
        confere(pub.equals(chave.chavePublicaAdb("jarvis@teste")), "chave pública chegou inteira");

        // ---- pareamento com o código errado
        subir(bin, "pareamento", "" + (porta + 1), "482913", cert, chavePem);
        boolean errado = false;
        try { Pareamento.parear("127.0.0.1", porta + 1, "111111", chave, "jarvis@teste", exp); }
        catch (Pareamento.CodigoErrado e) { errado = true; }
        r = resposta();
        confere(errado, "código errado vira CodigoErrado");
        confere(r != null && r.startsWith("FALHOU"), "o celular também recusou: " + r);

        // ---- conexão com a chave pareada e comandos
        subir(bin, "conexao", "" + (porta + 2), pub, cert, chavePem);
        try (ConexaoAdb c = ConexaoAdb.conectar("127.0.0.1", porta + 2, chave)) {
            confere(c.banner.startsWith("device::") && c.banner.contains("features=shell_v2"), "CNXN do celular: " + c.banner);
            ConexaoAdb.Resultado oi = c.shell("echo oi", 5000);
            confere(oi.ok() && oi.saida.equals("oi\n"), "shell: " + oi);
            ConexaoAdb.Resultado f = c.shell("false", 5000);
            confere(f.codigo == 1 && f.erro.equals("deu erro\n"), "código de saída e erro separados: " + f);
            ConexaoAdb.Resultado g = c.shell("grande", 5000);
            confere(g.ok() && g.saida.length() == 300000, "saída grande em vários pedaços: " + g.saida.length());
            // atualizar o Jarvis: o APK vai pela entrada do "cmd package install -S", em pedaços com controle de fluxo
            byte[] apk = new byte[1_000_003];
            new java.util.Random(3).nextBytes(apk);
            int soma = 0;
            for (byte x : apk) soma = soma * 31 + (x & 0xff);
            String inst = c.exec("cmd package install -r -S " + apk.length, new java.io.ByteArrayInputStream(apk), 20000).trim();
            confere(inst.equals("Success soma=" + Integer.toUnsignedString(soma)), "instalar APK pela entrada (1 MB): " + inst);
            ConexaoAdb.Resultado depois = c.shell("echo oi", 5000);
            confere(depois.ok() && depois.saida.equals("oi\n"), "shell segue funcionando depois do exec");
        }
        r = resposta();
        confere("FIM comandos=5".equals(r), "o celular atendeu 5 comandos: " + r);

        // ---- conexão com outra chave (não pareada)
        subir(bin, "conexao", "" + (porta + 3), pub, cert, chavePem);
        boolean recusou = false;
        try (ConexaoAdb c = ConexaoAdb.conectar("127.0.0.1", porta + 3, ChaveAdb.nova())) { c.shell("echo oi", 3000); }
        catch (ConexaoAdb.NaoAutorizado e) { recusou = true; }
        resposta();
        confere(recusou, "chave não pareada é recusada (NaoAutorizado)");

        System.out.println(falhas == 0 ? "TUDO CERTO" : falhas + " FALHA(S)");
        System.exit(falhas == 0 ? 0 : 1);
    }
}
