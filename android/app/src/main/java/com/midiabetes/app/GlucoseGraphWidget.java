package com.midiabetes.app;
import android.appwidget.*; import android.content.*; import android.os.Bundle;
import android.widget.RemoteViews;

/** Widget de gráfico (v1.6): fondo del tema claro/oscuro, línea de color
 *  de zona sobre la banda, horas en el eje, valor abajo a la izquierda y
 *  antigüedad abajo a la derecha. */
public class GlucoseGraphWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids){
        Scheduler.schedule(c); updateAll(c);
        c.sendBroadcast(new Intent(c, RefreshReceiver.class));
    }
    @Override public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m,
            int id, Bundle opts){ updateAll(c); }
    @Override public void onEnabled(Context c){ Scheduler.schedule(c); }
    public static void updateAll(Context c){
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, GlucoseGraphWidget.class));
        if (ids.length == 0) return;
        SharedPreferences p = c.getSharedPreferences("state", Context.MODE_PRIVATE);
        int v = p.getInt("lastValue",0), trend = p.getInt("lastTrend",3),
            delta = p.getInt("lastDelta",0);
        long t = p.getLong("lastTime",0);
        long min = t > 0 ? (System.currentTimeMillis()-t)/60000 : -1;
        boolean stale = v > 0 && min > 15;
        Theme.Palette th = Theme.of(c);
        int zone = stale ? th.neutral : RangeColors.color(c, v, trend, delta);
        String value = v > 0 ? v + " " + LibreApi.arrow(trend) : "-- →";
        String age = v <= 0 ? "sin lectura" : GlucoseWidget.ageText(t)
                + (stale ? "  ⚠ antigua" : "");
        for (int id : ids) {
            RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_graph);
            rv.setInt(R.id.widget_graph_root, "setBackgroundResource",
                    th.light ? R.drawable.widget_bg_light : R.drawable.widget_bg);
            rv.setTextColor(R.id.widget_graph_time, th.muted);
            rv.setTextColor(R.id.widget_graph_refresh, th.muted);
            rv.setTextViewText(R.id.widget_graph_value, value);
            rv.setTextColor(R.id.widget_graph_value, zone);
            rv.setTextViewText(R.id.widget_graph_time, age);
            rv.setImageViewBitmap(R.id.widget_graph_img, GlucoseArt.chartBitmap(c, 1000, 460));
            rv.setOnClickPendingIntent(R.id.widget_graph_root, GlucoseWidget.openPi(c, 13));
            rv.setOnClickPendingIntent(R.id.widget_graph_refresh, GlucoseWidget.refreshPi(c, 14));
            m.updateAppWidget(id, rv);
        }
    }
}
