package com.josias.jarvis;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import com.josias.jarvis.cerebro.Controle;
import com.josias.jarvis.cerebro.Texto;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Serviço de acessibilidade: os olhos e as mãos do Jarvis na tela (lê a árvore de views, toca, desliza, volta).
 *  Substitui o Shizuku (uiautomator dump / input tap / input swipe / dumpsys window). */
public class JarvisAcessibilidade extends AccessibilityService {
    static final String TAG = "JarvisAcess";

    /** O serviço conectado (null se a acessibilidade do Jarvis está desligada). */
    static volatile JarvisAcessibilidade instancia;

    private volatile String focoPacote = "", focoClasse = "";

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        instancia = this;
        Log.i(TAG, "acessibilidade conectada");
    }

    @Override public boolean onUnbind(Intent intent) {
        if (instancia == this) instancia = null;
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        if (instancia == this) instancia = null;
        super.onDestroy();
    }

    @Override public void onInterrupt() { }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = e.getPackageName(), cls = e.getClassName();
        if (pkg == null || pkg.toString().equals(getPackageName())) return;  // a bolha do próprio Jarvis não conta
        String c = cls == null ? "" : cls.toString();
        // janelas de popup/teclado/menu não são o "foco" do app: guarda só a classe de atividade/diálogo de verdade
        if (!c.startsWith("android.") && !c.startsWith("androidx.")) { focoPacote = pkg.toString(); focoClasse = c; }
        else if (!pkg.toString().equals(focoPacote)) { focoPacote = pkg.toString(); focoClasse = ""; }
    }

    // ------------------------------------------------------------------ leitura
    private AccessibilityNodeInfo raiz() {
        for (int i = 0; i < 4; i++) {
            AccessibilityNodeInfo r = getRootInActiveWindow();
            if (r != null) return r;
            try { Thread.sleep(150); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
        }
        return null;
    }

    /** Pacote do app na frente ("" se não sabe). */
    String pacoteEmFrente() {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        if (r != null && r.getPackageName() != null && !r.getPackageName().toString().equals(getPackageName())) return r.getPackageName().toString();
        return focoPacote;
    }

    String foco() {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        String pkg = r != null && r.getPackageName() != null ? r.getPackageName().toString() : "";
        if (pkg.isEmpty()) return focoPacote.isEmpty() ? "" : focoPacote + "/" + focoClasse;
        if (pkg.equals(focoPacote)) return pkg + "/" + focoClasse;
        return pkg + "/";
    }

    List<Controle.Elemento> lerTela() {
        AccessibilityNodeInfo r = raiz();
        if (r == null) throw new RuntimeException("sem janela ativa para ler");
        List<Controle.Elemento> out = new ArrayList<>();
        coletar(r, out, 0);
        return out;
    }

    private void coletar(AccessibilityNodeInfo n, List<Controle.Elemento> out, int prof) {
        if (n == null || prof > 60) return;
        if (n.isVisibleToUser()) {
            CharSequence t = n.getText(), d = n.getContentDescription();
            String texto = t != null ? t.toString().trim() : "";
            String origem = "text";
            if (texto.isEmpty()) { texto = d != null ? d.toString().trim() : ""; origem = "content-desc"; }
            if (!texto.isEmpty()) {
                Rect b = new Rect();
                n.getBoundsInScreen(b);
                if (b.right > b.left && b.bottom > b.top) out.add(new Controle.Elemento(texto, (b.left + b.right) / 2, (b.top + b.bottom) / 2, origem));
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) coletar(n.getChild(i), out, prof + 1);
    }

    // ------------------------------------------------------------------ gestos
    private boolean gesto(Path p, long ms) {
        CountDownLatch l = new CountDownLatch(1);
        boolean[] ok = {false};
        GestureDescription g = new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, Math.max(1, ms))).build();
        boolean enviou = dispatchGesture(g, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription d) { ok[0] = true; l.countDown(); }
            @Override public void onCancelled(GestureDescription d) { l.countDown(); }
        }, null);
        if (!enviou) return false;
        try { l.await(ms + 2000, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return ok[0];
    }

    boolean tocar(int x, int y) {
        Path p = new Path();
        p.moveTo(x, y);
        return gesto(p, 60);
    }

    boolean deslizar(int x1, int y1, int x2, int y2, int ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        return gesto(p, ms);
    }

    // ------------------------------------------------------------------ texto, interruptores
    boolean digitar(String texto) {
        AccessibilityNodeInfo r = raiz();
        if (r == null) return false;
        AccessibilityNodeInfo campo = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (campo == null || !campo.isEditable()) campo = primeiroEditavel(r, 0);
        if (campo == null) return false;
        CharSequence atual = campo.getText();
        String novo = (atual != null && !campo.isShowingHintText() ? atual.toString() : "") + texto;
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, novo);
        return campo.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
    }

    private AccessibilityNodeInfo primeiroEditavel(AccessibilityNodeInfo n, int prof) {
        if (n == null || prof > 60) return null;
        if (n.isEditable()) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo a = primeiroEditavel(n.getChild(i), prof + 1);
            if (a != null) return a;
        }
        return null;
    }

    private static String textoDe(AccessibilityNodeInfo n, int prof) {
        if (n == null || prof > 4) return "";
        StringBuilder sb = new StringBuilder();
        if (n.getText() != null) sb.append(n.getText()).append(' ');
        if (n.getContentDescription() != null) sb.append(n.getContentDescription()).append(' ');
        for (int i = 0; i < n.getChildCount(); i++) sb.append(textoDe(n.getChild(i), prof + 1));
        return sb.toString();
    }

    private static String chave(String s) { return Texto.semAcento(s).replace("-", "").replace("‑", ""); }

    int alternarSwitch(String contem, boolean ligar) {
        AccessibilityNodeInfo r = raiz();
        if (r == null) return -1;
        return alternar(r, chave(contem), ligar, 0);
    }

    private int alternar(AccessibilityNodeInfo n, String contem, boolean ligar, int prof) {
        if (n == null || prof > 60) return -1;
        if (n.isCheckable()) {
            AccessibilityNodeInfo pai = n.getParent();
            String nome = chave(textoDe(n, 3) + " " + textoDe(pai, 0) + " " + (pai != null ? textoDe(pai, 1) : ""));
            if (nome.contains(contem)) {
                if (n.isChecked() == ligar) return 0;
                AccessibilityNodeInfo alvo = n;
                for (int i = 0; i < 4 && alvo != null && !alvo.isClickable(); i++) alvo = alvo.getParent();
                return (alvo != null && alvo.performAction(AccessibilityNodeInfo.ACTION_CLICK)) ? 1 : -1;
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            int x = alternar(n.getChild(i), contem, ligar, prof + 1);
            if (x >= 0) return x;
        }
        return -1;
    }

    // ------------------------------------------------------------------ apps e telas do sistema
    boolean abrir(String pacote) {
        try {
            Intent it = getPackageManager().getLaunchIntentForPackage(pacote);
            if (it == null) return false;
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(it);
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "abrir " + pacote + ": " + e);
            return false;
        }
    }

    boolean abrirPainelWifi() {
        try {
            Intent it = new Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "painel wifi: " + e);
            return false;
        }
    }

    boolean global(int acao) { return performGlobalAction(acao); }

    int[] tamanho() {
        android.graphics.Rect b = ((WindowManager) getSystemService(WINDOW_SERVICE)).getMaximumWindowMetrics().getBounds();
        return new int[]{b.width(), b.height()};
    }
}
