package com.josias.jarvis;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;

/** Depois de reiniciar o celular (ou de o Jarvis se atualizar, que fecha o app): o Android 14+ não deixa um serviço de
 *  microfone nascer em segundo plano, então o Jarvis avisa com uma notificação e um toque liga tudo (abre a tela do
 *  app, que liga o serviço). Pareado pela depuração sem fio, ele mesmo se religa pelo shell ({@link ReconexaoJob}). */
public class InicioReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        boolean atualizou = Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction());
        if (!atualizou && !Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) return;
        if (atualizou) Atualizacao.depoisDeAtualizar(c);
        else Atualizacao.agendar(c);
        Despertador.reagendarTudo(c);  // o Android apaga os alarmes ao reiniciar (e ao atualizar): marca de novo
        ReconexaoJob.agendar(c);  // pareado pela depuração sem fio: religa ela e o Jarvis quando o Wi-Fi conectar
        if (!c.getSharedPreferences("jarvis", Context.MODE_PRIVATE).getBoolean("ligado", false)) return;  // só se estava ligado
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel("jarvis_boot", "Jarvis ao ligar o celular", NotificationManager.IMPORTANCE_DEFAULT));
        Intent abrir = new Intent(c, MainActivity.class).putExtra("ligar", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Notification n = new Notification.Builder(c, "jarvis_boot")
                .setSmallIcon(Icon.createWithResource(c, android.R.drawable.ic_btn_speak_now))
                .setContentTitle("Jarvis")
                .setContentText("Toque para ligar o Jarvis")
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, 1, abrir, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .build();
        nm.notify(2, n);
    }
}
