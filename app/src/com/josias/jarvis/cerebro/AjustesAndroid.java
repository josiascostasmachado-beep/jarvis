package com.josias.jarvis.cerebro;

import android.app.NotificationManager;
import android.app.UiModeManager;
import android.content.ContentResolver;
import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.location.LocationManager;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.telephony.SubscriptionManager;
import android.util.Log;

import com.josias.jarvis.adb.ConexaoAdb;
import com.josias.jarvis.adb.DepuracaoSemFio;

/** {@link Ajustes.Sistema} no celular: estados lidos das configurações do Android (sem permissão perigosa), API quando o
 *  Android deixa um app comum, shell pela depuração sem fio (ou Shizuku) e, por último, o botão da aba pela acessibilidade. */
public final class AjustesAndroid implements Ajustes.Sistema {
    static final String TAG = "Ajustes";

    private final Context ctx;
    private final Controle controle;

    public AjustesAndroid(Context ctx, Controle controle) { this.ctx = ctx.getApplicationContext(); this.controle = controle; }

    private ContentResolver cr() { return ctx.getContentResolver(); }

    private Integer global(String chave) {
        try { return Settings.Global.getInt(cr(), chave); } catch (Settings.SettingNotFoundException | RuntimeException e) { return null; }
    }

    private Integer sistema(String chave) {
        try { return Settings.System.getInt(cr(), chave); } catch (Settings.SettingNotFoundException | RuntimeException e) { return null; }
    }

    // ------------------------------------------------------------------ lanterna (CameraManager, sem permissão)
    private static volatile Boolean lanternaLigada;
    private static volatile boolean ouvindoLanterna;

    private String cameraComFlash(CameraManager cm) throws Exception {
        for (String id : cm.getCameraIdList()) {
            Boolean f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            Integer lado = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
            if (Boolean.TRUE.equals(f) && (lado == null || lado == CameraCharacteristics.LENS_FACING_BACK)) return id;
        }
        return null;
    }

    private void ouvirLanterna() {
        if (ouvindoLanterna) return;
        try {
            CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            cm.registerTorchCallback(new CameraManager.TorchCallback() {
                @Override public void onTorchModeChanged(String cameraId, boolean enabled) { lanternaLigada = enabled; }
                @Override public void onTorchModeUnavailable(String cameraId) { }
            }, new Handler(Looper.getMainLooper()));
            ouvindoLanterna = true;
            esperar(300);  // o Android chama na hora com o estado atual
        } catch (RuntimeException e) { Log.w(TAG, "lanterna: " + e); }
    }

    // ------------------------------------------------------------------ estados
    @Override public Boolean ligado(String alvo) {
        try {
            switch (alvo) {
                case "bluetooth": { Integer v = global("bluetooth_on"); return v == null ? null : v != 0; }
                case "dados": {
                    Integer v = null;
                    int sub = SubscriptionManager.getDefaultDataSubscriptionId();
                    if (sub != SubscriptionManager.INVALID_SUBSCRIPTION_ID) v = global("mobile_data" + sub);
                    if (v == null) v = global("mobile_data");
                    return v == null ? null : v != 0;
                }
                case "aviao": { Integer v = global(Settings.Global.AIRPLANE_MODE_ON); return v == null ? null : v != 0; }
                case "economia": return ((PowerManager) ctx.getSystemService(Context.POWER_SERVICE)).isPowerSaveMode();
                case "localizacao": if (android.os.Build.VERSION.SDK_INT < 28) return null; return ((LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE)).isLocationEnabled();
                case "rotacao": { Integer v = sistema(Settings.System.ACCELEROMETER_ROTATION); return v == null ? null : v != 0; }
                case "brilho_auto": { Integer v = sistema(Settings.System.SCREEN_BRIGHTNESS_MODE); return v == null ? null : v == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC; }
                case "escuro": {
                    int m = ((UiModeManager) ctx.getSystemService(Context.UI_MODE_SERVICE)).getNightMode();
                    return m == UiModeManager.MODE_NIGHT_YES ? Boolean.TRUE : m == UiModeManager.MODE_NIGHT_NO ? Boolean.FALSE : null;
                }
                case "nao_perturbe": {
                    int f = ((NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE)).getCurrentInterruptionFilter();
                    return f == NotificationManager.INTERRUPTION_FILTER_UNKNOWN ? null : f != NotificationManager.INTERRUPTION_FILTER_ALL;
                }
                case "lanterna": ouvirLanterna(); return lanternaLigada;
                case "hotspot": {
                    Object wm = ctx.getSystemService(Context.WIFI_SERVICE);
                    Object r = wm.getClass().getMethod("isWifiApEnabled").invoke(wm);  // escondido, mas aberto a quem lê o Wi-Fi
                    return r instanceof Boolean ? (Boolean) r : null;
                }
                default: return null;
            }
        } catch (Exception e) {
            Log.w(TAG, "estado de " + alvo + ": " + e);
            return null;
        }
    }

    /** Configurações do sistema (rotação, brilho): o app precisa de "alterar configurações do sistema"; o shell concede. */
    private boolean podeEscreverSistema() {
        if (Settings.System.canWrite(ctx)) return true;
        shell("appops set " + pacote() + " WRITE_SETTINGS allow");
        return Settings.System.canWrite(ctx);
    }

