package com.josias.jarvis.adb;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;

import java.security.KeyStore;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** O Jarvis com o poder do shell (o mesmo usuário "shell" do adb/Shizuku) usando a depuração sem fio do próprio Android.
 *
 *  <p>Como funciona: uma vez, o Jorge abre "Parear dispositivo com código de pareamento" nas opções do desenvolvedor e o
 *  Jarvis pareia com ele mesmo (cliente ADB próprio, ver {@link Pareamento}). A chave do Jarvis fica cifrada com o
 *  Android Keystore e nunca sai do celular. Depois disso ele se conecta em 127.0.0.1 sempre que a depuração sem fio está
 *  ligada, e com a permissão WRITE_SECURE_SETTINGS (que ele mesmo se dá na primeira conexão) religa a depuração sem fio
 *  sozinho depois de reiniciar ou de reconectar no Wi-Fi.
 *
 *  <p>O shell é só para operações fixas do próprio Jarvis (permissões, religar a acessibilidade, Wi-Fi), nunca um
 *  comando livre vindo da conversa.
 *
 *  <p>Limites do Android/HyperOS: precisa de Wi-Fi (sem Wi-Fi o Android desliga a depuração sem fio); as opções do
 *  desenvolvedor têm de ficar ligadas; numa rede nova o Android pergunta "Permitir depuração sem fio nesta rede?";
 *  o Android esquece a autorização se ficar 7 dias sem usar (o Jarvis usa a cada reconexão, então não expira enquanto
 *  ele roda). Sem nada disso, a reserva é o Shizuku ({@link ShizukuReserva}). */
public final class DepuracaoSemFio {
    private static final String TAG = "JarvisAdb";
    private static final String PREFS = "depuracao_sem_fio";
    private static final String ALIAS = "jarvis_chave_adb";
    /** Configuração global que liga a depuração sem fio (a mesma do interruptor das opções do desenvolvedor). */
    public static final String ADB_WIFI = "adb_wifi_enabled";
    public static final String NOME = "jarvis@celular";

    private static final Object TRAVA = new Object();
    private static volatile ConexaoAdb conexao;
    private static ChaveAdb chave;
    private static volatile boolean restaurando;
    private static volatile String ultimoEstado = "";

    private DepuracaoSemFio() { }

    private static SharedPreferences p(Context c) { return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    // ------------------------------------------------------------------ chave (cifrada no Keystore)
    private static SecretKey cofre() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return g.generateKey();
    }

