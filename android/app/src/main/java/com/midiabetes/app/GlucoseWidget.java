package com.midiabetes.app;
import android.app.*; import android.appwidget.*; import android.content.*;
import android.os.Bundle; import android.util.TypedValue; import android.widget.RemoteViews;
import java.util.*;

/** Widget principal v2.6 (propuesta con VB de el usuario): glucosa grande con
 *  flecha/delta, gráfica 3 h con banda 70-180, fila % en rango/media/
 *  rápida activa y botón «Chat comida · foto o texto» que abre directo el
 *  chat. Toque en la gráfica abre la app. Layout por tamaño para que el
 *  número nunca se recorte: bajo (4x1) compacto con chat mini, medio sin
 *  gráfica, alto completo con gráfica. */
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
    static PendingIntent openPi(Context c, int code){ return openPi(c, code, 0); }
    static PendingIntent openPi(Context c, int code, int tab){
        Intent i = new Intent(c, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        i.putExtra("openTab", tab);
        if (tab == 1) i.putExtra("focusChat", true);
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
    static String trendWord(int trend){
        switch (trend) {
            case 1: return "bajando rápido";
            case 2: return "bajando";
            case 4: return "subiendo";
            case 5: return "subiendo rápido";
            default: return "estable";
        }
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
        Theme.Palette th = Theme.of(c);
        int zone = stale ? th.neutral : RangeColors.color(c, v, trend, delta);
        String age = v <= 0 ? "sin lectura · toca ⟳" : ageText(t)
                + (stale ? "  ⚠ antigua" : "");
        String state = v <= 0 ? "SIN LECTURA"
                : RangeColors.label(c, v, trend, delta).toUpperCase(Locale.getDefault());
        String pred = v > 0
                ? LibreApi.arrow(trend) + " " + trendWord(trend) + " · "
                  + (delta > 0 ? "+" + delta : "" + delta) + " en 15 min"
                : "";
        Predictor.Stats st = Predictor.stats(c);
        double iob = HealthLog.iob(c);
        for (int id : ids) {
            Bundle o = m.getAppWidgetOptions(id);
            int hDp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 180);
            int wDp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250);
            boolean compact = hDp < 105;
            boolean full = !compact && hDp >= 190;
            RemoteViews rv = new RemoteViews(c.getPackageName(),
                    compact ? R.layout.widget_glucose_compact
                    : full ? R.layout.widget_glucose
                           : R.layout.widget_glucose_medium);
            // Tema claro/oscuro: fondo, textos y botón según la paleta
            rv.setInt(R.id.widget_root, "setBackgroundResource",
                    th.light ? R.drawable.widget_bg_light : R.drawable.widget_bg);
            rv.setTextColor(R.id.widget_age, th.muted);
            rv.setTextColor(R.id.widget_refresh, th.muted);
            rv.setInt(R.id.widget_chat, "setBackgroundResource",
                    th.light ? R.drawable.widget_btn_chat_light
                             : R.drawable.widget_btn_chat);
            rv.setTextColor(R.id.widget_chat, th.onAccent);
            rv.setTextViewText(R.id.widget_value, v > 0 ? "" + v : "--");
            rv.setTextColor(R.id.widget_value, zone);
            float size = compact ? Math.min(44f, Math.max(30f, hDp * 0.55f))
                                 : (wDp >= 220 ? 56f : 42f);
            rv.setTextViewTextSize(R.id.widget_value, TypedValue.COMPLEX_UNIT_SP, size);
            rv.setTextViewText(R.id.widget_age, age);
            rv.setTextViewText(R.id.widget_pred, pred);
            rv.setTextColor(R.id.widget_pred, zone);
            rv.setOnClickPendingIntent(R.id.widget_root, openPi(c, 12, 0));
            rv.setOnClickPendingIntent(R.id.widget_refresh, refreshPi(c, 11));
            rv.setOnClickPendingIntent(R.id.widget_chat, openPi(c, 15, 1));
            if (!compact) {
                rv.setTextColor(R.id.widget_unit, th.muted);
                int pill = th.light ? R.drawable.widget_pill_bg_light
                                    : R.drawable.widget_pill_bg;
                for (int pid : new int[]{R.id.widget_pill_tir,
                        R.id.widget_pill_mean, R.id.widget_pill_iob})
                    rv.setInt(pid, "setBackgroundResource", pill);
                for (int sid : new int[]{R.id.widget_stat_tir,
                        R.id.widget_stat_mean, R.id.widget_stat_iob})
                    rv.setTextColor(sid, th.ink);
                for (int lid : new int[]{R.id.widget_stat_tir_label,
                        R.id.widget_stat_mean_label, R.id.widget_stat_iob_label})
                    rv.setTextColor(lid, th.muted);
                rv.setTextViewText(R.id.widget_state, state);
                rv.setTextColor(R.id.widget_state, zone);
                rv.setTextViewText(R.id.widget_stat_tir,
                        st.tir24 >= 0 ? st.tir24 + "%" : "--%");
                rv.setTextViewText(R.id.widget_stat_mean,
                        st.mean24 >= 0 ? "" + st.mean24 : "--");
                rv.setTextViewText(R.id.widget_stat_iob,
                        String.format(Locale.getDefault(), "%.1f u", iob));
            }
            if (full) {
                rv.setImageViewBitmap(R.id.widget_chart,
                        GlucoseArt.chartBitmapHours(c, 1000, 420, 3));
                rv.setOnClickPendingIntent(R.id.widget_chart, openPi(c, 16, 0));
            }
            m.updateAppWidget(id, rv);
        }
    }
}
