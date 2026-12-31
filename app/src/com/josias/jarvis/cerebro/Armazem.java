package com.josias.jarvis.cerebro;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.Map;
import java.util.Set;

/** Arquivos do Jarvis dentro do app (substitui a pasta ~/jarvis do Termux): memória, mapas, logs. */
public final class Armazem {
    private Armazem() { }

    private static File raiz;
    private static Context ctx;

    public static synchronized void iniciar(Context c) {
        if (raiz != null) return;
        ctx = c.getApplicationContext();
        raiz = new File(ctx.getFilesDir(), "jarvis");
        pasta("memory"); pasta("logs"); pasta("models");
        // arquivos de partida (perfil, personalidade, mapa de apps) vêm do APK; o que o usuário já tem não é sobrescrito.
        // A personalidade é a exceção: se continua igual à que veio num APK anterior (não foi editada), vira a nova.
        SharedPreferences prefs = ctx.getSharedPreferences("armazem", Context.MODE_PRIVATE);
        // quem responde: instalação nova começa no Jarvis original; quem já tinha a Safira continua nela
        boolean nova = !new File(pasta("memory"), "personalidade.md").exists() && !prefs.contains("partida_personalidade.md")
                && !ctx.getSharedPreferences("personalidade", Context.MODE_PRIVATE).contains("dia");
        Identidade.decidirNaPrimeiraVez(ctx, nova);
        for (String nome : new String[]{"perfil_usuario.md", "personalidade.md", "mapas_apps.json"}) {
            File destino = new File(pasta("memory"), nome);
            byte[] novo;
            try (InputStream in = ctx.getAssets().open("memory/" + nome)) { novo = lerTudo(in); }
            catch (IOException e) { Log.i("Armazem", "sem " + nome + " nos assets"); continue; }
            String novoTexto = new String(novo, StandardCharsets.UTF_8);
            String atual = destino.exists() ? ler(destino) : null;
            boolean atualizavel = ATUALIZAVEIS.contains(nome);
            if (deveCopiar(atual, prefs.getString("partida_" + nome, null), novoTexto, atualizavel ? ANTIGOS.get(nome) : null, atualizavel)) {
                if (gravar(destino, novo)) atual = novoTexto;
            }
            if (atual != null && resumo(atual).equals(resumo(novoTexto))) prefs.edit().putString("partida_" + nome, resumo(novoTexto)).apply();
        }
        // as roupas que vêm com o app (corpo inteiro da Safira), só na primeira vez; toda imagem nova ganha as versões de
        // cabelo azul e rosa no próprio celular, e as antigas sem a rosa ganham a que falta (em segundo plano)
        Roupas.preparar = CorAndroid::preparar;
        Roupas.descrever = CorAndroid::descrever;
        new Thread(() -> {
            try { int n = Roupas.completarVariantes(); if (n > 0) Log.i("Armazem", "roupas: " + n + " ganharam a versão rosa"); }
            catch (RuntimeException | OutOfMemoryError e) { Log.w("Armazem", "roupas: " + e); }
            try { int n = Roupas.completarDescricoes(); if (n > 0) Log.i("Armazem", "roupas: " + n + " ganharam a descrição"); }
            catch (RuntimeException | OutOfMemoryError e) { Log.w("Armazem", "roupas: " + e); }
        }, "roupas-cores").start();
        try {
            Roupas.instalarPadrao(caminho -> {
                try (InputStream in = ctx.getAssets().open(caminho)) { return lerTudo(in); } catch (IOException e) { return null; }
            });
        } catch (RuntimeException e) { Log.w("Armazem", "roupas padrão: " + e); }
    }

    /** Arquivos de partida que acompanham o APK novo enquanto o usuário não os edita. */
    static final Set<String> ATUALIZAVEIS = Collections.singleton("personalidade.md");
    /** Resumos de versões antigas que vieram do APK (de antes de o app guardar o resumo do que copiou). */
    static final Map<String, Set<String>> ANTIGOS = Collections.singletonMap("personalidade.md",
            Collections.singleton("5fb2e12467dd5c187554b10c6f22dc908cde17dbd2d792523b1e2f83799d8080"));  // "Você é o Jarvis…" (até 2026-12)