    /** A chave RSA do Jarvis como "computador" do ADB; cria e guarda na primeira vez. */
    static ChaveAdb chave(Context ctx) throws Exception {
        synchronized (TRAVA) {
            if (chave != null) return chave;
            SharedPreferences s = p(ctx);
            String iv = s.getString("chave_iv", null), ct = s.getString("chave_ct", null), cert = s.getString("cert", null);
            if (iv != null && ct != null && cert != null) {
                try {
                    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                    c.init(Cipher.DECRYPT_MODE, cofre(), new GCMParameterSpec(128, Base64.getDecoder().decode(iv)));
                    chave = ChaveAdb.de(c.doFinal(Base64.getDecoder().decode(ct)), Base64.getDecoder().decode(cert));
                    return chave;
                } catch (Exception e) {
                    Log.w(TAG, "chave guardada ilegível, gerando outra (vai precisar parear de novo): " + e);
                    s.edit().putBoolean("pareado", false).commit();
                }
            }
            ChaveAdb k = ChaveAdb.nova();
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, cofre());
            byte[] cifrada = c.doFinal(k.privadaPkcs8());
            s.edit().putString("chave_iv", Base64.getEncoder().encodeToString(c.getIV()))
                    .putString("chave_ct", Base64.getEncoder().encodeToString(cifrada))
                    .putString("cert", Base64.getEncoder().encodeToString(k.certificadoDer()))
                    .putBoolean("pareado", false).commit();
            chave = k;
            return k;
        }
    }

    // ------------------------------------------------------------------ pareamento
    public static boolean pareado(Context ctx) { return p(ctx).getBoolean("pareado", false); }

    /** Pareia o Jarvis com a depuração sem fio deste celular. Lança {@link Pareamento.CodigoErrado} se o código não bate. */
    public static void parear(Context ctx, int porta, String codigo) throws Exception {
        if (Build.VERSION.SDK_INT < 30) throw new IllegalStateException("a depuração sem fio só existe do Android 11 em diante");
        ChaveAdb k = chave(ctx);
        String guid = Pareamento.parear("127.0.0.1", porta, codigo.trim(), k, NOME, (s, rotulo, tam) ->
                android.net.ssl.SSLSockets.exportKeyingMaterial(s, rotulo, null, tam));
        p(ctx).edit().putBoolean("pareado", true).putString("guid", guid).putLong("pareado_em", System.currentTimeMillis())
                .remove("perdeu_autorizacao").commit();
        Log.i(TAG, "pareado com " + guid);
        fechar();
    }

    /** Esquece o pareamento (a chave fica; no celular dá para revogar em "Revogar autorizações de depuração USB"). */
    public static void esquecer(Context ctx) {
        p(ctx).edit().putBoolean("pareado", false).remove("guid").remove("porta").commit();
        fechar();
    }

    // ------------------------------------------------------------------ conexão
    private static void fechar() {
        synchronized (TRAVA) { if (conexao != null) { conexao.close(); conexao = null; } }
    }

    public static boolean conectado() { ConexaoAdb c = conexao; return c != null && c.aberta(); }

    /** Conecta (ou confere a conexão) com a depuração sem fio deste celular. */
    public static boolean conectar(Context ctx, long esperaMs) {
        if (!pareado(ctx) || Build.VERSION.SDK_INT < 30) return false;
        synchronized (TRAVA) {
            if (conexao != null && conexao.aberta()) return true;
            fechar();
            ChaveAdb k;
            try { k = chave(ctx); } catch (Exception e) { ultimoEstado = "chave: " + e.getMessage(); return false; }
            SharedPreferences s = p(ctx);
            int guardada = s.getInt("porta", -1);
            if (guardada > 0 && tentar(ctx, guardada, k)) return true;
            if (Settings.Global.getInt(ctx.getContentResolver(), ADB_WIFI, 0) != 1) { ultimoEstado = "depuração sem fio desligada"; return false; }
            int porta = Descoberta.porta(ctx, Descoberta.CONEXAO, esperaMs);
            if (porta <= 0) { ultimoEstado = "não achei a porta da depuração sem fio"; return false; }
            return tentar(ctx, porta, k);
        }
    }

    private static boolean tentar(Context ctx, int porta, ChaveAdb k) {
        try {
            conexao = ConexaoAdb.conectar("127.0.0.1", porta, k);
            p(ctx).edit().putInt("porta", porta).putLong("ultima_conexao", System.currentTimeMillis()).remove("perdeu_autorizacao").apply();
            ultimoEstado = "conectado";
            Log.i(TAG, "conectado na porta " + porta);
            return true;
        } catch (ConexaoAdb.NaoAutorizado e) {
            // o celular não reconhece mais a chave: autorizações revogadas ou 7 dias sem uso
            p(ctx).edit().putBoolean("perdeu_autorizacao", true).apply();
            ultimoEstado = "o celular não aceita mais o pareamento";
            return false;
        } catch (Exception e) {
            ultimoEstado = "porta " + porta + ": " + e.getMessage();
            return false;
        }
    }

    /** Roda um comando fixo do Jarvis no shell: depuração sem fio primeiro, Shizuku de reserva; null se nenhum dos dois. */
    public static ConexaoAdb.Resultado shell(Context ctx, String comando, int timeoutMs) {
        for (int t = 0; t < 2; t++) {
            if (!conectar(ctx, 6000)) break;
            ConexaoAdb c;
            synchronized (TRAVA) { c = conexao; }
            if (c == null) break;
            try { return c.shell(comando, timeoutMs); }
            catch (Exception e) { Log.w(TAG, "shell caiu (" + e + "), reconectando"); fechar(); }
        }
        return ShizukuReserva.shell(comando, timeoutMs);
    }

    /** Instala (atualiza) o APK do próprio Jarvis pelo "cmd package install", mandando o arquivo pela entrada, como o
     *  "adb install": o shell não lê a pasta privada do app. Só para o APK que o Jarvis baixou e conferiu
     *  ({@code Atualizacao}); sem "-d", o Android recusa versão mais velha. null se não há depuração sem fio. */
    public static String instalarApk(Context ctx, java.io.File apk) {
        if (!conectar(ctx, 6000)) return null;
        ConexaoAdb c;
        synchronized (TRAVA) { c = conexao; }
        if (c == null) return null;
        try (java.io.InputStream in = new java.io.FileInputStream(apk)) {
            return c.exec("cmd package install -r -S " + apk.length(), in, 120000).trim();
        } catch (Exception e) {
            fechar();
            return "Falha pela depuração sem fio: " + e.getMessage();
        }
    }

    /** Há algum shell disponível agora (sem esperar a descoberta)? */
    public static boolean temShell(Context ctx) { return conectado() || ShizukuReserva.pronto(); }

    // ------------------------------------------------------------------ religar sozinho
    public static boolean podeLigarSozinho(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean ligada(Context ctx) { return Settings.Global.getInt(ctx.getContentResolver(), ADB_WIFI, 0) == 1; }

    static boolean noWifi(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return true;
            }
        } catch (RuntimeException e) {  // sem ACCESS_NETWORK_STATE o Android lança SecurityException: nunca derrubar a tela por isso
            android.util.Log.w("JarvisAdb", "noWifi: " + e);
        }
        return false;
    }

    /** Liga a depuração sem fio (precisa de WRITE_SECURE_SETTINGS e de Wi-Fi conectado). Numa rede que não está marcada
     *  como "sempre permitir", o próprio Android pergunta na tela. */
    public static boolean ligarDepuracao(Context ctx) {
        if (!podeLigarSozinho(ctx) || !noWifi(ctx)) return false;
        if (ligada(ctx)) return true;
        try { return Settings.Global.putInt(ctx.getContentResolver(), ADB_WIFI, 1); }
        catch (SecurityException e) { Log.w(TAG, "sem permissão para ligar a depuração sem fio: " + e); return false; }
    }

    /** Depois de reiniciar ou reconectar no Wi-Fi: liga a depuração sem fio, conecta e põe o Jarvis em ordem
     *  (permissões, acessibilidade, notificações, serviço). Roda em segundo plano; chamar de novo enquanto roda não faz nada. */
    /** Já tem uma restauração em andamento (outro pedido não espera por ela: o callback dele roda na hora). */
    public static boolean restaurando() { return restaurando; }

    public static void restaurar(final Context ctx, final Runnable fim) {
        final Context app = ctx.getApplicationContext();
        // o callback pode chamar shell/rede (temShell, iniciarServico): nunca na thread de quem pediu (os jobs rodam na principal)
        if (!pareado(app) || restaurando) { if (fim != null) new Thread(fim, "depuracao-fim").start(); return; }
        restaurando = true;
        new Thread(() -> {
            try {
                boolean ligou = ligarDepuracao(app);
                long ate = System.currentTimeMillis() + (ligou ? 25000 : 8000);
                boolean ok = false;
                while (!ok && System.currentTimeMillis() < ate) {
                    ok = conectar(app, 6000);
                    if (!ok) try { Thread.sleep(2000); } catch (InterruptedException e) { break; }
                }
                Log.i(TAG, "restaurar: " + (ok ? "conectado" : ultimoEstado));
                if (ok || ShizukuReserva.pronto()) manutencao(app);
            } catch (Throwable e) {
                Log.w(TAG, "restaurar: " + e);
            } finally {
                restaurando = false;
                if (fim != null) fim.run();
            }
        }, "depuracao-restaurar").start();
    }

    /** Pacote/serviços do próprio Jarvis (fixos: nada aqui vem da conversa). */
    private static final String PKG = "com.josias.jarvis";
    private static final String ACESSIBILIDADE = PKG + "/" + PKG + ".JarvisAcessibilidade";
    private static final String NOTIFICACOES = PKG + "/" + PKG + ".JarvisNotificacoes";

    /** As mesmas liberações do app/install.sh, mais a permissão de religar a depuração sem fio sozinho. */
    private static final String[] PERMISSOES = {
            "pm grant " + PKG + " android.permission.WRITE_SECURE_SETTINGS",
            "pm grant " + PKG + " android.permission.POST_NOTIFICATIONS",
            "pm grant " + PKG + " android.permission.RECORD_AUDIO",
            "cmd appops set " + PKG + " SYSTEM_ALERT_WINDOW allow",
            "cmd appops set " + PKG + " GET_USAGE_STATS allow",
            "cmd appops set " + PKG + " 10008 allow",  // autoinício (Xiaomi)
            "cmd appops set " + PKG + " RUN_ANY_IN_BACKGROUND allow",
            "cmd deviceidle whitelist +" + PKG,
    };

    /** Dá as permissões e, se o Jarvis estava ligado, religa a acessibilidade, o acesso às notificações e o serviço. */
    public static String manutencao(Context ctx) {
        StringBuilder r = new StringBuilder();
        StringBuilder cmd = new StringBuilder();
        for (String c : PERMISSOES) cmd.append(c).append(" >/dev/null 2>&1; ");
        ConexaoAdb.Resultado res = shell(ctx, cmd.toString(), 30000);
        if (res == null) return "sem shell";
        r.append(podeLigarSozinho(ctx) ? "permissões ok" : "permissões dadas, mas o Android recusou WRITE_SECURE_SETTINGS");
        boolean ligado = ctx.getSharedPreferences("jarvis", Context.MODE_PRIVATE).getBoolean("ligado", false);
        if (!ligado) return r.toString();
        if (!acessibilidadeLigada(ctx)) {
            String atual = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            String nova = listaComAcessibilidade(atual);
            ConexaoAdb.Resultado a = shell(ctx, "settings put secure enabled_accessibility_services '" + nova + "'"
                    + " && settings put secure accessibility_enabled 1", 10000);
            r.append(a != null && a.ok() ? "; acessibilidade religada" : "; não consegui religar a acessibilidade");
        }
        android.app.NotificationManager nm = (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 27 && !nm.isNotificationListenerAccessGranted(ComponentName.unflattenFromString(NOTIFICACOES))) {
            ConexaoAdb.Resultado a = shell(ctx, "cmd notification allow_listener " + NOTIFICACOES, 10000);
            r.append(a != null && a.ok() ? "; notificações religadas" : "; não consegui religar as notificações");
        }
        return r.toString();
    }

    /** A lista de serviços de acessibilidade com o do Jarvis incluído, para ir dentro de aspas simples do shell. Só aceita
     *  nomes de componente (letras, números e _ . $ / :); se a lista atual tiver outra coisa, não aproveita e deixa só o do Jarvis. */
    public static String listaComAcessibilidade(String atual) {
        boolean vazia = atual == null || atual.isEmpty() || "null".equals(atual);
        if (vazia || !atual.matches("[A-Za-z0-9_.$/:]+")) return ACESSIBILIDADE;
        for (String s : atual.split(":")) if (s.equals(ACESSIBILIDADE)) return atual;
        return atual + ":" + ACESSIBILIDADE;
    }

    /** O serviço de acessibilidade do Jarvis está na lista de ligados? */
    public static boolean acessibilidadeLigada(Context ctx) {
        String l = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (l == null) return false;
        for (String s : l.split(":")) {
            ComponentName c = ComponentName.unflattenFromString(s);
            if (c != null && c.getPackageName().equals(PKG) && c.getClassName().endsWith(".JarvisAcessibilidade")) return true;
        }
        return false;
    }

    /** Liga o serviço do Jarvis pelo shell (depois de reiniciar o celular, o app sozinho não pode). */
    public static boolean iniciarServico(Context ctx) {
        ConexaoAdb.Resultado r = shell(ctx, "am start-foreground-service -n " + PKG + "/.JarvisService", 10000);
        return r != null && r.ok();
    }

    /** Liga ou desliga o Wi-Fi pelo shell. Desligar derruba a própria depuração sem fio (o comando já foi entregue). */
    public static boolean wifi(Context ctx, boolean ligar) {
        if (ligar) {  // sem Wi-Fi não há depuração sem fio: só o Shizuku consegue ligar
            ConexaoAdb.Resultado r = ShizukuReserva.shell("svc wifi enable", 10000);
            return r != null && r.ok();
        }
        if (conectar(ctx, 4000)) {
            ConexaoAdb c;
            synchronized (TRAVA) { c = conexao; }
            if (c != null) {  // outra thread pode ter chamado fechar() entre conectar() e aqui
                try { c.shell("svc wifi disable", 4000); fechar(); return true; }
                catch (Exception e) { android.util.Log.w("DepuracaoSemFio", "svc wifi disable: " + e); }
            }
            fechar();
        }
        ConexaoAdb.Resultado r = ShizukuReserva.shell("svc wifi disable", 10000);
        return r != null && r.ok();
    }

    /** Uma linha para a tela do app. */
    public static String estado(Context ctx) {
        if (Build.VERSION.SDK_INT < 30) return "Este Android não tem depuração sem fio (precisa do 11 ou mais novo).";
        SharedPreferences s = p(ctx);
        StringBuilder b = new StringBuilder();
        if (!pareado(ctx)) b.append("○ Não pareado.");
        else if (s.getBoolean("perdeu_autorizacao", false)) b.append("● O celular esqueceu o pareamento: pareie de novo.");
        else if (conectado()) b.append("● Conectado pela depuração sem fio.");
        else if (!noWifi(ctx)) b.append("● Pareado. Sem Wi-Fi agora (a depuração sem fio só funciona no Wi-Fi).");
        else if (!ligada(ctx)) b.append("● Pareado. Depuração sem fio desligada" + (podeLigarSozinho(ctx) ? " (o Jarvis religa sozinho)." : "."));
        else b.append("● Pareado. Depuração sem fio ligada.");
        if (pareado(ctx)) b.append(podeLigarSozinho(ctx) ? "\nReligar sozinho: sim." : "\nReligar sozinho: ainda não (falta a primeira conexão).");
        b.append(ShizukuReserva.pronto() ? "\nReserva Shizuku: pronta." : ShizukuReserva.rodando() ? "\nReserva Shizuku: rodando, falta permitir." : "\nReserva Shizuku: desligado.");
        if (!ultimoEstado.isEmpty() && !conectado() && pareado(ctx)) b.append("\nÚltima tentativa: ").append(ultimoEstado);
        return b.toString();
    }
}
