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
import androidx.health.connect.client.records.IntervalRecord;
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
        final java.util.concurrent.atomic.AtomicReference<Object> box =
                new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicBoolean done =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        kotlin.coroutines.Continuation<Object> cont = new kotlin.coroutines.Continuation<Object>(){
            public kotlin.coroutines.CoroutineContext getContext(){
                return kotlin.coroutines.EmptyCoroutineContext.INSTANCE;
            }
            public void resumeWith(Object result){
                if (done.compareAndSet(false, true)) { box.set(result); latch.countDown(); }
            }
        };
        Object direct;
        try { direct = call.apply(cont); }
        catch (Throwable t) { throw asException(t); }
        if (direct != kotlin.coroutines.intrinsics.IntrinsicsKt.getCOROUTINE_SUSPENDED()) {
            return unwrap(direct);
        }
        if (!latch.await(12, TimeUnit.SECONDS))
            throw new Exception("TimeoutException: Health Connect no respondió en 12 s");
        return unwrap(box.get());
    }
    private static Object unwrap(Object result) throws Exception {
        if (result instanceof kotlin.Result.Failure)
            throw asException(((kotlin.Result.Failure) result).exception);
        return result;
    }
    /** Conserva el tipo exacto del error (antes se perdía y todo parecía
     *  «Fit no sincroniza», también cuando el fallo era nuestro). */
    private static Exception asException(Throwable t){
        if (t instanceof Exception) return (Exception) t;
        return new Exception(errText(t), t);
    }
    static String errText(Throwable t){
        if (t == null) return "error desconocido";
        String m = t.getMessage();
        String out = t.getClass().getSimpleName() + (m == null || m.isEmpty() ? "" : ": " + m);
        Throwable cause = t.getCause();
        if (cause != null && cause != t)
            out += " (causa: " + cause.getClass().getSimpleName()
                + (cause.getMessage() == null ? "" : ": " + cause.getMessage()) + ")";
        return out.length() > 320 ? out.substring(0, 320) + "…" : out;
    }
    private static boolean isSecurity(Throwable t){
        for (Throwable x = t; x != null; x = x.getCause()) {
            if (x instanceof SecurityException) return true;
            String m = String.valueOf(x.getMessage()).toLowerCase(Locale.ROOT);
            if (m.contains("permission") && (m.contains("not granted")
                    || m.contains("denied") || m.contains("no permission"))) return true;
        }
        return false;
    }
    // ---------- Permisos: la comprobación en vivo NO debe matar la lectura ----------
    // En el tu móvil
    // pero la lectura moría antes de leer nada y «última lectura» quedaba en
    // «nunca»: el fallo estaba en getOrCreate/getGrantedPermissions y el
    // catch genérico lo disfrazaba de «Fit no sincroniza». Ahora: si la
    // comprobación en vivo falla, se anota el error exacto y se sigue
    // leyendo con los permisos que constan de la concesión; la propia
    // lectura dirá si Health Connect los acepta.
    private static class Grants { Set<String> live; String error = ""; }
    @SuppressWarnings("unchecked")
    private static Grants resolveGrants(HealthConnectClient client, Context c){
        Grants g = new Grants();
        try {
            Set<String> granted = (Set<String>) await(cont ->
                client.getPermissionController().getGrantedPermissions(cont));
            g.live = granted;
            if (granted != null) {
                SharedPreferences.Editor e = prefs(c).edit();
                for (String[] a : ACTIVITY_PERMS)
                    e.putBoolean("granted:" + a[0], granted.contains(a[0]));
                e.putBoolean("granted", granted.contains(PERMISSION));
                e.apply();
            }
        } catch (Throwable t) { g.error = errText(t); }
        prefs(c).edit()
            .putString("diagGrantedError", g.error)
            .putBoolean("diagGrantedLive", g.live != null)
            .apply();
        return g;
    }
    private static boolean hasGrant(Context c, Grants g, String perm){
        return g != null && g.live != null ? g.live.contains(perm) : grantedFor(c, perm);
    }

    public static class Fetch {
        public boolean ok, granted;
        public long today = -1, last2h = -1;
        public String error = "";
    }
    /**
     * Lee pasos de hoy, últimas 2 h y serie diaria de 14 días, y de paso
     * hace el diagnóstico completo de actividad (conteos/sumas por tipo
     * hoy/ayer/7 días, último dato en 30 días, fuentes y error exacto).
     * Llamar SOLO desde un hilo de fondo. Guarda caché local.
     *
     * Ventanas en Instant con la zona del móvil (antes LocalDateTime: el
     * filtro por hora local puede desplazar registros escritos con otro
     * desplazamiento). Los registros se buscan hasta mañana a las 00:00
     * para no perder un registro de hoy que aún no ha terminado (p. ej.
     * el total diario que Fit va actualizando y cierra a las 23:59).
     * Leer 0 con respuesta correcta es éxito (Health Connect vacío), no
     * un error: así se distingue «Fit no escribe» de «fallo nuestro».
     */
    @SuppressWarnings("unchecked")
    public static Fetch fetch(Context c){
        Fetch f = new Fetch();
        long attemptAt = System.currentTimeMillis();
        SharedPreferences.Editor clear = prefs(c).edit()
            .putLong("diagAttemptAt", attemptAt);
        for (String k : new String[]{"steps","dist","exercise","totalcal","activecal","speed"})
            clear.putFloat("diagSumToday_" + k, 0f);
        clear.apply();
        try {
            if (status(c) != AVAILABLE) {
                f.error = status(c) == UPDATE_REQUIRED
                    ? "Health Connect (Salud conectada) necesita actualizarse en Play Store."
                    : "Health Connect (Salud conectada) no está disponible en este móvil.";
                storeDiag(c, "error", "✖ " + f.error, f.error);
                return f;
            }
            HealthConnectClient client;
            try { client = HealthConnectClient.Companion.getOrCreate(c); }
            catch (Throwable t) {
                f.error = "No se pudo abrir Health Connect (paso: crear cliente): " + errText(t);
                storeDiag(c, "error",
                    "✖ Error nuestro/de la librería al abrir Health Connect, antes de leer nada. "
                    + "No es tu permiso ni Google Fit. Error exacto: " + errText(t), f.error);
                return f;
            }
            Grants grants = resolveGrants(client, c);
            f.granted = hasGrant(c, grants, PERMISSION);
            if (!f.granted) {
                f.error = "Sin permiso de pasos todavía: pulsa «Conectar actividad» y permite Pasos.";
                storeDiag(c, "permission", "✖ " + f.error
                    + (grants.error.isEmpty() ? "" : " (la comprobación en vivo además falló: "
                        + grants.error + ")"), f.error);
                return f;
            }

            ZoneId zone = ZoneId.systemDefault();
            LocalDate today = LocalDate.now(zone);
            Instant now = Instant.now();
            Instant startToday = today.atStartOfDay(zone).toInstant();
            Instant startTomorrow = today.plusDays(1).atStartOfDay(zone).toInstant();

            // 1) Agregados oficiales (deduplican fuentes): hoy y últimas 2 h.
            String aggError = ""; boolean aggOk = false;
            long aggToday = 0, agg2h = 0;
            try {
                aggToday = aggregate(client, startToday, now);
                agg2h = aggregate(client, now.minusSeconds(2 * 3600), now);
                aggOk = true;
            } catch (Throwable t) { aggError = errText(t); }

            // 2) Registros por tipo (30 días): diagnóstico + respaldo.
            List<TypeProbe> probes = probeAll(client, c, grants, zone, today, now,
                    !aggOk);
            TypeProbe stepsProbe = probes.get(0);
            boolean probeOk = stepsProbe.error.isEmpty() && !stepsProbe.skippedNoPerm;

            // 3) Total de hoy: agregado si da algo; si da 0/falla pero hay
            //    registros hoy, suma de registros; 0 confirmado = vacío.
            String method;
            if (aggOk && aggToday > 0) { f.today = aggToday; method = "total agregado de Health Connect"; }
            else if (probeOk && stepsProbe.sumToday > 0) {
                f.today = Math.round(stepsProbe.sumToday);
                method = aggOk ? "suma de registros (el total agregado daba 0)"
                               : "suma de registros (el total agregado falló: " + aggError + ")";
            } else if (aggOk || probeOk) {
                f.today = 0;
                method = aggOk ? "total agregado de Health Connect (hoy, 0)"
                               : "registros de Health Connect (hoy, ninguno)";
            } else {
                // Ni agregado ni registros: fallo de lectura, con el error exacto.
                String exact = !stepsProbe.error.isEmpty() ? stepsProbe.error : aggError;
                f.error = "Health Connect devolvió un error al leer tus pasos: " + exact
                        + " Mira el diagnóstico en Ajustes → Actividad.";
                String concl = stepsProbe.securityError
                    ? "✖ Health Connect rechazó la lectura de pasos por permiso, aunque aquí consta "
                      + "concedido. No lo des por tu culpa: abre «Abrir Health Connect» → Permisos de "
                      + "aplicaciones → Mi Diabetes y comprueba que Pasos sigue activado; si lo está, "
                      + "es un fallo nuestro/de la librería y necesitamos captura de este diagnóstico. "
                      + "Error exacto: " + exact
                    : "✖ Error de lectura nuestro/de la librería (no es tu permiso ni que Google Fit "
                      + "no sincronice: ni siquiera pudimos leer el almacén). Error exacto: " + exact
                      + (grants.error.isEmpty() ? "" : " · La comprobación de permisos también falló: "
                          + grants.error);
                storeDiag(c, "error", concl, f.error);
                renderAndStoreDiag(c, grants, probes, method0(aggOk, aggError), attemptAt, concl, "error");
                return f;
            }
            f.last2h = aggOk && agg2h > 0 ? agg2h
                    : Math.round(stepsProbe.sumLast2h);
            if (!aggOk && f.last2h == 0 && probeOk) f.last2h = 0;

            // 4) Serie diaria 14 días: agregado por periodos hasta mañana
            //    00:00 (incluye el bucket de hoy aunque siga abierto);
            //    respaldo: sumas diarias de los registros ya leídos.
            JSONObject daily = new JSONObject();
            String seriesError = "";
            try {
                // AggregateGroupByPeriod exige TimeRangeFilter con
                // LocalDateTime; con Instant lanza IllegalArgumentException.
                LocalDateTime start14 = today.minusDays(13).atStartOfDay();
                LocalDateTime end14 = today.plusDays(1).atStartOfDay();
                AggregateGroupByPeriodRequest req = new AggregateGroupByPeriodRequest(
                    Collections.singleton(StepsRecord.COUNT_TOTAL),
                    TimeRangeFilter.between(start14, end14),
                    Period.ofDays(1), Collections.emptySet());
                List<AggregationResultGroupedByPeriod> days =
                    (List<AggregationResultGroupedByPeriod>) await(cont ->
                        client.aggregateGroupByPeriod(req, cont));
                if (days != null) for (AggregationResultGroupedByPeriod d : days) {
                    Long v = d.getResult().get(StepsRecord.COUNT_TOTAL);
                    daily.put(d.getStartTime().toLocalDate().toString(), v == null ? 0 : v);
                }
            } catch (Throwable t) { seriesError = errText(t); }
            boolean anyDaily = false;
            java.util.Iterator<String> kit = daily.keys();
            while (kit.hasNext()) if (daily.optLong(kit.next(), 0) > 0) anyDaily = true;
            if (!anyDaily && probeOk) {
                for (Map.Entry<String, Double> e : stepsProbe.dailySum.entrySet())
                    if (e.getValue() > 0) daily.put(e.getKey(), Math.round(e.getValue()));
            }
            daily.put(today.toString(), f.today);

            // 5) Conclusión en lenguaje llano.
            int total30 = 0; long lastAny = 0; String lastAnyWhat = "";
            for (TypeProbe tp : probes) {
                total30 += tp.n30;
                if (tp.lastEnd > lastAny) { lastAny = tp.lastEnd; lastAnyWhat = tp.label; }
            }
            boolean probeErrors = false;
            for (TypeProbe tp : probes) if (!tp.error.isEmpty()) probeErrors = true;
            String code, concl;
            if (f.today == 0 && total30 == 0 && probeErrors) {
                code = "error";
                concl = "✖ El total agregado de pasos respondió 0, pero los registros no se "
                    + "pudieron leer, así que no podemos afirmar que Health Connect esté vacío. "
                    + "Es un fallo de lectura nuestro/de la librería; el error exacto está abajo.";
            } else if (f.today > 0) {
                code = "ok";
                concl = "✔ Todo correcto: " + fmt(f.today) + " pasos hoy"
                    + (stepsProbe.lastSource.isEmpty() ? "" : " (última fuente: "
                        + sourceName(stepsProbe.lastSource) + ")") + ".";
            } else if (total30 == 0) {
                code = "empty";
                concl = "⚠ Health Connect responde bien, pero está vacío: ninguna app ha escrito "
                    + "actividad en los últimos 30 días. Tus permisos de lectura están bien; casi "
                    + "seguro Google Fit no está sincronizando con Salud conectada. Haz el paso "
                    + "exacto de abajo («Si Fit no escribe») y luego pulsa «Actualizar actividad ahora».";
            } else {
                code = "stale";
                concl = "⚠ Hay actividad en Health Connect (último dato: " + lastAnyWhat + ", "
                    + fmtDateTime(lastAny) + "), pero hoy aún no hay pasos. Google Fit no ha escrito "
                    + "hoy todavía: ábrelo un minuto para que sincronice y pulsa «Actualizar actividad ahora». "
                    + "Si en Fit sí ves pasos de hoy y aquí no, revisa el paso de abajo.";
            }
            if (!aggError.isEmpty() && probeOk)
                concl += " (El total agregado falló —" + aggError + "— pero los registros se leyeron bien.)";
            if (!seriesError.isEmpty())
                concl += " (La serie de 14 días falló: " + seriesError + ".)";

            prefs(c).edit()
                .putLong("today", f.today)
                .putString("todayDate", today.toString())
                .putLong("last2h", f.last2h)
                .putLong("updatedAt", System.currentTimeMillis())
                .putString("daily", daily.toString())
                .putString("lastError", "")
                .putString("diagMethod", method)
                .putLong("diagRecordsToday", stepsProbe.nToday)
                .putLong("diagRecordSumToday", Math.round(stepsProbe.sumToday))
                .putLong("diagLastRecordAt", stepsProbe.lastEnd)
                .putString("diagSources", String.join(", ", stepsProbe.sources30.keySet()))
                .apply();
            renderAndStoreDiag(c, grants, probes, method, attemptAt, concl, code);
            f.ok = true;
            return f;
        } catch (Throwable t) {
            f.error = "Error inesperado leyendo Health Connect: " + errText(t);
            storeDiag(c, "error", "✖ " + f.error, f.error);
            return f;
        }
    }
    private static String method0(boolean aggOk, String aggError){
        return aggOk ? "total agregado de Health Connect"
                     : "ninguno (el agregado falló: " + aggError + ")";
    }
    private static void storeDiag(Context c, String code, String concl, String error){
        prefs(c).edit()
            .putString("diagCode", code)
            .putString("diagConclusion", concl)
            .putString("lastError", error)
            .apply();
    }
    public static String diagCode(Context c){ return prefs(c).getString("diagCode", ""); }
    public static boolean diagEmptyStore(Context c){ return "empty".equals(diagCode(c)); }

    // ---------- Sonda de registros por tipo (diagnóstico) ----------
    private static class TypeProbe {
        String key, label, perm, unit;
        boolean maxMode, skippedNoPerm, securityError, truncated;
        int nToday, nYest, n7, n30;
        double sumToday, sumYest, sum7, sumLast2h;
        long lastEnd; String lastSource = ""; String error = "";
        TreeMap<String, Integer> sources30 = new TreeMap<>();
        TreeMap<String, Double> dailySum = new TreeMap<>();
    }
    private static List<TypeProbe> probeAll(HealthConnectClient client, Context c,
            Grants grants, ZoneId zone, LocalDate today, Instant now, boolean aggFailed){
        List<TypeProbe> out = new ArrayList<>();
        out.add(probe(client, "steps", "Pasos", PERMISSION, StepsRecord.class,
                r -> r.getCount(), "pasos", false, hasGrant(c, grants, PERMISSION), zone, today, now));
        // Si ni el agregado ni los pasos se pudieron leer por un error duro,
        // no machacar Health Connect con 5 sondas más que fallarán igual.
        boolean hardFail = aggFailed && !out.get(0).error.isEmpty() && !out.get(0).securityError;
        if (hardFail) {
            String[][] rest = {{"dist","Distancia",PERM_DISTANCE},{"exercise","Ejercicio",PERM_EXERCISE},
                {"totalcal","Calorías totales",PERM_TOTAL_CAL},{"activecal","Calorías activas",PERM_ACTIVE_CAL},
                {"speed","Velocidad",PERM_SPEED}};
            for (String[] r : rest) {
                TypeProbe tp = new TypeProbe();
                tp.key = r[0]; tp.label = r[1]; tp.perm = r[2]; tp.unit = "";
                tp.error = "no probado (la lectura de pasos ya falló)";
                out.add(tp);
            }
            return out;
        }
        out.add(probe(client, "dist", "Distancia", PERM_DISTANCE, DistanceRecord.class,
                r -> r.getDistance().getKilometers(), "km", false,
                hasGrant(c, grants, PERM_DISTANCE), zone, today, now));
        out.add(probe(client, "exercise", "Ejercicio", PERM_EXERCISE, ExerciseSessionRecord.class,
                r -> Math.max(0, (r.getEndTime().toEpochMilli() - r.getStartTime().toEpochMilli()) / 60000.0),
                "min", false, hasGrant(c, grants, PERM_EXERCISE), zone, today, now));
        out.add(probe(client, "totalcal", "Calorías totales", PERM_TOTAL_CAL, TotalCaloriesBurnedRecord.class,
                r -> r.getEnergy().getKilocalories(), "kcal", false,
                hasGrant(c, grants, PERM_TOTAL_CAL), zone, today, now));
        out.add(probe(client, "activecal", "Calorías activas", PERM_ACTIVE_CAL, ActiveCaloriesBurnedRecord.class,
                r -> r.getEnergy().getKilocalories(), "kcal", false,
                hasGrant(c, grants, PERM_ACTIVE_CAL), zone, today, now));
        out.add(probe(client, "speed", "Velocidad", PERM_SPEED, SpeedRecord.class,
                r -> { double m = 0; for (SpeedRecord.Sample sm : r.getSamples())
                           m = Math.max(m, sm.getSpeed().getKilometersPerHour()); return m; },
                "km/h máx", true, hasGrant(c, grants, PERM_SPEED), zone, today, now));
        // Sumas de hoy por tipo, para que el dashboard use la misma lectura
        // corregida si el agregado de ese tipo devuelve null/0.
        SharedPreferences.Editor e = prefs(c).edit();
        for (TypeProbe tp : out) e.putFloat("diagSumToday_" + tp.key, (float) tp.sumToday);
        e.apply();
        return out;
    }
    @SuppressWarnings("unchecked")
    private static <T extends IntervalRecord> TypeProbe probe(HealthConnectClient client,
            String key, String label, String perm, Class<T> cls,
            java.util.function.ToDoubleFunction<T> value, String unit, boolean maxMode,
            boolean granted, ZoneId zone, LocalDate today, Instant now){
        TypeProbe tp = new TypeProbe();
        tp.key = key; tp.label = label; tp.perm = perm; tp.unit = unit; tp.maxMode = maxMode;
        if (!granted) { tp.skippedNoPerm = true; return tp; }
        Instant from = today.minusDays(29).atStartOfDay(zone).toInstant();
        Instant to = today.plusDays(1).atStartOfDay(zone).toInstant();
        String pageToken = null;
        int maxPages = "steps".equals(key) ? 6 : 3;
        try {
            for (int page = 0; page < maxPages; page++) {
                ReadRecordsRequest<T> req = new ReadRecordsRequest<>(
                    kotlin.jvm.JvmClassMappingKt.getKotlinClass(cls),
                    TimeRangeFilter.between(from, to),
                    Collections.emptySet(), false, 5000, pageToken);
                ReadRecordsResponse<T> resp = (ReadRecordsResponse<T>) await(cont ->
                        client.readRecords(req, cont));
                if (resp == null || resp.getRecords() == null) break;
                for (T r : resp.getRecords()) {
                    double v = value.applyAsDouble(r);
                    LocalDate day = LocalDateTime.ofInstant(r.getStartTime(), zone).toLocalDate();
                    tp.n30++;
                    String src = "";
                    try { src = r.getMetadata().getDataOrigin().getPackageName(); }
                    catch (Throwable ignored) {}
                    if (src != null && !src.isEmpty())
                        tp.sources30.put(src, tp.sources30.getOrDefault(src, 0) + 1);
                    long endMs = r.getEndTime().toEpochMilli();
                    if (endMs > tp.lastEnd) { tp.lastEnd = endMs; tp.lastSource = src == null ? "" : src; }
                    if (!day.isBefore(today.minusDays(6))) {
                        tp.n7++; tp.sum7 = maxMode ? Math.max(tp.sum7, v) : tp.sum7 + v;
                    }
                    if (day.equals(today)) {
                        tp.nToday++; tp.sumToday = maxMode ? Math.max(tp.sumToday, v) : tp.sumToday + v;
                    } else if (day.equals(today.minusDays(1))) {
                        tp.nYest++; tp.sumYest = maxMode ? Math.max(tp.sumYest, v) : tp.sumYest + v;
                    }
                    if (!r.getStartTime().isBefore(now.minusSeconds(2 * 3600))
                            && r.getStartTime().isBefore(now))
                        tp.sumLast2h += v;
                    String dk = day.toString();
                    tp.dailySum.put(dk, tp.dailySum.getOrDefault(dk, 0.0) + v);
                }
                pageToken = resp.getPageToken();
                if (pageToken == null || pageToken.isEmpty()) break;
                if (page == maxPages - 1) tp.truncated = true;
            }
        } catch (Throwable t) {
            tp.error = errText(t);
            tp.securityError = isSecurity(t);
        }
        return tp;
    }
    private static String sourceName(String pkg){
        if ("com.google.android.apps.fitness".equals(pkg)) return "Google Fit (" + pkg + ")";
        if (pkg != null && pkg.startsWith("com.android.healthconnect"))
            return "el propio Health Connect (" + pkg + ")";
        return pkg;
    }
    private static String fmtDateTime(long ms){
        return ms <= 0 ? "sin datos" : new java.text.SimpleDateFormat("dd/MM HH:mm",
                Locale.getDefault()).format(new java.util.Date(ms));
    }
    private static String fmtVal(TypeProbe tp, double v){
        if ("steps".equals(tp.key) || "exercise".equals(tp.key)
                || tp.key.endsWith("cal")) return fmt(Math.round(v)) + " " + tp.unit;
        return String.format(Locale.getDefault(), "%.1f %s", v, tp.unit);
    }
    /** Renderiza y guarda el diagnóstico completo para Ajustes → Actividad. */
    private static void renderAndStoreDiag(Context c, Grants grants, List<TypeProbe> probes,
            String method, long attemptAt, String concl, String code){
        StringBuilder b = new StringBuilder("🔎 Diagnóstico de actividad:");
        b.append("\n").append(concl);
        b.append("\n· Permiso de pasos: ").append(grantedFor(c, PERMISSION) ? "sí ✓" : "no ✗")
         .append(grants.live != null ? " (confirmado ahora por Health Connect)"
                : " (consta de tu concesión; la comprobación en vivo falló: " + grants.error
                  + " — por eso seguimos leyendo igualmente)");
        b.append("\n· Último intento de lectura: ").append(fmtDateTime(attemptAt))
         .append(" · Última lectura correcta: ")
         .append(updatedAt(c) > 0 ? fmtDateTime(updatedAt(c)) : "nunca");
        b.append("\n· Método pasos hoy: ").append(method).append(".");
        b.append("\n· Registros por tipo (hoy / ayer / últimos 7 días; suma de registros, "
               + "que puede duplicar si dos apps escriben lo mismo):");
        TreeMap<String, Integer> allSources = new TreeMap<>();
        StringBuilder lastLines = new StringBuilder();
        StringBuilder errLines = new StringBuilder();
        for (TypeProbe tp : probes) {
            b.append("\n  ").append(tp.label).append(": ");
            if (tp.skippedNoPerm) { b.append("sin permiso de lectura"); continue; }
            if (!tp.error.isEmpty() && tp.n30 == 0) {
                b.append("error al leer — ").append(tp.error);
            } else {
                b.append("hoy ").append(tp.nToday).append(" reg · ").append(fmtVal(tp, tp.sumToday))
                 .append(" | ayer ").append(tp.nYest).append(" reg · ").append(fmtVal(tp, tp.sumYest))
                 .append(" | 7 días ").append(tp.n7).append(" reg · ").append(fmtVal(tp, tp.sum7));
                if (tp.truncated) b.append(" (y más: lista cortada)");
                if (!tp.error.isEmpty()) b.append(" · error parcial: ").append(tp.error);
            }
            for (Map.Entry<String, Integer> e : tp.sources30.entrySet())
                allSources.put(e.getKey(), allSources.getOrDefault(e.getKey(), 0) + e.getValue());
            lastLines.append("\n  ").append(tp.label).append(": ")
                .append(tp.lastEnd > 0 ? fmtDateTime(tp.lastEnd)
                        + (tp.lastSource.isEmpty() ? "" : " (" + sourceName(tp.lastSource) + ")")
                        : "ninguno en 30 días");
        }
        b.append("\n· Último dato de cada tipo (buscado en 30 días):").append(lastLines);
        b.append("\n· Fuentes que han escrito en 30 días: ");
        if (allSources.isEmpty()) b.append("ninguna");
        else {
            boolean first = true;
            for (Map.Entry<String, Integer> e : allSources.entrySet()) {
                if (!first) b.append(", ");
                first = false;
                b.append(sourceName(e.getKey())).append(" ×").append(e.getValue());
            }
        }
        if (!grants.error.isEmpty())
            errLines.append("\n  Comprobación de permisos: ").append(grants.error);
        String actErr = prefs(c).getString("actDiagErrors", "");
        if (actErr != null && !actErr.isEmpty()) errLines.append(actErr);
        b.append("\n· Errores exactos:").append(errLines.length() == 0 ? " ninguno" : errLines.toString());
        prefs(c).edit()
            .putString("diagFull", b.toString())
            .putString("diagCode", code)
            .putString("diagConclusion", concl)
            .apply();
    }
    /** Diagnóstico claro de actividad para Ajustes. */
    public static String diagnosticText(Context c){
        String full = prefs(c).getString("diagFull", "");
        if (full != null && !full.isEmpty()) return full;
        String concl = prefs(c).getString("diagConclusion", "");
        StringBuilder b = new StringBuilder("🔎 Diagnóstico de actividad:");
        if (concl != null && !concl.isEmpty()) b.append("\n").append(concl);
        b.append("\n· Permiso de pasos: ")
         .append(grantedFor(c, PERMISSION) ? "sí ✓" : "no ✗ (pulsa «Conectar actividad»)");
        b.append("\n· Última lectura correcta: ").append(updatedAt(c) > 0
            ? fmtDateTime(updatedAt(c)) : "nunca");
        b.append("\n· Pulsa «Actualizar actividad ahora» para leer Health Connect y ver aquí "
               + "conteos por tipo, fuentes y el error exacto si lo hay.");
        return b.toString();
    }
    private static long aggregate(HealthConnectClient client,
                                  Instant from, Instant to) throws Exception {
        AggregateRequest req = new AggregateRequest(
            Collections.singleton(StepsRecord.COUNT_TOTAL),
            TimeRangeFilter.between(from, to), Collections.emptySet());
        AggregationResult r = (AggregationResult) await(cont -> client.aggregate(req, cont));
        Long v = r == null ? null : r.get(StepsRecord.COUNT_TOTAL);
        return v == null ? 0 : v;
    }
    private static String friendly(Throwable t){
        if (isSecurity(t))
            return "Health Connect rechazó la lectura por permiso: " + errText(t);
        return "Error leyendo Health Connect: " + errText(t);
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
            if (vals.get(i) > 0) { sum += vals.get(i); n++; }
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
            + "2) Aquí pulsa «Conectar actividad» y permite a Mi Diabetes leer cada tipo (puedes dar unos sí y otros no). Eso es solo nuestro permiso de LECTURA.\n"
            + "3) Además, Google Fit tiene que ESCRIBIR en Salud conectada (Health Connect). Si el diagnóstico de arriba dice que Health Connect está vacío, haz exactamente esto:\n"
            + "   a) Abre Google Fit \u2192 Perfil \u2192 Ajustes (rueda dentada).\n"
            + "   b) En el apartado «Salud conectada» activa «Sincronizar Fit con Salud conectada». Si te pide elegir datos, marca Pasos, Distancia, Ejercicio, Calorías y Velocidad y toca «Permitir».\n"
            + "   c) Comprobación: pulsa «Abrir Health Connect» aquí abajo \u2192 «Permisos de aplicaciones» \u2192 Google Fit y deja activado «Permitir todo» (o al menos la escritura de Pasos, Distancia, Ejercicio, Calorías totales, Calorías activas y Velocidad). Ojo: ese es el permiso de Fit para escribir; el de Mi Diabetes para leer es otro y ya lo tienes si arriba salen los 6 \u2713.\n"
            + "   d) Vuelve a Google Fit, déjala abierta un minuto (camina unos pasos con el móvil encima) para que sincronice, y aquí pulsa «Actualizar actividad ahora».\n"
            + "Para saber de quién es el fallo: en Salud conectada \u2192 «Datos y acceso» \u2192 Actividad \u2192 Pasos puedes ver si hay entradas. Si no hay ninguna, Fit aún no ha escrito nada (paso 3). Si hay entradas y aquí el diagnóstico marca error, es fallo nuestro: mándanos captura del diagnóstico con el error exacto.\n"
            + "En tu Android 13, Salud conectada es una app de Google que se instala desde Play Store (en Android 14+ ya viene en el sistema). Solo leemos; no escribimos nada. Health Connect solo nos deja ver desde 30 días antes de que nos dieras permiso por primera vez, y eso basta para hoy/ayer/7 días.\n"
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
                    ? "Health Connect (Salud conectada) necesita actualizarse en Play Store."
                    : "Health Connect (Salud conectada) no está disponible en este móvil.";
                return f;
            }
            HealthConnectClient client;
            try { client = HealthConnectClient.Companion.getOrCreate(c); }
            catch (Throwable t) {
                f.error = "No se pudo abrir Health Connect (paso: crear cliente): " + errText(t);
                return f;
            }
            // Igual que en fetch(): si la comprobación en vivo de permisos
            // falla, se anota y se sigue con los permisos que constan.
            Grants grants = resolveGrants(client, c);
            for (String[] a : ACTIVITY_PERMS) if (hasGrant(c, grants, a[0])) f.grantedCount++;
            if (f.grantedCount == 0) {
                f.error = "Sin permisos de actividad todavía: pulsa «Conectar actividad».";
                return f;
            }

            ZoneId zone = ZoneId.systemDefault();
            LocalDate today = LocalDate.now(zone);
            Instant now = Instant.now();
            Instant startToday = today.atStartOfDay(zone).toInstant();
            Instant startTomorrow = today.plusDays(1).atStartOfDay(zone).toInstant();
            Instant start2h = now.minusSeconds(2 * 3600);
            SharedPreferences.Editor e = prefs(c).edit();
            e.putString("actDate", today.toString());
            StringBuilder errors = new StringBuilder();
            int successes = 0;
            // Respaldo con la suma de registros de la sonda de fetch() (misma
            // lectura corregida): si el agregado devuelve null/0 pero hay
            // registros hoy, el dashboard enseña esos datos, no un hueco.
            java.util.function.ToDoubleFunction<String> probeSum =
                k -> prefs(c).getFloat("diagSumToday_" + k, 0f);

            // Distancia de hoy (km) y últimas 2 h
            try {
                Length d = (Length) aggregateMetric(client,
                        DistanceRecord.DISTANCE_TOTAL, startToday, now);
                double km = d == null ? 0 : d.getKilometers();
                if (km <= 0) km = probeSum.applyAsDouble("dist");
                e.putFloat("distKmToday", km > 0 ? (float) km : (d == null ? -1f : 0f));
                Length d2 = (Length) aggregateMetric(client,
                        DistanceRecord.DISTANCE_TOTAL, start2h, now);
                e.putFloat("distKm2h", d2 == null ? -1f : (float) d2.getKilometers());
                successes++;
            } catch (Throwable t) {
                double km = probeSum.applyAsDouble("dist");
                e.putFloat("distKmToday", km > 0 ? (float) km : -1f);
                errors.append("\n  Distancia (agregado): ").append(errText(t));
            }
            // Calorías totales y activas de hoy; activas últimas 2 h
            try {
                Energy tc = (Energy) aggregateMetric(client,
                        TotalCaloriesBurnedRecord.ENERGY_TOTAL, startToday, now);
                double kcal = tc == null ? 0 : tc.getKilocalories();
                if (kcal <= 0) kcal = probeSum.applyAsDouble("totalcal");
                e.putFloat("totalKcalToday", kcal > 0 ? (float) kcal : (tc == null ? -1f : 0f));
                successes++;
            } catch (Throwable t) {
                double kcal = probeSum.applyAsDouble("totalcal");
                e.putFloat("totalKcalToday", kcal > 0 ? (float) kcal : -1f);
                errors.append("\n  Calorías totales (agregado): ").append(errText(t));
            }
            try {
                Energy ac = (Energy) aggregateMetric(client,
                        ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL, startToday, now);
                double kcal = ac == null ? 0 : ac.getKilocalories();
                if (kcal <= 0) kcal = probeSum.applyAsDouble("activecal");
                e.putFloat("activeKcalToday", kcal > 0 ? (float) kcal : (ac == null ? -1f : 0f));
                Energy ac2 = (Energy) aggregateMetric(client,
                        ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL, start2h, now);
                e.putFloat("activeKcal2h", ac2 == null ? -1f : (float) ac2.getKilocalories());
                successes++;
            } catch (Throwable t) {
                double kcal = probeSum.applyAsDouble("activecal");
                e.putFloat("activeKcalToday", kcal > 0 ? (float) kcal : -1f);
                errors.append("\n  Calorías activas (agregado): ").append(errText(t));
            }
            // Minutos de ejercicio de hoy
            try {
                Duration ex = (Duration) aggregateMetric(client,
                        ExerciseSessionRecord.EXERCISE_DURATION_TOTAL, startToday, now);
                long mins = ex == null ? 0 : ex.toMinutes();
                if (mins <= 0) mins = Math.round(probeSum.applyAsDouble("exercise"));
                e.putLong("exerciseMinToday", mins > 0 ? mins : (ex == null ? -1 : 0));
                successes++;
            } catch (Throwable t) {
                long mins = Math.round(probeSum.applyAsDouble("exercise"));
                e.putLong("exerciseMinToday", mins > 0 ? mins : -1);
                errors.append("\n  Ejercicio (agregado): ").append(errText(t));
            }
            // Velocidad media/máxima de hoy (si Fit la escribe)
            try {
                Velocity avg = (Velocity) aggregateMetric(client,
                        SpeedRecord.SPEED_AVG, startToday, now);
                Velocity max = (Velocity) aggregateMetric(client,
                        SpeedRecord.SPEED_MAX, startToday, now);
                double maxKmh = max == null ? 0 : max.getKilometersPerHour();
                if (maxKmh <= 0) maxKmh = probeSum.applyAsDouble("speed");
                e.putFloat("speedAvgKmh", avg == null ? -1f : (float) avg.getKilometersPerHour());
                e.putFloat("speedMaxKmh", maxKmh > 0 ? (float) maxKmh : -1f);
                successes++;
            } catch (Throwable t) {
                double maxKmh = probeSum.applyAsDouble("speed");
                e.putFloat("speedAvgKmh", -1f);
                e.putFloat("speedMaxKmh", maxKmh > 0 ? (float) maxKmh : -1f);
                errors.append("\n  Velocidad (agregado): ").append(errText(t));
            }
            // Sesiones de ejercicio de los últimos 7 días (hasta mañana
            // 00:00 para no perder una sesión de hoy aún abierta)
            try {
                Instant from7 = today.minusDays(6).atStartOfDay(zone).toInstant();
                ReadRecordsRequest<ExerciseSessionRecord> req = new ReadRecordsRequest<>(
                        kotlin.jvm.JvmClassMappingKt.getKotlinClass(ExerciseSessionRecord.class),
                        TimeRangeFilter.between(from7, startTomorrow),
                        Collections.emptySet(), false, 200, null);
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
                successes++;
            } catch (Throwable t) {
                errors.append("\n  Sesiones de ejercicio: ").append(errText(t));
            }
            // Series diarias 14 días: distancia y calorías activas
            try {
                LocalDateTime start14 = today.minusDays(13).atStartOfDay();
                LocalDateTime end14 = today.plusDays(1).atStartOfDay();
                Set<androidx.health.connect.client.aggregate.AggregateMetric<?>> metrics =
                        new HashSet<>();
                metrics.add(DistanceRecord.DISTANCE_TOTAL);
                metrics.add(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL);
                AggregateGroupByPeriodRequest req = new AggregateGroupByPeriodRequest(
                        metrics, TimeRangeFilter.between(start14, end14),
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
                successes++;
            } catch (Throwable t) {
                errors.append("\n  Series 14 días: ").append(errText(t));
            }

            e.putLong("actUpdatedAt", System.currentTimeMillis());
            e.putString("actDiagErrors", errors.toString());
            // Éxito solo si algo se leyó de verdad; antes ok=true aunque
            // fallaran todos los tipos y el fallo quedaba enmascarado.
            f.ok = successes > 0;
            e.putString("actLastError", f.ok ? "" :
                "No se pudo leer ningún tipo de actividad: " + errors.toString().trim());
            e.apply();
            if (!f.ok) f.error = prefs(c).getString("actLastError", "");
            else if (errors.length() > 0) {
                // Dejar los errores por tipo también en el diagnóstico visible.
                String full = prefs(c).getString("diagFull", "");
                if (full != null && !full.isEmpty() && !full.contains("Distancia (agregado)"))
                    prefs(c).edit().putString("diagFull",
                        full + "\n· Errores de agregados por tipo:" + errors).apply();
            }
            return f;
        } catch (Throwable t) {
            f.error = friendly(t);
            prefs(c).edit().putString("actLastError", f.error).apply();
            return f;
        }
    }
    private static Object aggregateMetric(HealthConnectClient client,
            androidx.health.connect.client.aggregate.AggregateMetric<?> metric,
            Instant from, Instant to) throws Exception {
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
