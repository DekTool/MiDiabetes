package com.midiabetes.app;
import android.app.*;
import android.content.*;
import android.os.Build;
import android.widget.RemoteViews;
import androidx.core.app.NotificationCompat;
import androidx.core.graphics.drawable.IconCompat;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Notificación normal y discreta con la glucosa (v1.4).
 * el usuario no quería reproductor multimedia en el móvil: sin estilo media y
 * sin MediaSession en el teléfono (la sesión queda solo para Android Auto).
 * El color por rango va en la vista personalizada RemoteViews (fondo
 * verde/amarillo/rojo y número grande), porque el fondo "colorized" de una
 * notificación normal no lo honra Android. El indicador de la barra de
 * estado es el icono pequeño con los dígitos sólidos.
 * Canal nuevo glucosa_v4, importancia DEFAULT silenciosa: con importancia
 * baja muchos móviles minimizan la notificación y no muestran el icono.
 * Las alarmas siguen siendo las de la app Libre; esto es solo visual.
 */
public class GlucoseNotification {
    private static final String CHANNEL = "glucosa_v4";
    private static final int ID = 42;

    public static boolean enabled(Context c) {
        return c.getSharedPreferences("state", Context.MODE_PRIVATE).getBoolean("notifEnabled", true);
    }
    public static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences("state", Context.MODE_PRIVATE).edit().putBoolean("notifEnabled", on).apply();
        if (on) update(c); else cancel(c);
    }
    /** Chip en barra de estado (Android 16 Live Updates), desactivado por defecto. */
    public static boolean chipEnabled(Context c) {
        return c.getSharedPreferences("state", Context.MODE_PRIVATE).getBoolean("chipEnabled", false);
    }
    public static void setChipEnabled(Context c, boolean on) {
        c.getSharedPreferences("state", Context.MODE_PRIVATE).edit().putBoolean("chipEnabled", on).apply();
        update(c);
    }
    /** Diseño compacto de la notificación (sin vista expandida). */
    public static boolean compactDesign(Context c) {
        return c.getSharedPreferences("state", Context.MODE_PRIVATE).getBoolean("notifCompact", false);
    }
    public static void setCompactDesign(Context c, boolean on) {
        c.getSharedPreferences("state", Context.MODE_PRIVATE).edit().putBoolean("notifCompact", on).apply();
        update(c);
    }
    /** true si Android está minimizando la notificación (canal bajo/mínimo). */
    public static boolean isMinimized(Context c) {
        if (Build.VERSION.SDK_INT < 26) return false;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return false;
        NotificationChannel ch = nm.getNotificationChannel(CHANNEL);
        return ch != null && ch.getImportance() < NotificationManager.IMPORTANCE_DEFAULT;
    }
    /** ¿Puede este móvil mostrar el chip? (Android 16+ y permiso de promoción) */
    public static String chipDiagnostic(Context c) {
        if (Build.VERSION.SDK_INT < 36)
            return "Chip: necesita Android 16; este móvil tiene Android "
                 + Build.VERSION.RELEASE + ". En Samsung tampoco aparece.";
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            Object can = nm.getClass().getMethod("canPostPromotedNotifications").invoke(nm);
            return "Chip Android 16: " + (Boolean.TRUE.equals(can)
                ? "permitido por el sistema" : "NO permitido (actívalo en Ajustes de notificaciones)");
        } catch (Exception e) {
            return "Chip Android 16: no se pudo comprobar en este móvil.";
        }
    }
    /** Nombre del paciente de la cuenta LibreLinkUp logueada. */
    public static String patientName(Context c) {
        String n = c.getSharedPreferences("state", Context.MODE_PRIVATE)
                    .getString("patientName", "");
        return n == null ? "" : n.trim();
    }
    public static void cancel(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(ID);
    }
    public static boolean hasPermission(Context c) {
        return Build.VERSION.SDK_INT < 33 ||
            c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
    /** Diagnóstico breve para la app: permiso, canal e importancia. */
    public static String diagnostic(Context c) {
        StringBuilder s = new StringBuilder();
        s.append("Permiso de notificaciones: ").append(hasPermission(c) ? "sí" : "NO (actívalo)").append("\n");
        s.append("Indicador activado en la app: ").append(enabled(c) ? "sí" : "no").append("\n");
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = nm.getNotificationChannel(CHANNEL);
            if (ch == null) s.append("Canal: aún no creado (se crea al actualizar).");
            else {
                String imp = ch.getImportance() >= NotificationManager.IMPORTANCE_DEFAULT ? "normal (icono visible)"
                        : ch.getImportance() == NotificationManager.IMPORTANCE_LOW ? "BAJA (puede ocultar el icono: súbela en Ajustes)"
                        : "mínima/oculta (revisa Ajustes)";
                s.append("Canal: ").append(imp)
                 .append("\nBloqueo: ").append(ch.getLockscreenVisibility() == Notification.VISIBILITY_PUBLIC ? "visible" : "oculto por ajuste del móvil");
            }
            s.append("\nNotificaciones activas de la app: ").append(nm.areNotificationsEnabled() ? "sí" : "NO");
            if (isMinimized(c)) s.append("\n⚠ Android está minimizando la notificación: súbela a importancia normal en Ajustes.");
        }
        s.append("\n").append(chipDiagnostic(c));
        return s.toString();
    }

    private static NotificationManager ensureChannel(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return null;
        if (Build.VERSION.SDK_INT >= 26) {
            for (String old : new String[]{"glucosa", "glucosa_v3"})
                try { nm.deleteNotificationChannel(old); } catch (Exception ignored) {}
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                    "Glucosa en bloqueo y barra de estado",
                    NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("Tu nivel de glucosa siempre visible, con color por rango y sin sonido. Las alarmas son las de tu app Libre.");
            ch.setSound(null, null);
            ch.enableVibration(false);
            ch.setShowBadge(false);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(ch);
        }
        return nm;
    }

    /** Publica/actualiza la notificación si hay sesión, permiso y está activada. */
    public static void update(Context c) {
        if (!enabled(c) || !new SecureStore(c).hasCredentials() || !hasPermission(c)) return;
        SharedPreferences p = c.getSharedPreferences("state", Context.MODE_PRIVATE);
        int v = p.getInt("lastValue", 0), trend = p.getInt("lastTrend", 3), delta = p.getInt("lastDelta", 0);
        long t = p.getLong("lastTime", 0);
        NotificationManager nm = ensureChannel(c);
        if (nm == null) return;
        try { nm.notify(ID, build(c, v, trend, delta, t, null, true)); } catch (Exception ignored) {}
    }

    /** Botón «Probar colores»: tres notificaciones de prueba verde/amarilla/roja. */
    public static void testColors(Context c) {
        if (!hasPermission(c)) return;
        NotificationManager nm = ensureChannel(c);
        if (nm == null) return;
        long now = System.currentTimeMillis();
        int green = (RangeColors.low(c) + RangeColors.high(c)) / 2;
        int yellow = RangeColors.high(c) + 30;
        int red = Math.max(40, RangeColors.redLow(c) - 9);
        try {
            nm.notify(101, build(c, green, 3, 2, now, "PRUEBA VERDE · en rango", false));
            nm.notify(102, build(c, yellow, 4, 12, now, "PRUEBA AMARILLA · fuera de rango", false));
            nm.notify(103, build(c, red, 1, -35, now, "PRUEBA ROJA · muy baja", false));
        } catch (Exception ignored) {}
    }

    private static Notification build(Context c, int v, int trend, int delta, long t,
                                      String testLabel, boolean ongoing) {
        boolean isTest = testLabel != null;
        int level = RangeColors.level(c, v, trend, delta, !isTest);
        Theme.Palette th = Theme.of(c);
        int color = RangeColors.colorForLevel(c, level);
        String hora = t > 0 ? new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(t)) : "--:--";
        long min = t > 0 ? (System.currentTimeMillis() - t) / 60000 : 0;
        int p15 = isTest ? 0 : Predictor.predict15(c);
        String warn = isTest ? "" : Predictor.warning(c, v);
        // Solo lo útil, sin texto repetitivo: predicción, IOB/COB y hora.
        String iobCob = isTest ? "" : HealthLog.iobCobText(c);
        String detail = (testLabel != null ? testLabel
                : (p15 > 0 ? "en 15 min ≈ " + p15 : RangeColors.label(c, v, trend, delta))
                + (iobCob.isEmpty() ? "" : " · " + iobCob)
                + (warn.isEmpty() ? "" : " · ⚠ " + warn)
                + " · " + hora + (min > 15 ? " (hace " + min + " min)" : ""));
        String title = v > 0 ? RangeColors.dot(c, v, trend, delta) + " " + v + " "
                + LibreApi.arrow(trend) + " mg/dL · " + RangeColors.label(c, v, trend, delta)
                : "Mi Diabetes";

        RemoteViews small = new RemoteViews(c.getPackageName(), R.layout.notif_glucose);
        small.setInt(R.id.notif_root, "setBackgroundColor", th.surface);
        small.setTextViewText(R.id.notif_value, v > 0 ? v + " " + LibreApi.arrow(trend) : "--");
        small.setTextColor(R.id.notif_value, color);
        small.setTextViewText(R.id.notif_detail, "mg/dL · " + detail);
        small.setTextColor(R.id.notif_detail, th.muted);
        RemoteViews big = new RemoteViews(c.getPackageName(), R.layout.notif_glucose_big);
        big.setInt(R.id.notif_root_big, "setBackgroundColor", th.surface);
        big.setTextViewText(R.id.notif_value_big, v > 0 ? v + " " + LibreApi.arrow(trend) + " mg/dL" : "-- mg/dL");
        big.setTextColor(R.id.notif_value_big, color);
        big.setTextViewText(R.id.notif_detail_big, detail);
        big.setTextColor(R.id.notif_detail_big, th.muted);

        PendingIntent openPi = PendingIntent.getActivity(c, 21,
                new Intent(c, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent refreshPi = PendingIntent.getBroadcast(c, 23,
                new Intent(c, RefreshReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        // Chip Android 16 (Live Updates): Android solo promueve notificaciones
        // de plantilla estándar, SIN RemoteViews personalizadas. Si el usuario activa
        // el chip y el móvil es Android 16+, se usa esta variante; el color por
        // rango queda en el acento y la carátula. En el resto, vista de color.
        boolean chip = ongoing && chipEnabled(c) && Build.VERSION.SDK_INT >= 36;
        if (chip) {
            NotificationCompat.Builder cb = new NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(IconCompat.createWithBitmap(GlucoseArt.statusIcon(v)))
                .setLargeIcon(GlucoseArt.cover(c, v, trend, delta, 512))
                .setContentTitle(title)
                .setContentText(detail)
                .setColor(color)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setSilent(true).setOnlyAlertOnce(true).setOngoing(true)
                .setShowWhen(t > 0).setWhen(t > 0 ? t : System.currentTimeMillis())
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(openPi)
                .addAction(android.R.drawable.ic_menu_rotate, "Actualizar", refreshPi);
            Notification n = cb.build();
            // Extras de promoción (API 36.1) por clave, compilable con SDK 34
            n.extras.putBoolean("android.requestPromotedOngoing", true);
            if (v > 0) n.extras.putString("android.shortCriticalText",
                    v + LibreApi.arrow(trend));
            return n;
        }
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(IconCompat.createWithBitmap(GlucoseArt.statusIcon(v)))
            .setLargeIcon(GlucoseArt.cover(c, v, trend, delta, 512))
            .setContentTitle(title)
            .setContentText(detail)
            .setSubText(testLabel != null ? "Prueba de colores"
                    : (patientName(c).isEmpty() ? "Mi Diabetes" : patientName(c)))
            .setColor(color)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setShowWhen(t > 0)
            .setWhen(t > 0 ? t : System.currentTimeMillis())
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setBadgeIconType(NotificationCompat.BADGE_ICON_NONE)
            .setContentIntent(openPi)
            .setCustomContentView(small)
            .addAction(android.R.drawable.ic_menu_rotate, "Actualizar", refreshPi)
            .addAction(android.R.drawable.ic_menu_add, "+15 g",
                    QuickLogReceiver.pi(c, 51, "carbs", 15, "rápido"))
            .addAction(android.R.drawable.ic_menu_add, "+30 g",
                    QuickLogReceiver.pi(c, 52, "carbs", 30, "rápido"))
            .setStyle(new NotificationCompat.DecoratedCustomViewStyle());
        if (!compactDesign(c)) b.setCustomBigContentView(big);
        return b.build();
    }
}
