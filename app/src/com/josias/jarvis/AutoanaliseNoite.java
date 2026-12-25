package com.josias.jarvis;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Build;
import android.os.PowerManager;
import android.util.Log;

import com.josias.jarvis.cerebro.Autoanalise;
import com.josias.jarvis.cerebro.CodigoVoz;

import java.time.ZoneId;

/** O lado Android da autoanálise da madrugada ({@link Autoanalise}): marca o alarme das 01:30, acende e desbloqueia o
 *  celular com o PIN do cartão Desbloqueio por voz, zera o volume da mídia enquanto testa, trava de novo no fim e manda
 *  os pedidos como issues pelo token do GitHub do cartão "Atualizar o Jarvis" (com "Issues: Read and write"). */
public final class AutoanaliseNoite {
    static final String TAG = "JarvisAutoanalise";
    static final String ACAO = "com.josias.jarvis.AUTOANALISE";
    static final String PREFS = "autoanalise";
    private static final int REQ = 7301;
    private static volatile boolean rodando;

    private AutoanaliseNoite() { }

    static CodigoVoz.Guarda guarda(Context c) {
        final SharedPreferences p = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return new CodigoVoz.Guarda() {
            public String ler(String k) { return p.getString(k, null); }
            public void gravar(String k, String v) { if (v == null) p.edit().remove(k).apply(); else p.edit().putString(k, v).apply(); }
        };
    }

    static boolean ligada(Context c) { return Autoanalise.ligada(guarda(c)); }

    static void ligar(Context c, boolean sim) { Autoanalise.ligar(guarda(c), sim); agendar(c); }

    static boolean rodandoAgora() { return rodando; }

    private static PendingIntent disparo(Context c) {
        Intent i = new Intent(c, LembreteReceiver.class).setAction(ACAO);
        return PendingIntent.getBroadcast(c, REQ, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Marca (ou desmarca, se desligada) a próxima 01:30. */
    static void agendar(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            PendingIntent pi = disparo(c);
            if (!ligada(c)) { am.cancel(pi); return; }
            long quando = Autoanalise.proxima(System.currentTimeMillis(), ZoneId.systemDefault());
            boolean exato = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
            if (exato) {
                try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, pi); return; }
                catch (SecurityException e) { Log.w(TAG, "sem alarme exato", e); }
            }
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, pi);
        } catch (RuntimeException e) { Log.w(TAG, "agendar", e); }
    }

    /** O alarme tocou: roda no serviço (na fila do cérebro, um atendimento por vez) e marca a próxima. */
    static void disparou(Context c) {
        agendar(c);
        JarvisService s = JarvisService.instancia;
        if (s == null) { Log.w(TAG, "serviço parado às 01:30: autoanálise pulada"); return; }
        s.rodarAutoanalise(false);
    }

    /** Roda agora (alarme ou botão do cartão), na thread de quem chamou. Devolve o relatório. */
    static String rodar(JarvisService s, boolean peloBotao) {
        if (rodando) return "A autoanálise já está rodando.";
        rodando = true;
        PowerManager.WakeLock wl = null;
        try {
            try {
                wl = ((PowerManager) s.getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:autoanalise");
                wl.acquire(20 * 60 * 1000L);
            } catch (RuntimeException e) { Log.w(TAG, "wakelock: " + e); }
            String token = Atualizacao.token(s);
            Autoanalise.GitHub gh = token == null ? null : com.josias.jarvis.cerebro.Atualizador.issues(token);
            Autoanalise.Resultado r = Autoanalise.rodar(com.josias.jarvis.cerebro.Memoria.trocas(400), System.currentTimeMillis(),
                    ZoneId.systemDefault(), s.celularDaAutoanalise(peloBotao), gh, guarda(s),
                    m -> com.josias.jarvis.cerebro.Conversa.completar(m, 900));
            s.anotarDiag("autoanálise: " + r.issues.size() + " pedido(s) ao Claude" + (r.problemas.isEmpty() ? "" : "; " + String.join("; ", r.problemas)));
            return r.relatorio;
        } catch (RuntimeException e) {
            Log.w(TAG, "autoanálise", e);
            s.registrarErro("autoanálise: " + e);
            return "A autoanálise deu erro: " + e.getMessage();
        } finally {
            rodando = false;
            if (wl != null && wl.isHeld()) try { wl.release(); } catch (RuntimeException e) { }
        }
    }

    /** Volume da mídia zerado enquanto ela testa de madrugada (um vídeo que abre sozinho não acorda ninguém). */
    static int silenciar(Context c) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            int v = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
            return v;
        } catch (RuntimeException e) { return -1; }
    }

    static void devolverVolume(Context c, int v) {
        if (v < 0) return;
        try { ((AudioManager) c.getSystemService(Context.AUDIO_SERVICE)).setStreamVolume(AudioManager.STREAM_MUSIC, v, 0); }
        catch (RuntimeException e) { Log.w(TAG, "volume: " + e); }
    }
}
