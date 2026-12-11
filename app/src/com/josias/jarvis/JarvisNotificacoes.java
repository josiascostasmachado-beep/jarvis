package com.josias.jarvis;

import android.app.Notification;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import com.josias.jarvis.cerebro.Notificacoes;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Acesso às notificações (coleta de WhatsApp/e-mail) e, de quebra, permissão para ler a sessão de mídia ativa.
 *  Substitui o termux-notification-list do Termux:API. */
public class JarvisNotificacoes extends NotificationListenerService {
    @Override public void onListenerConnected() {
        super.onListenerConnected();
        Notificacoes.definir(this::atuais);
    }

    @Override public void onListenerDisconnected() {
        Notificacoes.definir(null);
        super.onListenerDisconnected();
    }

    private List<JSONObject> atuais() {
        List<JSONObject> out = new ArrayList<>();
        StatusBarNotification[] ativas = getActiveNotifications();
        if (ativas == null) return out;
        for (StatusBarNotification s : ativas) {
            try {
                android.os.Bundle e = s.getNotification().extras;
                CharSequence titulo = e.getCharSequence(Notification.EXTRA_TITLE), texto = e.getCharSequence(Notification.EXTRA_TEXT);
                out.add(new JSONObject().put("key", s.getKey()).put("when", s.getPostTime()).put("packageName", s.getPackageName())
                        .put("title", titulo == null ? JSONObject.NULL : titulo.toString())
                        .put("content", texto == null ? JSONObject.NULL : texto.toString()));
            } catch (JSONException ex) { /* pula */ }
        }
        return out;
    }
}
