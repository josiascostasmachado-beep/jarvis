package com.josias.jarvis;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.util.Log;

import com.josias.jarvis.adb.DepuracaoSemFio;

/** Vigia: a cada ~15 min confere se o Jarvis devia estar ligado e não está (a Xiaomi/HyperOS mata o processo em segundo
 *  plano e o serviço não volta sozinho). Pareado pela depuração sem fio, liga o serviço de novo pelo shell; sem isso,
 *  deixa a notificação "toque para ligar" (o Android 14+ não deixa o app ligar o microfone em segundo plano sozinho).
 *  Desligado de propósito (botão Desligar) não religa. */
public class VigiaJob extends JobService {
    private static final String TAG = "JarvisVigia";
    private static final int ID = 7102;
    static final long A_CADA_MS = 15 * 60 * 1000L;  // o mínimo que o Android aceita para um job periódico

    enum Acao { NADA, SHELL, AVISAR }

    /** O que fazer: nada (desligado de propósito ou vivo), religar pelo shell (pareado) ou avisar para tocar. */
    static Acao decidir(boolean ligado, boolean vivo, boolean pareado) {
        if (!ligado || vivo) return Acao.NADA;
        return pareado ? Acao.SHELL : Acao.AVISAR;
    }

    /** Agenda (uma vez) o vigia periódico; sobrevive a reiniciar o celular. */
    static void agendar(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null || js.getPendingJob(ID) != null) return;
        try {
            js.schedule(new JobInfo.Builder(ID, new ComponentName(c, VigiaJob.class))
                    .setPeriodic(A_CADA_MS)
                    .setPersisted(true)
                    .build());
        } catch (RuntimeException e) { Log.w(TAG, "agendar vigia: " + e); }  // nunca derrubar o app por isso
    }

    static void cancelar(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js != null) js.cancel(ID);
    }

    @Override public boolean onStartJob(final JobParameters p) {
        final Context app = getApplicationContext();
        boolean ligado = app.getSharedPreferences("jarvis", MODE_PRIVATE).getBoolean("ligado", false);
        Acao a = decidir(ligado, JarvisService.instancia != null, DepuracaoSemFio.pareado(app));
        if (a == Acao.NADA) return false;
        Log.i(TAG, "o Jarvis devia estar ligado e não está: " + a);
        if (a == Acao.AVISAR) { avisar(app); return false; }
        final boolean jaRestaurando = DepuracaoSemFio.restaurando();  // outra restauração em curso: o callback abaixo roda na hora, sem esperar
        DepuracaoSemFio.restaurar(app, () -> {
            boolean ok = JarvisService.instancia != null
                    || (DepuracaoSemFio.temShell(app) && DepuracaoSemFio.iniciarServico(app));
            Log.i(TAG, "religar pelo shell: " + ok);
            Resultado r = depoisDeRestaurar(ok, jaRestaurando);
            if (r == Resultado.RELIGOU) ((android.app.NotificationManager) app.getSystemService(NOTIFICATION_SERVICE)).cancel(InicioReceiver.NOTIF_LIGAR);
            else if (r == Resultado.AVISAR) avisar(app);
            jobFinished(p, r == Resultado.TENTAR_DE_NOVO);  // true: o Android refaz o job depois, sem aviso falso
        });
        return true;
    }

    enum Resultado { RELIGOU, AVISAR, TENTAR_DE_NOVO }

    /** Religou: tira o aviso. Não religou: se havia outra restauração em andamento o shell ainda não estava pronto, então
     *  tenta de novo mais tarde (e não avisa à toa); senão avisa para tocar. */
    static Resultado depoisDeRestaurar(boolean religou, boolean jaRestaurando) {
        if (religou) return Resultado.RELIGOU;
        return jaRestaurando ? Resultado.TENTAR_DE_NOVO : Resultado.AVISAR;
    }

    static final long AVISO_DE_NOVO_MS = 2 * 60 * 60 * 1000L;

    /** Avisar de novo? Não enquanto o aviso está na tela; depois de dispensado, só a cada 2 h (sem tocar o som a cada 15 min). */
    static boolean avisarDeNovo(boolean naTela, long ultimoAviso, long agora) {
        return !naTela && agora - ultimoAviso >= AVISO_DE_NOVO_MS;
    }

    private static void avisar(Context app) {
        android.app.NotificationManager nm = (android.app.NotificationManager) app.getSystemService(NOTIFICATION_SERVICE);
        boolean naTela = false;
        try {
            for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications())
                if (n.getId() == InicioReceiver.NOTIF_LIGAR) naTela = true;
        } catch (RuntimeException e) { }
        android.content.SharedPreferences p = app.getSharedPreferences("jarvis", MODE_PRIVATE);
        long agora = System.currentTimeMillis();
        if (!avisarDeNovo(naTela, p.getLong("vigia_aviso_em", 0), agora)) return;
        p.edit().putLong("vigia_aviso_em", agora).apply();
        InicioReceiver.avisarTocarParaLigar(app, "O Jarvis parou. Toque para ligar de novo");
    }

    @Override public boolean onStopJob(JobParameters p) { return true; }  // interrompido: tenta de novo
}
