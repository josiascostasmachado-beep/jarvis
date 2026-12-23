package com.josias.jarvis.cerebro;

import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

/** Teste fora do celular do {@link Atualizador}: Release, versões, rota por voz, download com redirecionamento (o token
 *  não vai para o endereço do download), sha256, chave de assinatura e o pedido de confirmação.
 *  Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteAtualizador {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static final String SHA_A = "0123456789abcdef0123456789abcdef01234567";

    static String release(String commit, String quando, String corpo, String url, long tamanho, String digest) {
        return "{\"tag_name\":\"apk-mais-recente\",\"target_commitish\":\"" + commit + "\",\"published_at\":\"" + quando + "\","
                + "\"body\":\"" + corpo + "\",\"assets\":[{\"name\":\"outro.txt\",\"url\":\"x\",\"size\":1},"
                + "{\"name\":\"jarvis.apk\",\"url\":\"" + url + "\",\"size\":" + tamanho
                + (digest == null ? "" : ",\"digest\":\"" + digest + "\"") + "}]}";
    }

    public static void main(String[] a) throws Exception {
        // ---- Release
        Atualizador.Release r = Atualizador.lerRelease(release(SHA_A, "2026-12-15T13:00:00Z",
                "Compilado do commit 0123456 (versionCode 29900000).", "https://api.github.com/repos/x/y/releases/assets/9", 1234,
                "sha256:" + "AB".repeat(32)));
        confere(r.commit.equals(SHA_A), "commit da Release");
        confere(r.versionCode == 29900000L, "versionCode lido das notas");
        confere(r.tamanho == 1234 && r.urlAsset.endsWith("/assets/9"), "asset jarvis.apk (pula os outros)");
        confere(r.sha256.equals("ab".repeat(32)), "sha256 do digest, em minúsculas");
        confere(r.publicadaMs == java.time.Instant.parse("2026-12-15T13:00:00Z").toEpochMilli(), "data de publicação");
        confere(r.curto().equals("0123456"), "commit curto");
        Atualizador.Release semDigest = Atualizador.lerRelease(release("main", "", "", "u", 5, null));
        confere(semDigest.commit.isEmpty() && semDigest.sha256.isEmpty() && semDigest.versionCode == 0 && semDigest.publicadaMs == 0,
                "Release antiga: sem commit (\"main\"), sem digest, sem versionCode");
        boolean lancou = false;
        try { Atualizador.lerRelease("{\"assets\":[{\"name\":\"outro.apk\",\"url\":\"u\"}]}"); } catch (org.json.JSONException e) { lancou = true; }
        confere(lancou, "sem jarvis.apk na Release: erro");

        // ---- versão instalada
        Atualizador.Versao v = Atualizador.lerVersao("commit=fedcba9876543210fedcba9876543210fedcba98\ntempo=1765800000\nversionCode=29430000\n", 29430000);
        confere(v.commit.startsWith("fedcba9") && v.compiladaMs == 1765800000000L && v.versionCode == 29430000, "lê versao.txt");
        Atualizador.Versao antiga = Atualizador.lerVersao(null, 1);
        confere(antiga.commit.isEmpty() && antiga.compiladaMs == 0 && antiga.versionCode == 1, "APK antigo sem versao.txt");
        confere(Atualizador.lerVersao("commit=\ntempo=x\n", 0).commit.isEmpty(), "versao.txt vazio ou estragado não quebra");

        // ---- mais nova?
        confere(Atualizador.maisNova(r, v), "versionCode maior: mais nova");
        confere(!Atualizador.maisNova(r, new Atualizador.Versao(SHA_A.substring(0, 7), 0, 1)), "mesmo commit: não é mais nova");
        confere(!Atualizador.maisNova(r, new Atualizador.Versao("aaaaaaa", 0, 29900001L)), "versionCode instalado maior: não");
        confere(!Atualizador.maisNova(r, new Atualizador.Versao("aaaaaaa", 0, 29900000L)), "versionCode igual: não");
        confere(Atualizador.maisNova(r, antiga), "instalado antes desta versão (sem versao.txt): qualquer Release é mais nova");
        Atualizador.Release semVc = Atualizador.lerRelease(release("1111111", "2026-12-15T13:00:00Z", "", "u", 5, null));
        long pub = semVc.publicadaMs;
        confere(semVc.versionCode == 0 && Atualizador.maisNova(semVc, new Atualizador.Versao("2222222", pub - 3_600_000, 5)),
                "sem versionCode nas notas: publicada depois da compilação é mais nova");
        confere(!Atualizador.maisNova(semVc, new Atualizador.Versao("2222222", pub + 1000, 5)), "publicada antes: não");

        // ---- token e hosts
        confere(Atualizador.tokenParece("github_pat_11ABCDEFG0123456789_abcdefghijklmnopqrstuvwxyz"), "token fine-grained");
        confere(Atualizador.tokenParece("ghp_abcdefghijklmnopqrstuvwxyz0123456789"), "token clássico");
        confere(!Atualizador.tokenParece("xpl_abcdefghijklmnopqrstuvwxyz") && !Atualizador.tokenParece("") && !Atualizador.tokenParece(null),
                "chave de outra coisa não passa como token");
        confere(Atualizador.hostPermitido(new URL("https://api.github.com/repos")), "api.github.com");
        confere(Atualizador.hostPermitido(new URL("https://objects.githubusercontent.com/a?sig=1")), "objects.githubusercontent.com");
        confere(Atualizador.hostPermitido(new URL("https://release-assets.githubusercontent.com/a")), "release-assets.githubusercontent.com");
        confere(!Atualizador.hostPermitido(new URL("http://api.github.com/repos")), "http recusado");
        confere(!Atualizador.hostPermitido(new URL("https://githubusercontent.com.mal.com/a")), "host parecido recusado");
        confere(!Atualizador.hostPermitido(new URL("https://exemplo.com/jarvis.apk")), "outro host recusado");
        confere(!Atualizador.hostPermitido(new URL("http://127.0.0.1:8080/x")), "127.0.0.1 só nos testes");

        // ---- rota por voz
        String[][] rotas = {
                {"atualiza o Jarvis", "acao:atualizar"},
                {"se atualiza", "acao:atualizar"},
                {"atualiza", "acao:atualizar"},
                {"atualiza aí", "acao:atualizar"},
                {"tem versão nova?", "acao:atualizar"},
                {"tem atualização pra você?", "acao:atualizar"},
                {"verifica se tem atualização", "acao:atualizar"},
                {"procura atualização", "acao:atualizar"},
                {"atualiza o seu app", "acao:atualizar"},
                {"tem atualização do WhatsApp?", "!acao:atualizar"},
                {"atualiza a lista de compras", "!acao:atualizar"},
                {"abre o WhatsApp", "acao:abrir_app"},
                {"cria uma tarefa de atualizar o jarvis amanhã", "acao:tarefa"},
        };
        for (String[] c : rotas) {
            String n = Router.classificar(c[0]).nome;
            boolean ok = c[1].startsWith("!") ? !n.equals(c[1].substring(1)) : n.equals(c[1]);
            confere(ok, "\"" + c[0] + "\" -> " + n);
        }

        // ---- download com redirecionamento
        byte[] apk = new byte[300_000];
        new java.util.Random(7).nextBytes(apk);
        String sha = Atualizador.hex(MessageDigest.getInstance("SHA-256").digest(apk));
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int porta = s.getAddress().getPort();
        String base = "http://127.0.0.1:" + porta;
        final String[] authRelease = {null}, authAsset = {null}, authDownload = {"(não chamado)"}, aceitaAsset = {null};
        final AtomicInteger respostaRelease = new AtomicInteger(200);
        s.createContext("/repos/" + Atualizador.REPO + "/releases/tags/" + Atualizador.TAG_RELEASE, h -> {
            authRelease[0] = h.getRequestHeaders().getFirst("Authorization");
            byte[] b = release(SHA_A, "2026-12-15T13:00:00Z", "versionCode 29900000", base + "/asset/1", apk.length, "sha256:" + sha).getBytes("UTF-8");
            int cod = respostaRelease.get();
            h.sendResponseHeaders(cod, cod == 200 ? b.length : -1);
            if (cod == 200) try (OutputStream o = h.getResponseBody()) { o.write(b); }
            h.close();
        });
        s.createContext("/asset/1", h -> {
            authAsset[0] = h.getRequestHeaders().getFirst("Authorization");
            aceitaAsset[0] = h.getRequestHeaders().getFirst("Accept");
            h.getResponseHeaders().add("Location", base + "/download?assinatura=xyz");
            h.sendResponseHeaders(302, -1);
            h.close();
        });
        s.createContext("/download", h -> {
            authDownload[0] = h.getRequestHeaders().getFirst("Authorization");
            h.sendResponseHeaders(200, apk.length);
            try (OutputStream o = h.getResponseBody()) { o.write(apk); }
        });
        s.start();
        Atualizador.api = base;
        Atualizador.aceitarLocal = true;
        try {
            Atualizador.Release rr = Atualizador.consultar("github_pat_teste");
            confere("Bearer github_pat_teste".equals(authRelease[0]), "consulta leva o token");
            confere(rr.tamanho == apk.length && rr.sha256.equals(sha), "consulta lê a Release");
            File dir = Files.createTempDirectory("atualiza").toFile();
            File destino = new File(dir, "jarvis.apk");
            long[] ultimo = {0};
            Atualizador.baixar(rr, "github_pat_teste", destino, (n, t) -> ultimo[0] = n);
            confere("Bearer github_pat_teste".equals(authAsset[0]) && "application/octet-stream".equals(aceitaAsset[0]), "pedido do asset leva o token");
            confere(authDownload[0] == null, "o endereço do download (outro host no GitHub) não recebe o token");
            confere(Arrays.equals(Files.readAllBytes(destino.toPath()), apk) && ultimo[0] == apk.length, "APK baixado inteiro");
            confere(!new File(dir, "jarvis.apk.parcial").exists(), "sem sobra .parcial");

            Atualizador.Release errada = Atualizador.lerRelease(release(SHA_A, "2026-12-15T13:00:00Z", "", base + "/asset/1", apk.length, "sha256:" + "00".repeat(32)));
            File d2 = new File(dir, "outro.apk");
            String msg = "";
            try { Atualizador.baixar(errada, "t", d2, null); } catch (IOException e) { msg = e.getMessage(); }
            confere(msg.contains("sha256") && !d2.exists(), "sha256 diferente: recusa e apaga");
            Atualizador.Release curta = Atualizador.lerRelease(release(SHA_A, "2026-12-15T13:00:00Z", "", base + "/asset/1", apk.length + 10, null));
            msg = "";
            try { Atualizador.baixar(curta, "t", d2, null); } catch (IOException e) { msg = e.getMessage(); }
            confere(msg.contains("incompleto") && !d2.exists(), "tamanho diferente: recusa");
            Atualizador.Release fora = Atualizador.lerRelease(release(SHA_A, "", "", "https://exemplo.com/jarvis.apk", 1, null));
            msg = "";
            try { Atualizador.baixar(fora, "t", d2, null); } catch (IOException e) { msg = e.getMessage(); }
            confere(msg.contains("fora do GitHub"), "asset fora do GitHub: recusa sem conectar");

            respostaRelease.set(401);
            msg = "";
            try { Atualizador.consultar("github_pat_velho"); } catch (IOException e) { msg = e.getMessage(); }
            confere(msg.contains("recusou o token"), "401: diz que o token foi recusado");
            respostaRelease.set(404);
            msg = "";
            try { Atualizador.consultar("github_pat_x"); } catch (IOException e) { msg = e.getMessage(); }
            confere(msg.contains("não achei a Release"), "404: diz que não achou");
        } finally {
            s.stop(0);
            Atualizador.api = "https://api.github.com";
            Atualizador.aceitarLocal = false;
        }

        // ---- chave de assinatura
        byte[] c1 = "certificado-um".getBytes(), c2 = "certificado-dois".getBytes();
        confere(Atualizador.mesmaChave(Collections.singletonList(c1), Collections.singletonList(c1.clone())), "mesma chave");
        confere(!Atualizador.mesmaChave(Collections.singletonList(c1), Collections.singletonList(c2)), "chave diferente: recusa");
        confere(!Atualizador.mesmaChave(Collections.singletonList(c1), Collections.emptyList()), "APK sem assinatura: recusa");
        confere(!Atualizador.mesmaChave(Collections.singletonList(c1), Arrays.asList(c1, c2)), "chave a mais: recusa");

        // ---- por voz: verifica e só instala depois do Confirmar
        TesteTela.AmbFalso amb = new TesteTela.AmbFalso();
        final Atualizador.Release[] instalada = {null};
        final boolean[] tem = {false};
        final Atualizador.Release[] daVez = {r};
        Atualizador.acoes = new Atualizador.Acoes() {
            public boolean temToken() { return tem[0]; }
            public Atualizador.Release verificar() { return daVez[0]; }
            public String instalar(Atualizador.Release x) { instalada[0] = x; return "Baixando e instalando."; }
        };
        confere(Atualizador.responder(amb).equals(Atualizador.SEM_TOKEN) && amb.cartao == null, "sem token: explica onde colar");
        tem[0] = true;
        daVez[0] = null;
        confere(Atualizador.responder(amb).startsWith("Já estou na versão mais nova") && amb.cartao == null, "já na mais nova: sem cartão");
        daVez[0] = r;
        String fala = Atualizador.responder(amb);
        confere(fala.contains("Confirmar") && amb.cartao != null && !amb.cartao.porCodigo, "versão nova: cartão, só com o toque (sem código de voz)");
        confere(instalada[0] == null, "nada instalado antes do Confirmar");
        String depois = Confirmacao.confirmar(amb.cartao.id, System.currentTimeMillis());
        confere(instalada[0] == r && depois.startsWith("Baixando"), "Confirmar instala a Release mostrada");
        Atualizador.acoes = null;

        Atualizador.Release comCommit = new Atualizador.Release("abc1234def", 1000L, 55L, "https://github.com/x/y/a.apk", 10L, "");
        Atualizador.Release semCommit = new Atualizador.Release("", 1000L, 55L, "https://github.com/x/y/a.apk", 10L, "");
        Atualizador.Release semCommit2 = new Atualizador.Release("", 2000L, 56L, "https://github.com/x/y/a.apk", 10L, "");
        confere(Atualizador.chaveDeAviso(comCommit).equals("abc1234def"), "aviso: com commit, a chave é o commit");
        confere(!Atualizador.chaveDeAviso(semCommit).isEmpty() && !Atualizador.chaveDeAviso(semCommit).equals(Atualizador.chaveDeAviso(semCommit2)),
                "aviso: sem commit a chave não é vazia e muda a cada versão");
        System.out.println(falhas == 0 ? "TUDO CERTO (atualizador)" : falhas + " FALHA(S) (atualizador)");
        if (falhas > 0) System.exit(1);
    }
}
