package com.josias.jarvis;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import com.josias.jarvis.cerebro.Armazem;
import com.josias.jarvis.cerebro.Lembretes;

import org.json.JSONObject;

import java.util.List;

/** O lado Android dos lembretes e alarmes ({@link Lembretes}): marca no AlarmManager, toca o alarme (notificação de
 *  alarme com tela cheia por cima do bloqueio) e mostra o lembrete, que a Safira também fala se o serviço estiver ligado.
 *  Alarme vai por setAlarmClock (aparece como próximo alarme do sistema e nunca atrasa); lembrete por
 *  setExactAndAllowWhileIdle. Sem permissão de alarme exato, cai no inexato e a fala avisa. */
public final class Despertador implements Lembretes.Agenda {
    static final String TAG = "JarvisLembretes";
    static final String CANAL_LEMBRETE = "lembretes";
    static final String CANAL_ALARME = "alarmes";
    static final String ACAO_DISPARAR = "com.josias.jarvis.LEMBRETE_DISPARAR";
    static final String ACAO_DESLIGAR = "com.josias.jarvis.ALARME_DESLIGAR";
    static final String ACAO_ADIAR = "com.josias.jarvis.LEMBRETE_ADIAR";
    static final String EXTRA_ID = "id";
    static final int NOTIF_BASE = 5000;  // id da notificação = NOTIF_BASE + id do item

    private final Context c;
    private Despertador(Context c) { this.c = c.getApplicationContext(); }

    private static volatile boolean iniciado;

    /** Liga os lembretes (serviço, receptor, tela): guarda em memory/lembretes.json e marca pelo AlarmManager. */
    public static void iniciar(Context c) {
        Armazem.iniciar(c);
        if (iniciado) return;
        synchronized (Despertador.class) {
            if (iniciado) return;
            Lembretes.usar(new Despertador(c));
            criarCanais(c);
            iniciado = true;
        }
    }

    /** Depois de reiniciar, atualizar ou ligar o serviço: marca tudo de novo e avisa o que passou com o celular desligado. */
    public static void reagendarTudo(Context c) {
        iniciar(c);
        try {
            List<JSONObject> perdidos = Lembretes.reagendar(System.currentTimeMillis());
            for (JSONObject it : perdidos) mostrarPerdido(c, it);
        } catch (RuntimeException e) { Log.w(TAG, "reagendar", e); }
    }

    // ------------------------------------------------------------------ AlarmManager
    private PendingIntent disparo(int id) {
        Intent i = new Intent(c, LembreteReceiver.class).setAction(ACAO_DISPARAR).putExtra(EXTRA_ID, id);
        return PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override public boolean agendar(int id, boolean alarme, long quando) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = disparo(id);
        boolean exato = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
        if (exato) {
            try {
                if (alarme) {
                    Intent abrir = new Intent(c, ConfiguracaoActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    PendingIntent mostrar = PendingIntent.getActivity(c, 900_000 + id, abrir, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                    am.setAlarmClock(new AlarmManager.AlarmClockInfo(quando, mostrar), pi);
                } else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, pi);
                return true;
            } catch (SecurityException e) { Log.w(TAG, "sem alarme exato", e); }
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, pi);
        return false;
    }

    @Override public void cancelar(int id) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.cancel(disparo(id));
        pararReserva();
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(NOTIF_BASE + id);
    }

