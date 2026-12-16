package com.josias.jarvis;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.util.Log;

import com.josias.jarvis.adb.DepuracaoSemFio;

/** Depois de reiniciar o celular: quando o Wi-Fi conectar, religa a depuração sem fio, conecta, põe as permissões em
 *  ordem e, se o Jarvis estava ligado, liga o serviço dele pelo shell (o app sozinho não pode ligar o microfone em
 *  segundo plano). Agendado pelo {@link InicioReceiver}; o Android roda quando houver rede sem cobrança (Wi-Fi). */
public class ReconexaoJob extends JobService {
    private static final int ID = 7101;

    static void agendar(Context c) {
        if (!DepuracaoSemFio.pareado(c)) return;
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        try {
            js.schedule(new JobInfo.Builder(ID, new ComponentName(c, ReconexaoJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setOverrideDeadline(60 * 60 * 1000)  // não espera para sempre se a rede não for "sem cobrança"
                    .build());
        } catch (RuntimeException e) { android.util.Log.w("JarvisAdb", "agendar religar: " + e); }  // nunca derrubar o app por isso
    }

    @Override public boolean onStartJob(final JobParameters p) {
        final Context app = getApplicationContext();
        DepuracaoSemFio.restaurar(app, () -> {
            boolean ligado = app.getSharedPreferences("jarvis", MODE_PRIVATE).getBoolean("ligado", false);
            if (ligado && JarvisService.instancia == null && DepuracaoSemFio.temShell(app)) {
                boolean ok = DepuracaoSemFio.iniciarServico(app);
                Log.i("JarvisAdb", "serviço do Jarvis pelo shell depois de reiniciar: " + ok);
                if (ok) ((android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE)).cancel(InicioReceiver.NOTIF_LIGAR);  // o "toque para ligar" do InicioReceiver
            }
            jobFinished(p, false);
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters p) { return false; }
}
