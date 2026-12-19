package com.josias.jarvis.cerebro;

import android.content.ComponentName;
import android.content.Context;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.view.KeyEvent;

import java.util.List;

/** Controle de mídia por teclas de mídia + leitura da sessão ativa (precisa do acesso a notificações liberado
 *  para confirmar). Porta da parte de mídia de core/android_bridge.py. */
public final class Midia {
    private Midia() { }

    static final class Estado {
        String estado; long posicao, atualizado, agora; String faixa = "";
    }

    static final int INICIO_DE_FAIXA_MS = 5000;
    static final int LIMITE_REINICIO_MS = 3000;
    static final String REINICIOU = "A faixa só voltou ao começo (confirmado); não passou pra anterior.";

    private static String nomeEstado(int s) {
        switch (s) {
            case PlaybackState.STATE_PLAYING: return "PLAYING";
            case PlaybackState.STATE_PAUSED: return "PAUSED";
            case PlaybackState.STATE_STOPPED: return "STOPPED";
            case PlaybackState.STATE_BUFFERING: return "BUFFERING";
            case PlaybackState.STATE_NONE: return "NONE";
            default: return "OUTRO";
        }
    }

    /** Sessão que recebe as teclas de mídia. null = sem permissão de leitura; Estado com estado==null = nenhuma sessão. */
    static Estado ler(Context ctx) {
        try {
            MediaSessionManager m = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            List<MediaController> cs = m.getActiveSessions(new ComponentName(ctx, com.josias.jarvis.JarvisNotificacoes.class));
            Estado e = new Estado();
            if (cs == null || cs.isEmpty()) return e;
            MediaController c = cs.get(0);
            PlaybackState p = c.getPlaybackState();
            if (p == null) return e;
            e.estado = nomeEstado(p.getState());
            e.posicao = p.getPosition();
            e.atualizado = p.getLastPositionUpdateTime();
            e.agora = SystemClock.elapsedRealtime();
            MediaMetadata md = c.getMetadata();
            if (md != null && md.getDescription() != null) e.faixa = String.valueOf(md.getDescription()).replace(", null", "").trim();
            if (e.faixa.equals("null")) e.faixa = "";
            return e;
        } catch (SecurityException e) {
            return null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ o que toca agora (para a conversa)
    /** Uma linha para a conversa com a música que toca agora, lida na hora em todas as sessões de mídia (a que está
     *  tocando primeiro, não só a primeira da lista). Sem o acesso às notificações liberado devolve o aviso de que não
     *  dá para ler. Nunca toca em nada. */
    public static String agora(Context ctx) {
        try {
            MediaSessionManager m = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            List<MediaController> cs = m.getActiveSessions(new ComponentName(ctx, com.josias.jarvis.JarvisNotificacoes.class));
            if (cs == null || cs.isEmpty()) return descrever(null, null, null, null);
            MediaController escolhido = null;
            for (MediaController c : cs) {
                PlaybackState p = c.getPlaybackState();
                if (p != null && p.getState() == PlaybackState.STATE_PLAYING && c.getMetadata() != null) { escolhido = c; break; }
            }
            if (escolhido == null) for (MediaController c : cs) if (c.getMetadata() != null) { escolhido = c; break; }
            if (escolhido == null) return descrever(null, null, null, null);
            MediaMetadata md = escolhido.getMetadata();
            String titulo = primeiro(md, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            String artista = primeiro(md, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
                    MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
            PlaybackState p = escolhido.getPlaybackState();
            String app = escolhido.getPackageName();
            try {
                android.content.pm.PackageManager pm = ctx.getPackageManager();
                app = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(app, 0)));
            } catch (Exception e) { /* fica o pacote */ }
            return descrever(titulo, artista, p == null ? null : nomeEstado(p.getState()), app);
        } catch (SecurityException e) {
            return SEM_ACESSO;
        } catch (RuntimeException e) {
            return SEM_ACESSO;
        }
    }

    private static String primeiro(MediaMetadata md, String... chaves) {
        for (String k : chaves) {
            CharSequence v = md.getText(k);
            if (v != null && v.toString().trim().length() > 0 && !"null".equals(v.toString().trim())) return v.toString().trim();
        }
        return null;
    }

    static final String SEM_ACESSO = "(Música no celular: não consigo ler o que está tocando, o acesso às notificações do "
            + "Jarvis está desligado. Se ele perguntar da música, diga isso com sinceridade, sem prometer conferir depois.)";

    /** O texto da linha (separado para os testes). Sem título: nada tocando. */
    static String descrever(String titulo, String artista, String estado, String app) {
        if (titulo == null || titulo.isEmpty()) return "(Música no celular, lida agora: nada tocando.)";
        String onde = app == null || app.isEmpty() ? "" : " no " + app;
        String como = "PLAYING".equals(estado) || "BUFFERING".equals(estado) ? "tocando" + onde
                : "PAUSED".equals(estado) ? "pausada" + onde : "parada" + onde;
        return "(Música no celular, lida agora: \"" + titulo + "\"" + (artista == null || artista.isEmpty() ? "" : " de " + artista)
                + ", " + como + ". É essa a faixa atual, mesmo que antes outra estivesse tocando.)";
    }

    private static long posicaoAtual(Estado m) {
        long pos = m.posicao;
        if ("PLAYING".equals(m.estado) && m.agora > 0) pos += Math.max(0, m.agora - m.atualizado);
        return pos;
    }

    private static String resultado(String acao, Estado antes, Estado depois) {
        if (depois == null || depois.estado == null) return null;
        boolean parado = depois.estado.equals("PAUSED") || depois.estado.equals("STOPPED");
        if (acao.equals("tocar")) return depois.estado.equals("PLAYING") ? "Música tocando (confirmado)." : null;
        if (acao.equals("pausar")) return parado ? "Música pausada (confirmado)." : null;
        if (antes == null || antes.estado == null) return null;
        if (acao.equals("play_pause")) {
            if (antes.estado.equals("PLAYING")) return parado ? "Música pausada (confirmado)." : null;
            return depois.estado.equals("PLAYING") ? "Música tocando (confirmado)." : null;
        }
        if (!depois.faixa.isEmpty() && !antes.faixa.isEmpty() && !depois.faixa.equals(antes.faixa)) {
            String qual = acao.equals("proximo") ? "a próxima faixa" : "a faixa anterior";
            return "Fui para " + qual + " (confirmado): " + depois.faixa;
        }
        if (acao.equals("anterior") && depois.faixa.equals(antes.faixa) && depois.atualizado != antes.atualizado
                && depois.posicao >= 0 && depois.posicao <= INICIO_DE_FAIXA_MS) return REINICIOU;
        return null;
    }

    private static String falha(String acao) {
        switch (acao) {
            case "tocar": return "tocar";
            case "pausar": return "pausar";
            case "play_pause": return "alternar play/pause";
            case "proximo": return "passar de faixa";
            default: return "voltar a faixa";
        }
    }

    private static void tecla(AudioManager am, int codigo) {
        long t = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, codigo, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(t, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, codigo, 0));
    }

    private static void dormir(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    /** acao: play_pause, proximo, anterior, tocar, pausar. */
    public static String controle(Context ctx, String acao) {
        int codigo;
        switch (acao) {
            case "play_pause": codigo = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE; break;
            case "proximo": codigo = KeyEvent.KEYCODE_MEDIA_NEXT; break;
            case "anterior": codigo = KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            case "tocar": codigo = KeyEvent.KEYCODE_MEDIA_PLAY; break;
            case "pausar": codigo = KeyEvent.KEYCODE_MEDIA_PAUSE; break;
            default: return "Ação de mídia desconhecida: " + acao;
        }
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        Estado antes = ler(ctx);
        if (antes == null) return semLeitura(am, acao, codigo);
        boolean precisaAntes = acao.equals("play_pause") || acao.equals("proximo") || acao.equals("anterior");
        tecla(am, codigo);
        // com a faixa andada são dois toques (reinicia e volta); perto do começo, ou sem saber a posição, um só
        if (acao.equals("anterior") && antes.estado != null && posicaoAtual(antes) > LIMITE_REINICIO_MS) {
            dormir(1000);
            tecla(am, codigo);
        }
        Estado depois = null;
        int reinicios = 0;
        for (int i = 0; i < 5; i++) {
            dormir(1000);
            Estado lido = ler(ctx);
            if (lido == null) continue;
            depois = lido;
            String msg = resultado(acao, precisaAntes ? antes : null, depois);
            if (REINICIOU.equals(msg)) { reinicios++; if (reinicios < 2) continue; }
            if (msg != null) return msg;
        }
        String verbo = falha(acao);
        if (depois == null) return "Não consegui confirmar se deu pra " + verbo + ".";
        if (depois.estado == null) return "Erro ao " + verbo + ": não há sessão de mídia ativa.";
        if (precisaAntes && antes.estado == null) return "Não consegui confirmar se deu pra " + verbo + ": sem leitura do estado anterior.";
        return "Erro ao " + verbo + ": a mídia não mudou como esperado (estado " + depois.estado + ").";
    }

    /** Sem acesso às notificações não dá para ler a sessão: manda a tecla e confirma pelo que o áudio permite. */
    private static String semLeitura(AudioManager am, String acao, int codigo) {
        boolean tocavaAntes = am.isMusicActive();
        tecla(am, codigo);
        dormir(1200);
        boolean toca = am.isMusicActive();
        switch (acao) {
            case "tocar": if (toca) return "Música tocando (confirmado)."; break;
            case "pausar": if (!toca) return "Música pausada (confirmado)."; break;
            case "play_pause":
                if (tocavaAntes && !toca) return "Música pausada (confirmado).";
                if (!tocavaAntes && toca) return "Música tocando (confirmado).";
                break;
            default: return "Mandei o comando, mas não consigo confirmar sem o acesso às notificações liberado.";
        }
        return "Mandei o comando, mas o som não mudou como esperado.";
    }
}
