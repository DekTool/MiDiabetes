package com.midiabetes.app;
import android.content.*;
import androidx.health.connect.client.HealthConnectClient;
import androidx.health.connect.client.PermissionController;
import androidx.health.connect.client.aggregate.AggregationResult;
import androidx.health.connect.client.aggregate.AggregationResultGroupedByPeriod;
import androidx.health.connect.client.records.StepsRecord;
import androidx.health.connect.client.records.DistanceRecord;
import androidx.health.connect.client.records.ExerciseSessionRecord;
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord;
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord;
import androidx.health.connect.client.records.SpeedRecord;
import androidx.health.connect.client.request.ReadRecordsRequest;
import androidx.health.connect.client.response.ReadRecordsResponse;
import androidx.health.connect.client.units.Length;
import androidx.health.connect.client.units.Energy;
import androidx.health.connect.client.units.Velocity;
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest;
import androidx.health.connect.client.request.AggregateRequest;
import androidx.health.connect.client.time.TimeRangeFilter;
import org.json.JSONArray;
import org.json.JSONObject;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Pasos vía Health Connect (v2.3): Google Fit sincroniza sus pasos a
 * Health Connect y esta app los lee de ahí (con tu permiso). En Android 13
 * Health Connect es una app instalada (com.google.android.apps.healthdata);
 * en Android 14+ viene en el sistema. Si no está o no hay permiso, la app
 * sigue igual y explica cómo activarlo. Solo lectura de pasos.
 *
 * Las funciones de la librería oficial son "suspend" de Kotlin: desde Java
 * se llaman con una Continuation propia y se espera el resultado en un
 * hilo de fondo (nunca en el hilo de pantalla).
 */
