package com.josias.jarvis.adb;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.util.Log;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Acha a porta da depuração sem fio do próprio celular pelo mDNS da rede (o mesmo anúncio que o Android faz para o PC).
 *  {@link #PAREAMENTO} só aparece enquanto a janela "Parear com código" está aberta; {@link #CONEXAO} enquanto a depuração
 *  sem fio está ligada. Anúncios de outros aparelhos da rede são ignorados (só vale o que tem o IP deste celular). */
public final class Descoberta {
    public static final String PAREAMENTO = "_adb-tls-pairing._tcp";
    public static final String CONEXAO = "_adb-tls-connect._tcp";
    private static final String TAG = "JarvisAdb";

    private Descoberta() { }

    /** Porta do serviço {@code tipo} deste celular, ou -1 se não apareceu em {@code timeoutMs}. */
    public static int porta(Context ctx, String tipo, long timeoutMs) {
        NsdManager nsd = (NsdManager) ctx.getApplicationContext().getSystemService(Context.NSD_SERVICE);
        final LinkedBlockingQueue<NsdServiceInfo> achados = new LinkedBlockingQueue<>();
        final CountDownLatch comecou = new CountDownLatch(1);
        NsdManager.DiscoveryListener ouvinte = new NsdManager.DiscoveryListener() {
            public void onStartDiscoveryFailed(String t, int e) { Log.w(TAG, "mDNS não começou: " + e); comecou.countDown(); }
            public void onStopDiscoveryFailed(String t, int e) { }
            public void onDiscoveryStarted(String t) { comecou.countDown(); }
            public void onDiscoveryStopped(String t) { }
            public void onServiceFound(NsdServiceInfo s) { achados.offer(s); }
            public void onServiceLost(NsdServiceInfo s) { }
        };
        long fim = System.currentTimeMillis() + timeoutMs;
        try {
            nsd.discoverServices(tipo, NsdManager.PROTOCOL_DNS_SD, ouvinte);
        } catch (RuntimeException e) {
            Log.w(TAG, "mDNS: " + e);
            return -1;
        }
        try {
            while (true) {
                long resta = fim - System.currentTimeMillis();
                if (resta <= 0) return -1;
                NsdServiceInfo s = achados.poll(resta, TimeUnit.MILLISECONDS);
                if (s == null) return -1;
                NsdServiceInfo r = resolver(nsd, s, Math.min(5000, Math.max(1000, fim - System.currentTimeMillis())));
                if (r != null && r.getHost() != null && desteCelular(r.getHost()) && r.getPort() > 0) {
                    Log.i(TAG, tipo + " em " + r.getHost().getHostAddress() + ":" + r.getPort());
                    return r.getPort();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        } finally {
            try { nsd.stopServiceDiscovery(ouvinte); } catch (RuntimeException e) { }
        }
    }

    @SuppressWarnings("deprecation")  // resolveService ainda funciona no Android 14/15; a API nova só existe do 14 em diante
    private static NsdServiceInfo resolver(NsdManager nsd, NsdServiceInfo s, long timeoutMs) throws InterruptedException {
        final NsdServiceInfo[] res = new NsdServiceInfo[1];
        final CountDownLatch fim = new CountDownLatch(1);
        try {
            nsd.resolveService(s, new NsdManager.ResolveListener() {
                public void onResolveFailed(NsdServiceInfo i, int e) { fim.countDown(); }
                public void onServiceResolved(NsdServiceInfo i) { res[0] = i; fim.countDown(); }
            });
        } catch (RuntimeException e) { return null; }
        fim.await(timeoutMs, TimeUnit.MILLISECONDS);
        return res[0];
    }

    /** O endereço anunciado é de uma interface deste celular? */
    static boolean desteCelular(InetAddress host) {
        for (InetAddress a : enderecos()) if (a.equals(host)) return true;
        return false;
    }

    private static List<InetAddress> enderecos() {
        List<InetAddress> l = new ArrayList<>();
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces()))
                l.addAll(Collections.list(n.getInetAddresses()));
        } catch (Exception e) { }
        return l;
    }
}
