package com.midiabetes.app;
import android.appwidget.*;
import android.content.*;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;
import java.util.*;

/** Widget «Bolos rápidos» compacto v2.6 (propuesta con VB de el usuario):
 *  Rápida 2·4·6·8·12·16 e hidratos 15·30·45·60·75·90 (editables en
 *  Ajustes), selector −/+ (1 en 1 unidades, 5 en 5 gramos) y botón
 *  Registrar. Abajo, basal/ejercicio/contexto de un toque. En huecos
 *  bajos se ocultan etiquetas y fila inferior para no recortar. */
public class QuickLogWidget extends AppWidgetProvider {
    private static final int[] RIDS = {
        R.id.quick_r0, R.id.quick_r1, R.id.quick_r2,
        R.id.quick_r3, R.id.quick_r4, R.id.quick_r5 };
    private static final int[] CIDS = {
        R.id.quick_c0, R.id.quick_c1, R.id.quick_c2,
        R.id.quick_c3, R.id.quick_c4, R.id.quick_c5 };

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids){
        Scheduler.schedule(c); updateAll(c);
    }
    @Override public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m,
            int id, Bundle opts){ updateAll(c); }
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
        float[] ra = QuickConfig.rapidAmounts(c);
        float[] ca = QuickConfig.carbAmounts(c);
        float selU = QuickConfig.selRapid(c), selG = QuickConfig.selCarbs(c);
        Theme.Palette th = Theme.of(c);
        int btnBg = th.light ? R.drawable.widget_btn_bg_light
                             : R.drawable.widget_btn_bg;
        int selBg = th.light ? R.drawable.widget_btn_sel_teal_light
                             : R.drawable.widget_btn_sel_teal;
        int pillBg = th.light ? R.drawable.widget_pill_bg_light
                              : R.drawable.widget_pill_bg;
        for (int id : ids) {
            Bundle o = m.getAppWidgetOptions(id);
            int hDp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 250);
            RemoteViews rv = new RemoteViews(c.getPackageName(),
                    R.layout.widget_quick);
            rv.setInt(R.id.quick_root, "setBackgroundResource",
                    th.light ? R.drawable.widget_bg_light : R.drawable.widget_bg);
            rv.setTextColor(R.id.quick_title, th.ink);
            rv.setTextColor(R.id.quick_saved, th.muted);
            rv.setTextColor(R.id.quick_label_rapid, th.ink);
            rv.setTextColor(R.id.quick_label_carbs, th.ink);
            rv.setTextViewText(R.id.quick_value,
                    v > 0 ? v + " " + LibreApi.arrow(trend) : "");
            rv.setTextColor(R.id.quick_value,
                    v > 0 ? RangeColors.color(c, v, trend, delta)
                          : th.neutral);
            rv.setTextViewText(R.id.quick_saved, saved);
            rv.setViewVisibility(R.id.quick_saved,
                    saved.isEmpty() ? View.GONE : View.VISIBLE);
            rv.setTextViewText(R.id.quick_label_rapid,
                    HealthLog.rapidName(c) + " (unidades)");
            for (int i = 0; i < 6; i++) {
                rv.setTextViewText(RIDS[i], QuickConfig.fmt(ra[i]));
                boolean selR = Math.abs(selU - ra[i]) < 0.01;
                rv.setInt(RIDS[i], "setBackgroundResource", selR ? selBg : btnBg);
                rv.setTextColor(RIDS[i], selR ? th.onAccent : th.ink);
                rv.setOnClickPendingIntent(RIDS[i], QuickLogReceiver.piAction(
                        c, 300 + i, "select", "rapid", ra[i]));
                rv.setTextViewText(CIDS[i], QuickConfig.fmt(ca[i]));
                boolean selC = Math.abs(selG - ca[i]) < 0.01;
                rv.setInt(CIDS[i], "setBackgroundResource", selC ? selBg : btnBg);
                rv.setTextColor(CIDS[i], selC ? th.onAccent : th.ink);
                rv.setOnClickPendingIntent(CIDS[i], QuickLogReceiver.piAction(
                        c, 310 + i, "select", "carbs", ca[i]));
            }
            for (int sid : new int[]{R.id.quick_r_minus, R.id.quick_r_plus,
                    R.id.quick_c_minus, R.id.quick_c_plus,
                    R.id.quick_basal, R.id.quick_exercise, R.id.quick_context}) {
                rv.setInt(sid, "setBackgroundResource", btnBg);
                rv.setTextColor(sid, th.ink);
            }
            for (int aid : new int[]{R.id.quick_r_amount, R.id.quick_c_amount}) {
                rv.setInt(aid, "setBackgroundResource", pillBg);
                rv.setTextColor(aid, th.ink);
            }
            rv.setInt(R.id.quick_register, "setBackgroundResource",
                    th.light ? R.drawable.widget_btn_register_light
                             : R.drawable.widget_btn_register);
            rv.setTextColor(R.id.quick_register, th.onAccent);
            rv.setTextViewText(R.id.quick_r_amount,
                    QuickConfig.fmt(selU) + " u");
            rv.setTextViewText(R.id.quick_c_amount,
                    QuickConfig.fmt(selG) + " g");
            rv.setOnClickPendingIntent(R.id.quick_r_minus,
                    QuickLogReceiver.piAction(c, 320, "step", "rapid", -1));
            rv.setOnClickPendingIntent(R.id.quick_r_plus,
                    QuickLogReceiver.piAction(c, 321, "step", "rapid", 1));
            rv.setOnClickPendingIntent(R.id.quick_c_minus,
                    QuickLogReceiver.piAction(c, 322, "step", "carbs", -5));
            rv.setOnClickPendingIntent(R.id.quick_c_plus,
                    QuickLogReceiver.piAction(c, 323, "step", "carbs", 5));
            rv.setTextViewText(R.id.quick_register, "Registrar"
                    + (selU > 0 ? " " + QuickConfig.fmt(selU) + " u" : "")
                    + (selU > 0 && selG > 0 ? " +" : "")
                    + (selG > 0 ? " " + QuickConfig.fmt(selG) + " g" : ""));
            rv.setOnClickPendingIntent(R.id.quick_register,
                    QuickLogReceiver.piAction(c, 324, "register", "", 0));
            rv.setTextViewText(R.id.quick_basal, HealthLog.basalName(c)
                    + " " + QuickConfig.fmt(HealthLog.basalDose(c)) + " u");
            rv.setOnClickPendingIntent(R.id.quick_basal, QuickLogReceiver.pi(
                    c, 325, "basal", HealthLog.basalDose(c), ""));
            rv.setOnClickPendingIntent(R.id.quick_exercise, QuickLogReceiver.pi(
                    c, 326, "exercise", 0, ""));
            rv.setOnClickPendingIntent(R.id.quick_context, QuickLogReceiver.pi(
                    c, 327, "context", 0, "Alcohol"));
            int labels = hDp < 230 ? View.GONE : View.VISIBLE;
            rv.setViewVisibility(R.id.quick_label_rapid, labels);
            rv.setViewVisibility(R.id.quick_label_carbs, labels);
            rv.setViewVisibility(R.id.quick_bottom,
                    hDp < 270 ? View.GONE : View.VISIBLE);
            rv.setOnClickPendingIntent(R.id.quick_title,
                    GlucoseWidget.openPi(c, 210, 1));
            m.updateAppWidget(id, rv);
        }
    }
}
