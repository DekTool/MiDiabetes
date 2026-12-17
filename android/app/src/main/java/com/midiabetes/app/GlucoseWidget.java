package com.midiabetes.app;
import android.app.*; import android.appwidget.*; import android.content.*;
import android.os.Bundle; import android.util.TypedValue; import android.widget.RemoteViews;
import java.util.*;

/** Widget de valor estilo Dulce (v1.6): fondo oscuro verdoso, valor grande
 *  de color de zona (no fondo rojo entero), antigüedad, predicción y fila
 *  de estadísticas. Layout según tamaño: bajo/ancho (4×1) usa el compacto
 *  horizontal para que el número no se recorte; 2×2 y 4×2 el completo. */
public class GlucoseWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids){
        Scheduler.schedule(c); updateAll(c);
        c.sendBroadcast(new Intent(c, RefreshReceiver.class));
    }
    @Override public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m,
            int id, Bundle opts){ updateAll(c); }
    @Override public void onEnabled(Context c){ Scheduler.schedule(c); }
    static PendingIntent refreshPi(Context c, int code){
        return PendingIntent.getBroadcast(c, code, new Intent(c, RefreshReceiver.class),
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    static PendingIntent openPi(Context c, int code){
        Intent i = new Intent(c, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, code, i,
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    static String ageText(long t){
        if (t <= 0) return "sin lectura";
        long min = (System.currentTimeMillis() - t) / 60000;
        if (min <= 1) return "ahora";
        if (min < 60) return "hace " + min + " min";
        return "hace " + (min / 60) + " h " + (min % 60) + " min";
    }
    public static void updateAll(Context c){
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, GlucoseWidget.class));
        if (ids.length == 0) return;
        SharedPreferences p = c.getSharedPreferences("state", Context.MODE_PRIVATE);
        int v = p.getInt("lastValue",0), trend = p.getInt("lastTrend",3),
            delta = p.getInt("lastDelta",0);
        long t = p.getLong("lastTime",0);
        long min = t > 0 ? (System.currentTimeMillis()-t)/60000 : -1;
        boolean stale = v > 0 && min > 15;
        int zone = stale ? 0xFF94A3B8 : RangeColors.color(c, v, trend, delta);
        String value = v > 0 ? v + " " + LibreApi.arrow(trend) : "-- →";
        String age = v <= 0 ? "sin lectura · toca ⟳" : ageText(t)
                + (stale ? "  ⚠ antigua" : "");
        int p15 = Predictor.predict15(c);
        String warn = Predictor.warning(c, v);
        String iobCob = HealthLog.iobCobText(c);
        String pred = v > 0 && p15 > 0
                ? "en 15 min ≈ " + p15 + (warn.isEmpty() ? "" : " · " + warn)
                  + (iobCob.isEmpty() ? "" : " · " + iobCob) : iobCob;
        Predictor.Stats st = Predictor.stats(c);
        for (int id : ids) {
            Bundle o = m.getAppWidgetOptions(id);
            int hDp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110);
            int wDp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 110);
            boolean compact = hDp < 105;
            RemoteViews rv = new RemoteViews(c.getPackageName(),
                    compact ? R.layout.widget_glucose_compact : R.layout.widget_glucose);
            rv.setTextViewText(R.id.widget_value, value);
            rv.setTextColor(R.id.widget_value, zone);
            // Tamaño del número según el hueco real: nunca recortado
            float size = compact ? Math.min(44f, Math.max(30f, hDp * 0.55f))
                                 : (wDp >= 220 ? 56f : 46f);
            rv.setTextViewTextSize(R.id.widget_value, TypedValue.COMPLEX_UNIT_SP, size);
            rv.setTextViewText(R.id.widget_age, age);
            rv.setTextViewText(R.id.widget_pred, pred);
            if (!compact) {
                rv.setTextViewText(R.id.widget_stat_tir,
                        st.tir24 >= 0 ? st.tir24 + "%" : "--%");
                rv.setTextViewText(R.id.widget_stat_delta,
                        v > 0 ? (delta > 0 ? "+" + delta : "" + delta) : "--");
                rv.setTextViewText(R.id.widget_stat_mean,
                        st.mean24 >= 0 ? "" + st.mean24 : "--");
            }
            rv.setOnClickPendingIntent(R.id.widget_root, openPi(c, 12));
            rv.setOnClickPendingIntent(R.id.widget_refresh, refreshPi(c, 11));
            if (!compact) {
                rv.setOnClickPendingIntent(R.id.widget_q_carbs,
                        QuickLogReceiver.pi(c, 61, "carbs", 15, "widget"));
                rv.setOnClickPendingIntent(R.id.widget_q_rapid,
                        QuickLogReceiver.pi(c, 62, "rapid", 2, "widget"));
                rv.setOnClickPendingIntent(R.id.widget_q_exercise,
                        QuickLogReceiver.pi(c, 63, "exercise", 0, "widget"));
            }
            m.updateAppWidget(id, rv);
        }
    }
}
