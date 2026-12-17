package com.midiabetes.app;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.*;
import android.widget.*;

/**
 * Burbuja flotante de glucosa (v2.4).
 *
 * Vía elegida: ventana superpuesta (SYSTEM_ALERT_WINDOW), la más fiable
 * en Android 13 para una burbuja siempre visible sobre otras
 * apps. La API de Bubbles de Android está pensada para conversaciones
 * de mensajería y no garantiza una burbuja permanente de glucosa.
 *
 * Muestra glucosa + color de zona + flecha. Se arrastra con el dedo,
 * un toque abre la app con el resumen, pulsación larga la oculta
 * (y se puede volver a mostrar desde Ajustes). Servicio en primer
 * plano con notificación silenciosa mínima: es lo que evita que
 * el fabricante la duerma; sin él Android para el servicio al salir de la app.
 *
 * Batería: no hace polling propio. Se actualiza cuando llega una
 * lectura nueva (escucha los cambios de "state" que ya escribe
 * LibreApi en cada actualización existente) y al tocarla.
 */
public class BubbleService extends Service {
    private static final String PREFS = "bubble";
    private static final int NOTIF_ID = 4242;
    private static final String CHANNEL = "bubble_v24";
    private static BubbleService instance;

    private WindowManager wm;
    private LinearLayout bubble;
    private TextView valueText, subText;
    private WindowManager.LayoutParams params;
    private SharedPreferences.OnSharedPreferenceChangeListener stateListener;

