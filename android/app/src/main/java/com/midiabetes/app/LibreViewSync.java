package com.midiabetes.app;
import android.content.*;
import android.os.Build;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Sincronizar bolos a LibreView como segundo dispositivo.
 *
 * Vía NO oficial, la misma que usan Juggluco/Sukrara: LibreView mantiene
 * un DeviceId activo y una sesión viva POR IDENTIDAD de app. Esta app
 * sube SOLO tratamientos (insulina e hidratos registrados a mano aquí)
 * presentándose con la identidad CONTRARIA a la de la app oficial que
 * sube la glucosa (ver LibreViewIdentity para la matriz dtid->identidad
 * y las fuentes), con su propio DeviceId por identidad, sin glucosa,
 * sin registro de sensor y sin sensorstart. Nunca se inicia sesión con
 * la identidad de la app oficial: eso cortaría su subida de glucosa en
 * silencio (seguiría alarmando, pero LibreView/LibreLinkUp dejarían de
 * recibir lecturas hasta volver a iniciar sesión en ella).
 *
 * Caso de el usuario hoy: su app principal es la app Libre nueva de Abbott,
 * que no reconoce su pluma inteligente, así que sus dosis ya no
 * llegan a LibreView por la pluma. Registrar el bolo aquí es la vía
 * para que llegue a su endocrina, como segundo dispositivo
 * «FreeStyle LibreLink», sin tocar la app Libre ni sus alarmas. Si
 * alguna vez vuelve a LibreLink (y a la pluma por NFC), la identidad
 * pasa a ser la de Libre 3, como en la v2.6, y sigue valiendo la regla
 * de cada dosis en una sola app.
 *
 * Seguridad: apagado por defecto; credenciales cifradas con Keystore
 * solo en este móvil; sin take-over automático (SetDevice solo con toque
 * explícito y confirmación si la identidad contraria tiene otro
 * dispositivo, p. ej. su antiguo LibreLink); prueba guiada con una nota
 * antes de activar la subida automática, y repetida si cambia la
 * identidad; cada registro lleva id+versión y recordNumber determinista,
 * así re-subir no duplica (LibreView guarda la primera versión de cada
 * recordNumber) y editar/borrar envía la retractación de la versión
 * subida. Lo importado de la pluma NFC/LibreLink nunca se re-sube
 * (lv=-1) y el histórico antiguo tampoco (sin backfill).
 * status 0 no prueba que se vea: hay que comprobarlo en LibreView.
 */
public class LibreViewSync {
    private static final String CAPS_LIBRE3 =
        "\"scheduledContinuousGlucose\",\"unscheduledContinuousGlucose\",\"currentGlucose\","
        + "\"insulin\",\"food\","
        + "\"generic-com.abbottdiabetescare.informatics.exercise\","
        + "\"generic-com.abbottdiabetescare.informatics.ondemandalarm.low\","
        + "\"generic-com.abbottdiabetescare.informatics.ondemandalarm.high\","
        + "\"generic-com.abbottdiabetescare.informatics.ondemandalarm.projectedlow\","
        + "\"generic-com.abbottdiabetescare.informatics.ondemandalarm.projectedhigh\","
        + "\"generic-com.abbottdiabetescare.informatics.customnote\","
        + "\"generic-com.abbottdiabetescare.informatics.sensorstart\","
        + "\"generic-com.abbottdiabetescare.informatics.sensorEnd\","
        + "\"generic-com.abbottdiabetescare.informatics.isfGlucoseAlarm\","
        + "\"generic-com.abbottdiabetescare.informatics.alarmSetting\","
        + "\"generic-com.abbottdiabetescare.informatics.bleDisconnect\","
        + "\"generic-com.abbottdiabetescare.informatics.bleReconnect\","
        + "\"generic-com.abbottdiabetescare.informatics.error\"";
    // Capabilities del payload LibreLink (plantilla Juggluco/Sukrara:
    // incluye bloodGlucose y sensorend en minúscula, a diferencia de
    // la de Libre 3; las entradas de tratamiento son idénticas).
    private static final String CAPS_LIBRELINK =
        "\"scheduledContinuousGlucose\",\"unscheduledContinuousGlucose\",\"currentGlucose\","
        + "\"bloodGlucose\",\"insulin\",\"food\","
        + "\"generic-com.abbottdiabetescare.informatics.exercise\","
        + "\"generic-com.abbottdiabetescare.informatics.customnote\","
        + "\"generic-com.abbottdiabetescare.informatics.ondemandalarm.low\","
        + "\"generic-com.abbottdiabetescare.informatics.ondemandalarm.high\","
        + "\"generic-com.abbottdiabetescare.informatics.ondemandalarm.projectedlow\","
        + "\"generic-com.abbottdiabetescare.informatics.ondemandalarm.projectedhigh\","
        + "\"generic-com.abbottdiabetescare.informatics.sensorstart\","
        + "\"generic-com.abbottdiabetescare.informatics.error\","
        + "\"generic-com.abbottdiabetescare.informatics.isfGlucoseAlarm\","
        + "\"generic-com.abbottdiabetescare.informatics.alarmSetting\","
        + "\"generic-com.abbottdiabetescare.informatics.sensorend\","
        + "\"generic-com.abbottdiabetescare.informatics.bleDisconnect\","
        + "\"generic-com.abbottdiabetescare.informatics.bleReconnect\"";
    private static final Object LOCK = new Object();

