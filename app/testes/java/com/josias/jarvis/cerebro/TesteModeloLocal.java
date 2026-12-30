package com.josias.jarvis.cerebro;

import com.sun.net.httpserver.HttpServer;

import org.json.JSONObject;

import java.io.File;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Teste fora do celular do {@link ModeloLocal} (modelo do celular sem Termux): catálogo, endereço confiável,
 *  argumentos do llama-server, conferência do arquivo, download com retomada e sha256, e a chave que o
 *  {@link LlmLocal} manda ao servidor. Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteModeloLocal {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static String sha(byte[] b) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    public static void main(String[] a) throws Exception {
        // ---- catálogo
        confere(ModeloLocal.MODELOS.size() == 2, "dois modelos: 0.6B e 1.5B");
        confere(ModeloLocal.porId("1_5b") == ModeloLocal.CONVERSA && ModeloLocal.porId("0_6b") == ModeloLocal.LEVE && ModeloLocal.porId("3b") == null,
                "acha pelo id; o 3B não existe mais");
        for (ModeloLocal.Modelo m : ModeloLocal.MODELOS) {
            confere(ModeloLocal.urlConfiavel(m.url) && m.url.endsWith("/resolve/main/" + m.arquivo) && m.url.contains("/Qwen/"),
                    "baixa do repositório oficial do Qwen: " + m.arquivo);
            confere(m.bytes > 100_000_000L && m.sha256.matches("[0-9a-f]{64}"), "tamanho e sha256 preenchidos: " + m.id);
        }

        // ---- endereço confiável
        confere(!ModeloLocal.urlConfiavel("http://huggingface.co/x.gguf"), "http não");
        confere(!ModeloLocal.urlConfiavel("https://huggingface.co.mal.com/x.gguf"), "domínio parecido não");
        confere(!ModeloLocal.urlConfiavel("https://exemplo.com/huggingface.co/x.gguf"), "outro site não");
        confere(!ModeloLocal.urlConfiavel("não é url"), "texto qualquer não");

        // ---- argumentos do servidor
        File mod = new File("/data/x/models/m.gguf");
        List<String> args = ModeloLocal.argumentos("/data/app/lib/arm64/libllama_server.so", mod, "chave123");
        String linha = String.join(" ", args);
        confere(args.get(0).endsWith("libllama_server.so"), "roda o binário que veio no APK");
        confere(linha.contains("--host 127.0.0.1") && linha.contains("--port " + Conversa.PORTA_LOCAL), "só em 127.0.0.1:8081");
        confere(linha.contains("--api-key chave123"), "com a chave (outro app do celular não usa o modelo)");
        confere(linha.contains("-m " + mod.getAbsolutePath()) && linha.contains("-c 4096") && linha.contains("-t 4") && linha.contains("--no-webui"),
                "modelo, contexto 4096 (o prompt da Safira passou de 2048), 4 threads, sem página web");
        confere(!linha.toLowerCase().contains("termux"), "nada do Termux na linha de comando");

        // ---- download com retomada, sha256 e arquivo errado
        byte[] dados = new byte[3_000_000];
        new java.util.Random(7).nextBytes(dados);
        String certo = sha(dados);
        AtomicInteger pedidos = new AtomicInteger();
        AtomicReference<String> ultimoRange = new AtomicReference<>("");
        AtomicInteger cortarEm = new AtomicInteger(0);   // > 0: manda só até aqui e fecha (simula queda)
        AtomicInteger ignorarRange = new AtomicInteger(0);
        HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        srv.createContext("/m.gguf", t -> {
            pedidos.incrementAndGet();
            String range = t.getRequestHeaders().getFirst("Range");
            ultimoRange.set(range == null ? "" : range);
            int de = 0;
            if (range != null && ignorarRange.get() == 0) de = Integer.parseInt(range.replace("bytes=", "").replace("-", ""));
            int ate = cortarEm.get() > 0 ? cortarEm.get() : dados.length;
            t.sendResponseHeaders(de > 0 ? 206 : 200, cortarEm.get() > 0 ? 0 : dados.length - de);  // 0 = sem tamanho: a queda vira fim do arquivo
            try (OutputStream o = t.getResponseBody()) { o.write(dados, de, ate - de); o.flush(); }
            catch (Exception e) { }
            t.close();
        });
        srv.createContext("/errado.gguf", t -> {
            byte[] outro = dados.clone(); outro[10] ^= 1;
            t.sendResponseHeaders(200, outro.length);
            try (OutputStream o = t.getResponseBody()) { o.write(outro); }
        });
        srv.start();
        String base = "http://127.0.0.1:" + srv.getAddress().getPort();
        File pasta = Files.createTempDirectory("modelo").toFile();
        File destino = new File(pasta, "m.gguf");
        File parcial = new File(pasta, "m.gguf.parcial");

        confere(ModeloLocal.baixar(base + "/m.gguf", destino, dados.length, certo, null) != null, "http://127.0.0.1 recusado fora do teste");
        ModeloLocal.aceitarLocal = true;
        confere(ModeloLocal.baixar(base + "/m.gguf", destino, 0, "", null) != null, "sem tamanho/sha256 no APK: não baixa");

        cortarEm.set(1_000_000);
        String r1 = ModeloLocal.baixar(base + "/m.gguf", destino, dados.length, certo, null);
        confere(r1 != null && !destino.exists() && parcial.length() == 1_000_000, "queda no meio: guarda o pedaço e avisa (" + r1 + ")");
        cortarEm.set(0);
        List<Long> progresso = Collections.synchronizedList(new ArrayList<>());
        String r2 = ModeloLocal.baixar(base + "/m.gguf", destino, dados.length, certo, (f, t) -> progresso.add(f));
        confere(r2 == null && ultimoRange.get().equals("bytes=1000000-"), "continua de onde parou (Range)");
        confere(destino.length() == dados.length && !parcial.exists() && ModeloLocal.arquivoOk(destino, dados.length, certo), "arquivo inteiro e conferido");
        confere(!progresso.isEmpty() && progresso.get(progresso.size() - 1) == dados.length, "progresso chega a 100%");
        int antes = pedidos.get();
        confere(ModeloLocal.baixar(base + "/m.gguf", destino, dados.length, certo, null) == null && pedidos.get() == antes, "já baixado: não baixa de novo");

        // servidor que ignora o Range e manda tudo: recomeça do zero sem misturar
        destino.delete();
        Files.write(parcial.toPath(), java.util.Arrays.copyOf(dados, 500_000));
        ignorarRange.set(1);
        confere(ModeloLocal.baixar(base + "/m.gguf", destino, dados.length, certo, null) == null && ModeloLocal.arquivoOk(destino, dados.length, certo),
                "servidor sem Range (200): recomeça e confere");
        ignorarRange.set(0);

        File errado = new File(pasta, "errado.gguf");
        String r3 = ModeloLocal.baixar(base + "/errado.gguf", errado, dados.length, certo, null);
        confere(r3 != null && r3.contains("sha256") && !errado.exists() && !new File(pasta, "errado.gguf.parcial").exists(),
                "sha256 errado: apaga e avisa");
        confere(!ModeloLocal.arquivoOk(destino, dados.length + 1, certo), "tamanho diferente: não confere");
        srv.stop(0);
        ModeloLocal.aceitarLocal = false;

        // ---- LlmLocal manda a chave do servidor que o app ligou
        HttpServer llama;
        try { llama = HttpServer.create(new InetSocketAddress("127.0.0.1", Conversa.PORTA_LOCAL), 0); }
        catch (java.io.IOException e) { llama = null; System.out.println("pulado: porta " + Conversa.PORTA_LOCAL + " ocupada"); }
        if (llama != null) {
            AtomicReference<String> auth = new AtomicReference<>();
            llama.createContext("/v1/chat/completions", t -> {
                auth.set(t.getRequestHeaders().getFirst("Authorization"));
                byte[] corpo = ("data: {\"choices\":[{\"delta\":{\"content\":\"oi\"}}]}\n\ndata: [DONE]\n\n").getBytes("UTF-8");
                t.sendResponseHeaders(200, corpo.length);
                try (OutputStream o = t.getResponseBody()) { o.write(corpo); }
            });
            llama.start();
            List<JSONObject> msgs = Collections.singletonList(new JSONObject().put("role", "user").put("content", "oi"));
            ModeloLocal.chave = "abc";
            StringBuilder sb = new StringBuilder();
            confere(LlmLocal.tentar(msgs, 10, 0.3, sb::append) && sb.toString().equals("oi") && "Bearer abc".equals(auth.get()),
                    "LlmLocal manda Authorization: Bearer com a chave do servidor");
            ModeloLocal.chave = null;
            auth.set("x");
            LlmLocal.tentar(msgs, 10, 0.3, s -> { });
            confere(auth.get() == null, "sem servidor do app (ex.: llama-server antigo): sem Authorization");
            llama.stop(0);
        }

        // por que o servidor saiu: a linha de erro do log do llama-server
        try {
            File log = File.createTempFile("modelo_local", ".log");
            java.nio.file.Files.write(log.toPath(), ("build: 13442\n\nllama_model_load: loading model\n"
                    + "llama_model_load: error loading model: failed to open qwen.gguf\nmain: exiting due to model loading error\n")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            java.util.List<String> c = ModeloLocal.cauda(log, 3);
            confere(c.size() == 3 && c.get(2).startsWith("main: exiting"), "cauda: as últimas linhas, sem as vazias");
            confere(ModeloLocal.motivo(c).contains("model loading error"), "motivo: a linha de erro mais recente do log");
            confere(ModeloLocal.motivo(java.util.Arrays.asList("tudo bem", "fim")).equals(": fim"), "sem erro: a última linha");
            confere(ModeloLocal.motivo(new java.util.ArrayList<>()).equals(" (sem log)"), "sem log");
            confere(ModeloLocal.cauda(new File(log.getPath() + ".nao"), 5).isEmpty(), "log que não existe: vazio");
            log.delete();
        } catch (java.io.IOException e) { confere(false, "log de teste: " + e); }
        System.out.println(falhas == 0 ? "TesteModeloLocal: tudo ok" : "TesteModeloLocal: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
