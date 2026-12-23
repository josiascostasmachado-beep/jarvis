package com.josias.jarvis;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;

import com.josias.jarvis.adb.DepuracaoSemFio;
import com.josias.jarvis.adb.ShizukuReserva;
import com.josias.jarvis.cerebro.Atualizador;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** O Jarvis se atualiza pela Release "apk-mais-recente" (lógica em {@link Atualizador}).
 *
 *  <ul>
 *  <li>Token: o Jorge cola um token do GitHub só de leitura deste repositório; fica cifrado com AES-GCM e a chave no
 *      Android Keystore (não sai do celular, não vai em backup). Nada fica guardado no GitHub.</li>
 *  <li>Verifica a cada 6 h (com internet) e por voz ou pelo botão; achando versão nova, só avisa.</li>
 *  <li>Instala só depois do toque do Jorge (botão "Instalar" no app ou "Confirmar" no cartão da bolha): baixa, confere
 *      o pacote, o versionCode maior e a MESMA chave de assinatura do app instalado, e instala pela depuração sem fio
 *      (pm install pelo ADB local). Reservas: Shizuku, depois o instalador do sistema (que pede a confirmação dele).</li>
 *  </ul> */
public final class Atualizacao {
    private static final String TAG = "JarvisAtualiza";
    static final String PREFS = "atualizacao";
    private static final String ALIAS = "jarvis_token_github";
    private static final String CANAL = "jarvis_atualizacao";
    private static final int NOTIF = 31, JOB = 7102;
    static final long A_CADA_MS = 6 * 60 * 60 * 1000L;

    private static volatile Atualizador.Release achada;
    private static volatile String situacao = "";
    private static volatile boolean instalando;

    private Atualizacao() { }

    static SharedPreferences p(Context c) { return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    // ------------------------------------------------------------------ token (cifrado no Keystore)
    private static SecretKey cofre() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return g.generateKey();
    }

    static void guardarToken(Context c, String token) throws Exception {
        Cipher k = Cipher.getInstance("AES/GCM/NoPadding");
        k.init(Cipher.ENCRYPT_MODE, cofre());
        byte[] ct = k.doFinal(token.trim().getBytes(StandardCharsets.UTF_8));
        p(c).edit().putString("token_iv", Base64.getEncoder().encodeToString(k.getIV()))
                .putString("token_ct", Base64.getEncoder().encodeToString(ct)).commit();
        agendar(c);
    }

