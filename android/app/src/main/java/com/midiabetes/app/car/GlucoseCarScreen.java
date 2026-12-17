package com.midiabetes.app.car;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.NonNull;
import androidx.car.app.CarContext;
import androidx.car.app.Screen;
import androidx.car.app.model.Action;
import androidx.car.app.model.MessageTemplate;
import androidx.car.app.model.Template;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import com.midiabetes.app.LibreApi;
import com.midiabetes.app.SecureStore;
import com.midiabetes.app.RangeColors;
import com.midiabetes.app.GlucoseMediaService;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Pantalla del coche: glucosa en grande, flecha, delta y hora.
 * Sin interacción compleja (seguridad al conducir): solo un botón de
 * actualizar. Se refresca sola cada 2 minutos mientras está visible.
 * Android Auto limita los refrescos de plantilla; si el host deja de
 * actualizar, tocar «Actualizar» lo fuerza.
 */
public class GlucoseCarScreen extends Screen {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean alive = true;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!alive) return;
            refresh();
            handler.postDelayed(this, 120_000);
        }
    };

    public GlucoseCarScreen(@NonNull CarContext ctx) {
        super(ctx);
        getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override public void onStart(@NonNull LifecycleOwner o) {
                alive = true;
                handler.removeCallbacks(ticker);
                handler.post(ticker);
            }
            @Override public void onStop(@NonNull LifecycleOwner o) {
                alive = false;
                handler.removeCallbacks(ticker);
            }
            @Override public void onDestroy(@NonNull LifecycleOwner o) {
                alive = false;
                handler.removeCallbacks(ticker);
            }
        });
    }

    private void refresh() {
        Context c = getCarContext();
        if (!new SecureStore(c).hasCredentials()) { invalidate(); return; }
        new Thread(() -> {
            try { new LibreApi(c).fetch(); } catch (Exception ignored) {}
            GlucoseMediaService.update(c);
            handler.post(() -> { if (alive) invalidate(); });
        }).start();
    }

    @NonNull @Override public Template onGetTemplate() {
        Context c = getCarContext();
        SharedPreferences p = c.getSharedPreferences("state", Context.MODE_PRIVATE);
        int v = p.getInt("lastValue", 0), trend = p.getInt("lastTrend", 3), delta = p.getInt("lastDelta", 0);
        long t = p.getLong("lastTime", 0);
        String msg;
        if (!new SecureStore(c).hasCredentials()) {
            msg = "Conecta primero tu cuenta LibreLinkUp en la app del móvil.";
        } else if (v > 0) {
            String hora = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(t));
            long min = (System.currentTimeMillis() - t) / 60000;
            String rango = RangeColors.label(c, v, trend, delta);
            msg = RangeColors.dot(c, v, trend, delta) + " " + v + " " + LibreApi.arrow(trend) + " mg/dL · " + rango + "\n"
                + (delta > 0 ? "+" + delta : "" + delta) + " en 15 min · " + hora
                + (com.midiabetes.app.Predictor.predict15(c) > 0
                    ? " · en 15 min ≈ " + com.midiabetes.app.Predictor.predict15(c) : "")
                + (min > 15 ? " (hace " + min + " min)" : "")
                + "\nLibreLink sigue siendo tu app principal y la de las alarmas.";
        } else {
            msg = "Esperando la primera lectura de LibreLinkUp…";
        }
        return new MessageTemplate.Builder(msg)
                .setTitle("Mi Diabetes · glucosa")
                .setHeaderAction(Action.APP_ICON)
                .addAction(new Action.Builder()
                        .setTitle("Actualizar")
                        .setOnClickListener(this::refresh)
                        .build())
                .build();
    }
}