    // ------------------------------------------------------------------ notificações
    static void criarCanais(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannel l = new NotificationChannel(CANAL_LEMBRETE, "Lembretes", NotificationManager.IMPORTANCE_HIGH);
        l.setDescription("Lembretes que você pediu por voz");
        l.enableVibration(true);
        l.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        nm.createNotificationChannel(l);
        NotificationChannel a = new NotificationChannel(CANAL_ALARME, "Alarmes", NotificationManager.IMPORTANCE_HIGH);
        a.setDescription("Alarmes e timers que você pediu por voz");
        Uri som = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (som == null) som = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        a.setSound(som, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        a.enableVibration(true);
        a.setVibrationPattern(new long[]{0, 800, 600, 800, 600});
        a.setBypassDnd(true);
        a.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(a);
    }

    static PendingIntent acao(Context c, String acao, JSONObject it, int req) {
        Intent i = new Intent(c, LembreteReceiver.class).setAction(acao).putExtra(EXTRA_ID, it.optInt("id"))
                .putExtra("alarme", it.optBoolean("alarme")).putExtra("titulo", it.optString("titulo"))
                .putExtra("conector", it.optString("conector"));
        return PendingIntent.getBroadcast(c, req, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static String tituloCurto(JSONObject it) {
        String t = it.optString("titulo");
        return t.isEmpty() ? null : Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }

    /** Lembrete na hora: notificação (com "Mais 10 min") e a fala dela, se o serviço estiver ligado. */
    static void mostrarLembrete(Context c, JSONObject it) {
        int id = it.optInt("id");
        String frase = Lembretes.fraseDisparo(it);
        String titulo = tituloCurto(it);
        Intent abrir = new Intent(c, ConfiguracaoActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Notification n = new Notification.Builder(c, CANAL_LEMBRETE)
                .setSmallIcon(Icon.createWithResource(c, android.R.drawable.ic_popup_reminder))
                .setContentTitle(titulo != null ? titulo : "Lembrete")
                .setContentText(frase)
                .setStyle(new Notification.BigTextStyle().bigText(frase))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, 800_000 + id, abrir, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .addAction(new Notification.Action.Builder(Icon.createWithResource(c, android.R.drawable.ic_popup_reminder),
                        "Mais " + Lembretes.SONECA_MIN + " min", acao(c, ACAO_ADIAR, it, 700_000 + id)).build())
                .build();
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTIF_BASE + id, n);
        JarvisService.falarLembrete(frase);
    }

    /** Alarme na hora: toca com som de alarme sem parar (até 10 min), tela cheia por cima do bloqueio. */
    static void tocarAlarme(Context c, JSONObject it) {
        int id = it.optInt("id");
        String titulo = tituloCurto(it);
        Intent tela = new Intent(c, AlarmeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION)
                .putExtra(EXTRA_ID, id).putExtra("alarme", true).putExtra("titulo", it.optString("titulo"))
                .putExtra("conector", it.optString("conector")).putExtra("timer", it.optBoolean("timer"));
        PendingIntent pTela = PendingIntent.getActivity(c, 600_000 + id, tela, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String texto = it.optBoolean("timer") ? "Acabou o tempo do timer." : titulo != null ? titulo : "Hora de acordar.";
        Notification n = new Notification.Builder(c, CANAL_ALARME)
                .setSmallIcon(Icon.createWithResource(c, android.R.drawable.ic_lock_idle_alarm))
                .setContentTitle((it.optBoolean("timer") ? "Timer · " : "Alarme · ") + Lembretes.horaCurta(it.optLong("quando")))
                .setContentText(texto)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setTimeoutAfter(10 * 60_000L)
                .setFullScreenIntent(pTela, true)
                .setContentIntent(pTela)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(c, android.R.drawable.ic_lock_idle_alarm),
                        "Desligar", acao(c, ACAO_DESLIGAR, it, 400_000 + id)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(c, android.R.drawable.ic_lock_idle_alarm),
                        "Soneca " + Lembretes.SONECA_MIN + " min", acao(c, ACAO_ADIAR, it, 300_000 + id)).build())
                .build();
        n.flags |= Notification.FLAG_INSISTENT;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        nm.notify(NOTIF_BASE + id, n);
        // o som do alarme vem da notificação; se ela está bloqueada ou o canal foi silenciado, o alarme tocaria mudo
        NotificationChannel canal = nm.getNotificationChannel(CANAL_ALARME);
        if (precisaTocarReserva(nm.areNotificationsEnabled(), canal == null ? NotificationManager.IMPORTANCE_HIGH : canal.getImportance(),
                canal == null || canal.getSound() != null)) tocarReserva(c);
    }

    /** O som pela própria notificação não vai sair: notificações desligadas, canal abaixo de HIGH (sem som) ou sem som. */
    static boolean precisaTocarReserva(boolean notificacoesLigadas, int importancia, boolean temSom) {
        return !notificacoesLigadas || importancia < NotificationManager.IMPORTANCE_HIGH || !temSom;
    }

    private static android.media.Ringtone toque;
    private static android.os.Handler mao;  // criado na primeira vez que toca (não na carga da classe)
    private static final Runnable pararPorTempo = Despertador::pararReserva;

    /** Toca o alarme padrão em volume de alarme, em repetição, até desligar, adiar ou 10 minutos. */
    static synchronized void tocarReserva(Context c) {
        try {
            pararReserva();
            Uri som = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (som == null) som = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            toque = RingtoneManager.getRingtone(c.getApplicationContext(), som);
            if (toque == null) return;
            toque.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            toque.setLooping(true);
            toque.play();
            if (mao == null) mao = new android.os.Handler(android.os.Looper.getMainLooper());
            mao.removeCallbacks(pararPorTempo);
            mao.postDelayed(pararPorTempo, 10 * 60_000L);
        } catch (RuntimeException e) { Log.w(TAG, "som de reserva do alarme", e); }
    }

    static synchronized void pararReserva() {
        if (mao != null) mao.removeCallbacks(pararPorTempo);
        if (toque != null) { try { toque.stop(); } catch (RuntimeException e) { /* já parado */ } toque = null; }
    }

    /** O celular estava desligado na hora: avisa sem tocar. */
    static void mostrarPerdido(Context c, JSONObject it) {
        int id = it.optInt("id");
        String titulo = tituloCurto(it);
        String quando = Lembretes.horaCurta(it.optLong("quando"));
        String texto = (it.optBoolean("alarme") ? "Alarme das " : "Lembrete das ") + quando + " passou com o celular desligado"
                + (titulo != null ? ": " + titulo : ".");
        Notification n = new Notification.Builder(c, CANAL_LEMBRETE)
                .setSmallIcon(Icon.createWithResource(c, android.R.drawable.ic_popup_reminder))
                .setContentTitle("Passou da hora")
                .setContentText(texto)
                .setStyle(new Notification.BigTextStyle().bigText(texto))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .build();
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTIF_BASE + id, n);
    }

    static void tirarNotificacao(Context c, int id) {
        pararReserva();
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(NOTIF_BASE + id);
    }
}
