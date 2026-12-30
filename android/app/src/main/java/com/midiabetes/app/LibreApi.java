package com.midiabetes.app;
import android.content.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Cliente de la API NO oficial de LibreLinkUp (la que usa la app oficial de seguidores).
 * Abbott no la publica: puede cambiar o dejar de funcionar sin aviso.
 */
public class LibreApi {
    public static class Reading {
        public int value; public int trend; public long timeMillis; public int delta;
        public List<long[]> graph = new ArrayList<>(); // [millis, mgdl]
    }
    private final Context ctx; private final SecureStore secure; private final SharedPreferences prefs;
    public LibreApi(Context c) {
        ctx = c.getApplicationContext(); secure = new SecureStore(ctx);
        prefs = ctx.getSharedPreferences("state", Context.MODE_PRIVATE);
    }
    private String base() { return prefs.getString("base", "https://api-eu.libreview.io"); }

    private JSONObject request(String method, String url, JSONObject body, boolean auth) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setRequestMethod(method); con.setConnectTimeout(15000); con.setReadTimeout(20000);
        con.setRequestProperty("product", "llu.android");
        con.setRequestProperty("version", "4.16.0");
        con.setRequestProperty("Content-Type", "application/json");
        con.setRequestProperty("Accept", "application/json");
        if (auth) {
            String token = secure.get("token");
            if (token != null) con.setRequestProperty("authorization", "Bearer " + token);
            String uid = secure.get("userId");
            if (uid != null) con.setRequestProperty("account-id", sha256(uid));
        }
        if (body != null) {
            con.setDoOutput(true);
            try (OutputStream os = con.getOutputStream()) { os.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
        }
        int code = con.getResponseCode();
        InputStream is = code >= 200 && code < 300 ? con.getInputStream() : con.getErrorStream();
        String text = readAll(is);
        if (code == 401 || code == 403) throw new AuthException("Sesión caducada (" + code + ")");
        if (code < 200 || code >= 300) throw new Exception("LibreLinkUp respondió " + code + ": " + text);
        return new JSONObject(text);
    }
    public static class AuthException extends Exception { AuthException(String m){super(m);} }
    private String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
        while ((n = is.read(buf)) > 0) b.write(buf, 0, n);
        return b.toString("UTF-8");
    }
    private String sha256(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte x : d) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    /** Login con la cuenta seguidora LibreLinkUp. Maneja la redirección de región. */
    public void login(String email, String password) throws Exception {
        String base = "https://api-eu.libreview.io";
        for (int attempt = 0; attempt < 3; attempt++) {
            JSONObject body = new JSONObject().put("email", email).put("password", password);
            JSONObject r = request("POST", base + "/llu/auth/login", body, false);
            JSONObject data = r.optJSONObject("data");
            if (data == null) throw new Exception("Respuesta inesperada de LibreLinkUp: " + r);
            if (data.optBoolean("redirect", false)) {
                String region = data.optString("region", "eu");
                base = "https://api-" + region + ".libreview.io";
                continue;
            }
            JSONObject user = data.getJSONObject("user");
            JSONObject ticket = data.getJSONObject("authTicket");
            secure.put("email", email); secure.put("password", password);
            secure.put("token", ticket.getString("token"));
            secure.put("userId", user.getString("id"));
            prefs.edit().putString("base", base).remove("patientId").apply();
            return;
        }
        throw new Exception("LibreLinkUp redirige de región sin parar");
    }

    private String patientId() throws Exception {
        String pid = prefs.getString("patientId", null);
        if (pid != null && prefs.getString("patientName", null) != null) return pid;
        JSONObject r = request("GET", base() + "/llu/connections", null, true);
        JSONArray data = r.getJSONArray("data");
        if (data.length() == 0) throw new Exception("Tu cuenta LibreLinkUp no sigue a ningún sensor. Invita a esta cuenta desde LibreLink (Compartir / LibreLinkUp) y acepta la invitación.");
        JSONObject first = data.getJSONObject(0);
        captureDevice(first);
        pid = first.getString("patientId");
        String name = (first.optString("firstName","") + " " + first.optString("lastName","")).trim();
        prefs.edit().putString("patientId", pid)
            .putString("patientName", name).apply();
        return pid;
    }

    /** patientDevice.dtid dice qué app oficial sube la glucosa:
     *  40066/40067 LibreLink, 40068 app Libre 3 / app Libre nueva.
     *  La subida de tratamientos a LibreView usa la identidad
     *  contraria (ver LibreViewIdentity); un dtid desconocido la
     *  bloquea, nunca se adivina. */
    private void captureDevice(JSONObject conn){ captureDevice(conn,null); }
    private void captureDevice(JSONObject conn, JSONObject graph){
        try{
            JSONObject pd=conn.optJSONObject("patientDevice");
            if((pd==null || !pd.has("dtid")) && graph!=null){
                // Respaldo (como Sukrara): activeSensors[0].device.dtid.
                JSONArray as=graph.optJSONArray("activeSensors");
                if(as!=null && as.length()>0){
                    JSONObject first=as.optJSONObject(0);
                    if(first!=null) pd=first.optJSONObject("device");
                }
            }
            if(pd!=null && pd.has("dtid"))
                prefs.edit().putInt("dtid",pd.optInt("dtid",0)).apply();
            if(conn.has("targetLow")||conn.has("targetHigh"))
                prefs.edit().putInt("targetLow",conn.optInt("targetLow",70))
                    .putInt("targetHigh",conn.optInt("targetHigh",180)).apply();
        }catch(Exception ignored){}
    }
    public Reading fetch() throws Exception {
        try { return fetchGraph(); }
        catch (AuthException e) {
            String email = secure.get("email"), pass = secure.get("password");
            if (email == null) throw e;
            login(email, pass);
            return fetchGraph();
        }
    }
    private Reading fetchGraph() throws Exception {
        JSONObject r = request("GET", base() + "/llu/connections/" + patientId() + "/graph", null, true);
        JSONObject data = r.getJSONObject("data");
        JSONObject conn = data.getJSONObject("connection");
        captureDevice(conn, data);
        String cn = (conn.optString("firstName","") + " " + conn.optString("lastName","")).trim();
        if (!cn.isEmpty()) prefs.edit().putString("patientName", cn).apply();
        JSONObject gm = conn.getJSONObject("glucoseMeasurement");
        Reading rd = new Reading();
        rd.value = gm.getInt("Value");
        rd.trend = gm.optInt("TrendArrow", 3);
        rd.timeMillis = parseTime(gm.optString("Timestamp", ""));
        JSONArray g = data.optJSONArray("graphData");
        if (g != null) for (int i = 0; i < g.length(); i++) {
            JSONObject p = g.getJSONObject(i);
            long t = parseTime(p.optString("Timestamp", ""));
            if (t > 0) rd.graph.add(new long[]{t, p.getInt("Value")});
        }
        // delta = cambio en ~15 min (antes: contra la penúltima lectura del
        // gráfico, que podía ser de hace mucho y disparaba falsos rojos)
        // Cache para el widget y para abrir sin red
        // Cache para widgets/notificación sin red: valor + gráfico 12 h
        JSONArray cache = new JSONArray();
        long cutoff = rd.timeMillis - 12L*3600_000L;
        for (long[] pt : rd.graph) if (pt[0] >= cutoff) {
            JSONArray a = new JSONArray(); a.put(pt[0]); a.put(pt[1]); cache.put(a);
        }
        prefs.edit().putInt("lastValue", rd.value).putInt("lastTrend", rd.trend)
            .putLong("lastTime", rd.timeMillis)
            .putString("lastGraph", cache.toString()).apply();
        // Predicción + aprendizaje local; deja lastDelta (15 min) y
        // lastPred15/30 en prefs para widgets/notificación/coche.
        int[] pr = Predictor.onFetch(ctx, rd.value, rd.timeMillis, rd.graph);
        rd.delta = pr[0];
        maybeFetchLogbook();
        return rd;
    }
    /**
     * Dosis NFC de plumas inteligentes (v1.8): se registran en
     * LibreLink pasando la pluma por NFC. ¿Llegan a LibreLinkUp? El
     * endpoint /logbook de la API de seguidores devuelve, según la
     * comunidad, eventos de glucosa/alarmas de ~14 días; no consta que
     * traiga insulina ni hidratos. Aun así lo consultamos (máx. 1 vez/h
     * para cuidar batería y la API) y, si alguna entrada trae campos de
     * insulina/hidratos, se importa sin duplicar. El resultado real se
     * guarda en prefs (logbookStatus) y la app lo muestra con honestidad:
     * si no llegan, el registro rápido sigue siendo la vía.
     */
    private void maybeFetchLogbook() {
        long last = prefs.getLong("logbookLastCheck", 0);
        if (System.currentTimeMillis() - last < 3600_000L) return;
        prefs.edit().putLong("logbookLastCheck", System.currentTimeMillis()).apply();
        try { fetchLogbook(); } catch (Exception e) {
            prefs.edit().putString("logbookStatus",
                "No se pudo consultar el registro de LibreLinkUp (" + e.getMessage() + ").").apply();
        }
    }
    /** Fuerza la comprobación (botón en la app). Devuelve el diagnóstico. */
    public String checkLogbookNow() {
        prefs.edit().putLong("logbookLastCheck", System.currentTimeMillis()).apply();
        try { return fetchLogbook(); }
        catch (Exception e) {
            String m = "No se pudo consultar el registro de LibreLinkUp (" + e.getMessage() + ").";
            prefs.edit().putString("logbookStatus", m).apply();
            return m;
        }
    }
    private String fetchLogbook() throws Exception {
        JSONObject r = request("GET", base() + "/llu/connections/" + patientId() + "/logbook", null, true);
        JSONArray data = r.optJSONArray("data");
        if (data == null) {
            JSONObject d = r.optJSONObject("data");
            if (d != null) data = d.optJSONArray("logbook");
        }
        int entries = data == null ? 0 : data.length();
        int imported = 0, insulinSeen = 0;
        if (data != null) for (int i = 0; i < data.length(); i++) {
            JSONObject o = data.optJSONObject(i); if (o == null) continue;
            long t = parseTime(o.optString("Timestamp", o.optString("timestamp", "")));
            // Campos posibles de insulina/hidratos según variantes de la API
            double rapid = firstNum(o, "rapidInsulin", "RapidInsulin", "insulin", "Insulin",
                    "insulinUnits", "InsulinUnits", "bolus", "Bolus");
            double basal = firstNum(o, "longInsulin", "LongInsulin", "basalInsulin", "BasalInsulin");
            double carbs = firstNum(o, "carbs", "Carbs", "carbohydrates", "Carbohydrates",
                    "food", "Food", "grams", "Grams");
            if (rapid > 0) { insulinSeen++;
                if (!HealthLog.existsSimilar(ctx, "rapid", rapid, t)) {
                    HealthLog.addAt(ctx, "rapid", rapid, "NovoPen NFC (LibreLinkUp)", t, "nfc-logbook");
                    imported++;
                } }
            if (basal > 0) { insulinSeen++;
                if (!HealthLog.existsSimilar(ctx, "basal", basal, t)) {
                    HealthLog.addAt(ctx, "basal", basal, "LibreLinkUp", t, "nfc-logbook");
                    imported++;
                } }
            if (carbs > 0 && !HealthLog.existsSimilar(ctx, "carbs", carbs, t)) {
                HealthLog.addAt(ctx, "carbs", carbs, "LibreLinkUp", t, "nfc-logbook");
                imported++;
            }
        }
        String status;
        if (insulinSeen > 0)
            status = "LibreLinkUp sí trae dosis: " + insulinSeen + " entradas de insulina en el registro, "
                   + imported + " nuevas importadas sin duplicar.";
        else
            status = "Comprobado: el registro de LibreLinkUp trae " + entries
                   + " eventos de glucosa/alarmas, pero NO las dosis NFC de tu pluma. "
                   + "Abbott no las comparte con seguidores, así que de momento hay que "
                   + "apuntar la dosis con el registro rápido (un toque).";
        prefs.edit().putString("logbookStatus", status)
            .putInt("logbookEntries", entries).putInt("logbookInsulin", insulinSeen).apply();
        if (imported > 0) Predictor.recompute(ctx);
        return status;
    }
    private double firstNum(JSONObject o, String... keys) {
        for (String k : keys) if (o.has(k)) {
            double v = o.optDouble(k, 0);
            if (v > 0) return v;
        }
        return 0;
    }
    static long parseTime(String s) {
        String[] fmts = {"M/d/yyyy h:mm:ss a", "M/d/yyyy h:mm a", "yyyy-MM-dd'T'HH:mm:ss"};
        for (String f : fmts) try {
            return new SimpleDateFormat(f, Locale.US).parse(s).getTime();
        } catch (Exception ignored) {}
        return System.currentTimeMillis();
    }
    public static String arrow(int trend) {
        switch (trend) {
            case 1: return "⬇"; case 2: return "↘"; case 4: return "↗"; case 5: return "⬆";
            default: return "→";
        }
    }
}
