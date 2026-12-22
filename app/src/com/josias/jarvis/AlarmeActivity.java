package com.josias.jarvis;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.josias.jarvis.cerebro.Lembretes;

/** Tela do alarme por cima do bloqueio: hora, o que era, "Desligar" e "Mais 10 minutos". O som é o da notificação do
 *  alarme ({@link Despertador#tocarAlarme}); qualquer botão tira a notificação e para o som. Desligar o alarme pela tela
 *  não desbloqueia o celular. */
public class AlarmeActivity extends Activity {
    /** Segundo alarme com a tela do primeiro aberta (singleInstance): refaz a tela com o id e o título do novo,
     *  senão "Desligar" apagaria a notificação errada e o alarme novo continuaria tocando. */
    @Override protected void onNewIntent(android.content.Intent it) {
        super.onNewIntent(it);
        setIntent(it);
        recreate();
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (android.os.Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        final int id = getIntent().getIntExtra(Despertador.EXTRA_ID, -1);
        final String titulo = getIntent().getStringExtra("titulo");
        final String conector = getIntent().getStringExtra("conector");
        boolean timer = getIntent().getBooleanExtra("timer", false);
        float d = getResources().getDisplayMetrics().density;

        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        l.setBackgroundColor(Color.rgb(16, 18, 28));
        l.setPadding((int) (24 * d), (int) (24 * d), (int) (24 * d), (int) (24 * d));

        TextView hora = new TextView(this);
        hora.setText(Lembretes.horaCurta(System.currentTimeMillis()));
        hora.setTextColor(Color.WHITE);
        hora.setTextSize(64);
        hora.setTypeface(Typeface.DEFAULT_BOLD);
        hora.setGravity(Gravity.CENTER);
        l.addView(hora);

        TextView o = new TextView(this);
        o.setText(timer ? "Acabou o tempo" : titulo == null || titulo.isEmpty() ? "Hora de acordar" : titulo);
        o.setTextColor(Color.rgb(200, 200, 215));
        o.setTextSize(22);
        o.setGravity(Gravity.CENTER);
        o.setPadding(0, (int) (8 * d), 0, (int) (40 * d));
        l.addView(o);

        Button desligar = botao("Desligar", Color.rgb(233, 84, 106), d);
        desligar.setOnClickListener(v -> { LembreteReceiver.desligar(this, id, titulo); finish(); });
        l.addView(desligar);

        Button soneca = botao("Mais " + Lembretes.SONECA_MIN + " minutos", Color.rgb(60, 64, 86), d);
        soneca.setOnClickListener(v -> { LembreteReceiver.adiar(this, id, true, titulo, conector); finish(); });
        l.addView(soneca);

        setContentView(l);
        // a notificação para sozinha em 10 min; a tela também não fica presa
        l.postDelayed(this::finish, 10 * 60_000L);
    }

    private Button botao(String texto, int cor, float d) {
        Button bt = new Button(this);
        bt.setText(texto);
        bt.setTextSize(20);
        bt.setTextColor(Color.WHITE);
        bt.setAllCaps(false);
        bt.setBackgroundColor(cor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (64 * d));
        lp.setMargins(0, (int) (8 * d), 0, (int) (8 * d));
        bt.setLayoutParams(lp);
        return bt;
    }
}
