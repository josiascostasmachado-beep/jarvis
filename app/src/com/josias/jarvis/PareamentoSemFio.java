package com.josias.jarvis;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;

import com.josias.jarvis.adb.DepuracaoSemFio;
import com.josias.jarvis.adb.Descoberta;
import com.josias.jarvis.adb.Pareamento;
import com.josias.jarvis.cerebro.Controle;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** O pareamento de uma vez só: abre as opções do desenvolvedor e espera o Jorge abrir "Parear dispositivo com código de
 *  pareamento". A janela do código precisa ficar aberta (se sair dela, o Android cancela), então o Jarvis faz tudo em
 *  segundo plano: acha a porta (mDNS ou o "IP:porta" da própria janela) e lê o código de 6 dígitos com a acessibilidade.
 *  Sem acessibilidade, a notificação "Digite o código" deixa responder pela cortina de notificações. O código não é guardado. */
public final class PareamentoSemFio {
    private static final String TAG = "JarvisAdb";
    private static final String CANAL = "jarvis_pareamento";
    private static final int NOTIF = 32;  // 31 é a notificação da atualização
    private static final long ESPERA_MS = 4 * 60 * 1000;
    private static final Pattern CODIGO = Pattern.compile("^\\s*(\\d{6})\\s*$");
    private static final Pattern IP_PORTA = Pattern.compile("(\\d{1,3}(?:\\.\\d{1,3}){3}):(\\d{2,5})");

    private static volatile boolean rodando;
    private static volatile String codigoDigitado;
    private static volatile String situacao = "";

    private PareamentoSemFio() { }

    public static boolean rodando() { return rodando; }

    public static String situacao() { return situacao; }

    /** Abre a tela da depuração sem fio e começa a esperar o código. */
    public static void iniciar(Context ctx) {
        final Context app = ctx.getApplicationContext();
        abrirAjustes(ctx);
        if (rodando) return;
        rodando = true;
        codigoDigitado = null;
        situacao = "Esperando você abrir \"Parear dispositivo com código de pareamento\"…";
        avisar(app, "Toque em \"Parear dispositivo com código de pareamento\" e deixe o código na tela.", true);
        new Thread(() -> {
            try { esperarEParear(app); }
            catch (Throwable e) { Log.w(TAG, "pareamento: " + e); terminar(app, "Não deu para parear: " + e.getMessage()); }
            finally { rodando = false; }
        }, "pareamento-adb").start();
    }

    /** Opções do desenvolvedor com a "Depuração sem fio" em destaque (o HyperOS às vezes ignora o destaque). */
    static void abrirAjustes(Context ctx) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
        Bundle b = new Bundle();
        b.putString(":settings:fragment_args_key", "toggle_adb_wireless");
        i.putExtra(":settings:fragment_args_key", "toggle_adb_wireless").putExtra(":settings:show_fragment_args", b);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { ctx.startActivity(i); }
        catch (Exception e) { ctx.startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
    }

    private static void esperarEParear(Context app) throws Exception {
        long fim = System.currentTimeMillis() + ESPERA_MS;
        Controle tela = new ControleAcessibilidade();
        int tentativasErradas = 0;
        String ultimoErrado = null;
        while (System.currentTimeMillis() < fim) {
            String codigo = codigoDigitado;
            int porta = -1;
            if (tela.disponivel()) {
                try {
                    List<Controle.Elemento> els = tela.lerTela();
                    if (!janelaDePareamento(els)) els = java.util.Collections.emptyList();  // 6 dígitos de outra tela não contam
                    for (Controle.Elemento e : els) {
                        Matcher m = CODIGO.matcher(e.texto);
                        if (codigo == null && m.find()) codigo = m.group(1);
                        Matcher ip = IP_PORTA.matcher(e.texto);
                        if (ip.find()) porta = Integer.parseInt(ip.group(2));
                    }
                } catch (RuntimeException e) { /* tela ilegível agora */ }
            }
            if (codigo == null || codigo.equals(ultimoErrado)) { Thread.sleep(1000); continue; }
            if (porta <= 0) porta = Descoberta.porta(app, Descoberta.PAREAMENTO, 4000);
            if (porta <= 0) { Thread.sleep(1000); continue; }
            situacao = "Pareando…";
            try {
                DepuracaoSemFio.parear(app, porta, codigo);
            } catch (Pareamento.CodigoErrado e) {
                ultimoErrado = codigo;
                codigoDigitado = null;
                if (++tentativasErradas >= 3) { terminar(app, "O código não bateu 3 vezes. Toque em Parear de novo no Jarvis."); return; }
                situacao = "O código não bateu. Abra a janela de novo (código novo).";
                avisar(app, situacao, true);
                continue;
            }
            situacao = "Pareado. Conectando…";
            avisar(app, "Pareado. Pode fechar a janela do código.", false);
            String r = conectarPrimeiraVez(app);
            terminar(app, r);
            return;
        }
        terminar(app, "Tempo esgotado sem o código de pareamento. Toque em Parear de novo quando quiser.");
    }

