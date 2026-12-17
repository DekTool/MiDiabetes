package com.midiabetes.app;
import android.app.*;
import android.content.*;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import androidx.core.app.Person;
import androidx.core.app.RemoteInput;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Android Auto sin quitar la música (v2.1).
 *
 * La vía multimedia ocupaba el reproductor: al poner música, la glucosa
 * desaparecía de la pantalla del coche. La vía de MENSAJERÍA de Android
 * Auto muestra la glucosa como un mensaje en la pantalla del coche sin
 * tocar el reproductor de música. Requisitos AA: notificación
 * MessagingStyle, categoría mensaje, acción de respuesta con RemoteInput
 * y acción de marcar como leído (más CarExtender con la conversación).
 *
 * Frecuencia prudente: cambio de zona (verde/amarillo/rojo), alarma
 * predictiva, o cada X minutos si la persona usuaria lo configura (15 por defecto,
 * 0 = solo zona/alarma). Sin MediaSession en este modo: nada roba el
 * audio. Pantalla permanente en el coche sin quitar la música solo sería
 * posible con una app de plantilla instalada desde Play (internal
 * testing); instalada por APK, Android Auto la oculta.
 */
public class CarMessaging {
    public static final String MODE_MESSAGES = "messages";
    public static final String MODE_MUSIC = "music";
    public static final String MODE_TEMPLATE = "template";
    private static final String CHANNEL = "coche_mensajes_v21";
    private static final String OLD_CHANNEL = "coche_mensajes";
    private static final int ID = 88;
    public static final String KEY_REPLY = "car_reply";

    private static SharedPreferences p(Context c){
        return c.getSharedPreferences("state", Context.MODE_PRIVATE);
    }
    public static String mode(Context c){
        return p(c).getString("carMode", MODE_MESSAGES);
    }
    public static void setMode(Context c, String m){
        p(c).edit().putString("carMode", m).apply();
        if (!MODE_MESSAGES.equals(m)) cancel(c);
        if (!MODE_MUSIC.equals(m)) MediaSessionHolder.release();
    }
    public static String modeLabel(Context c){
        switch (mode(c)) {
            case MODE_MUSIC: return "Música (pantalla completa, compite con tu música)";
            case MODE_TEMPLATE: return "Solo plantilla (puede no aparecer por APK)";
            default: return "Mensajes (recomendado: no quita la música)";
        }
    }
    /** Minutos entre mensajes periódicos; 0 = solo cambio de zona/alarma. */
    public static int everyMin(Context c){ return p(c).getInt("carMsgMin", 15); }
    public static void setEveryMin(Context c, int min){
        p(c).edit().putInt("carMsgMin", min).apply();
    }
    public static void cancel(Context c){
        NotificationManager nm = (NotificationManager)
            c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(ID);
    }
    public static String diagnostic(Context c){
        long t = p(c).getLong("carMsgLastT", 0);
        String last = t > 0
            ? new SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(new Date(t))
            : "todavía ninguno";
        return "Modo coche: " + modeLabel(c)
            + "\nMensajes periódicos: " + (everyMin(c) > 0
                ? "cada " + everyMin(c) + " min" : "solo cambio de zona o alarma")
            + "\nÚltimo mensaje al coche: " + last;
    }

    /** Tras cada refresco: envía si cambió la zona o toca el periódico. */
    public static void check(Context c){
        if (!MODE_MESSAGES.equals(mode(c))) return;
        if (!new SecureStore(c).hasCredentials()) return;
        SharedPreferences st = p(c);
        int v = st.getInt("lastValue", 0), trend = st.getInt("lastTrend", 3),
            delta = st.getInt("lastDelta", 0);
        if (v <= 0) return;
        int level = RangeColors.level(c, v, trend, delta);
        int lastLevel = st.getInt("carMsgLastLevel", -99);
        long now = System.currentTimeMillis();
        long lastT = st.getLong("carMsgLastT", 0);
        boolean zoneChange = lastLevel != -99 && level != lastLevel
                && now - lastT >= 5 * 60000L; // anti-rebote entre zonas
        boolean periodic = everyMin(c) > 0 && now - lastT >= everyMin(c) * 60000L;
        boolean first = lastLevel == -99;
        if (first) { // primera vez: solo anota la zona, no bombardea
            st.edit().putInt("carMsgLastLevel", level).apply();
            return;
        }
        if (zoneChange || periodic) send(c, null, false);
    }

    /** Alarma predictiva: mensaje inmediato al coche. */
    public static void onAlarm(Context c, String title, String text){
        if (!MODE_MESSAGES.equals(mode(c))) return;
        send(c, title + " · " + text, true);
    }

    /** Envío manual de prueba desde Ajustes. */
    public static void test(Context c){ send(c, null, true); }