    // ---------- Estado / ajustes ----------
    private static SharedPreferences prefs(Context c){
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
    public static boolean enabled(Context c){ return prefs(c).getBoolean("enabled", false); }
    public static void setEnabled(Context c, boolean on){
        prefs(c).edit().putBoolean("enabled", on).apply();
    }
    public static boolean hasOverlayPermission(Context c){
        return Settings.canDrawOverlays(c);
    }
    public static boolean isRunning(){ return instance != null; }
    /** Diagnóstico claro para Ajustes. */
    public static String diagnostic(Context c){
        StringBuilder b = new StringBuilder();
        b.append("Permiso «Mostrar sobre otras apps»: ")
         .append(hasOverlayPermission(c) ? "concedido ✓" : "SIN conceder ✗");
        b.append("\nBurbuja activada en ajustes: ").append(enabled(c) ? "sí" : "no");
        b.append("\nServicio de la burbuja: ").append(isRunning() ? "en marcha ✓" : "parado");
        SharedPreferences st = c.getSharedPreferences("state", Context.MODE_PRIVATE);
        int v = st.getInt("lastValue", 0);
        long t = st.getLong("lastTime", 0);
        if (v > 0) b.append("\nÚltima lectura: ").append(v).append(" mg/dL")
                .append(t > 0 ? " (hace " + Math.max(0,
                        (System.currentTimeMillis() - t) / 60000) + " min)" : "");
        else b.append("\nÚltima lectura: aún ninguna");
        String err = prefs(c).getString("lastError", "");
        if (!err.isEmpty()) b.append("\nÚltimo problema: ").append(err);
        return b.toString();
    }
    /** Intent al ajuste del sistema para dar el permiso (Android 13). */
    public static Intent overlaySettingsIntent(Context c){
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:" + c.getPackageName()));
        return i;
    }
    /** Arranca si está activada y hay permiso. Llamar con la app en primer plano. */
    public static void startIfEnabled(Context c){
        if (!enabled(c)) return;
        if (!hasOverlayPermission(c)) {
            prefs(c).edit().putString("lastError",
                    "falta el permiso de mostrar sobre otras apps").apply();
            return;
        }
        try {
            Intent i = new Intent(c, BubbleService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception e) {
            prefs(c).edit().putString("lastError",
                    "Android no dejó arrancar la burbuja: " + e.getMessage()).apply();
        }
    }
    public static void stop(Context c){
        setEnabled(c, false);
        try { c.stopService(new Intent(c, BubbleService.class)); }
        catch (Exception ignored) {}
    }
    /** Refresca el valor si la burbuja está en pantalla (sin polling). */
    public static void refresh(){
        BubbleService s = instance;
        if (s != null) s.handler.post(s::updateValue);
    }

    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override public IBinder onBind(Intent i){ return null; }

    @Override public void onCreate(){
        super.onCreate();
        instance = this;
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(NOTIF_ID, buildNotification(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else
            startForeground(NOTIF_ID, buildNotification());
        if (!hasOverlayPermission(this)) {
            prefs(this).edit().putString("lastError",
                    "sin permiso de mostrar sobre otras apps").apply();
            stopSelf();
            return;
        }
        createBubble();
        // Actualización con las lecturas existentes: LibreApi escribe
        // lastValue/lastTrend en "state" en cada refresco ya programado.
        stateListener = (sp, key) -> {
            if ("lastValue".equals(key) || "lastTrend".equals(key)
                    || "lastDelta".equals(key) || "lastTime".equals(key))
                handler.post(this::updateValue);
        };
        getSharedPreferences("state", MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(stateListener);
        updateValue();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId){
        if (intent != null && "stop".equals(intent.getAction())) {
            stop(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        updateValue();
        return START_STICKY;
    }

    @Override public void onDestroy(){
        if (stateListener != null)
            getSharedPreferences("state", MODE_PRIVATE)
                    .unregisterOnSharedPreferenceChangeListener(stateListener);
        removeBubble();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private Notification buildNotification(){
        NotificationManager nm = (NotificationManager)
                getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                    "Burbuja de glucosa", NotificationManager.IMPORTANCE_MIN);
            ch.setDescription("Mantiene visible la burbuja flotante de glucosa");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 91, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stopI = new Intent(this, BubbleService.class).setAction("stop");
        PendingIntent stopPi = PendingIntent.getService(this, 92, stopI,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return b.setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("Burbuja de glucosa activa")
                .setContentText("Toca la burbuja para abrir Mi Diabetes")
                .setContentIntent(openPi)
                .setOngoing(true)
                .setShowWhen(false)
                .addAction(new Notification.Action.Builder(null, "Ocultar burbuja", stopPi).build())
                .build();
    }

    private int dp(int v){
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void createBubble(){
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        bubble = new LinearLayout(this);
        bubble.setOrientation(LinearLayout.VERTICAL);
        bubble.setGravity(Gravity.CENTER);
        bubble.setPadding(dp(10), dp(6), dp(10), dp(6));
        valueText = new TextView(this);
        valueText.setText("-- →");
        valueText.setTextSize(24);
        valueText.setTypeface(null, Typeface.BOLD);
        valueText.setTextColor(Color.WHITE);
        valueText.setGravity(Gravity.CENTER);
        subText = new TextView(this);
        subText.setText("mg/dL");
        subText.setTextSize(11);
        subText.setTextColor(0xE6FFFFFF);
        subText.setGravity(Gravity.CENTER);
        bubble.addView(valueText);
        bubble.addView(subText);

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        SharedPreferences p = prefs(this);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        params.x = Math.max(0, Math.min(p.getInt("x", dm.widthPixels - dp(120)),
                dm.widthPixels - dp(90)));
        params.y = Math.max(0, Math.min(p.getInt("y", dp(160)),
                dm.heightPixels - dp(90)));

        bubble.setOnTouchListener(new View.OnTouchListener(){
            private int startX, startY;
            private float touchX, touchY;
            private long downAt;
            private boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e){
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = params.x; startY = params.y;
                        touchX = e.getRawX(); touchY = e.getRawY();
                        downAt = System.currentTimeMillis(); moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (e.getRawX() - touchX);
                        int dy = (int) (e.getRawY() - touchY);
                        if (Math.abs(dx) + Math.abs(dy) > dp(10)) moved = true;
                        if (moved) {
                            params.x = startX + dx;
                            params.y = Math.max(0, startY + dy);
                            try { wm.updateViewLayout(bubble, params); }
                            catch (Exception ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        long held = System.currentTimeMillis() - downAt;
                        if (moved) {
                            prefs(BubbleService.this).edit()
                                    .putInt("x", params.x).putInt("y", params.y).apply();
                        } else if (held >= 600) {
                            // Pulsación larga: ocultar/cerrar la burbuja
                            Toast.makeText(BubbleService.this,
                                    "Burbuja oculta. Vuelve a activarla en Ajustes → Burbuja flotante.",
                                    Toast.LENGTH_LONG).show();
                            stop(BubbleService.this);
                            stopSelf();
                        } else {
                            // Toque: abrir la app (resumen en Inicio)
                            Intent open = new Intent(BubbleService.this, MainActivity.class);
                            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                            startActivity(open);
                        }
                        return true;
                }
                return false;
            }
        });
        try {
            wm.addView(bubble, params);
            prefs(this).edit().putString("lastError", "").apply();
        } catch (Exception e) {
            prefs(this).edit().putString("lastError",
                    "no se pudo mostrar la burbuja: " + e.getMessage()).apply();
            stopSelf();
        }
    }

    private void removeBubble(){
        if (wm != null && bubble != null) {
            try { wm.removeView(bubble); } catch (Exception ignored) {}
        }
        bubble = null;
    }

    /** Pinta glucosa + color de zona + flecha desde la última lectura. */
    private void updateValue(){
        if (bubble == null || valueText == null) return;
        SharedPreferences st = getSharedPreferences("state", MODE_PRIVATE);
        int v = st.getInt("lastValue", 0);
        int trend = st.getInt("lastTrend", 3);
        int delta = st.getInt("lastDelta", 0);
        long t = st.getLong("lastTime", 0);
        int level = RangeColors.level(this, v, trend, delta);
        int color = RangeColors.colorForLevel(level);
        boolean stale = t > 0 && System.currentTimeMillis() - t > 20 * 60000L;
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(28));
        // Fondo oscuro con borde del color de zona: se lee sobre cualquier app.
        bg.setColor(stale ? 0xE6333A44 : 0xE60B1512);
        bg.setStroke(dp(3), stale ? RangeColors.NEUTRAL : color);
        bubble.setBackground(bg);
        if (v > 0) {
            valueText.setText(v + " " + LibreApi.arrow(trend));
            valueText.setTextColor(stale ? RangeColors.NEUTRAL : color);
            subText.setText(stale
                    ? "hace " + ((System.currentTimeMillis() - t) / 60000) + " min"
                    : RangeColors.label(this, v, trend, delta));
        } else {
            valueText.setText("-- →");
            valueText.setTextColor(RangeColors.NEUTRAL);
            subText.setText("sin lectura");
        }
    }
}