    private static SharedPreferences p(Context c){
        return c.getSharedPreferences("libreview", Context.MODE_PRIVATE);
    }
    public static boolean isTreatment(String type){
        return "rapid".equals(type) || "basal".equals(type) || "carbs".equals(type);
    }
    public static boolean enabled(Context c){ return p(c).getBoolean("enabled", false); }
    /** Sufijo de prefs por identidad: prueba, take-over, DeviceId y
     *  config son de cada identidad, no compartidos. La prueba guiada
     *  hecha como Libre 3 no vale si luego se sube como LibreLink. */
    private static String key(int identity, String base){
        return base + (identity == LibreViewIdentity.LIBRELINK ? "_librelink" : "_libre3");
    }
    /** 0 sin probar, 1 nota de prueba enviada, 2 verificado por el usuario.
     *  Es el de la identidad que tocaría usar ahora; si el dtid es
     *  desconocido, 0 (bloqueado). El "testStage" de la v2.6 era el de
     *  la identidad Libre 3 y se respeta como tal. */
    public static int testStage(Context c){
        int id = identity(c);
        if (id == LibreViewIdentity.NONE) return 0;
        int stage = p(c).getInt(key(id, "testStage"), -1);
        if (stage < 0)
            stage = id == LibreViewIdentity.LIBRE3 ? p(c).getInt("testStage", 0) : 0;
        return stage;
    }
    private static void setTestStage(Context c, int identity, int stage){
        p(c).edit().putInt(key(identity, "testStage"), stage).apply();
    }
    public static boolean hasCredentials(Context c){
        SecureStore s = new SecureStore(c);
        return s.get("lv_email") != null && s.get("lv_password") != null;
    }
    public static String savedEmail(Context c){
        String e = new SecureStore(c).get("lv_email");
        return e == null ? "" : e;
    }
    public static void saveCredentials(Context c, String email, String pass){
        SecureStore s = new SecureStore(c);
        if (email == null || email.trim().isEmpty() || pass == null || pass.isEmpty()) {
            s.remove("lv_email"); s.remove("lv_password");
        } else { s.put("lv_email", email.trim()); s.put("lv_password", pass); }
    }
    public static int dtid(Context c){
        return c.getSharedPreferences("state", Context.MODE_PRIVATE).getInt("dtid", 0);
    }
    /** Identidad con la que subiríamos ahora (contraria a la oficial),
     *  o NONE si el dtid no se reconoce: entonces no se sube nada. */
    public static int identity(Context c){
        return LibreViewIdentity.identityForDtid(dtid(c));
    }
    public static boolean dtidOk(Context c){
        return identity(c) != LibreViewIdentity.NONE;
    }
    /** Nombre de nuestro segundo dispositivo en LibreView, para la UI. */
    public static String secondDeviceName(Context c){
        return LibreViewIdentity.deviceName(identity(c));
    }
    /** Nombre de la app oficial que sube la glucosa, para la UI. */
    public static String officialAppName(Context c){
        return LibreViewIdentity.officialAppName(dtid(c));
    }
    public static String dtidText(Context c){
        int d = dtid(c);
        if (d == LibreViewIdentity.DTID_LIBRE3_APP)
            return "Detectada la app Libre nueva subiendo tu glucosa (dtid " + d
                 + "): tus bolos irían como segundo dispositivo «FreeStyle "
                 + "LibreLink», sin tocar la app Libre ni sus alarmas. Como tu "
                 + "pluma ya no registra en la app nueva, apuntar el bolo aquí "
                 + "es la vía para que llegue a tu endocrina.";
        if (d == LibreViewIdentity.DTID_LIBRELINK_A
                || d == LibreViewIdentity.DTID_LIBRELINK_B)
            return "Detectado LibreLink subiendo tu glucosa (dtid " + d
                 + "): tus bolos irían como segundo dispositivo «FreeStyle "
                 + "Libre 3», sin tocar LibreLink ni sus alarmas.";
        if (d != 0)
            return "App oficial no reconocida (dtid " + d + "): subida bloqueada "
                 + "por seguridad, no se ha enviado nada. No adivino la identidad "
                 + "porque equivocarme cortaría la subida de tu glucosa. Si tu app "
                 + "principal es la app Libre nueva, dime este número (dtid " + d
                 + ") y lo adaptamos con datos.";
        return "Aún no sé qué app sube tu glucosa: pulsa «Actualizar» en Inicio "
             + "para que LibreLinkUp lo confirme antes de activar esto.";
    }
    public static void setEnabled(Context c, boolean on){
        SharedPreferences.Editor e = p(c).edit().putBoolean("enabled", on);
        if (on && p(c).getLong("syncFrom", 0) == 0) {
            long now = System.currentTimeMillis();
            e.putLong("syncFrom", now);
            // Sin backfill: pendientes de más de 24 h quedan fuera.
            try {
                JSONArray a = HealthLog.entries(c);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i); if (o == null) continue;
                    if (o.optLong("lv", -1) == 0 && o.optLong("t") < now - 24*3600_000L)
                        o.put("lv", -1);
                }
                HealthLog.saveEntries(c, a);
            } catch (Exception ignored) {}
        }
        e.apply();
    }
    /** Un DeviceId propio por identidad (como Juggluco/Sukrara): el de
     *  la v2.6 sigue siendo el de la identidad Libre 3. */
    private static String deviceId(Context c, int identity){
        String k = identity == LibreViewIdentity.LIBRE3
            ? "deviceId" : key(identity, "deviceId");
        String id = p(c).getString(k, "");
        if (id.isEmpty()) {
            id = UUID.randomUUID().toString();
            p(c).edit().putString(k, id).apply();
        }
        return id;
    }
    public static int pendingCount(Context c){
        int n = 0; JSONArray a = HealthLog.entries(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i); if (o == null) continue;
            if (needsUpload(o)) n++;
        }
        return n;
    }
    private static boolean needsUpload(JSONObject o){
        long lv = o.optLong("lv", -1), u = o.optLong("u", 0);
        if (lv < 0 || u <= lv) return false;
        if (o.optBoolean("del", false) && lv == 0) return false;
        return true;
    }
    public static String statusText(Context c){
        String last = p(c).getString("lastStatus", "");
        StringBuilder b = new StringBuilder();
        b.append(enabled(c) ? "Activado" : "Desactivado (por defecto)");
        if (dtidOk(c))
            b.append(" · segundo dispositivo: ").append(secondDeviceName(c))
             .append(" (tu glucosa la sigue subiendo ")
             .append(officialAppName(c)).append(")");
        b.append(" · pendientes: ").append(pendingCount(c));
        b.append(testStage(c) == 2 ? " · prueba verificada ✓"
               : testStage(c) == 1 ? " · nota de prueba enviada, falta que la compruebes"
               : " · sin prueba todavía");
        if (!last.isEmpty()) b.append("\nÚltimo envío: ").append(last);
        return b.toString();
    }
    private static void setStatus(Context c, String s, boolean ok){
        SharedPreferences.Editor e = p(c).edit()
            .putString("lastStatus", s).putLong("lastTry", System.currentTimeMillis());
        if (ok) e.putLong("lastOk", System.currentTimeMillis());
        e.apply();
    }
    /** Subida automática solo tras la prueba verificada por el usuario. */
    public static void maybeSyncAsync(final Context c){
        final Context app = c.getApplicationContext();
        if (!enabled(app) || testStage(app) < 2 || !hasCredentials(app)
                || !dtidOk(app) || pendingCount(app) == 0) return;
        if (System.currentTimeMillis() < p(app).getLong("backoffUntil", 0)) return;
        new Thread(() -> syncNow(app, null, false)).start();
    }

    // ---------- Prueba guiada ----------
    /** Crea y envía SOLO una nota de prueba (no inventa ninguna dosis). */
    public static String sendTestNote(Context c){
        // Sin identidad segura no se crea ni la nota: quedaría pendiente
        // y subiría luego sin haber pasado la prueba guiada.
        if (identity(c) == LibreViewIdentity.NONE) return dtidText(c);
        String id = UUID.randomUUID().toString();
        try {
            JSONArray a = HealthLog.entries(c);
            JSONObject o = new JSONObject();
            long now = System.currentTimeMillis();
            o.put("id", id); o.put("t", now); o.put("type", "note");
            o.put("amount", 0); o.put("note", "Prueba Mi Diabetes, ignorar");
            o.put("source", "manual"); o.put("u", now); o.put("lv", 0);
            o.put("lvTest", true);
            JSONArray n = new JSONArray(); n.put(o);
            for (int i = 0; i < a.length(); i++) n.put(a.get(i));
            HealthLog.saveEntries(c, n);
            p(c).edit().putString(key(identity(c), "testNoteId"), id).apply();
        } catch (Exception e) { return "No se pudo crear la nota de prueba."; }
        String r = syncNow(c, id, false);
        if (r.startsWith("✓") && identity(c) != LibreViewIdentity.NONE)
            setTestStage(c, identity(c), 1);
        return r;
    }
    public static String deleteTestNote(Context c){
        // La nota se borra con la misma identidad con la que se envió:
        // si la app oficial cambió desde entonces, esta no es la suya y
        // quedará en el otro segundo dispositivo (se puede borrar en
        // LibreView > Mis dispositivos).
        String id = identity(c) == LibreViewIdentity.NONE ? ""
            : p(c).getString(key(identity(c), "testNoteId"), "");
        if (id.isEmpty()) return "No hay nota de prueba que borrar.";
        try {
            JSONArray a = HealthLog.entries(c);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i); if (o == null) continue;
                if (id.equals(o.optString("id"))) {
                    o.put("del", true); o.put("u", System.currentTimeMillis());
                }
            }
            HealthLog.saveEntries(c, a);
        } catch (Exception ignored) {}
        return syncNow(c, id, false);
    }
    /** Envía solo el bolo pendiente más antiguo (primera prueba real). */
    public static String sendOneBolo(Context c){
        JSONArray a = HealthLog.entries(c); String best = null; long bestT = Long.MAX_VALUE;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i); if (o == null) continue;
            if (needsUpload(o) && isTreatment(o.optString("type"))
                    && o.optLong("t") < bestT) {
                bestT = o.optLong("t"); best = o.optString("id");
            }
        }
        if (best == null || best.isEmpty())
            return "No hay ningún bolo pendiente. Registra primero un bolo real "
                 + "aquí (que NO esté ya en " + officialAppName(c)
                 + " ni en tu pluma) y luego pulsa este botón.";
        return syncNow(c, best, false);
    }
    public static String confirmVerified(Context c){
        if (testStage(c) < 1)
            return "Primero envía la nota de prueba y comprueba que se ve en LibreView "
                 + "una sola vez (dispositivo «" + secondDeviceName(c) + "») y que "
                 + officialAppName(c) + " sigue subiendo tu glucosa.";
        setTestStage(c, identity(c), 2);
        maybeSyncAsync(c);
        return "✓ Prueba verificada. Desde ahora, lo que registres aquí se "
             + "subirá solo a LibreView como «" + secondDeviceName(c)
             + "». Recuerda: cada dosis, en una sola app. Si cambias de app "
             + "oficial, la prueba se repite antes de subir nada más.";
    }
    public static boolean takeoverNeeded(Context c){
        int id = identity(c);
        return id != LibreViewIdentity.NONE
            && p(c).getBoolean(key(id, "takeoverNeeded"), false);
    }
    /** Texto del aviso previo al take-over, según la identidad. Solo se
     *  expulsa al dispositivo de la identidad contraria, nunca al de la
     *  app oficial que sube la glucosa. */
    public static String takeoverDialogText(Context c){
        if (identity(c) == LibreViewIdentity.LIBRELINK)
            return "La identidad LibreLink de tu cuenta tiene otro dispositivo "
                 + "activo (por ejemplo tu antiguo LibreLink si cambiaste a la app "
                 + "Libre). Usar este móvil como segundo dispositivo lo "
                 + "expulsa solo a él. No toca la app Libre nueva, ni tu glucosa, "
                 + "ni tus alarmas. Si algún día vuelves a LibreLink, tendrá que "
                 + "volver a iniciar sesión y recuperar su dispositivo antes de "
                 + "subir nada. Hazlo solo si el envío te dijo que hay otro "
                 + "dispositivo activo.";
        return "Esto expulsa solo al dispositivo Libre 3 anterior de tu cuenta "
             + "(por ejemplo una instalación antigua). No toca LibreLink, ni su "
             + "glucosa, ni sus alarmas. Hazlo solo si el envío te dijo que hay "
             + "otro dispositivo activo.";
    }
    private static String takeoverNeededText(Context c, int identity){
        if (identity == LibreViewIdentity.LIBRELINK)
            return "La identidad LibreLink de tu cuenta tiene otro dispositivo "
                 + "activo (por ejemplo tu antiguo LibreLink si cambiaste a la app "
                 + "Libre). No he tocado nada: ni tu app oficial, ni tu "
                 + "glucosa, ni tus alarmas. Si quieres, pulsa «Usar este móvil "
                 + "como segundo dispositivo» y confirma: solo expulsa a ese "
                 + "LibreLink antiguo.";
        return "La identidad Libre 3 de tu cuenta tiene otro dispositivo "
             + "activo (¿una instalación antigua?). No he tocado nada. "
             + "Si quieres, pulsa «Usar este móvil como segundo dispositivo»: "
             + "solo expulsa a ese dispositivo Libre 3, no a LibreLink.";
    }
    /** Take-over SOLO de la identidad contraria, con toque explícito y
     *  confirmación en la UI. Nunca automático. */
    public static String takeoverAndSync(Context c){
        int id = identity(c);
        if (id == LibreViewIdentity.NONE) return dtidText(c);
        p(c).edit().putBoolean(key(id, "takeoverNeeded"), false).apply();
        return syncNow(c, null, true);
    }

    // ---------- Protocolo ----------
    private static class LvException extends Exception {
        LvException(String m){ super(m); }
    }
    /** onlyId != null: envía solo ese registro. Devuelve texto para el usuario. */
    public static String syncNow(Context c, String onlyId, boolean allowTakeover){
        synchronized (LOCK) {
            try {
                if (!enabled(c)) return "Activa primero el interruptor de sincronizar bolos.";
                if (!hasCredentials(c))
                    return "Falta tu correo y contraseña de LibreView (se guardan cifrados solo en este móvil).";
                int identity = identity(c);
                if (identity == LibreViewIdentity.NONE) return dtidText(c);
                List<JSONObject> todo = new ArrayList<>();
                JSONArray a = HealthLog.entries(c);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i); if (o == null) continue;
                    HealthLog.ensureId(o);
                    if (onlyId != null && !onlyId.equals(o.optString("id"))) continue;
                    if (needsUpload(o)) todo.add(o);
                    if (todo.size() >= 50) break;
                }
                if (todo.isEmpty()) {
                    String s = "✓ Nada pendiente de enviar a LibreView.";
                    setStatus(c, s, true); return s;
                }
                Collections.sort(todo, (x, y) ->
                    Long.compare(x.optLong("t"), y.optLong("t")));
                String[] cfg = config(c, identity, false);
                String token;
                try {
                    try { token = auth(c, identity, cfg, allowTakeover); }
                    catch (LvException e) {
                        if ("wrongDeviceForUser".equals(e.getMessage())) throw e;
                        cfg = config(c, identity, true); // config caducada: refrescar una vez
                        token = auth(c, identity, cfg, allowTakeover);
                    }
                } catch (LvException e) {
                    if ("wrongDeviceForUser".equals(e.getMessage()) && !allowTakeover) {
                        // Otro dispositivo en la identidad contraria (p. ej.
                        // el antiguo LibreLink): no se toca nada sin el
                        // toque explícito y la confirmación de la UI.
                        p(c).edit().putBoolean(key(identity, "takeoverNeeded"), true).apply();
                        String s = takeoverNeededText(c, identity);
                        setStatus(c, s, false); return s;
                    }
                    throw e;
                }
                String payload = buildPayload(c, identity, todo, token);
                JSONObject r = post(c, identity, cfg, "/api/measurements", payload, token);
                int status = r.optInt("status", -1);
                if (status == 20 && reason(r).contains("wrongDeviceInToken")) {
                    token = auth(c, identity, cfg, allowTakeover);
                    r = post(c, identity, cfg, "/api/measurements",
                             buildPayload(c, identity, todo, token), token);
                    status = r.optInt("status", -1);
                }
                if (status != 0) throw new LvException(friendly(status, reason(r)));
                // Aceptado: marcar versiones subidas; tombstones fuera.
                Set<String> done = new HashSet<>();
                for (JSONObject o : todo) done.add(o.optString("id"));
                JSONArray cur = HealthLog.entries(c); JSONArray keep = new JSONArray();
                for (int i = 0; i < cur.length(); i++) {
                    JSONObject o = cur.optJSONObject(i); if (o == null) continue;
                    if (done.contains(o.optString("id"))) {
                        if (o.optBoolean("del", false)) continue;
                        o.put("lv", o.optLong("u"));
                    }
                    keep.put(o);
                }
                HealthLog.saveEntries(c, keep);
                String s = "✓ LibreView aceptó el envío de " + todo.size()
                    + (todo.size() == 1 ? " registro" : " registros")
                    + " como «" + LibreViewIdentity.deviceName(identity)
                    + "». Ojo: aceptado no es lo mismo que visible; comprueba en "
                    + "LibreView que sale una sola vez y que "
                    + LibreViewIdentity.officialAppName(dtid(c))
                    + " sigue subiendo tu glucosa.";
                setStatus(c, s, true);
                return s;
            } catch (LvException e) {
                String s = "No se envió: " + e.getMessage();
                setStatus(c, s, false); return s;
            } catch (Exception e) {
                String s = "No se envió (red o respuesta inesperada). "
                         + "Queda en cola y se reintentará; no se ha perdido nada.";
                setStatus(c, s, false); return s;
            }
        }
    }
    private static String friendly(int status, String reason){
        if (status == 911) return "LibreView está en mantenimiento; prueba más tarde.";
        if (reason != null && reason.toLowerCase(Locale.ROOT).contains("password"))
            return "correo o contraseña de LibreView incorrectos.";
        return "LibreView respondió status " + status
             + (reason == null || reason.isEmpty() ? "." : " (" + reason + ").");
    }
    private static String reason(JSONObject r){
        String s = r.optString("reason", "");
        if (s.isEmpty()) {
            JSONObject res = r.optJSONObject("result");
            if (res != null) s = res.optString("reason", res.optString("Reason", ""));
        }
        if (s.isEmpty()) s = r.optString("message", "");
        return s;
    }
    /** Config de la identidad (URL base + api key si la lleva), cacheada
     *  por identidad. La de Libre 3 se pide en dos pasos (assets ->
     *  Configuration); la de LibreLink es el JSON de config directo y
     *  no lleva api key. La cacheada de la v2.6 era la de Libre 3. */
    private static String[] config(Context c, int identity, boolean refresh)
            throws Exception {
        String baseK = key(identity, "cfgBase"), apiK = key(identity, "cfgKey");
        String base = p(c).getString(baseK, ""), apiKey = p(c).getString(apiK, "");
        if (base.isEmpty() && identity == LibreViewIdentity.LIBRE3) {
            base = p(c).getString("cfgBase", "");
            apiKey = p(c).getString("cfgKey", "");
        }
        boolean needKey = LibreViewIdentity.usesApiKey(identity);
        if (!refresh && !base.isEmpty() && (!needKey || !apiKey.isEmpty()))
            return new String[]{base, apiKey};
        JSONObject cfg;
        if (identity == LibreViewIdentity.LIBRELINK) {
            cfg = getJson(LibreViewIdentity.configUrl(identity));
        } else {
            JSONObject de = getJson(LibreViewIdentity.configUrl(identity));
            String cfgUrl = de.optString("Configuration", "");
            if (cfgUrl.isEmpty())
                throw new LvException("configuración de Abbott no disponible.");
            cfg = getJson(cfgUrl);
        }
        base = cfg.optString("newYuUrl", "");
        apiKey = cfg.optString("newYuApiKey", "");
        if (base.isEmpty() || (needKey && apiKey.isEmpty()))
            throw new LvException("configuración de Abbott incompleta.");
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        p(c).edit().putString(baseK, base).putString(apiK, apiKey).apply();
        return new String[]{base, apiKey};
    }
    private static String auth(Context c, int identity, String[] cfg,
                               boolean setDevice) throws Exception {
        SecureStore s = new SecureStore(c);
        JSONObject body = new JSONObject();
        body.put("Culture", "es-ES");
        body.put("DeviceId", deviceId(c, identity));
        body.put("Password", s.get("lv_password"));
        // SetDevice solo llega true desde el take-over confirmado a mano;
        // nunca se pone solo ante un wrongDeviceForUser.
        body.put("SetDevice", setDevice);
        body.put("UserName", s.get("lv_email"));
        body.put("Domain", "Libreview");
        body.put("GatewayType", LibreViewIdentity.gateway(identity));
        JSONObject r = post(c, identity, cfg, "/api/nisperson/getauthentication",
                            body.toString(), "");
        int status = r.optInt("status", -1);
        if (status == 20 && reason(r).contains("wrongDeviceForUser"))
            throw new LvException("wrongDeviceForUser");
        if (status != 0) throw new LvException(friendly(status, reason(r)));
        JSONObject res = r.optJSONObject("result");
        String token = res == null ? "" : res.optString("UserToken", "");
        if (token.isEmpty()) throw new LvException("LibreView no devolvió sesión.");
        return token;
    }
    private static JSONObject post(Context c, int identity, String[] cfg,
                                   String path, String body, String token)
            throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(cfg[0] + path).openConnection();
        con.setRequestMethod("POST");
        con.setConnectTimeout(15000); con.setReadTimeout(20000);
        if (identity == LibreViewIdentity.LIBRELINK) {
            // Cabeceras de la identidad LibreLink (Juggluco/Sukrara):
            // sin x-api-key ni x-newyu-token; el token va en el cuerpo.
            con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            con.setRequestProperty("Accept-Language", "es-ES, en;q=0.8");
            con.setRequestProperty("Abbott-ADC-App-Platform",
                LibreViewIdentity.platformHeader(identity, Build.VERSION.RELEASE));
        } else {
            con.setRequestProperty("Content-Type", "application/json");
            con.setRequestProperty("Platform", "Android");
            con.setRequestProperty("Version", "3.3.0");
            con.setRequestProperty("Abbott-ADC-App-Platform",
                LibreViewIdentity.platformHeader(identity, Build.VERSION.RELEASE));
            con.setRequestProperty("Accept-Language", "es-ES");
            con.setRequestProperty("x-api-key", cfg[1]);
            con.setRequestProperty("x-newyu-token", token == null ? "" : token);
        }
        con.setDoOutput(true);
        try (OutputStream os = con.getOutputStream()) {
            os.write(body.getBytes(StandardCharsets.UTF_8));
        }
        int code = con.getResponseCode();
        String text = readAll(code >= 200 && code < 400
                ? con.getInputStream() : con.getErrorStream());
        if (code == 429 || code == 911) {
            p(c).edit().putLong("backoffUntil",
                System.currentTimeMillis() + 30*60000L).apply();
            throw new LvException(code == 429
                ? "demasiados intentos; espera un rato antes de reintentar."
                : "LibreView está en mantenimiento; prueba más tarde.");
        }
        try { return new JSONObject(text); }
        catch (Exception e) { throw new LvException("respuesta inesperada de LibreView."); }
    }
    private static JSONObject getJson(String url) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(15000); con.setReadTimeout(20000);
        int code = con.getResponseCode();
        if (code < 200 || code >= 300) throw new LvException("configuración no disponible.");
        return new JSONObject(readAll(con.getInputStream()));
    }
    private static String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = is.read(buf)) > 0) b.write(buf, 0, n);
        return b.toString("UTF-8");
    }

    // ---------- Payload (orden exacto de la SPEC de Sukrara/Juggluco) ----------
    static long recordNumber(String id, long version, int type) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256")
            .digest((id + ":" + version).getBytes(StandardCharsets.UTF_8));
        long v = 0;
        for (int i = 0; i < 5; i++) v = (v << 8) | (d[i] & 0xFFL);
        return (v << 8) | type;
    }
    private static int typeCode(String type){
        switch (type) {
            case "rapid": return 1;
            case "basal": return 3;
            case "carbs": return 4;
            default: return 16; // note
        }
    }
    private static String esc(String s){
        StringBuilder b = new StringBuilder();
        for (char ch : s.toCharArray()) {
            if (ch == '"' || ch == '\\') b.append('\\').append(ch);
            else if (ch == '\n') b.append("\\n");
            else if (ch == '\t') b.append("\\t");
            else if (ch < 0x20) b.append(String.format("\\u%04x", (int) ch));
            else b.append(ch);
        }
        return b.toString();
    }
    private static String utcMin(long t){
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:00'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(t - t % 60000L));
    }
    private static String localMin(long t){
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:00XXX", Locale.US);
        return f.format(new Date(t - t % 60000L));
    }
    private static String localMs(long t){
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US);
        return f.format(new Date(t));
    }
    private static String entryJson(JSONObject o, long version, boolean deleted)
            throws Exception {
        String type = o.optString("type");
        long t = o.optLong("t");
        String del = deleted ? "\"action\":\"deleted\"," : "";
        long rn = recordNumber(o.optString("id"), version, typeCode(type));
        if ("rapid".equals(type) || "basal".equals(type)) {
            return "{\"insulinType\":\"" + ("rapid".equals(type) ? "RapidActing" : "LongActing")
                + "\",\"units\":" + String.format(Locale.US, "%.1f", o.optDouble("amount"))
                + ",\"extendedProperties\":{\"factoryTimestamp\":\"" + utcMin(t)
                + "\"," + del + "\"linkedGlucoseRecordNumber\":\"0\"}"
                + ",\"recordNumber\":" + rn
                + ",\"timestamp\":\"" + localMin(t) + "\"}";
        }
        if ("carbs".equals(type)) {
            int grams = (int) Math.round(o.optDouble("amount"));
            int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
            Calendar cal = Calendar.getInstance(); cal.setTimeInMillis(t);
            h = cal.get(Calendar.HOUR_OF_DAY);
            String food = "Snack";
            if (grams > 50) {
                if (h >= 4 && h < 11) food = "Breakfast";
                else if (h >= 11 && h < 16) food = "Lunch";
                else if (h >= 16 && h < 22) food = "Dinner";
            }
            return "{\"foodType\":\"" + food + "\",\"gramsCarbs\":" + grams
                + ",\"extendedProperties\":{\"factoryTimestamp\":\"" + utcMin(t)
                + "\"," + del + "\"linkedGlucoseRecordNumber\":\"0\"}"
                + ",\"recordNumber\":" + rn
                + ",\"timestamp\":\"" + localMin(t) + "\"}";
        }
        String text = o.optString("note", "");
        if (text.length() > 100) text = text.substring(0, 100);
        return "{\"type\":\"com.abbottdiabetescare.informatics.customnote\""
            + ",\"extendedProperties\":{\"factoryTimestamp\":\"" + utcMin(t)
            + "\",\"text\":\"" + esc(text) + "\"," + del
            + "\"linkedGlucoseRecordNumber\":\"0\"}"
            + ",\"recordNumber\":" + rn
            + ",\"timestamp\":\"" + localMin(t) + "\"}";
    }
    private static String buildPayload(Context c, int identity,
                                       List<JSONObject> todo, String token)
            throws Exception {
        StringBuilder food = new StringBuilder(), generic = new StringBuilder(),
                      insulin = new StringBuilder();
        for (JSONObject o : todo) {
            long lv = o.optLong("lv", 0), u = o.optLong("u", 0);
            String type = o.optString("type");
            StringBuilder dst = "carbs".equals(type) ? food
                : ("rapid".equals(type) || "basal".equals(type)) ? insulin : generic;
            if (lv > 0 && lv < u) { // retractación de la versión subida
                if (dst.length() > 0) dst.append(',');
                dst.append(entryJson(o, lv, true));
            }
            if (!o.optBoolean("del", false)) {
                if (dst.length() > 0) dst.append(',');
                dst.append(entryJson(o, u, false));
            }
        }
        SharedPreferences st = c.getSharedPreferences("state", Context.MODE_PRIVATE);
        int lo = st.getInt("targetLow", RangeColors.low(c));
        int hi = st.getInt("targetHigh", RangeColors.high(c));
        String now = localMs(System.currentTimeMillis());
        String device = "\"device\":{\"hardwareDescriptor\":\"MiDiabetes\","
            + "\"hardwareName\":\"MiDiabetes\",\"modelName\":\""
            + LibreViewIdentity.modelName(identity)
            + "\",\"osType\":\"Android\",\"osVersion\":\""
            + Build.VERSION.SDK_INT + "\",\"uniqueIdentifier\":\""
            + deviceId(c, identity) + "\"}";
        String settings = "\"deviceSettings\":{\"factoryConfig\":{\"UOM\":\"mg/dL\"},"
            + "\"firmwareVersion\":\"" + LibreViewIdentity.firmwareVersion(identity)
            + "\",\"miscellaneous\":{"
            + (identity == LibreViewIdentity.LIBRELINK ? "\"isStreaming\":false," : "")
            + "\"selectedLanguage\":\"es-ES\","
            + "\"valueGlucoseTargetRangeLowInMgPerDl\":" + lo
            + ",\"valueGlucoseTargetRangeHighInMgPerDl\":" + hi
            + ",\"selectedTimeFormat\":\"24hr\",\"selectedCarbType\":\"grams of carbs\"},"
            + "\"timestamp\":\"" + now + "\"}";
        String tail = "\"UserToken\":\"" + esc(token)
            + "\",\"Domain\":\"Libreview\",\"GatewayType\":\""
            + LibreViewIdentity.gateway(identity) + "\"}";
        if (identity == LibreViewIdentity.LIBRELINK) {
            // Cuerpo de la app LibreLink (plantilla Juggluco/Sukrara,
            // probada en vivo en su investigación 45): connectedDevices
            // vacío (sin pluma: no registramos ningún sensor ni pluma),
            // forceUpload false, el device repetido en header y en
            // measurementLog, y blood/ketone vacíos. Solo tratamientos:
            // nada de glucosa, sensorstart ni registro de sensor.
            return "{\"DeviceData\":{\"connectedDevices\":{\"insulinDevices\":[]},"
                + settings + ",\"forceUpload\":false,"
                + "\"header\":{" + device + "},"
                + "\"measurementLog\":{\"bloodGlucoseEntries\":[],"
                + "\"capabilities\":[" + CAPS_LIBRELINK + "],"
                + "\"currentGlucoseEntries\":[],"
                + device + ","
                + "\"foodEntries\":[" + food + "],"
                + "\"genericEntries\":[" + generic + "],"
                + "\"insulinEntries\":[" + insulin + "],"
                + "\"ketoneEntries\":[],"
                + "\"scheduledContinuousGlucoseEntries\":[],"
                + "\"unscheduledContinuousGlucoseEntries\":[]}},"
                + tail;
        }
        return "{\"DeviceData\":{" + settings + ","
            + "\"header\":{" + device + "},"
            + "\"measurementLog\":{\"capabilities\":[" + CAPS_LIBRE3 + "],"
            + "\"currentGlucoseEntries\":[],\"foodEntries\":[" + food + "],"
            + "\"genericEntries\":[" + generic + "],\"insulinEntries\":[" + insulin + "],"
            + "\"scheduledContinuousGlucoseEntries\":[],"
            + "\"unscheduledContinuousGlucoseEntries\":[]}},"
            + tail;
    }
}