    private static void send(Context c, String alarmText, boolean force){
        if (!GlucoseNotification.hasPermission(c)) return;
        SharedPreferences st = p(c);
        int v = st.getInt("lastValue", 0), trend = st.getInt("lastTrend", 3),
            delta = st.getInt("lastDelta", 0);
        long t = st.getLong("lastTime", 0);
        if (v <= 0 && alarmText == null) return;
        // No repetir el mismo valor: el periódico solo sale si cambió la lectura
        if (!force && alarmText == null
                && v == st.getInt("carMsgLastValue", -1)) {
            st.edit().putLong("carMsgLastT", System.currentTimeMillis())
                 .putInt("carMsgLastValue", v).apply();
            return;
        }
        NotificationManager nm = (NotificationManager)
            c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                    "Glucosa en el coche (mensajes)",
                    NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Mensajes de glucosa para Android Auto sin quitar la música.");
            ch.setSound(null, null); ch.enableVibration(false);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            ch.setShowBadge(false);
            nm.deleteNotificationChannel(OLD_CHANNEL);
            nm.createNotificationChannel(ch);
        }
        String name = GlucoseNotification.patientName(c);
        int p15 = Predictor.predict15(c);
        String hora = t > 0 ? new SimpleDateFormat("HH:mm", Locale.getDefault())
                .format(new Date(t)) : "";
        String msg = alarmText != null ? alarmText
            : RangeColors.dot(c, v, trend, delta) + " " + v + " "
              + LibreApi.arrow(trend) + " mg/dL · "
              + RangeColors.label(c, v, trend, delta)
              + (p15 > 0 ? " · en 15 min ≈ " + p15 : "")
              + (HealthLog.iobCobText(c).isEmpty() ? ""
                    : " · " + HealthLog.iobCobText(c))
              + (hora.isEmpty() ? "" : " · " + hora);
        Person sender = new Person.Builder()
                .setName(name.isEmpty() ? "Mi Diabetes" : name)
                .setKey("mi-diabetes").setImportant(true).build();
        Person me = new Person.Builder().setName("Yo").setKey("yo").build();
        NotificationCompat.MessagingStyle style =
                new NotificationCompat.MessagingStyle(me)
                .setConversationTitle("Mi Diabetes · glucosa")
                .setGroupConversation(false)
                .addMessage(msg, System.currentTimeMillis(), sender);
        // Respuesta (RemoteInput) y marcar leído: requisitos de AA mensajería
        RemoteInput remoteInput = new RemoteInput.Builder(KEY_REPLY)
                .setLabel("Responder").build();
        Intent replyI = new Intent(c, CarReplyReceiver.class);
        replyI.putExtra("action", "reply");
        PendingIntent replyPi = PendingIntent.getBroadcast(c, 91, replyI,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        NotificationCompat.Action replyAction = new NotificationCompat.Action.Builder(
                android.R.drawable.ic_dialog_email, "Responder", replyPi)
                .addRemoteInput(remoteInput)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .setShowsUserInterface(false).build();
        Intent readI = new Intent(c, CarReplyReceiver.class);
        readI.putExtra("action", "read");
        PendingIntent readPi = PendingIntent.getBroadcast(c, 92, readI,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        NotificationCompat.Action readAction = new NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_view, "Marcar leído", readPi)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
                .setShowsUserInterface(false).build();
        // Tocar el aviso lo descarta (marcar leído): no abre conversación
        // a pantalla completa en el coche.
        PendingIntent open = readPi;
        // CarExtender: conversación no leída para Android Auto clásico
        NotificationCompat.CarExtender.UnreadConversation.Builder conv =
                new NotificationCompat.CarExtender.UnreadConversation.Builder(
                        "Mi Diabetes · glucosa")
                .addMessage(msg)
                .setReadPendingIntent(readPi)
                .setReplyAction(replyPi, remoteInput);
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("Mi Diabetes · glucosa")
                .setContentText(msg)
                .setStyle(style)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setOnlyAlertOnce(false)
                .setTimeoutAfter(60 * 1000L)
                .setContentIntent(open)
                .addAction(replyAction)
                .addAction(readAction)
                .extend(new NotificationCompat.CarExtender()
                        .setUnreadConversation(conv.build()));
        try { nm.notify(ID, b.build()); } catch (Exception ignored) {}
        // Auto-marcar leído a los 20 s: el banner se ve y desaparece solo,
        // sin acumular conversación ni contador en Android Auto.
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.set(AlarmManager.RTC,
                    System.currentTimeMillis() + 20000L, readPi);
        } catch (Exception ignored) {}
        st.edit().putLong("carMsgLastT", System.currentTimeMillis())
                 .putInt("carMsgLastValue", v)
                 .putInt("carMsgLastLevel",
                         v > 0 ? RangeColors.level(c, v, trend, delta) : -99)
                 .apply();
    }
}