    private boolean acessoNaoPerturbe() {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.isNotificationPolicyAccessGranted()) return true;
        shell("cmd notification allow_dnd " + pacote());
        return nm.isNotificationPolicyAccessGranted();
    }

    @Override public boolean api(String alvo, boolean ligar) {
        try {
            switch (alvo) {
                case "lanterna": {
                    CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
                    String id = cameraComFlash(cm);
                    if (id == null) return false;
                    ouvirLanterna();
                    cm.setTorchMode(id, ligar);
                    return true;
                }
                case "rotacao":
                    return podeEscreverSistema() && Settings.System.putInt(cr(), Settings.System.ACCELEROMETER_ROTATION, ligar ? 1 : 0);
                case "brilho_auto":
                    return podeEscreverSistema() && Settings.System.putInt(cr(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                            ligar ? Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC : Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                case "nao_perturbe": {
                    NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (!nm.isNotificationPolicyAccessGranted()) return false;
                    nm.setInterruptionFilter(ligar ? NotificationManager.INTERRUPTION_FILTER_PRIORITY : NotificationManager.INTERRUPTION_FILTER_ALL);
                    return true;
                }
                default: return false;  // Bluetooth, dados, avião, economia, localização, modo escuro, NFC: o Android não deixa um app comum
            }
        } catch (Exception e) {
            Log.w(TAG, "api " + alvo + ": " + e);
            return false;
        }
    }

    @Override public String shell(String comando) {
        ConexaoAdb.Resultado r = DepuracaoSemFio.shell(ctx, comando, 8000);
        if (r == null) return null;
        // "svc"/"cmd" desconhecido também sai com código 0 em alguns Android: o erro vem escrito na saída
        String saida = (r.saida + " " + r.erro).toLowerCase(java.util.Locale.ROOT);
        if (!r.ok() || saida.contains("unknown command") || saida.contains("can't find service") || saida.contains("exception")
                || saida.contains("usage:") || saida.contains("not found")) {
            Log.w(TAG, "shell \"" + comando + "\": " + r);
            return null;
        }
        return r.saida;
    }

    @Override public int bloco(String[] nomes, boolean ligar) {
        return controle == null ? -1 : controle.blocoRapido(nomes, ligar);
    }

    // ------------------------------------------------------------------ volume
    static int fluxo(String f) {
        switch (f == null ? "" : f) {
            case "toque": return AudioManager.STREAM_RING;
            case "alarme": return AudioManager.STREAM_ALARM;
            case "notificacao": return AudioManager.STREAM_NOTIFICATION;
            case "chamada": return AudioManager.STREAM_VOICE_CALL;
            default: return AudioManager.STREAM_MUSIC;
        }
    }

    private AudioManager audio() { return (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE); }

    @Override public int[] volume(String f) {
        try { int s = fluxo(f); return new int[]{audio().getStreamVolume(s), audio().getStreamMaxVolume(s)}; }
        catch (RuntimeException e) { return null; }
    }

    @Override public boolean volume(String f, int indice) {
        try { audio().setStreamVolume(fluxo(f), indice, AudioManager.FLAG_SHOW_UI); return true; }
        catch (SecurityException e) {  // zerar o toque mexe no não perturbe: com o acesso, tenta de novo
            if (!acessoNaoPerturbe()) return false;
            try { audio().setStreamVolume(fluxo(f), indice, AudioManager.FLAG_SHOW_UI); return true; } catch (RuntimeException e2) { return false; }
        } catch (RuntimeException e) { return false; }
    }

    // ------------------------------------------------------------------ brilho
    /** O máximo do brilho no aparelho (no Xiaomi passa de 255). */
    private int brilhoMax(int atual) {
        int max = 255;
        try {
            int id = android.content.res.Resources.getSystem().getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android");
            if (id != 0) max = android.content.res.Resources.getSystem().getInteger(id);
        } catch (RuntimeException e) { /* fica 255 */ }
        while (atual > max) max = max * 2 + 1;  // o valor de agora acima do máximo: a escala é maior (1023, 2047, 4095...)
        return max;
    }

    @Override public int[] brilho() {
        Integer v = sistema(Settings.System.SCREEN_BRIGHTNESS);
        if (v == null) return null;
        return new int[]{v, brilhoMax(v)};
    }

    @Override public boolean brilho(int valor) {
        try {
            if (!podeEscreverSistema()) return false;
            Settings.System.putInt(cr(), Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            return Settings.System.putInt(cr(), Settings.System.SCREEN_BRIGHTNESS, valor);
        } catch (RuntimeException e) {
            Log.w(TAG, "brilho: " + e);
            return false;
        }
    }

    // ------------------------------------------------------------------ silencioso / vibrar
    @Override public String modoToque() {
        try {
            int m = audio().getRingerMode();
            return m == AudioManager.RINGER_MODE_SILENT ? "silencioso" : m == AudioManager.RINGER_MODE_VIBRATE ? "vibrar" : "normal";
        } catch (RuntimeException e) { return null; }
    }

    @Override public boolean modoToque(String modo) {
        int m = "silencioso".equals(modo) ? AudioManager.RINGER_MODE_SILENT : "vibrar".equals(modo) ? AudioManager.RINGER_MODE_VIBRATE : AudioManager.RINGER_MODE_NORMAL;
        try { audio().setRingerMode(m); return true; }
        catch (RuntimeException e) { Log.w(TAG, "toque: " + e); return false; }
    }

    @Override public void esperar(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    @Override public String pacote() { return ctx.getPackageName(); }
}