public class Steps {
    public static final String PERMISSION = "android.permission.health.READ_STEPS";
    // Actividad completa (v2.4): un permiso de lectura por tipo de dato.
    public static final String PERM_DISTANCE = "android.permission.health.READ_DISTANCE";
    public static final String PERM_EXERCISE = "android.permission.health.READ_EXERCISE";
    public static final String PERM_TOTAL_CAL = "android.permission.health.READ_TOTAL_CALORIES_BURNED";
    public static final String PERM_ACTIVE_CAL = "android.permission.health.READ_ACTIVE_CALORIES_BURNED";
    public static final String PERM_SPEED = "android.permission.health.READ_SPEED";
    public static final String[][] ACTIVITY_PERMS = {
        {PERMISSION, "Pasos"}, {PERM_DISTANCE, "Distancia"},
        {PERM_EXERCISE, "Ejercicio (sesiones)"},
        {PERM_TOTAL_CAL, "Calorías totales"},
        {PERM_ACTIVE_CAL, "Calorías activas"}, {PERM_SPEED, "Velocidad"},
    };
    public static java.util.Set<String> allPermissions(){
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String[] a : ACTIVITY_PERMS) out.add(a[0]);
        return out;
    }
    public static final int UNAVAILABLE = 1, UPDATE_REQUIRED = 2, AVAILABLE = 3;

    private static SharedPreferences prefs(Context c){
        return c.getSharedPreferences("steps", Context.MODE_PRIVATE);
    }
    /** Estado de Health Connect en este móvil. Nunca lanza. */
    public static int status(Context c){
        try {
            int s = HealthConnectClient.Companion.getSdkStatus(c);
            if (s == HealthConnectClient.SDK_AVAILABLE) return AVAILABLE;
            if (s == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED)
                return UPDATE_REQUIRED;
            return UNAVAILABLE;
        } catch (Throwable t) { return UNAVAILABLE; }
    }
    public static boolean grantedCached(Context c){
        return prefs(c).getBoolean("granted", false);
    }
    /** Intent oficial para pedir el permiso de pasos (pantalla de Health Connect). */
    public static Intent permissionIntent(Context c){
        try {
            return PermissionController.createRequestPermissionResultContract()
                    .createIntent(c, Collections.singleton(PERMISSION));
        } catch (Throwable t) { return null; }
    }
    /** Pedir TODOS los permisos de actividad de una vez (v2.4). Health
     *  Connect deja aceptar unos sí y otros no: se guarda qué dio cada uno. */
    public static Intent permissionIntentAll(Context c){
        try {
            return PermissionController.createRequestPermissionResultContract()
                    .createIntent(c, allPermissions());
        } catch (Throwable t) { return null; }
    }
    public static boolean grantedFor(Context c, String perm){
        return prefs(c).getBoolean("granted:" + perm, false)
                || (PERMISSION.equals(perm) && grantedCached(c));
    }
    /** Texto de permisos por tipo, para Ajustes/diagnóstico. */
    public static String permissionsText(Context c){
        StringBuilder b = new StringBuilder();
        for (String[] a : ACTIVITY_PERMS)
            b.append(grantedFor(c, a[0]) ? "✓ " : "✗ ").append(a[1]).append("\n");
        return b.toString().trim();
    }
    /** Procesa el resultado pidiendo todos: devuelve cuántos concedió. */
    public static int parsePermissionResultAll(Context c, int resultCode, Intent data){
        try {
            Set<String> got = PermissionController.createRequestPermissionResultContract()
                    .parseResult(resultCode, data);
            SharedPreferences.Editor e = prefs(c).edit();
            int n = 0;
            for (String[] a : ACTIVITY_PERMS) {
                boolean ok = got != null && got.contains(a[0]);
                e.putBoolean("granted:" + a[0], ok);
                if (ok) n++;
            }
            e.putBoolean("granted", got != null && got.contains(PERMISSION));
            e.apply();
            return n;
        } catch (Throwable t) { return 0; }
    }
    public static boolean parsePermissionResult(Context c, int resultCode, Intent data){
        try {
            Set<String> got = PermissionController.createRequestPermissionResultContract()
                    .parseResult(resultCode, data);
            boolean ok = got != null && got.contains(PERMISSION);
            prefs(c).edit().putBoolean("granted", ok).apply();
            return ok;
        } catch (Throwable t) { return false; }
    }
    /** Abrir Health Connect (ajustes/permisos) para revisar Fit y esta app. */
    public static Intent manageIntent(Context c){
        try { return HealthConnectClient.Companion.getHealthConnectManageDataIntent(c); }
        catch (Throwable t) { return null; }
    }
    public static Intent installIntent(){
        Intent i = new Intent(Intent.ACTION_VIEW,
            android.net.Uri.parse("market://details?id=com.google.android.apps.healthdata"));
        return i;
    }

    // ---------- Llamada a funciones suspend desde Java ----------
    private static Object await(java.util.function.Function<kotlin.coroutines.Continuation<Object>, Object> call)
            throws Exception {
        final CountDownLatch latch = new CountDownLatch(1);
        final Object[] box = new Object[1];
        kotlin.coroutines.Continuation<Object> cont = new kotlin.coroutines.Continuation<Object>(){
            public kotlin.coroutines.CoroutineContext getContext(){
                return kotlin.coroutines.EmptyCoroutineContext.INSTANCE;
            }
            public void resumeWith(Object result){ box[0] = result; latch.countDown(); }
        };
        Object direct = call.apply(cont);
        if (direct != kotlin.coroutines.intrinsics.IntrinsicsKt.getCOROUTINE_SUSPENDED()) {
            return unwrap(direct);
        }
        if (!latch.await(30, TimeUnit.SECONDS))
            throw new Exception("Health Connect no respondió a tiempo");
        return unwrap(box[0]);
    }
    private static Object unwrap(Object result) throws Exception {
        if (result instanceof kotlin.Result.Failure)
            throw new Exception(String.valueOf(((kotlin.Result.Failure) result).exception));
        return result;
    }

    public static class Fetch {
        public boolean ok, granted;
        public long today = -1, last2h = -1;
        public String error = "";
    }
    /**
     * Lee pasos de hoy, últimas 2 h y serie diaria de 14 días.
     * Llamar SOLO desde un hilo de fondo. Guarda caché local.
     */
    @SuppressWarnings("unchecked")
    public static Fetch fetch(Context c){
        Fetch f = new Fetch();
        try {
            if (status(c) != AVAILABLE) {
                f.error = status(c) == UPDATE_REQUIRED
                    ? "Health Connect necesita actualizarse en Play Store."
                    : "Health Connect no está disponible en este móvil.";
                return f;
            }
            HealthConnectClient client = HealthConnectClient.Companion.getOrCreate(c);
            Set<String> granted = (Set<String>) await(cont ->
                client.getPermissionController().getGrantedPermissions(cont));
            f.granted = granted != null && granted.contains(PERMISSION);
            prefs(c).edit().putBoolean("granted", f.granted).apply();
            if (!f.granted) { f.error = "Sin permiso de pasos todavía."; return f; }

            ZoneId zone = ZoneId.systemDefault();
            LocalDateTime now = LocalDateTime.now(zone);
            LocalDateTime startToday = now.toLocalDate().atStartOfDay();
            String method = "total agregado de Health Connect";
            try {
                f.today = aggregate(client, startToday, now);
                f.last2h = aggregate(client, now.minusHours(2), now);
            } catch (Throwable t) {
                f.today = 0; f.last2h = 0;
                method = "el total agregado falló; lectura de registros";
            }
            // v2.5: diagnóstico + respaldo leyendo registros de pasos.
            // Si el agregado da 0 pero hay registros hoy (p. ej. Fit escribe
            // y el agregado no los refleja), se usa la suma de registros y
            // se dice en el diagnóstico. Fuentes y último dato incluidos.
            long[] rec = readStepRecords(client, startToday, now, c);
            if (f.today <= 0 && rec[1] > 0) {
                f.today = rec[1];
                method = "suma de registros (el total agregado daba 0)";
            }
            if (f.last2h <= 0) {
                long[] rec2 = readStepRecords(client, now.minusHours(2), now, null);
                if (rec2[1] > 0) f.last2h = rec2[1];
            }
            prefs(c).edit().putString("diagMethod", method).apply();

            // Serie diaria 14 días para informe/gráfico
            LocalDateTime start14 = now.toLocalDate().minusDays(13).atStartOfDay();
            AggregateGroupByPeriodRequest req = new AggregateGroupByPeriodRequest(
                Collections.singleton(StepsRecord.COUNT_TOTAL),
                TimeRangeFilter.between(start14, now), Period.ofDays(1),
                Collections.emptySet());
            JSONObject daily = new JSONObject();
            try {
                List<AggregationResultGroupedByPeriod> days =
                    (List<AggregationResultGroupedByPeriod>) await(cont ->
                        client.aggregateGroupByPeriod(req, cont));
                if (days != null) for (AggregationResultGroupedByPeriod d : days) {
                    Long v = d.getResult().get(StepsRecord.COUNT_TOTAL);
                    daily.put(d.getStartTime().toLocalDate().toString(), v == null ? 0 : v);
                }
            } catch (Throwable t) { /* respaldo por registros abajo */ }
            boolean anyDaily = false;
            java.util.Iterator<String> kit = daily.keys();
            while (kit.hasNext()) if (daily.optLong(kit.next(), 0) > 0) anyDaily = true;
            if (!anyDaily) {
                // Respaldo: serie diaria sumando registros de 14 días.
                try {
                    ReadRecordsRequest<StepsRecord> rr = new ReadRecordsRequest<>(
                        kotlin.jvm.JvmClassMappingKt.getKotlinClass(StepsRecord.class),
                        TimeRangeFilter.between(start14, now),
                        Collections.emptySet(), false, 5000, null);
                    ReadRecordsResponse<StepsRecord> resp =
                        (ReadRecordsResponse<StepsRecord>) await(cont ->
                                client.readRecords(rr, cont));
                    if (resp != null && resp.getRecords() != null)
                        for (StepsRecord r : resp.getRecords()) {
                            String day = LocalDateTime.ofInstant(r.getEndTime(), zone)
                                    .toLocalDate().toString();
                            daily.put(day, daily.optLong(day, 0) + r.getCount());
                        }
                } catch (Throwable ignored) {}
            }
            // Hoy siempre con el total recién leído
            if (f.today >= 0) daily.put(now.toLocalDate().toString(), f.today);
            prefs(c).edit()
                .putLong("today", f.today)
                .putString("todayDate", now.toLocalDate().toString())
                .putLong("last2h", f.last2h)
                .putLong("updatedAt", System.currentTimeMillis())
                .putString("daily", daily.toString())
                .putString("lastError", "")
                .apply();
            f.ok = true;
            return f;
        } catch (Throwable t) {
            f.error = friendly(t);
            prefs(c).edit().putString("lastError", f.error).apply();
            return f;
        }
    }
    /** Lee registros de pasos: [nº registros, suma]. Si c != null guarda
     *  diagnóstico (fuentes y último dato) para enseñarlo en la app. */
    private static long[] readStepRecords(HealthConnectClient client,
            LocalDateTime from, LocalDateTime to, Context c){
        long[] out = {0, 0};
        try {
            ReadRecordsRequest<StepsRecord> req = new ReadRecordsRequest<>(
                kotlin.jvm.JvmClassMappingKt.getKotlinClass(StepsRecord.class),
                TimeRangeFilter.between(from, to),
                Collections.emptySet(), false, 5000, null);
            ReadRecordsResponse<StepsRecord> resp =
                (ReadRecordsResponse<StepsRecord>) await(cont ->
                        client.readRecords(req, cont));
            java.util.Set<String> sources = new java.util.TreeSet<>();
            long lastEnd = 0;
            if (resp != null && resp.getRecords() != null) {
                for (StepsRecord r : resp.getRecords()) {
                    out[0]++; out[1] += r.getCount();
                    lastEnd = Math.max(lastEnd, r.getEndTime().toEpochMilli());
                    try {
                        String pkg = r.getMetadata().getDataOrigin().getPackageName();
                        if (pkg != null && !pkg.isEmpty()) sources.add(pkg);
                    } catch (Throwable ignored) {}
                }
            }
            if (c != null) prefs(c).edit()
                .putLong("diagRecordsToday", out[0])
                .putLong("diagRecordSumToday", out[1])
                .putLong("diagLastRecordAt", lastEnd)
                .putString("diagSources", String.join(", ", sources))
                .apply();
        } catch (Throwable t) {
            if (c != null) prefs(c).edit()
                .putString("diagSources", "")
                .putLong("diagRecordsToday", -1).apply();
        }
        return out;
    }
    /** Diagnóstico claro de pasos para Ajustes (v2.5). */
    public static String diagnosticText(Context c){
        SharedPreferences p = prefs(c);
        StringBuilder b = new StringBuilder("🔎 Diagnóstico de pasos:");
        b.append("\n· Permiso de pasos: ")
         .append(grantedFor(c, PERMISSION) ? "sí ✓" : "no ✗ (pulsa «Conectar actividad»)");
        long upd = updatedAt(c);
        b.append("\n· Última lectura: ").append(upd > 0
            ? new java.text.SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
                .format(new java.util.Date(upd)) : "nunca");
        long recs = p.getLong("diagRecordsToday", -2);
        if (recs >= 0) b.append("\n· Registros de pasos hoy en Health Connect: ")
            .append(recs).append(" (suma ").append(fmt(p.getLong("diagRecordSumToday", 0))).append(")");
        long last = p.getLong("diagLastRecordAt", 0);
        b.append("\n· Último dato de pasos: ").append(last > 0
            ? new java.text.SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
                .format(new java.util.Date(last)) : "sin datos");
        String src = p.getString("diagSources", "");
        b.append("\n· Fuente: ").append(src == null || src.isEmpty()
            ? "ninguna app ha escrito pasos hoy (revisa que Google Fit sincronice con Health Connect)"
            : src);
        String method = p.getString("diagMethod", "");
        if (method != null && !method.isEmpty())
            b.append("\n· Método: ").append(method).append(".");
        if (grantedFor(c, PERMISSION) && recs == 0)
            b.append("\n⚠ Tienes permiso pero Health Connect no tiene pasos hoy: casi seguro Google Fit no está sincronizando. En Fit → perfil → Ajustes → Health Connect activa Pasos, o en Health Connect → Permisos de aplicaciones → Google Fit permite Pasos. Camina un poco, abre Fit para que sincronice y pulsa «Actualizar actividad ahora».");
        return b.toString();
    }
    private static long aggregate(HealthConnectClient client,
                                  LocalDateTime from, LocalDateTime to) throws Exception {
        AggregateRequest req = new AggregateRequest(
            Collections.singleton(StepsRecord.COUNT_TOTAL),
            TimeRangeFilter.between(from, to), Collections.emptySet());
        AggregationResult r = (AggregationResult) await(cont -> client.aggregate(req, cont));
        Long v = r == null ? null : r.get(StepsRecord.COUNT_TOTAL);
        return v == null ? 0 : v;
    }
    private static String friendly(Throwable t){
        String m = String.valueOf(t.getMessage());
        if (m.contains("permission") || m.contains("Permission"))
            return "Health Connect no dio permiso de pasos; revísalo en Ajustes → Pasos.";
        return "No se pudieron leer los pasos de Health Connect. Revisa que Google Fit sincronice con Health Connect (Ajustes → Pasos).";
    }

    // ---------- Caché para pantalla, predicción e informe ----------
    /** Pasos de hoy en caché (-1 si no hay dato de hoy). */
    public static long todayCached(Context c){
        SharedPreferences p = prefs(c);
        if (!LocalDate.now().toString().equals(p.getString("todayDate", ""))) return -1;
        return p.getLong("today", -1);
    }
    /** Pasos últimas 2 h si el dato es reciente (<3 h); -1 si no. */
    public static long last2hCached(Context c){
        SharedPreferences p = prefs(c);
        if (System.currentTimeMillis() - p.getLong("updatedAt", 0) > 3 * 3600_000L) return -1;
        return p.getLong("last2h", -1);
    }
    public static long updatedAt(Context c){ return prefs(c).getLong("updatedAt", 0); }
    public static String lastError(Context c){ return prefs(c).getString("lastError", ""); }
    /** Serie diaria ordenada [fecha ISO -> pasos], últimos 14 días con huecos a 0. */
    public static LinkedHashMap<String, Long> dailySeries(Context c){
        LinkedHashMap<String, Long> out = new LinkedHashMap<>();
        try {
            JSONObject daily = new JSONObject(prefs(c).getString("daily", "{}"));
            LocalDate today = LocalDate.now();
            for (int i = 13; i >= 0; i--) {
                LocalDate d = today.minusDays(i);
                out.put(d.toString(), daily.optLong(d.toString(), -1));
            }
        } catch (Exception ignored) {}
        return out;
    }
    public static boolean hasDailyData(Context c){
        for (long v : dailySeries(c).values()) if (v > 0) return true;
        return false;
    }
    /** Media de pasos/día (días con dato) en los últimos N días; -1 sin datos. */
    public static long avgDaily(Context c, int days){
        LinkedHashMap<String, Long> s = dailySeries(c);
        List<Long> vals = new ArrayList<>(s.values());
        long sum = 0; int n = 0;
        for (int i = Math.max(0, vals.size() - days); i < vals.size(); i++)
            if (vals.get(i) >= 0) { sum += vals.get(i); n++; }
        return n == 0 ? -1 : sum / n;
    }
    public static String fmt(long steps){
        return String.format(Locale.getDefault(), "%,d", steps).replace(',', '.');
    }
    /** Texto para informe compartido ("" si no hay datos). */
    public static String reportLine(Context c){
        long avg14 = avgDaily(c, 14), today = todayCached(c);
        if (avg14 < 0 && today < 0) return "";
        StringBuilder b = new StringBuilder("Pasos (Google Fit vía Health Connect): ");
        if (today >= 0) b.append("hoy ").append(fmt(today));
        if (avg14 >= 0) {
            if (today >= 0) b.append(" · ");
            b.append("media ").append(fmt(avg14)).append("/día (14 días)");
        }
        return b.toString();
    }
    public static String helpText(){
        return "Cómo conectar tu actividad (pasos, distancia, ejercicio, calorías y velocidad):\n"
            + "1) Google Fit debe registrar tu actividad (con el móvil o tu reloj/pulsera).\n"
            + "2) Fit tiene que sincronizar con Health Connect: en Google Fit \u2192 tu perfil \u2192 Ajustes \u2192 Health Connect, activa la sincronización de cada tipo. O abre Health Connect \u2192 Permisos de aplicaciones \u2192 Google Fit y permite Pasos, Distancia, Ejercicio, Calorías y Velocidad.\n"
            + "3) Aquí pulsa «Conectar actividad» y permite a Mi Diabetes leer cada tipo (puedes dar unos sí y otros no).\n"
            + "En tu Android 13, Health Connect es una app de Google que se instala desde Play Store (en Android 14+ ya viene en el sistema). Solo leemos; no escribimos nada.\n"
            + "Siendo honestos: Health Connect no tiene un dato directo de «intensidad» en esta librería, así que la estimamos con tus calorías activas y la velocidad. Y la velocidad solo aparece si Fit (o tu reloj) la escribe en Health Connect; si no, verás «sin dato» y no pasa nada.";
    }

    // ---------- Actividad completa (v2.4) ----------
    public static class ActivityFetch {
        public boolean ok; public String error = "";
        public int grantedCount;
    }
    /**
     * Lee la actividad de hoy + sesiones de 7 días + series de 14 días.
     * Cada tipo va en su propio try: si falta un permiso, el resto sigue.
     * Llamar SOLO desde un hilo de fondo. Guarda caché local.
     */
    @SuppressWarnings("unchecked")
    public static ActivityFetch fetchActivity(Context c){
        ActivityFetch f = new ActivityFetch();
        try {
            if (status(c) != AVAILABLE) {
                f.error = status(c) == UPDATE_REQUIRED
                    ? "Health Connect necesita actualizarse en Play Store."
                    : "Health Connect no está disponible en este móvil.";
                return f;
            }
            HealthConnectClient client = HealthConnectClient.Companion.getOrCreate(c);
            Set<String> granted = (Set<String>) await(cont ->
                client.getPermissionController().getGrantedPermissions(cont));
            SharedPreferences.Editor ge = prefs(c).edit();
            for (String[] a : ACTIVITY_PERMS) {
                boolean ok = granted != null && granted.contains(a[0]);
                ge.putBoolean("granted:" + a[0], ok);
                if (ok) f.grantedCount++;
            }
            ge.putBoolean("granted", granted != null && granted.contains(PERMISSION));
            ge.apply();
            if (f.grantedCount == 0) { f.error = "Sin permisos de actividad todavía."; return f; }

            ZoneId zone = ZoneId.systemDefault();
            LocalDateTime now = LocalDateTime.now(zone);
            LocalDateTime startToday = now.toLocalDate().atStartOfDay();
            SharedPreferences.Editor e = prefs(c).edit();
            e.putString("actDate", now.toLocalDate().toString());

            // Distancia de hoy (km) y últimas 2 h
            try {
                Length d = (Length) aggregateMetric(client,
                        DistanceRecord.DISTANCE_TOTAL, startToday, now);
                e.putFloat("distKmToday", d == null ? -1f : (float) d.getKilometers());
                Length d2 = (Length) aggregateMetric(client,
                        DistanceRecord.DISTANCE_TOTAL, now.minusHours(2), now);
                e.putFloat("distKm2h", d2 == null ? -1f : (float) d2.getKilometers());
            } catch (Throwable t) { e.putFloat("distKmToday", -1f); }
            // Calorías totales y activas de hoy; activas últimas 2 h
            try {
                Energy tc = (Energy) aggregateMetric(client,
                        TotalCaloriesBurnedRecord.ENERGY_TOTAL, startToday, now);
                e.putFloat("totalKcalToday", tc == null ? -1f : (float) tc.getKilocalories());
            } catch (Throwable t) { e.putFloat("totalKcalToday", -1f); }
            try {
                Energy ac = (Energy) aggregateMetric(client,
                        ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL, startToday, now);
                e.putFloat("activeKcalToday", ac == null ? -1f : (float) ac.getKilocalories());
                Energy ac2 = (Energy) aggregateMetric(client,
                        ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL, now.minusHours(2), now);
                e.putFloat("activeKcal2h", ac2 == null ? -1f : (float) ac2.getKilocalories());
            } catch (Throwable t) { e.putFloat("activeKcalToday", -1f); }
            // Minutos de ejercicio de hoy
            try {
                Duration ex = (Duration) aggregateMetric(client,
                        ExerciseSessionRecord.EXERCISE_DURATION_TOTAL, startToday, now);
                e.putLong("exerciseMinToday", ex == null ? -1 : ex.toMinutes());
            } catch (Throwable t) { e.putLong("exerciseMinToday", -1); }
            // Velocidad media/máxima de hoy (si Fit la escribe)
            try {
                Velocity avg = (Velocity) aggregateMetric(client,
                        SpeedRecord.SPEED_AVG, startToday, now);
                Velocity max = (Velocity) aggregateMetric(client,
                        SpeedRecord.SPEED_MAX, startToday, now);
                e.putFloat("speedAvgKmh", avg == null ? -1f : (float) avg.getKilometersPerHour());
                e.putFloat("speedMaxKmh", max == null ? -1f : (float) max.getKilometersPerHour());
            } catch (Throwable t) {
                e.putFloat("speedAvgKmh", -1f); e.putFloat("speedMaxKmh", -1f);
            }
            // Sesiones de ejercicio de los últimos 7 días
            try {
                LocalDateTime from7 = now.minusDays(7);
                ReadRecordsRequest<ExerciseSessionRecord> req = new ReadRecordsRequest<>(
                        kotlin.jvm.JvmClassMappingKt.getKotlinClass(ExerciseSessionRecord.class),
                        TimeRangeFilter.between(from7, now),
                        Collections.emptySet(), false, 50, null);
                ReadRecordsResponse<ExerciseSessionRecord> resp =
                        (ReadRecordsResponse<ExerciseSessionRecord>) await(cont ->
                                client.readRecords(req, cont));
                JSONArray sessions = new JSONArray();
                long recentMin = 0; long recentEnd = 0;
                if (resp != null && resp.getRecords() != null) {
                    for (ExerciseSessionRecord r : resp.getRecords()) {
                        long startMs = r.getStartTime().toEpochMilli();
                        long endMs = r.getEndTime().toEpochMilli();
                        long mins = Math.max(0, (endMs - startMs) / 60000L);
                        JSONObject o = new JSONObject();
                        o.put("start", startMs); o.put("end", endMs); o.put("min", mins);
                        o.put("type", exerciseTypeName(r.getExerciseType()));
                        if (r.getTitle() != null && !r.getTitle().isEmpty())
                            o.put("title", r.getTitle());
                        sessions.put(o);
                        long agoEnd = System.currentTimeMillis() - endMs;
                        if (agoEnd >= 0 && agoEnd <= 3 * 3600_000L) {
                            recentMin += mins;
                            recentEnd = Math.max(recentEnd, endMs);
                        }
                    }
                }
                e.putString("sessions7d", sessions.toString());
                e.putLong("recentExerciseMin", recentMin);
                e.putLong("recentExerciseEnd", recentEnd);
            } catch (Throwable t) { /* sin permiso de ejercicio: se conserva lo anterior */ }
            // Series diarias 14 días: distancia y calorías activas
            try {
                LocalDateTime start14 = now.toLocalDate().minusDays(13).atStartOfDay();
                Set<androidx.health.connect.client.aggregate.AggregateMetric<?>> metrics =
                        new HashSet<>();
                metrics.add(DistanceRecord.DISTANCE_TOTAL);
                metrics.add(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL);
                AggregateGroupByPeriodRequest req = new AggregateGroupByPeriodRequest(
                        metrics, TimeRangeFilter.between(start14, now),
                        Period.ofDays(1), Collections.emptySet());
                List<AggregationResultGroupedByPeriod> days =
                        (List<AggregationResultGroupedByPeriod>) await(cont ->
                                client.aggregateGroupByPeriod(req, cont));
                JSONObject dailyDist = new JSONObject(), dailyKcal = new JSONObject();
                if (days != null) for (AggregationResultGroupedByPeriod d : days) {
                    String day = d.getStartTime().toLocalDate().toString();
                    Length len = d.getResult().get(DistanceRecord.DISTANCE_TOTAL);
                    Energy en = d.getResult().get(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL);
                    if (len != null) dailyDist.put(day, len.getKilometers());
                    if (en != null) dailyKcal.put(day, en.getKilocalories());
                }
                e.putString("dailyDistKm", dailyDist.toString());
                e.putString("dailyActiveKcal", dailyKcal.toString());
            } catch (Throwable t) { /* series opcionales */ }

            e.putLong("actUpdatedAt", System.currentTimeMillis());
            e.putString("actLastError", "");
            e.apply();
            f.ok = true;
            return f;
        } catch (Throwable t) {
            f.error = friendly(t);
            prefs(c).edit().putString("actLastError", f.error).apply();
            return f;
        }
    }
    private static Object aggregateMetric(HealthConnectClient client,
            androidx.health.connect.client.aggregate.AggregateMetric<?> metric,
            LocalDateTime from, LocalDateTime to) throws Exception {
        AggregateRequest req = new AggregateRequest(
                Collections.singleton(metric),
                TimeRangeFilter.between(from, to), Collections.emptySet());
        AggregationResult r = (AggregationResult) await(cont -> client.aggregate(req, cont));
        return r == null ? null : r.get(metric);
    }
    public static String exerciseTypeName(int type){
        switch (type) {
            case ExerciseSessionRecord.EXERCISE_TYPE_WALKING: return "Caminar";
            case ExerciseSessionRecord.EXERCISE_TYPE_RUNNING: return "Correr";
            case ExerciseSessionRecord.EXERCISE_TYPE_BIKING: return "Bici";
            case ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY: return "Bici estática";
            case ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL:
            case ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER: return "Natación";
            case ExerciseSessionRecord.EXERCISE_TYPE_HIKING: return "Senderismo";
            case ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING: return "Fuerza";
            case ExerciseSessionRecord.EXERCISE_TYPE_YOGA: return "Yoga";
            case ExerciseSessionRecord.EXERCISE_TYPE_PILATES: return "Pilates";
            case ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL: return "Elíptica";
            case ExerciseSessionRecord.EXERCISE_TYPE_ROWING:
            case ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE: return "Remo";
            case ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING: return "HIIT";
            case ExerciseSessionRecord.EXERCISE_TYPE_SOCCER: return "Fútbol";
            case ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL: return "Baloncesto";
            case ExerciseSessionRecord.EXERCISE_TYPE_TENNIS: return "Tenis";
            case ExerciseSessionRecord.EXERCISE_TYPE_DANCING: return "Baile";
            case ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS: return "Calistenia";
            case ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT: return "Entrenamiento";
            default: return "Ejercicio";
        }
    }

    // ---------- Caché de actividad para pantalla/predicción/informe ----------
    private static boolean actIsToday(Context c){
        return LocalDate.now().toString().equals(prefs(c).getString("actDate", ""));
    }
    public static float distKmToday(Context c){
        return actIsToday(c) ? prefs(c).getFloat("distKmToday", -1f) : -1f;
    }
    public static float totalKcalToday(Context c){
        return actIsToday(c) ? prefs(c).getFloat("totalKcalToday", -1f) : -1f;
    }
    public static float activeKcalToday(Context c){
        return actIsToday(c) ? prefs(c).getFloat("activeKcalToday", -1f) : -1f;
    }
    public static long exerciseMinToday(Context c){
        return actIsToday(c) ? prefs(c).getLong("exerciseMinToday", -1) : -1;
    }
    public static float speedAvgKmh(Context c){
        return actIsToday(c) ? prefs(c).getFloat("speedAvgKmh", -1f) : -1f;
    }
    public static float speedMaxKmh(Context c){
        return actIsToday(c) ? prefs(c).getFloat("speedMaxKmh", -1f) : -1f;
    }
    public static long actUpdatedAt(Context c){ return prefs(c).getLong("actUpdatedAt", 0); }
    /** Calorías activas últimas 2 h si el dato es reciente (<3 h); -1 si no. */
    public static float activeKcal2hCached(Context c){
        if (System.currentTimeMillis() - actUpdatedAt(c) > 3 * 3600_000L) return -1f;
        return prefs(c).getFloat("activeKcal2h", -1f);
    }
    /** Minutos de sesión de ejercicio terminada en las últimas 3 h. */
    public static long recentExerciseMin(Context c){
        long end = prefs(c).getLong("recentExerciseEnd", 0);
        if (System.currentTimeMillis() - end > 3 * 3600_000L) return 0;
        return prefs(c).getLong("recentExerciseMin", 0);
    }
    /** Sesiones 7 días como texto ("" si ninguna/sin permiso). */
    public static String sessionsText(Context c){
        try {
            org.json.JSONArray a = new org.json.JSONArray(
                    prefs(c).getString("sessions7d", "[]"));
            if (a.length() == 0) return "";
            StringBuilder b = new StringBuilder();
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(
                    "EEE dd/MM HH:mm", Locale.getDefault());
            for (int i = 0; i < Math.min(a.length(), 8); i++) {
                org.json.JSONObject o = a.getJSONObject(i);
                if (b.length() > 0) b.append("\n");
                b.append("· ").append(o.optString("type", "Ejercicio"));
                if (!o.optString("title", "").isEmpty())
                    b.append(" (").append(o.optString("title")).append(")");
                b.append(" · ").append(o.optLong("min")).append(" min · ")
                 .append(f.format(new java.util.Date(o.optLong("start"))));
            }
            return b.toString();
        } catch (Exception e) { return ""; }
    }
    public static int sessionsCount7d(Context c){
        try {
            return new org.json.JSONArray(prefs(c).getString("sessions7d", "[]")).length();
        } catch (Exception e) { return 0; }
    }
    /**
     * Intensidad estimada de hoy. Health Connect no expone un tipo
     * «intensidad» en esta librería: se estima con calorías activas por
     * minuto de ejercicio (o velocidad media si no hay sesiones).
     */
    public static String intensityLabel(Context c){
        float kcal = activeKcalToday(c);
        long mins = exerciseMinToday(c);
        if (kcal > 0 && mins >= 10) {
            double perMin = kcal / mins;
            if (perMin >= 9) return "Alta (≈" + Math.round(perMin) + " kcal/min de ejercicio)";
            if (perMin >= 5) return "Moderada (≈" + Math.round(perMin) + " kcal/min de ejercicio)";
            return "Suave (≈" + Math.round(perMin) + " kcal/min de ejercicio)";
        }
        float spd = speedAvgKmh(c);
        if (spd > 0) {
            if (spd >= 8) return "Alta (velocidad media " + fmt1(spd) + " km/h)";
            if (spd >= 4.5) return "Moderada (velocidad media " + fmt1(spd) + " km/h)";
            return "Suave (velocidad media " + fmt1(spd) + " km/h)";
        }
        if (kcal > 0) return kcal >= 400 ? "Día activo (" + Math.round(kcal) + " kcal activas)"
                : kcal >= 150 ? "Actividad ligera (" + Math.round(kcal) + " kcal activas)"
                : "Poca actividad (" + Math.round(kcal) + " kcal activas)";
        return "";
    }
    public static String fmt1(float v){
        return String.format(Locale.getDefault(), "%.1f", v);
    }
    /** Serie diaria de distancia (km×10 como long para barras), 14 días. */
    public static long[] dailyDistBars(Context c){
        long[] out = new long[14];
        try {
            JSONObject daily = new JSONObject(prefs(c).getString("dailyDistKm", "{}"));
            LocalDate today = LocalDate.now();
            for (int i = 0; i < 14; i++) {
                LocalDate d = today.minusDays(13 - i);
                double km = daily.optDouble(d.toString(), -1);
                out[i] = km < 0 ? -1 : Math.round(km * 10);
            }
            float todayKm = distKmToday(c);
            if (todayKm >= 0) out[13] = Math.round(todayKm * 10);
        } catch (Exception ignored) {}
        return out;
    }
    public static boolean hasActivityData(Context c){
        return distKmToday(c) >= 0 || activeKcalToday(c) >= 0
                || exerciseMinToday(c) >= 0 || sessionsCount7d(c) > 0;
    }
    /** Línea corta de actividad de hoy ("" si no hay datos). */
    public static String activityShortLine(Context c){
        StringBuilder b = new StringBuilder();
        float dist = distKmToday(c);
        if (dist >= 0) b.append(fmt1(dist)).append(" km hoy");
        long mins = exerciseMinToday(c);
        if (mins > 0) { if (b.length() > 0) b.append(" · "); b.append(mins).append(" min de ejercicio"); }
        float ak = activeKcalToday(c);
        if (ak >= 0) { if (b.length() > 0) b.append(" · "); b.append(Math.round(ak)).append(" kcal activas"); }
        String inten = intensityLabel(c);
        if (!inten.isEmpty()) { if (b.length() > 0) b.append(" · "); b.append("intensidad ").append(inten.toLowerCase(Locale.getDefault())); }
        return b.toString();
    }
    /** Texto para el informe compartido ("" si no hay datos). */
    public static String activityReportLine(Context c){
        String line = activityShortLine(c);
        int sessions = sessionsCount7d(c);
        float tk = totalKcalToday(c);
        if (line.isEmpty() && sessions == 0 && tk < 0) return "";
        StringBuilder b = new StringBuilder("Actividad (Google Fit vía Health Connect): ");
        if (!line.isEmpty()) b.append(line);
        if (tk >= 0) b.append(line.isEmpty() ? "" : " · ")
                .append(Math.round(tk)).append(" kcal totales hoy");
        if (sessions > 0) b.append(" · ").append(sessions)
                .append(" sesión(es) de ejercicio en 7 días");
        float spd = speedAvgKmh(c);
        if (spd > 0) b.append(" · velocidad media ").append(fmt1(spd)).append(" km/h");
        return b.toString();
    }
}