    /** A tela é a janela do código de pareamento (português, inglês ou o "IP:porta" dela)? */
    static boolean janelaDePareamento(List<Controle.Elemento> els) {
        for (Controle.Elemento e : els) {
            String t = e.texto.toLowerCase(java.util.Locale.ROOT);
            if (t.contains("parear") || t.contains("pareamento") || t.contains("pairing") || IP_PORTA.matcher(t).find()) return true;
        }
        return false;
    }

    /** Primeira conexão: o Jarvis se dá WRITE_SECURE_SETTINGS para religar a depuração sem fio sozinho depois. */
    private static String conectarPrimeiraVez(Context app) {
        for (int i = 0; i < 10; i++) {
            if (DepuracaoSemFio.conectar(app, 6000)) {
                String m = DepuracaoSemFio.manutencao(app);
                Log.i(TAG, "primeira conexão: " + m);
                return DepuracaoSemFio.podeLigarSozinho(app)
                        ? "Pronto: o Jarvis tem o shell pela depuração sem fio e religa ela sozinho."
                        : "Pareado e conectado, mas o Android recusou a permissão de religar sozinho (" + m + ").";
            }
            try { Thread.sleep(2000); } catch (InterruptedException e) { break; }
        }
        return "Pareado, mas ainda não conectou. Confira se a \"Depuração sem fio\" está ligada.";
    }

    private static void terminar(Context app, String msg) {
        situacao = msg;
        avisar(app, msg, false);
    }

    private static void avisar(Context ctx, String texto, boolean pedirCodigo) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CANAL, "Jarvis: depuração sem fio", NotificationManager.IMPORTANCE_HIGH));
        Notification.Builder b = new Notification.Builder(ctx, CANAL)
                .setSmallIcon(Icon.createWithResource(ctx, android.R.drawable.stat_sys_data_bluetooth))
                .setContentTitle("Jarvis: depuração sem fio")
                .setContentText(texto)
                .setStyle(new Notification.BigTextStyle().bigText(texto))
                .setOnlyAlertOnce(true)
                .setAutoCancel(!pedirCodigo);
        if (pedirCodigo) {
            RemoteInput ri = new RemoteInput.Builder(Receptor.CAMPO).setLabel("Código de 6 dígitos").build();
            Intent it = new Intent(ctx, Receptor.class).setAction(Receptor.ACAO);
            PendingIntent pi = PendingIntent.getBroadcast(ctx, 5, it, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            b.addAction(new Notification.Action.Builder(Icon.createWithResource(ctx, android.R.drawable.ic_menu_edit), "Digitar o código", pi)
                    .addRemoteInput(ri).build());
        }
        nm.notify(NOTIF, b.build());
    }

    /** Resposta da notificação "Digitar o código" (só deste app: não exportado). */
    public static final class Receptor extends BroadcastReceiver {
        static final String ACAO = "com.josias.jarvis.CODIGO_PAREAMENTO";
        static final String CAMPO = "codigo";

        @Override public void onReceive(Context c, Intent i) {
            if (!ACAO.equals(i.getAction())) return;
            Bundle r = RemoteInput.getResultsFromIntent(i);
            CharSequence v = r == null ? null : r.getCharSequence(CAMPO);
            String s = v == null ? "" : v.toString().replaceAll("\\D", "");
            if (s.length() == 6) {
                codigoDigitado = s;
                avisar(c, "Código recebido. Pareando…", false);
            } else {
                avisar(c, "O código tem 6 dígitos. Tente de novo.", true);
            }
        }
    }
}
