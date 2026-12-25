package com.josias.jarvis;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.josias.jarvis.cerebro.Lembretes;

import org.json.JSONObject;

/** Recebe o AlarmManager na hora do lembrete/alarme e os botões da notificação (Desligar, Soneca, Mais 10 min).
 *  Não é exportado: só o próprio app (pelos PendingIntent) chega aqui. */
public class LembreteReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        String acao = i.getAction();
        if (acao == null) return;
        if (AutoanaliseNoite.ACAO.equals(acao)) { AutoanaliseNoite.disparou(c); return; }  // 01:30: autoanálise da Safira
        Despertador.iniciar(c);
        int id = i.getIntExtra(Despertador.EXTRA_ID, -1);
        try {
            switch (acao) {
                case Despertador.ACAO_DISPARAR: {
                    JSONObject it = Lembretes.disparar(id, System.currentTimeMillis());
                    if (it == null) return;  // apagado nesse meio tempo
                    if (it.optBoolean("alarme")) Despertador.tocarAlarme(c, it);
                    else Despertador.mostrarLembrete(c, it);
                    break;
                }
                case Despertador.ACAO_DESLIGAR:
                    desligar(c, id, i.getStringExtra("titulo"));
                    break;
                case Despertador.ACAO_ADIAR:
                    adiar(c, id, i.getBooleanExtra("alarme", false), i.getStringExtra("titulo"), i.getStringExtra("conector"));
                    break;
                default:
            }
        } catch (RuntimeException e) { Log.w(Despertador.TAG, "lembrete " + acao, e); }
    }

    /** Desligou o alarme: para o som e dá bom dia. */
    static void desligar(Context c, int id, String titulo) {
        Despertador.tirarNotificacao(c, id);
        JarvisService.falarLembrete(Lembretes.fraseAlarmeDesligado(titulo, System.currentTimeMillis()));
    }

    /** Soneca do alarme ou "mais 10 minutos" do lembrete. */
    static void adiar(Context c, int id, boolean alarme, String titulo, String conector) {
        Despertador.tirarNotificacao(c, id);
        Lembretes.adiar(alarme, titulo, conector, Lembretes.SONECA_MIN, System.currentTimeMillis());
    }
}
