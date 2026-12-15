package com.josias.jarvis.adb;

import android.content.pm.PackageManager;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

/** Reserva: quando a depuração sem fio não está disponível (sem Wi-Fi, desligada), o mesmo shell pelo Shizuku,
 *  se ele estiver rodando e o Jarvis tiver a permissão dele. O Shizuku entrega o acesso ao app sozinho (ShizukuProvider
 *  no manifesto) quando o servidor dele está de pé. */
public final class ShizukuReserva {
    private static final String TAG = "JarvisAdb";

    private ShizukuReserva() { }

    /** O servidor do Shizuku está rodando e respondeu? */
    public static boolean rodando() {
        try { return Shizuku.pingBinder(); } catch (Throwable e) { return false; }
    }

    /** O Shizuku está rodando e o Jarvis já tem a permissão dele? */
    public static boolean pronto() {
        try { return rodando() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED; }
        catch (Throwable e) { return false; }
    }

    /** Mostra a janela do Shizuku pedindo a permissão (precisa do Shizuku rodando). */
    public static boolean pedirPermissao(int codigo) {
        try {
            if (!rodando() || Shizuku.isPreV11()) return false;
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return true;
            Shizuku.requestPermission(codigo);
            return false;
        } catch (Throwable e) { return false; }
    }

    /** Roda {@code comando} no shell do Shizuku; null se o Shizuku não está pronto. */
    public static ConexaoAdb.Resultado shell(String comando, long timeoutMs) {
        if (!pronto()) return null;
        try {
            IShizukuService s = IShizukuService.Stub.asInterface(Shizuku.getBinder());
            IRemoteProcess p = s.newProcess(new String[]{"sh", "-c", comando}, null, null);
            try { ParcelFileDescriptor e = p.getOutputStream(); if (e != null) e.close(); } catch (IOException e) { }
            final ByteArrayOutputStream saida = new ByteArrayOutputStream(), erro = new ByteArrayOutputStream();
            Thread a = copiar(p.getInputStream(), saida), b = copiar(p.getErrorStream(), erro);
            boolean terminou = p.waitForTimeout(timeoutMs, "MILLISECONDS");
            if (!terminou) { p.destroy(); return new ConexaoAdb.Resultado(-1, "", "tempo esgotado"); }
            a.join(2000); b.join(2000);
            return new ConexaoAdb.Resultado(p.exitValue(), saida.toString("UTF-8"), erro.toString("UTF-8"));
        } catch (Throwable e) {
            Log.w(TAG, "Shizuku: " + e);
            return null;
        }
    }

    /** Instala o APK do Jarvis pelo Shizuku ("cmd package install -S", arquivo pela entrada); null se não está pronto. */
    public static String instalarApk(java.io.File apk, long timeoutMs) {
        if (!pronto()) return null;
        try {
            IShizukuService s = IShizukuService.Stub.asInterface(Shizuku.getBinder());
            IRemoteProcess p = s.newProcess(new String[]{"cmd", "package", "install", "-r", "-S", String.valueOf(apk.length())}, null, null);
            final ByteArrayOutputStream saida = new ByteArrayOutputStream(), erro = new ByteArrayOutputStream();
            Thread a = copiar(p.getInputStream(), saida), b = copiar(p.getErrorStream(), erro);
            try (java.io.OutputStream o = new ParcelFileDescriptor.AutoCloseOutputStream(p.getOutputStream());
                 InputStream in = new java.io.FileInputStream(apk)) {
                byte[] buf = new byte[64 * 1024];
                for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
            }
            if (!p.waitForTimeout(timeoutMs, "MILLISECONDS")) { p.destroy(); return "Falha pelo Shizuku: tempo esgotado"; }
            a.join(2000); b.join(2000);
            return (saida.toString("UTF-8") + erro.toString("UTF-8")).trim();
        } catch (Throwable e) {
            Log.w(TAG, "Shizuku install: " + e);
            return "Falha pelo Shizuku: " + e.getMessage();
        }
    }

    private static Thread copiar(final ParcelFileDescriptor pfd, final ByteArrayOutputStream destino) {
        Thread t = new Thread(() -> {
            if (pfd == null) return;
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd)) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) synchronized (destino) { destino.write(buf, 0, n); }
            } catch (IOException e) { }
        }, "shizuku-saida");
        t.start();
        return t;
    }
}
