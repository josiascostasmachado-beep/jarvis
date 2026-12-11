package com.josias.jarvis.cerebro;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;

/** Mapas de apps e receitas aprendidas (memory/mapas_apps.json). Porta de core/mapas.py. */
public final class Mapas {
    private Mapas() { }

    private static File arquivo() { return Armazem.memoria("mapas_apps.json"); }

    private static synchronized JSONObject todos() {
        String t = Armazem.ler(arquivo());
        if (t == null) return new JSONObject();
        try { return new JSONObject(t); } catch (JSONException e) { return new JSONObject(); }
    }

    public static synchronized JSONObject carregar(String app) { return todos().optJSONObject(app); }

    public static synchronized void salvar(String app, JSONObject dados) {
        try {
            JSONObject t = todos();
            t.put(app, dados);
            Armazem.gravar(arquivo(), t.toString(2));
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }
}
