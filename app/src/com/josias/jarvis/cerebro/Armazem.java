package com.josias.jarvis.cerebro;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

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
        // arquivos de partida (perfil, personalidade, mapa de apps) vêm do APK; o que o usuário já tem não é sobrescrito
        for (String nome : new String[]{"perfil_usuario.md", "personalidade.md", "mapas_apps.json"}) {
            File destino = new File(pasta("memory"), nome);
            if (destino.exists()) continue;
            try (InputStream in = ctx.getAssets().open("memory/" + nome)) {
                gravar(destino, lerTudo(in));
            } catch (IOException e) { Log.i("Armazem", "sem " + nome + " nos assets"); }
        }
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

    public static byte[] lerTudo(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }

    /** Importa um zip de backup (memory/historico.jsonl, memory/tarefas.json, memory/coletas/*). Só aceita esses caminhos. */
    public static int importarZip(InputStream in) throws IOException {
        int n = 0;
        try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(in)) {
            java.util.zip.ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                String nome = e.getName();
                boolean ok = !e.isDirectory() && !nome.contains("..") && (nome.equals("memory/historico.jsonl")
                        || nome.equals("memory/tarefas.json") || (nome.startsWith("memory/coletas/") && nome.indexOf('/', 15) < 0));
                if (!ok) continue;
                File destino = new File(raiz, nome);
                destino.getParentFile().mkdirs();
                gravar(destino, lerTudo(z));
                n++;
            }
        }
        return n;
    }
}