    /** Copia o arquivo do APK? Sempre que não existe; se atualizável, também quando o que está lá é uma cópia
     *  sem edição de um APK anterior (o resumo guardado ou uma versão antiga conhecida). */
    static boolean deveCopiar(String atual, String resumoAnterior, String novo, Set<String> antigos, boolean atualizavel) {
        if (atual == null) return true;
        if (!atualizavel) return false;
        String r = resumo(atual);
        if (r.equals(resumo(novo))) return false;
        return r.equals(resumoAnterior) || (antigos != null && antigos.contains(r));
    }

    /** SHA-256 do texto, sem diferença de fim de linha nem de espaços nas pontas. */
    static String resumo(String texto) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256")
                    .digest(texto.replace("\r\n", "\n").trim().getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : h) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** Copia de novo o arquivo de partida do APK por cima do que está no celular. */
    public static boolean restaurarPartida(String nome) {
        if (ctx == null) return false;
        try (InputStream in = ctx.getAssets().open("memory/" + nome)) {
            byte[] novo = lerTudo(in);
            if (!gravar(memoria(nome), novo)) return false;
            ctx.getSharedPreferences("armazem", Context.MODE_PRIVATE).edit()
                    .putString("partida_" + nome, resumo(new String(novo, StandardCharsets.UTF_8))).apply();
            return true;
        } catch (IOException e) { return false; }
    }

    public static Context contexto() { return ctx; }

    public static File pasta(String nome) {
        File f = new File(raiz, nome);
        if (!f.exists()) f.mkdirs();
        return f;
    }

    public static File memoria(String nome) { return new File(pasta("memory"), nome); }

    public static String ler(File f) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            return new String(lerTudo(in), StandardCharsets.UTF_8);
        } catch (IOException e) { return null; }
    }

    public static boolean gravar(File f, byte[] dados) {
        File tmp = new File(f.getPath() + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(dados);
        } catch (IOException e) { return false; }
        return tmp.renameTo(f);
    }

    public static boolean gravar(File f, String texto) { return gravar(f, texto.getBytes(StandardCharsets.UTF_8)); }

    public static void anexar(File f, String linha) {
        try (FileOutputStream out = new FileOutputStream(f, true)) {
            out.write((linha + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) { Log.w("Armazem", "anexar " + f + ": " + e); }
    }

    /** Limite do que se lê de uma vez da rede ou de um arquivo: um servidor ou arquivo gigante não estoura a memória do app. */
    static final long MAX_LEITURA = 64L << 20;
    /** Limites da importação de zip: por arquivo, no total e na quantidade de entradas (zip bomb). */
    static final long MAX_ENTRADA_ZIP = 50L << 20, MAX_TOTAL_ZIP = 200L << 20;
    static final int MAX_ENTRADAS_ZIP = 5000;

    public static byte[] lerTudo(InputStream in) throws IOException { return lerTudo(in, MAX_LEITURA); }

    /** Lê tudo, mas falha com IOException se passar de {@code max} bytes. */
    static byte[] lerTudo(InputStream in, long max) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (b.size() + (long) n > max) throw new IOException("arquivo grande demais (mais de " + (max >> 20) + " MB)");
            b.write(buf, 0, n);
        }
        return b.toByteArray();
    }

    /** Importa um zip de backup (memory/historico.jsonl, memory/tarefas.json, memory/coletas/*). Só aceita esses caminhos. */
    public static int importarZip(InputStream in) throws IOException {
        return importarZip(in, raiz, MAX_ENTRADA_ZIP, MAX_TOTAL_ZIP, MAX_ENTRADAS_ZIP);
    }

    static int importarZip(InputStream in, File destinoRaiz, long maxEntrada, long maxTotal, int maxEntradas) throws IOException {
        int n = 0, vistas = 0;
        long total = 0;
        try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(in)) {
            java.util.zip.ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                if (++vistas > maxEntradas) throw new IOException("zip com entradas demais");
                String nome = e.getName();
                boolean ok = !e.isDirectory() && !nome.contains("..") && (nome.equals("memory/historico.jsonl")
                        || nome.equals("memory/tarefas.json") || (nome.startsWith("memory/coletas/") && nome.indexOf('/', 15) < 0));
                if (!ok) continue;
                byte[] dados = lerTudo(z, Math.min(maxEntrada, maxTotal - total));  // o tamanho declarado no zip não vale: conta o que sai
                total += dados.length;
                File destino = new File(destinoRaiz, nome);
                destino.getParentFile().mkdirs();
                gravar(destino, dados);
                n++;
            }
        }
        return n;
    }
}