    static String token(Context c) {
        SharedPreferences s = p(c);
        String iv = s.getString("token_iv", null), ct = s.getString("token_ct", null);
        if (iv == null || ct == null) return null;
        try {
            Cipher k = Cipher.getInstance("AES/GCM/NoPadding");
            k.init(Cipher.DECRYPT_MODE, cofre(), new GCMParameterSpec(128, Base64.getDecoder().decode(iv)));
            return new String(k.doFinal(Base64.getDecoder().decode(ct)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.w(TAG, "token ilegível: " + e);
            return null;
        }
    }

    static boolean temToken(Context c) { return p(c).getString("token_ct", null) != null; }

    static void apagarToken(Context c) {
        p(c).edit().remove("token_iv").remove("token_ct").commit();
        try { KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null); ks.deleteEntry(ALIAS); } catch (Exception e) { }
        ((JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE)).cancel(JOB);
        achada = null;
    }

    // ------------------------------------------------------------------ versões
    static long versionCode(PackageInfo i) { return Build.VERSION.SDK_INT >= 28 ? i.getLongVersionCode() : i.versionCode; }

    private static volatile Atualizador.Versao instaladaJa;

    /** A versão instalada: assets/versao.txt (do build.sh) e o versionCode do pacote (não muda enquanto o app roda). */
    static Atualizador.Versao instalada(Context c) {
        Atualizador.Versao v = instaladaJa;
        if (v == null) instaladaJa = v = lerInstalada(c);
        return v;
    }

    private static Atualizador.Versao lerInstalada(Context c) {
        String texto = null;
        try (InputStream in = c.getAssets().open("versao.txt")) {
            texto = new String(com.josias.jarvis.cerebro.Armazem.lerTudo(in), StandardCharsets.UTF_8);
        } catch (IOException e) { /* APK de antes desta versão */ }
        long vc = 0;
        try { vc = versionCode(c.getPackageManager().getPackageInfo(c.getPackageName(), 0)); } catch (PackageManager.NameNotFoundException e) { }
        return Atualizador.lerVersao(texto, vc);
    }

    /** Consulta a Release. Devolve a Release se for mais nova que a instalada; null se já está na mais nova. */
    static Atualizador.Release verificar(Context c) throws IOException {
        String t = token(c);
        if (t == null) throw new IOException("falta o token do GitHub (cole no cartão \"Atualizar o Jarvis\").");
        try {
            Atualizador.Release r = Atualizador.consultar(t);
            Atualizador.Release nova = Atualizador.maisNova(r, instalada(c)) ? r : null;
            achada = nova;
            situacao = nova == null ? "Está na versão mais nova." : "Versão nova: " + nova.descricao() + ".";
            return nova;
        } catch (IOException e) {
            situacao = "A última verificação falhou: " + e.getMessage();
            throw e;
        } finally {
            p(c).edit().putLong("verificado_em", System.currentTimeMillis()).apply();
        }
    }

    static Atualizador.Release achada() { return achada; }
    static String situacao() { return situacao; }
    static boolean instalando() { return instalando; }

    /** Verificação de fundo: avisa por notificação uma vez por versão nova; nunca instala. */
    static void verificarEAvisar(Context c) {
        if (!temToken(c)) return;
        try {
            Atualizador.Release r = verificar(c);
            if (r == null || com.josias.jarvis.cerebro.Atualizador.chaveDeAviso(r).equals(p(c).getString("avisado", ""))) return;
            Intent abrir = new Intent(c, ConfiguracaoActivity.class).putExtra("atualizar", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            notificar(c, "Versão nova do Jarvis", r.descricao() + ". Toque para ver e instalar.",
                    PendingIntent.getActivity(c, 3, abrir, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            p(c).edit().putString("avisado", com.josias.jarvis.cerebro.Atualizador.chaveDeAviso(r)).apply();
        } catch (IOException e) {
            Log.w(TAG, "verificação: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ instalar (só depois do toque do Jorge)
    /** Baixa, confere e instala em segundo plano. Chamar só a partir do toque em "Instalar" ou em "Confirmar". */
    static synchronized boolean instalar(final Context ctx, final Atualizador.Release r) {  // synchronized: o toque em Instalar e o Confirmar por voz não iniciam dois downloads
        if (instalando || r == null) return false;
        instalando = true;
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            String fim;
            File apk = new File(new File(app.getCacheDir(), "atualizacao"), Atualizador.ARQUIVO);
            try {
                apk.getParentFile().mkdirs();
                String t = token(app);
                if (t == null) throw new IOException("falta o token do GitHub.");
                situacao = "Baixando " + r.descricao() + "…";
                Atualizador.baixar(r, t, apk, (n, total) -> situacao = "Baixando… " + (total > 0 ? (n * 100 / total) + "%" : (n >> 20) + " MB"));
                String erro = conferir(app, apk);
                if (erro != null) throw new IOException(erro);
                fim = instalarApk(app, apk);
            } catch (Exception e) {
                fim = "Não atualizei: " + e.getMessage();
                apk.delete();
            } finally {
                instalando = false;
            }
            situacao = fim;
            Log.i(TAG, fim);
            if (fim.startsWith("Não")) notificar(app, "Atualização do Jarvis", fim, null);
        }, "jarvis-atualiza").start();
        return true;
    }

    /** O APK baixado é o Jarvis, mais novo e assinado com a mesma chave do instalado? null se sim; senão o motivo. */
    static String conferir(Context c, File apk) {
        PackageManager pm = c.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo novo = pm.getPackageArchiveInfo(apk.getPath(), flags);
        if (novo == null) return "o APK baixado não abre (corrompido?).";
        if (!c.getPackageName().equals(novo.packageName)) return "o APK da Release não é o Jarvis (" + novo.packageName + ").";
        PackageInfo atual;
        try { atual = pm.getPackageInfo(c.getPackageName(), flags); }
        catch (PackageManager.NameNotFoundException e) { return "não achei o Jarvis instalado."; }
        if (versionCode(novo) <= versionCode(atual))
            return "o APK da Release não é mais novo que o instalado (" + versionCode(novo) + " ≤ " + versionCode(atual) + ").";
        if (!Atualizador.mesmaChave(certificados(atual), certificados(novo)))
            return "o APK não está assinado com a mesma chave do Jarvis instalado. Não instalo.";
        return null;
    }

    @SuppressWarnings("deprecation")
    static List<byte[]> certificados(PackageInfo i) {
        List<byte[]> l = new ArrayList<>();
        Signature[] s = null;
        if (Build.VERSION.SDK_INT >= 28) { if (i.signingInfo != null) s = i.signingInfo.getApkContentsSigners(); }
        else s = i.signatures;
        if (s != null) for (Signature x : s) l.add(x.toByteArray());
        return l;
    }

    private static final String XIAOMI = " No Xiaomi, toque em \"Instalar\" na janela que aparecer (tem 10 s).";

    /** Depuração sem fio, Shizuku, instalador do sistema, nessa ordem. Com "Success" o Android fecha o Jarvis e o
     *  reabre pelo {@link InicioReceiver} (MY_PACKAGE_REPLACED). */
    private static String instalarApk(Context c, File apk) {
        situacao = "Instalando pela depuração sem fio…" + XIAOMI;
        String r = DepuracaoSemFio.instalarApk(c, apk);
        if (r != null && r.contains("Success")) return "Instalado. O Jarvis reinicia sozinho.";
        if (r != null && r.contains("USER_RESTRICTED"))
            return "Não atualizei: o celular pediu confirmação e ninguém tocou em \"Instalar\" a tempo. Tente de novo.";
        Log.i(TAG, "depuração sem fio: " + r);
        situacao = "Instalando pelo Shizuku…" + XIAOMI;
        String s = ShizukuReserva.instalarApk(apk, 120000);
        if (s != null && s.contains("Success")) return "Instalado. O Jarvis reinicia sozinho.";
        if (s != null && s.contains("USER_RESTRICTED"))
            return "Não atualizei: o celular pediu confirmação e ninguém tocou em \"Instalar\" a tempo. Tente de novo.";
        Log.i(TAG, "Shizuku: " + s);
        return pelosistema(c, apk);
    }

    /** Reserva final: o instalador do próprio Android, que mostra a confirmação dele. */
    private static String pelosistema(Context c, File apk) {
        PackageManager pm = c.getPackageManager();
        if (!pm.canRequestPackageInstalls()) {
            Intent it = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { c.startActivity(it); } catch (Exception e) { }
            return "Não atualizei: sem depuração sem fio nem Shizuku agora. Libere \"Instalar apps desconhecidos\" para o Jarvis e toque em Instalar de novo.";
        }
        PackageInstaller pi = pm.getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(c.getPackageName());
        try {
            int id = pi.createSession(sp);
            try (PackageInstaller.Session s = pi.openSession(id)) {
                try (OutputStream o = s.openWrite(Atualizador.ARQUIVO, 0, apk.length()); InputStream in = new FileInputStream(apk)) {
                    byte[] buf = new byte[64 * 1024];
                    for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
                    s.fsync(o);
                }
                Intent it = new Intent(c, Resultado.class);
                int mutavel = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;  // o sistema põe o resultado no Intent
                s.commit(PendingIntent.getBroadcast(c, id, it, mutavel | PendingIntent.FLAG_UPDATE_CURRENT).getIntentSender());
            }
            return "Abri o instalador do Android: confirme lá.";
        } catch (Exception e) {
            return "Não atualizei: o instalador do Android falhou (" + e.getMessage() + ").";
        }
    }

    /** Resposta do instalador do sistema. */
    public static class Resultado extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirmar = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirmar == null) return;
                confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { c.startActivity(confirmar); }
                catch (Exception e) {  // sem permissão de abrir tela em segundo plano: vai pela notificação
                    notificar(c, "Atualização do Jarvis", "Toque para confirmar a instalação.",
                            PendingIntent.getActivity(c, 4, confirmar, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
                }
            } else if (st != PackageInstaller.STATUS_SUCCESS) {
                String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                situacao = "Não atualizei: " + (msg == null ? "o instalador recusou." : msg);
                notificar(c, "Atualização do Jarvis", situacao, null);
            }
        }
    }

    // ------------------------------------------------------------------ depois de atualizar
    /** MY_PACKAGE_REPLACED: apaga o APK baixado, avisa a versão e reagenda a verificação. */
    static void depoisDeAtualizar(Context c) {
        new File(new File(c.getCacheDir(), "atualizacao"), Atualizador.ARQUIVO).delete();
        Atualizador.Versao v = instalada(c);
        situacao = "Atualizado para o commit " + v.curto() + ".";
        notificar(c, "Jarvis atualizado", "Agora no commit " + v.curto() + ".", null);
        agendar(c);
    }

    // ------------------------------------------------------------------ verificação periódica
    static boolean sozinho(Context c) { return p(c).getBoolean("sozinho", true); }

    static void definirSozinho(Context c, boolean sim) {
        p(c).edit().putBoolean("sozinho", sim).apply();
        if (sim) agendar(c);
        else ((JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE)).cancel(JOB);
    }

    /** Agenda (uma vez) a verificação a cada 6 h com internet. */
    static void agendar(Context c) {
        if (!temToken(c) || !sozinho(c)) return;
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js.getPendingJob(JOB) != null) return;
        try {
            js.schedule(new JobInfo.Builder(JOB, new ComponentName(c, Job.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(A_CADA_MS)
                    .setPersisted(true)
                    .build());
        } catch (RuntimeException e) { Log.w(TAG, "agendar atualização: " + e); }  // nunca derrubar o app por isso
    }

    /** Liga a verificação por voz ("Jarvis, atualiza") e agenda a periódica. Chamado pelo serviço. */
    static void ligar(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        Atualizador.acoes = new Atualizador.Acoes() {
            public boolean temToken() { return Atualizacao.temToken(app); }
            public Atualizador.Release verificar() throws IOException { return Atualizacao.verificar(app); }
            public String instalar(Atualizador.Release r) {
                if (!Atualizacao.instalar(app, r)) return "Já estou instalando a atualização.";
                return "Baixando e instalando." + XIAOMI + " O Jarvis reinicia no fim.";
            }
        };
        agendar(app);
    }

    public static class Job extends JobService {
        @Override public boolean onStartJob(final JobParameters p) {
            final Context app = getApplicationContext();
            new Thread(() -> {
                try { verificarEAvisar(app); } finally { jobFinished(p, false); }
            }, "jarvis-verifica").start();
            return true;
        }

        @Override public boolean onStopJob(JobParameters p) { return true; }
    }

    // ------------------------------------------------------------------ aviso
    static void notificar(Context c, String titulo, String texto, PendingIntent toque) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CANAL, "Atualização do Jarvis", NotificationManager.IMPORTANCE_DEFAULT));
        Notification.Builder b = new Notification.Builder(c, CANAL)
                .setSmallIcon(Icon.createWithResource(c, android.R.drawable.stat_sys_download_done))
                .setContentTitle(titulo)
                .setContentText(texto)
                .setStyle(new Notification.BigTextStyle().bigText(texto))
                .setAutoCancel(true);
        if (toque != null) b.setContentIntent(toque);
        nm.notify(NOTIF, b.build());
    }
}
