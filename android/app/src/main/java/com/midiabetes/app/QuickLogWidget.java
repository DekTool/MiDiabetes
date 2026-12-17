package com.midiabetes.app;
import android.app.*;
import android.appwidget.*;
import android.content.*;
import android.view.View;
import android.widget.RemoteViews;
import java.text.SimpleDateFormat;
import java.util.*;

/** Widget «Registro rápido» (v2.0): basal, rápida, hidratos,
 *  ejercicio y contexto de un toque, sin abrir la app. Botones y
 *  cantidades configurables en Ajustes (QuickConfig). */
public class QuickLogWidget extends AppWidgetProvider {
    private static final int[] IDS = {
        R.id.quick_q0, R.id.quick_q1, R.id.quick_q2,
        R.id.quick_q3, R.id.quick_q4, R.id.quick_q5,
        R.id.quick_q6, R.id.quick_q7, R.id.quick_q8 };

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids){
        Scheduler.schedule(c); updateAll(c);
    }
    @Override public void onEnabled(Context c){ Scheduler.schedule(c); }

    public static void updateAll(Context c){
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, QuickLogWidget.class));
        if (ids.length == 0) return;
        SharedPreferences p = c.getSharedPreferences("state", Context.MODE_PRIVATE);
        int v = p.getInt("lastValue", 0), trend = p.getInt("lastTrend", 3),
            delta = p.getInt("lastDelta", 0);
        String saved = p.getString("quickSavedMsg", "");
        long savedT = p.getLong("quickSavedT", 0);
        if (savedT > 0 && System.currentTimeMillis() - savedT > 10 * 60000L)
            saved = "";
        List<String[]> buttons = QuickConfig.buttons(c);
        for (int id : ids) {
            RemoteViews rv = new RemoteViews(c.getPackageName(),
                    R.layout.widget_quick);
            rv.setTextViewText(R.id.quick_value,
                    v > 0 ? v + " " + LibreApi.arrow(trend) : "");
            rv.setTextColor(R.id.quick_value,
                    v > 0 ? RangeColors.color(c, v, trend, delta)
                          : RangeColors.NEUTRAL);
            rv.setTextViewText(R.id.quick_saved, saved);
            rv.setViewVisibility(R.id.quick_saved,
                    saved.isEmpty() ? View.GONE : View.VISIBLE);
            for (int i = 0; i < IDS.length; i++) {
                if (i < buttons.size()) {
                    String[] b = buttons.get(i);
                    rv.setViewVisibility(IDS[i], View.VISIBLE);
                    rv.setTextViewText(IDS[i], b[3]);
                    rv.setOnClickPendingIntent(IDS[i], QuickLogReceiver.pi(
                            c, 200 + i, b[0],
                            Double.parseDouble(b[1]), b[2]));
                } else {
                    rv.setViewVisibility(IDS[i], View.INVISIBLE);
                }
            }
            rv.setOnClickPendingIntent(R.id.quick_title,
                    GlucoseWidget.openPi(c, 210));
            m.updateAppWidget(id, rv);
        }
    }
}
