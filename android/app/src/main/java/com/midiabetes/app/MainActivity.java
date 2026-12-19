package com.midiabetes.app;
import android.app.Activity; import android.content.*;
import android.graphics.Color; import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle; import android.text.InputType;
import android.view.Gravity; import android.view.View;
import android.widget.*;
import org.json.*;
import java.text.SimpleDateFormat; import java.util.*;

/** Mi Diabetes — creada por Mario Berlanga (DekTool).
 *  v1.7: alarmas predictivas, insulina/hidratos activos con perfil de
 *  insulinas, registro en segundos, contexto, informe para el equipo médico,
 *  UI limpia con desplegables y autoevaluación local. Batería mínima. */
public class MainActivity extends Activity {
    private static final int BG = 0xFF0F172A, CARD = 0xFF1E293B, CARD2 = 0xFF273449;
    private static final int TXT = 0xFFF1F5F9, MUTED = 0xFF94A3B8, ACCENT = 0xFF38BDF8;
    private LinearLayout root; private SecureStore secure; private LibreApi api;
    private LinearLayout pageHome, pageLog, pageHistory, pagePatterns, pageSettings, currentPage;
    // Pasos (v2.3) e informe dashboard
    private TextView stepsHomeLine, stepsStatusLine;
    private LinearLayout reportDashboard;
    // v2.4: asistente, actividad, patrón y burbuja
    private LinearLayout assistantMessages, activityDashboard, patternDashboard;
    private EditText assistantInput;
    private TextView bubbleDiagLine;
    private int reportDays = 14;
    private int currentTabIndex = 0; // v2.5: pestaña actual, se restaura tras cámara/refresh
    // Chat de comida (v2.3, dentro de Registro)
    private LinearLayout chatMessages; private EditText chatInput;
    private android.widget.ImageView chatPhotoView;
    private android.graphics.Bitmap chatPhoto;
    private FoodChat.Estimate chatEstimate;
    private LinearLayout chatGramsSlider, chatUnitsSlider;
    private TextView chatCalcLine; private LinearLayout chatResultBox;
    private final java.util.List<LinearLayout> pages = new ArrayList<>();
    private final java.util.List<TextView> navItems = new ArrayList<>();
    private TextView outlookLine, nightLine, iobCardLine, cobCardLine, dayLine;
    private int chartRangeH = 12; private List<long[]> lastGraph;
    private TextView bigValue, detail, status, heroState, predLine; private ChartView chart;
    private LinearLayout logList, heroCard; private TextView iobLine, patientLine;

    private int dp(int v){ return (int)(v * getResources().getDisplayMetrics().density); }
    private GradientDrawable round(int color, int radius){
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radius)); return g;
    }
    private LinearLayout card(){
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(round(CARD, 20)); l.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, 0, 0, dp(14)); l.setLayoutParams(lp); return l;
    }
    private TextView tv(String s, float size, boolean bold, int color){
        TextView t = new TextView(this); t.setText(s); t.setTextSize(size);
        t.setTextColor(color); if (bold) t.setTypeface(null, Typeface.BOLD);
        t.setPadding(0, dp(3), 0, dp(3)); return t;
    }
    private Button btn(String s, View.OnClickListener l){
        Button b = new Button(this); b.setText(s); b.setAllCaps(false);
        b.setTextSize(16); b.setTextColor(0xFF082F49);
        b.setBackground(round(ACCENT, 14)); b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(50));
        lp.setMargins(0, dp(6), 0, dp(6)); b.setLayoutParams(lp); return b;
    }
    private Button ghostBtn(String s, View.OnClickListener l){
        Button b = btn(s, l); b.setBackground(round(CARD2, 14)); b.setTextColor(TXT); return b;
    }
    private EditText field(String hint, int type){
        EditText e = new EditText(this); e.setHint(hint); e.setInputType(type);
        e.setTextColor(TXT); e.setHintTextColor(MUTED); e.setTextSize(16);
        e.setBackground(round(CARD2, 12)); e.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(5), 0, dp(5)); e.setLayoutParams(lp); return e;
    }
    /** Sección desplegable: cabecera tocable + contenido oculto por defecto. */
    private LinearLayout section(String title){
        LinearLayout wrap = card();
        TextView head = tv(title + "   ▾", 17, true, TXT);
        LinearLayout body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        body.setVisibility(View.GONE); body.setPadding(0, dp(8), 0, 0);
        head.setOnClickListener(v -> {
            boolean open = body.getVisibility() == View.VISIBLE;
            body.setVisibility(open ? View.GONE : View.VISIBLE);
            head.setText(title + (open ? "   ▾" : "   ▴"));
        });
        wrap.addView(head); wrap.addView(body);
        (currentPage != null ? currentPage : root).addView(wrap);
        return body;
    }

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        if (b != null) currentTabIndex = b.getInt("tab", 0);
        secure = new SecureStore(this); api = new LibreApi(this);
        Scheduler.schedule(this);
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 5);
        HealthLog.migrateV19(this);
        BubbleService.startIfEnabled(this); // burbuja si la dejaste activada
        FrameLayout frame = new FrameLayout(this); frame.setBackgroundColor(BG);
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(BG);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(22), dp(18), dp(96)); sv.addView(root);
        frame.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        // Botón + flotante de registro rápido
        Button fab = new Button(this); fab.setText("+"); fab.setTextSize(30);
        fab.setTextColor(0xFF082F49); fab.setBackground(round(ACCENT, 32));
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(dp(64), dp(64));
        flp.gravity = Gravity.BOTTOM | Gravity.END;
        flp.setMargins(0, 0, dp(20), dp(92)); fab.setLayoutParams(flp);
        fab.setOnClickListener(v -> quickLogDialog());
        frame.addView(fab);
        frame.addView(buildNavBar());
        setContentView(frame);
        build();
        if (secure.hasCredentials()) { GlucoseNotification.update(this); refresh(); }
    }
    @Override protected void onSaveInstanceState(Bundle out){
        super.onSaveInstanceState(out);
        out.putInt("tab", currentTabIndex);
    }
    @Override protected void onResume(){
        super.onResume();
        if (secure != null && secure.hasCredentials()) GlucoseNotification.update(this);
        if (Steps.grantedCached(this)) refreshSteps(false);
        // Al volver de dar el permiso de burbuja en Ajustes del sistema:
        if (BubbleService.enabled(this) && BubbleService.hasOverlayPermission(this)
                && !BubbleService.isRunning()) BubbleService.startIfEnabled(this);
        if (bubbleDiagLine != null) bubbleDiagLine.setText(BubbleService.diagnostic(this));
    }

    private LinearLayout buildNavBar(){
        LinearLayout nav = new LinearLayout(this); nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(0xFF111C2E); nav.setPadding(dp(6), dp(8), dp(6), dp(10));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2);
        lp.gravity = Gravity.BOTTOM; nav.setLayoutParams(lp);
        String[][] items = {{"🏠","Inicio"},{"🍽","Registro"},
                            {"🕘","Historial"},{"📈","Patrones"},{"⚙️","Ajustes"}};
        for (int i = 0; i < items.length; i++) {
            TextView t = tv(items[i][0] + "\n" + items[i][1], 12, true, MUTED);
            t.setGravity(Gravity.CENTER);
            t.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            final int idx = i;
            t.setOnClickListener(v -> showPage(idx));
            navItems.add(t); nav.addView(t);
        }
        return nav;
    }
    private void showPage(int idx){
        if (idx < 0 || idx >= pages.size()) idx = 0;
        currentTabIndex = idx;
        for (int i = 0; i < pages.size(); i++)
            pages.get(i).setVisibility(i == idx ? View.VISIBLE : View.GONE);
        for (int i = 0; i < navItems.size(); i++)
            navItems.get(i).setTextColor(i == idx ? ACCENT : MUTED);
    }
    private LinearLayout newPage(){
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL);
        l.setVisibility(View.GONE); root.addView(l); pages.add(l); return l;
    }
    /** Explicación breve bajo un campo: para qué es y de dónde sacarlo. */
    private TextView explain(String s){
        TextView t = tv(s, 12, false, MUTED); t.setPadding(dp(2), 0, dp(2), dp(8)); return t;
    }
    private TextView fieldLabel(String s){
        TextView t = tv(s, 15, true, TXT); t.setPadding(dp(2), dp(10), dp(2), dp(2)); return t;
    }
    /** Deslizador con valor visible; el valor vive en tag float[1]. */
    private LinearLayout sliderField(String label, String why, float min, float max,
                                     float value, float step, String unit){
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        final float[] val = {Math.max(min, Math.min(max, value))};
        box.setTag(val);
        TextView head = fieldLabel(label + ":  " + fmtNum(val[0]) + " " + unit);
        box.addView(head); box.addView(explain(why));
        SeekBar sb = new SeekBar(this);
        sb.setMax(Math.round((max - min) / step));
        sb.setProgress(Math.round((val[0] - min) / step));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b, int prog, boolean user){
                val[0] = min + prog * step;
                head.setText(label + ":  " + fmtNum(val[0]) + " " + unit);
            }
            public void onStartTrackingTouch(SeekBar b){}
            public void onStopTrackingTouch(SeekBar b){}
        });
        box.addView(sb);
        return box;
    }
    private String fmtNum(float v){
        return v == Math.round(v) ? String.valueOf(Math.round(v))
            : String.format(Locale.getDefault(), "%.1f", v);
    }
    private float sliderVal(LinearLayout box){ return ((float[]) box.getTag())[0]; }
    private void quickLogDialog(){
        String[] opts = {"🍞 Hidratos 15 g","🍞 Hidratos 30 g","🍞 Hidratos 45 g",
            "💉 " + HealthLog.rapidName(this) + " 1 u","💉 " + HealthLog.rapidName(this) + " 2 u",
            "💉 " + HealthLog.rapidName(this) + " 4 u",
            "🌙 " + HealthLog.basalName(this) + " " + fmtNum(HealthLog.basalDose(this)) + " u",
            "🏃 Ejercicio","🍺 Alcohol","🤒 Enfermo","😴 Mala noche"};
        new android.app.AlertDialog.Builder(this).setTitle("⚡ Registro rápido")
            .setItems(opts, (d, w) -> {
                switch (w) {
                    case 0: quickLog("carbs", 15, "rápido"); break;
                    case 1: quickLog("carbs", 30, "rápido"); break;
                    case 2: quickLog("carbs", 45, "rápido"); break;
                    case 3: quickLog("rapid", 1, ""); break;
                    case 4: quickLog("rapid", 2, ""); break;
                    case 5: quickLog("rapid", 4, ""); break;
                    case 6: quickLog("basal", HealthLog.basalDose(this), ""); break;
                    case 7: quickLog("exercise", 0, ""); break;
                    case 8: quickLog("context", 0, "Alcohol"); break;
                    case 9: quickLog("context", 0, "Enfermedad"); break;
                    default: quickLog("context", 0, "Mala noche");
                }
            }).setNegativeButton("Cancelar", null).show();
    }

    private void build(){
        root.removeAllViews(); pages.clear(); currentPage = null;
        LinearLayout header = new LinearLayout(this); header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = tv("Mi Diabetes", 26, true, TXT);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        TextView ver = tv("Versión 2.5", 14, true, 0xFF4ADE80);
        ver.setBackground(round(0xFF14532D, 10)); ver.setPadding(dp(10), dp(4), dp(10), dp(4));
        header.addView(title); header.addView(ver); root.addView(header);
        String pname = GlucoseNotification.patientName(this);
        TextView sub = tv((pname.isEmpty() ? "" : pname + " · ")
                + "Complementaria de LibreLink · no oficial", 13, false, MUTED);
        sub.setPadding(0, dp(2), 0, dp(16)); root.addView(sub);
        if (!secure.hasCredentials()) buildLogin(); else buildMain();
    }

    private void buildLogin(){
        LinearLayout c = card(); root.addView(c);
        c.addView(tv("Conecta tu LibreLinkUp", 19, true, TXT));
        c.addView(tv("Entra con la cuenta seguidora que invitaste desde LibreLink (Compartir → LibreLinkUp). Se guarda cifrada solo en este móvil.", 14, false, MUTED));
        EditText email = field("Correo LibreLinkUp", InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText pass = field("Contraseña", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        c.addView(email); c.addView(pass);
        status = tv("", 14, false, 0xFFFCA5A5); c.addView(status);
        c.addView(btn("Conectar", v -> {
            status.setTextColor(MUTED); status.setText("Conectando…");
            new Thread(() -> {
                try {
                    api.login(email.getText().toString().trim(), pass.getText().toString());
                    LibreApi.Reading r = api.fetch();
                    runOnUiThread(() -> { build(); showReading(r); afterFetch(); });
                } catch (Exception e) { runOnUiThread(() -> { status.setTextColor(0xFFFCA5A5); status.setText("Error: " + e.getMessage()); }); }
            }).start();
        }));
    }

    private void buildMain(){
        pageHome = newPage(); pageLog = newPage(); pageHistory = newPage();
        pagePatterns = newPage(); pageSettings = newPage();
        currentPage = pageHome;
        // Tarjeta principal: glucosa grande + estado + gráfico con selector
        heroCard = card(); pageHome.addView(heroCard);
        heroState = tv("—", 15, true, MUTED); heroState.setGravity(Gravity.CENTER); heroCard.addView(heroState);
        bigValue = tv("-- →", 76, true, TXT); bigValue.setGravity(Gravity.CENTER); heroCard.addView(bigValue);
        detail = tv("mg/dL", 15, false, MUTED); detail.setGravity(Gravity.CENTER); heroCard.addView(detail);
        predLine = tv("", 15, true, 0xFF9FB3A8); predLine.setGravity(Gravity.CENTER); heroCard.addView(predLine);
        iobLine = tv("", 15, true, ACCENT); iobLine.setGravity(Gravity.CENTER); heroCard.addView(iobLine);
        heroCard.addView(tv("TENDENCIA DE GLUCOSA", 12, true, MUTED));
        LinearLayout rangeRow = chipRow(); heroCard.addView(rangeRow);
        int[][] ranges = {{3,0},{6,0},{12,0},{24,0},{168,0}};
        String[] rangeLabels = {"3h","6h","12h","24h","7d"};
        for (int i = 0; i < ranges.length; i++) {
            final int hrs = ranges[i][0];
            Button rb = chip(rangeLabels[i], v -> {
                chartRangeH = hrs; chart.setRangeHours(hrs);
                chart.setData(Predictor.historyPoints(this));
            });
            rangeRow.addView(rb);
        }
        chart = new ChartView(this); chart.setDark(true); chart.setRangeHours(chartRangeH);
        chart.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(190))); heroCard.addView(chart);
        chart.setData(Predictor.historyPoints(this));
        status = tv("", 13, false, MUTED); status.setGravity(Gravity.CENTER); heroCard.addView(status);
        heroCard.addView(btn("Actualizar", v -> refresh()));
        // Tarjeta Perspectiva (próximas 2 horas y noche)
        LinearLayout outlook = card(); pageHome.addView(outlook);
        outlook.addView(tv("🔮  Perspectiva", 17, true, TXT));
        outlook.addView(explain("Estimación con tu velocidad reciente, insulina e hidratos activos y tus noches aprendidas. Es una ayuda, no una recomendación de dosis."));
        outlookLine = tv("Próximas 2 horas: —", 15, true, TXT); outlook.addView(outlookLine);
        nightLine = tv("Noche: —", 15, false, MUTED); outlook.addView(nightLine);
        // Asistente personal de diabetes (v2.4)
        buildAssistantCard(pageHome);
        // Tarjetas insulina/hidratos activos con hora en que se agotan
        LinearLayout iobCard = card(); pageHome.addView(iobCard);
        iobCard.addView(tv("💉  " + HealthLog.rapidName(this) + " activa", 13, true, MUTED));
        iobCardLine = tv("—", 26, true, TXT); iobCard.addView(iobCardLine);
        cobCardLine = tv("", 15, false, MUTED); iobCard.addView(cobCardLine);
        // Resumen del día
        LinearLayout day = card(); pageHome.addView(day);
        day.addView(tv("📅  Tu día", 17, true, TXT));
        dayLine = tv("—", 15, false, TXT); day.addView(dayLine);
        // Actividad de hoy (Google Fit vía Health Connect, v2.4)
        LinearLayout stepsCard = card(); pageHome.addView(stepsCard);
        stepsCard.addView(tv("👣  Tu actividad de hoy", 17, true, TXT));
        stepsHomeLine = tv(stepsHomeText(), 15, false, TXT); stepsCard.addView(stepsHomeLine);
        stepsCard.addView(ghostBtn(Steps.grantedCached(this)
                ? "Actualizar actividad" : "Conectar actividad (Google Fit)",
            v -> { if (Steps.grantedCached(this)) refreshSteps(true); else connectSteps(); }));
        stepsCard.addView(ghostBtn("Ver dashboard de actividad", v -> showPage(3)));
        buildQuickCard(pageHome);

        // Pestaña Registro (v2.3): registro rápido + chat de comida con foto
        currentPage = pageLog;
        buildQuickCard(pageLog);
        LinearLayout chatCard = card(); pageLog.addView(chatCard);
        chatCard.addView(tv("💬  Chat de comida", 19, true, TXT));
        chatCard.addView(tv("Escribe qué vas a comer y/o adjunta una foto. Te estimo los hidratos con margen, tú corriges los gramos y, con tu ratio y sensibilidad confirmados, te muestro el cálculo de unidades paso a paso. Esto es una estimación: tú decides, y nada se registra hasta que pulses registrar.", 13, false, MUTED));
        chatMessages = new LinearLayout(this); chatMessages.setOrientation(LinearLayout.VERTICAL);
        chatCard.addView(chatMessages);
        addChatBubble("Hola 👋 Dime qué vas a comer, por ejemplo «plato de pasta», o adjunta una foto del plato.", false);
        chatPhotoView = new android.widget.ImageView(this);
        chatPhotoView.setAdjustViewBounds(true);
        chatPhotoView.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(220)));
        chatPhotoView.setVisibility(View.GONE); chatCard.addView(chatPhotoView);
        chatInput = field("Ejemplo: plato de pasta con tomate", InputType.TYPE_CLASS_TEXT);
        chatCard.addView(chatInput);
        LinearLayout photoRow = chipRow(); chatCard.addView(photoRow);
        photoRow.addView(chip("📷 Cámara", v -> takePhoto()));
        photoRow.addView(chip("🖼 Galería", v -> pickPhoto()));
        photoRow.addView(chip("✖ Quitar foto", v -> {
            chatPhoto = null; chatPhotoView.setVisibility(View.GONE);
        }));
        chatCard.addView(btn("Analizar comida", v -> analyzeFood()));
        chatCard.addView(tv(FoodChat.hasAiKey(this)
            ? "🤖 Clave de IA puesta: al pulsar Analizar, la foto se comprime y se envía a Gemini (modelo rápido primero) para estimar. Solo entonces, nunca antes. Si el plato ya lo conozco, respondo al instante desde tu caché."
            : "Sin clave de IA no puedo reconocer la foto de verdad en el móvil: estimo por el texto y tus platos frecuentes. Si pones tu clave gratuita de Gemini en Ajustes → Chat de comida, analizaré también la foto (solo cuando pulses Analizar).",
            12, false, MUTED));
        chatResultBox = new LinearLayout(this); chatResultBox.setOrientation(LinearLayout.VERTICAL);
        chatResultBox.setVisibility(View.GONE); chatCard.addView(chatResultBox);

        // Alarmas predictivas (Ajustes)
        currentPage = pageSettings;
        LinearLayout al = section("🔔  Alarmas predictivas");
        al.addView(tv("Segunda red de aviso: te avisa antes de salir de rango según la predicción y si se pierde la señal. No sustituye las alarmas de LibreLink.", 13, false, MUTED));
        al.addView(switchRow("Avisos predictivos activados", Alarms.enabled(this),
                on -> { if (on) askNotifPermission(); Alarms.setEnabled(this, on); }));
        al.addView(switchRow("Sonido", Alarms.sound(this), on -> saveAlarms(al)));
        al.addView(switchRow("Vibración", Alarms.vibrate(this), on -> saveAlarms(al)));
        al.addView(switchRow("Silencio nocturno (solo urgentes)", Alarms.quiet(this), on -> saveAlarms(al)));
        LinearLayout alHorizon = sliderField("Avisar antes de salir de rango",
            "Si la predicción dice que en este tiempo cruzarás tu límite, te avisamos antes. Ejemplo: 20 min te da margen para actuar.",
            10, 30, Alarms.horizon(this), 5, "min");
        LinearLayout alSignal = sliderField("Avisar si se pierde la señal",
            "Si LibreLinkUp deja de traer lecturas este tiempo, te avisamos para revisar sensor y móvil.",
            10, 60, Alarms.signalMin(this), 5, "min");
        LinearLayout alQs = sliderField("Silencio nocturno desde",
            "En silencio solo suenan los avisos urgentes (muy bajo/alto). Pon tu hora de dormir.",
            20, 24, Alarms.quietStart(this), 1, "h");
        LinearLayout alQe = sliderField("Silencio nocturno hasta",
            "Hora a la que vuelven los avisos normales. Pon tu hora de despertar.",
            5, 10, Alarms.quietEnd(this), 1, "h");
        al.addView(alHorizon); al.addView(alSignal); al.addView(alQs); al.addView(alQe);
        al.setTag(new LinearLayout[]{alHorizon, alSignal, alQs, alQe});
        al.addView(btn("Guardar alarmas", v -> { saveAlarms(al);
            Toast.makeText(this, "Alarmas guardadas", Toast.LENGTH_SHORT).show(); }));
        al.addView(ghostBtn("Probar aviso (sonido/vibración)", v -> { askNotifPermission(); Alarms.test(this); }));
        al.addView(ghostBtn("Posponer avisos 30 min", v -> Alarms.snooze(this, 30)));

        // Mis insulinas (perfil para IOB/COB y predicción), con contexto
        LinearLayout ins = section("💉  Mis insulinas");
        ins.addView(tv("Según la insulina que te pongas, así actúa. Con estos datos calculamos tu insulina activa y afinamos la predicción. Es una estimación para ayudarte, nunca una recomendación de dosis: los valores buenos te los da tu equipo médico.", 13, false, MUTED));
        ins.addView(fieldLabel("Tu insulina rápida"));
        ins.addView(explain("La de las comidas y correcciones. Elige la tuya: al seleccionarla se precargan su duración y pico habituales, editables con los deslizadores de abajo."));
        final String[][] rapidPresets = {
            {"NovoRapid (aspart)", "4", "75"}, {"Fiasp (aspart ultrarrápida)", "4", "60"},
            {"Humalog (lispro)", "4", "75"}, {"Apidra (glulisina)", "3.5", "60"},
            {"Otra / no lo sé", "4", "75"}};
        Spinner rapidSpinner = new Spinner(this);
        ArrayAdapter<String> rapidAdapter = new ArrayAdapter<>(this,
            android.R.layout.simple_spinner_dropdown_item,
            new String[]{rapidPresets[0][0], rapidPresets[1][0], rapidPresets[2][0],
                         rapidPresets[3][0], rapidPresets[4][0]});
        rapidSpinner.setAdapter(rapidAdapter);
        rapidSpinner.setBackground(round(CARD2, 12));
        for (int i = 0; i < rapidPresets.length; i++)
            if (HealthLog.rapidName(this).startsWith(rapidPresets[i][0].split(" ")[0]))
                rapidSpinner.setSelection(i);
        ins.addView(rapidSpinner);
        LinearLayout rapidDur = sliderField("Duración de la rápida",
            "Cuántas horas sigue actuando una dosis. Si tu equipo médico te dio otro valor, pon ese.",
            2, 6, HealthLog.rapidDurationH(this), 0.5f, "h");
        LinearLayout rapidPeak = sliderField("Pico de la rápida",
            "Minutos hasta su efecto máximo. Ajustable si tu equipo médico te dio otro valor.",
            30, 120, HealthLog.rapidPeakMin(this), 15, "min");
        rapidSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            boolean first = true;
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id){
                if (first) { first = false; return; }
                // Al elegir insulina, precarga su duración/pico (editables con los deslizadores)
                float d = Float.parseFloat(rapidPresets[pos][1]);
                int pk = Integer.parseInt(rapidPresets[pos][2]);
                ((SeekBar) rapidDur.getChildAt(2)).setProgress(Math.round((d - 2) / 0.5f));
                ((SeekBar) rapidPeak.getChildAt(2)).setProgress((pk - 30) / 15);
                Toast.makeText(MainActivity.this,
                    rapidPresets[pos][0] + ": " + d + " h, pico " + pk + " min (ajustable abajo)",
                    Toast.LENGTH_LONG).show();
            }
            public void onNothingSelected(AdapterView<?> parent){}
        });
        ins.addView(rapidDur); ins.addView(rapidPeak);
        ins.addView(fieldLabel("Tu insulina lenta: " + HealthLog.basalName(this)));
        ins.addView(explain("La basal de fondo. Configura su dosis, duración y hora según tu pauta."));
        LinearLayout basalDose = sliderField("Dosis habitual de " + HealthLog.basalName(this),
            "Unidades de tu dosis habitual (0 = sin configurar). Sirve para el botón rápido y para el informe.",
            0, 60, HealthLog.basalDose(this), 1, "u");
        LinearLayout basalDur = sliderField("Duración de la lenta",
            "Horas que dura tu insulina lenta. Si dura más de un día, las dosis se solapan y la basal activa suma más que una sola dosis.",
            12, 48, HealthLog.basalDurationH(this), 2, "h");
        ins.addView(basalDose); ins.addView(basalDur);
        ins.addView(fieldLabel("Hora habitual de la lenta"));
        ins.addView(explain("A qué hora te la pones, en formato 24 h. Ejemplo: 08:00 si es al levantarte."));
        EditText basalTime = field("Hora habitual (HH:mm)", InputType.TYPE_CLASS_TEXT);
        basalTime.setText(HealthLog.basalTime(this)); ins.addView(basalTime);
        LinearLayout sens = sliderField("Sensibilidad",
            "Cuánto baja tu glucosa 1 unidad de rápida. Ejemplo: si 1 u te baja unos 40 mg/dL, pon 40. Este dato te lo da tu equipo médico; el 40 es solo un ejemplo, no lo confirmes sin saber el tuyo.",
            10, 100, HealthLog.sensitivity(this), 5, "mg/dL por u");
        LinearLayout ratio = sliderField("Ratio de hidratos",
            "Cuántos gramos de hidratos cubre 1 unidad. Ejemplo: si te pones 1 u por cada 10 g, pon 10. También te lo da tu equipo médico.",
            4, 30, HealthLog.ratio(this), 1, "g por u");
        LinearLayout carbDur = sliderField("Absorción de hidratos",
            "Horas que tarda una comida normal en pasar a la sangre. Ejemplo: unas 3 h; pasta o pizza, más.",
            1, 6, HealthLog.carbDurationH(this), 0.5f, "h");
        LinearLayout fatDur = sliderField("Absorción de comida grasa",
            "Horas para comidas grasas (pizza, fritos), que suben tarde y durante mucho tiempo. Ejemplo: unas 5 h.",
            2, 8, HealthLog.fatDurationH(this), 0.5f, "h");
        ins.addView(sens); ins.addView(ratio); ins.addView(carbDur); ins.addView(fatDur);
        TextView insStatus = tv(HealthLog.iobCobText(this), 14, true, ACCENT); ins.addView(insStatus);
        ins.addView(btn("Guardar mis insulinas", v -> {
            String rn = rapidPresets[rapidSpinner.getSelectedItemPosition()][0].split(" ")[0];
            HealthLog.saveProfile(this, rn, sliderVal(rapidDur), Math.round(sliderVal(rapidPeak)),
                HealthLog.basalName(this), sliderVal(basalDur), basalTime.getText().toString().trim(),
                sliderVal(sens), sliderVal(ratio), sliderVal(carbDur), sliderVal(fatDur));
            HealthLog.saveBasalDose(this, sliderVal(basalDose), basalTime.getText().toString().trim());
            Predictor.recompute(this); afterFetch(); updateDashboard();
            insStatus.setText("Guardado. " + HealthLog.iobCobText(this));
            Toast.makeText(this, "Perfil de insulinas guardado", Toast.LENGTH_SHORT).show();
        }));
        // Dosis NFC de plumas compatibles: qué pasa de verdad
        ins.addView(fieldLabel("📲 Dosis de tu pluma NFC (si la tienes)"));
        SharedPreferences stNfc = getSharedPreferences("state", MODE_PRIVATE);
        TextView nfcStatus = tv(stNfc.getString("logbookStatus",
            "Al pasar tu pluma por NFC, LibreLink registra tus dosis. Estamos comprobando si Abbott comparte esas dosis con LibreLinkUp (la vía de seguidores que usa esta app). Pulsa el botón para comprobarlo ahora."),
            13, false, MUTED);
        ins.addView(nfcStatus);
        ins.addView(ghostBtn("Comprobar dosis NFC en LibreLinkUp", v -> {
            nfcStatus.setText("Consultando el registro de LibreLinkUp…");
            new Thread(() -> {
                String res = api.checkLogbookNow();
                runOnUiThread(() -> { nfcStatus.setText(res); showLogs(); updateDashboard(); });
            }).start();
        }));
        ins.addView(tv(HealthLog.effectsText(this), 13, false, MUTED));

        // Informe para el equipo médico con dashboard (Patrones, v2.3)
        currentPage = pagePatterns;
        reportDashboard = card(); pagePatterns.addView(reportDashboard);
        buildReportDashboard();

        // Dashboard de actividad Health Connect (v2.4)
        activityDashboard = card(); pagePatterns.addView(activityDashboard);
        buildActivityDashboard();
        // Dashboard Mi patrón (v2.4): tarjetas y gráficos de lo aprendido
        patternDashboard = card(); pagePatterns.addView(patternDashboard);
        buildPatternDashboard();

        // Registro (página Registro; historial en su página)
        currentPage = pageLog;
        LinearLayout reg = section("📝  Registro e historial");
        reg.addView(fieldLabel("Hidratos de la comida (gramos)"));
        reg.addView(explain("Para estimar los hidratos activos y afinar la predicción. Ejemplo: un plato de pasta, unos 60 g. Déjalo vacío si no comes."));
        EditText carbs = field("Ejemplo: 60", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        reg.addView(carbs);
        reg.addView(fieldLabel("Insulina rápida (unidades)"));
        reg.addView(explain("La dosis que te has puesto con tu " + HealthLog.rapidPen(this) + ", para calcular la insulina activa. Ejemplo: 4. La lenta va con su botón 🌙."));
        EditText insulin = field("Ejemplo: 4", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        reg.addView(insulin);
        reg.addView(fieldLabel("Qué has comido / nota"));
        reg.addView(explain("Te ayuda a reconocer patrones. Ejemplo: «pizza» marca absorción lenta si escribes grasa."));
        EditText note = field("Ejemplo: pasta con tomate", InputType.TYPE_CLASS_TEXT);
        reg.addView(note);
        reg.addView(btn("Guardar", v -> {
            double g = parseD(carbs.getText().toString());
            double u = parseD(insulin.getText().toString());
            if (g > 0) HealthLog.add(this, "carbs", g, note.getText().toString());
            if (u > 0) HealthLog.add(this, "rapid", u, g > 0 ? "" : note.getText().toString());
            if (g <= 0 && u <= 0 && !note.getText().toString().trim().isEmpty())
                HealthLog.add(this, "note", 0, note.getText().toString());
            carbs.setText(""); insulin.setText(""); note.setText("");
            Predictor.recompute(this); afterFetch(); showLogs(); updateIobLine();
        }));
        currentPage = pageHistory;
        LinearLayout histCard = card(); pageHistory.addView(histCard);
        histCard.addView(tv("🕘  Historial", 17, true, TXT));
        histCard.addView(tv("Toca un registro para editarlo o borrarlo. Las dosis importadas se marcan con su origen.", 12, false, MUTED));
        logList = new LinearLayout(this); logList.setOrientation(LinearLayout.VERTICAL); histCard.addView(logList);
        showLogs();

        // Colores y límites (Ajustes)
        currentPage = pageSettings;
        LinearLayout col = section("🎨  Colores y límites");
        col.addView(tv("Verde dentro de tu rango, aunque suba. Amarillo fuera. Rojo solo muy al límite, flecha doble pegado al límite o si la predicción cruza el rojo en 15 min.", 14, false, MUTED));
        LinearLayout limLow = sliderField("Límite bajo",
            "Por debajo de aquí estás bajo (amarillo). Lo habitual: 70 mg/dL.",
            60, 90, RangeColors.low(this), 5, "mg/dL");
        LinearLayout limHigh = sliderField("Límite alto",
            "Por encima de aquí estás alto (amarillo). Lo habitual: 180 mg/dL.",
            140, 220, RangeColors.high(this), 10, "mg/dL");
        LinearLayout limRedLow = sliderField("Rojo por debajo de",
            "Hipo seria: rojo y aviso urgente. Lo habitual: 54 mg/dL.",
            40, 65, RangeColors.redLow(this), 1, "mg/dL");
        LinearLayout limRedHigh = sliderField("Rojo por encima de",
            "Muy alto: rojo y aviso urgente. Lo habitual: 250 mg/dL.",
            200, 300, RangeColors.redHigh(this), 10, "mg/dL");
        col.addView(limLow); col.addView(limHigh); col.addView(limRedLow); col.addView(limRedHigh);
        TextView limStatus = tv("", 13, false, MUTED); col.addView(limStatus);
        col.addView(btn("Guardar límites", v -> {
            int lo = Math.round(sliderVal(limLow)), hi = Math.round(sliderVal(limHigh));
            int rlo = Math.round(sliderVal(limRedLow)), rhi = Math.round(sliderVal(limRedHigh));
            if (!(rlo < lo && lo < hi && hi < rhi)) {
                limStatus.setText("Revisa: rojo bajo < bajo < alto < rojo alto."); return;
            }
            RangeColors.save(this, lo, hi, rlo, rhi);
            limStatus.setText("Guardado: verde " + lo + "–" + hi + ", rojo <" + rlo + " o >" + rhi + ".");
            afterFetch(); refresh();
        }));

        // Pantalla de bloqueo y reloj (como Dulce)
        LinearLayout notif = section("🔒  Pantalla de bloqueo y reloj");
        notif.addView(switchRow("Notificación en vivo (bloqueo y panel)",
                GlucoseNotification.enabled(this), on -> {
                    if (on) askNotifPermission();
                    GlucoseNotification.setEnabled(this, on);
                }));
        if (GlucoseNotification.isMinimized(this))
            notif.addView(tv("⚠ Android está minimizando la notificación. Súbela a importancia normal en los ajustes del sistema para verla arriba del panel.", 14, true, 0xFFFCA5A5));
        if (android.os.Build.VERSION.SDK_INT >= 36) {
            notif.addView(switchRow("Chip en barra de estado (Android 16)",
                    GlucoseNotification.chipEnabled(this), on -> {
                        GlucoseNotification.setChipEnabled(this, on);
                        if (on) openPromotionSettings();
                    }));
        }
        notif.addView(tv(GlucoseNotification.chipDiagnostic(this), 13, false, MUTED));
        notif.addView(switchRow("Diseño compacto de la notificación",
                GlucoseNotification.compactDesign(this),
                on -> GlucoseNotification.setCompactDesign(this, on)));
        notif.addView(switchRow("Actualizar cada minuto (gasta más batería)",
                Scheduler.everyMinute(this), on -> Scheduler.setEveryMinute(this, on)));
        notif.addView(ghostBtn("Añadir widget de glucosa", v -> pinWidget(GlucoseWidget.class)));
        notif.addView(ghostBtn("Añadir widget de gráfico 12 h", v -> pinWidget(GlucoseGraphWidget.class)));
        notif.addView(ghostBtn("Añadir widget de registro rápido", v -> pinWidget(QuickLogWidget.class)));
        notif.addView(ghostBtn("Añadir icono a Ajustes rápidos", v -> addQsTile()));
        notif.addView(ghostBtn("Ajustes de notificación del sistema", v -> openNotifSettings()));
        notif.addView(tv(batteryStatus(), 13, false, MUTED));
        notif.addView(ghostBtn("Permitir actividad en segundo plano (batería)", v -> openBatterySettings()));
        notif.addView(tv("Algunos fabricantes pueden dormir la app y dejar antiguos el widget y la notificación. Si pasa: pulsa el botón de arriba y permite el uso de batería sin restricciones; en Ajustes → Batería → Mi Diabetes deja «Actividad en segundo plano» activada y, si aparece, el inicio automático permitido.", 13, false, MUTED));
        notif.addView(ghostBtn("Probar colores (verde, amarillo, rojo)", v -> {
            askNotifPermission(); GlucoseNotification.testColors(this);
        }));
        TextView diag = tv(GlucoseNotification.diagnostic(this), 13, false, MUTED); notif.addView(diag);
        notif.addView(ghostBtn("Revisar diagnóstico", v -> diag.setText(GlucoseNotification.diagnostic(this))));

        // Burbuja flotante de glucosa (v2.4)
        LinearLayout bub = section("🫧  Burbuja flotante de glucosa");
        bub.addView(tv("Una burbuja con tu glucosa, color y flecha flotando sobre las demás apps. Se arrastra con el dedo, un toque abre Mi Diabetes y una pulsación larga la oculta. Se actualiza con las lecturas que ya descarga la app, sin gasto extra de batería.", 13, false, MUTED));
        bub.addView(tv("Necesita el permiso «Mostrar sobre otras apps». Al activarla te llevo a ese ajuste: busca Mi Diabetes y permite mostrar sobre otras apps. Si tu móvil la duerme, deja también «Actividad en segundo plano» permitida para Mi Diabetes en Batería.", 13, false, MUTED));
        bub.addView(switchRow("Burbuja flotante activada", BubbleService.enabled(this), on -> {
            if (on) {
                BubbleService.setEnabled(this, true);
                if (!BubbleService.hasOverlayPermission(this)) {
                    Toast.makeText(this, "Da el permiso «Mostrar sobre otras apps» a Mi Diabetes y vuelve aquí",
                            Toast.LENGTH_LONG).show();
                    try { startActivity(BubbleService.overlaySettingsIntent(this)); }
                    catch (Exception e) {
                        Toast.makeText(this, "Ajustes → Aplicaciones → Mi Diabetes → Mostrar sobre otras apps",
                                Toast.LENGTH_LONG).show();
                    }
                } else {
                    BubbleService.startIfEnabled(this);
                    Toast.makeText(this, "Burbuja activada: sal de la app y mírala flotar",
                            Toast.LENGTH_LONG).show();
                }
            } else {
                BubbleService.stop(this);
                Toast.makeText(this, "Burbuja oculta", Toast.LENGTH_SHORT).show();
            }
            if (bubbleDiagLine != null) bubbleDiagLine.setText(BubbleService.diagnostic(this));
        }));
        bubbleDiagLine = tv(BubbleService.diagnostic(this), 13, false, MUTED);
        bub.addView(bubbleDiagLine);
        bub.addView(ghostBtn("Dar permiso «Mostrar sobre otras apps»", v -> {
            try { startActivity(BubbleService.overlaySettingsIntent(this)); }
            catch (Exception e) {
                Toast.makeText(this, "Ajustes → Aplicaciones → Mi Diabetes → Mostrar sobre otras apps",
                        Toast.LENGTH_LONG).show();
            }
        }));
        bub.addView(ghostBtn("Mostrar burbuja ahora (prueba)", v -> {
            BubbleService.setEnabled(this, true);
            if (!BubbleService.hasOverlayPermission(this)) {
                Toast.makeText(this, "Primero da el permiso de mostrar sobre otras apps",
                        Toast.LENGTH_LONG).show();
                try { startActivity(BubbleService.overlaySettingsIntent(this)); }
                catch (Exception ignored) {}
            } else {
                BubbleService.startIfEnabled(this);
                Toast.makeText(this, "Si no la ves, revisa el diagnóstico de abajo",
                        Toast.LENGTH_LONG).show();
            }
            if (bubbleDiagLine != null) bubbleDiagLine.setText(BubbleService.diagnostic(this));
        }));
        bub.addView(ghostBtn("Ocultar burbuja", v -> {
            BubbleService.stop(this);
            if (bubbleDiagLine != null) bubbleDiagLine.setText(BubbleService.diagnostic(this));
        }));
        bub.addView(ghostBtn("Revisar diagnóstico de la burbuja",
                v -> bubbleDiagLine.setText(BubbleService.diagnostic(this))));

        // Widget de registro rápido: botones y cantidades configurables
        LinearLayout qw = section("⚡  Widget de registro rápido");
        qw.addView(tv("Botones de un toque en tu pantalla de inicio: basal, "
            + HealthLog.rapidName(this) + ", hidratos, ejercicio y contexto, "
            + "sin abrir la app. Elige qué se ve y con qué cantidades; el "
            + "widget se actualiza al momento.", 14, false, MUTED));
        qw.addView(switchRow("Botón basal " + HealthLog.basalName(this)
                + " (" + fmtNum(HealthLog.basalDose(this)) + " u)",
                QuickConfig.showBasal(this),
                on -> QuickConfig.setShow(this, "showBasal", on)));
        qw.addView(switchRow("Botones " + HealthLog.rapidName(this),
                QuickConfig.showRapid(this),
                on -> QuickConfig.setShow(this, "showRapid", on)));
        qw.addView(switchRow("Botones de hidratos",
                QuickConfig.showCarbs(this),
                on -> QuickConfig.setShow(this, "showCarbs", on)));
        qw.addView(switchRow("Botón ejercicio",
                QuickConfig.showExercise(this),
                on -> QuickConfig.setShow(this, "showExercise", on)));
        qw.addView(switchRow("Botones de contexto (alcohol, enfermo, mala noche)",
                QuickConfig.showContext(this),
                on -> QuickConfig.setShow(this, "showContext", on)));
        float[] ra = QuickConfig.rapidAmounts(this);
        float[] ca = QuickConfig.carbAmounts(this);
        LinearLayout[] qSliders = new LinearLayout[6];
        qSliders[0] = sliderField(HealthLog.rapidName(this) + " botón 1",
            "Unidades del primer botón de rápida.", 0.5f, 10f, ra[0], 0.5f, "u");
        qSliders[1] = sliderField(HealthLog.rapidName(this) + " botón 2",
            "Unidades del segundo botón de rápida.", 0.5f, 10f, ra[1], 0.5f, "u");
        qSliders[2] = sliderField(HealthLog.rapidName(this) + " botón 3",
            "Unidades del tercer botón de rápida.", 0.5f, 15f, ra[2], 0.5f, "u");
        qSliders[3] = sliderField("Hidratos botón 1",
            "Gramos del primer botón de hidratos. Para una hipo, lo habitual son 15 g.",
            5f, 60f, ca[0], 5f, "g");
        qSliders[4] = sliderField("Hidratos botón 2",
            "Gramos del segundo botón de hidratos.", 5f, 90f, ca[1], 5f, "g");
        qSliders[5] = sliderField("Hidratos botón 3",
            "Gramos del tercer botón de hidratos.", 5f, 120f, ca[2], 5f, "g");
        for (LinearLayout q : qSliders) qw.addView(q);
        TextView qwStatus = tv("", 13, false, MUTED); qw.addView(qwStatus);
        qw.addView(btn("Guardar cantidades del widget", v -> {
            QuickConfig.saveAmounts(this,
                new float[]{sliderVal(qSliders[0]), sliderVal(qSliders[1]),
                            sliderVal(qSliders[2])},
                new float[]{sliderVal(qSliders[3]), sliderVal(qSliders[4]),
                            sliderVal(qSliders[5])});
            qwStatus.setText("Guardado ✓ El widget ya muestra las nuevas cantidades.");
        }));
        qw.addView(ghostBtn("Añadir widget de registro rápido",
                v -> pinWidget(QuickLogWidget.class)));

        // Android Auto
        LinearLayout car = section("🚗  Android Auto");
        SharedPreferences st = getSharedPreferences("state", MODE_PRIVATE);
        String aaClient = st.getString("aaLastClient", "");
        long aaTime = st.getLong("aaLastClientTime", 0);
        String aaInfo = aaClient.isEmpty()
            ? "El coche aún no se ha conectado a la app."
            : "Última conexión: " + aaClient + " · " + new SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(new Date(aaTime));
        car.addView(tv(aaInfo, 14, false, MUTED));
        car.addView(fieldLabel("Cómo quieres ver la glucosa en el coche"));
        car.addView(explain("Mensajes: llega como un mensaje a la pantalla del "
            + "coche y NO quita tu música (recomendado). Música: pantalla "
            + "completa, pero compite con tu música y al ponerla desaparece. "
            + "Solo plantilla: pantalla de coche de verdad, pero instalada por "
            + "APK Android Auto suele ocultarla."));
        Spinner carModeSpinner = new Spinner(this);
        String[] carModes = {"💬 Mensajes (no quita la música)",
                             "🎵 Música (pantalla, compite con la música)",
                             "🖥 Solo plantilla"};
        ArrayAdapter<String> carAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, carModes);
        carAdapter.setDropDownViewResource(
                android.R.layout.simple_spinner_dropdown_item);
        carModeSpinner.setAdapter(carAdapter);
        carModeSpinner.setSelection(
                CarMessaging.MODE_MUSIC.equals(CarMessaging.mode(this)) ? 1
                : CarMessaging.MODE_TEMPLATE.equals(CarMessaging.mode(this)) ? 2 : 0);
        final boolean[] carSpinnerReady = {false};
        carModeSpinner.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id){
                if (!carSpinnerReady[0]) { carSpinnerReady[0] = true; return; }
                CarMessaging.setMode(MainActivity.this,
                        pos == 1 ? CarMessaging.MODE_MUSIC
                        : pos == 2 ? CarMessaging.MODE_TEMPLATE
                        : CarMessaging.MODE_MESSAGES);
                Toast.makeText(MainActivity.this,
                        "Modo coche: " + CarMessaging.modeLabel(MainActivity.this),
                        Toast.LENGTH_SHORT).show();
            }
            public void onNothingSelected(AdapterView<?> p){}
        });
        car.addView(carModeSpinner);
        LinearLayout carFreq = sliderField("Mensaje periódico en el coche",
            "Cada cuántos minutos te llega la glucosa como mensaje aunque no "
            + "cambie la zona. 0 = solo cuando cambias de zona o salta una "
            + "alarma predictiva. Al cambiar de zona (verde/amarillo/rojo) "
            + "siempre avisa.", 0f, 60f, CarMessaging.everyMin(this), 5f, "min");
        car.addView(carFreq);
        car.addView(btn("Guardar frecuencia del coche", v -> {
            CarMessaging.setEveryMin(this, Math.round(sliderVal(carFreq)));
            Toast.makeText(this, "Guardado ✓", Toast.LENGTH_SHORT).show();
        }));
        TextView carDiag = tv(CarMessaging.diagnostic(this), 13, false, MUTED);
        car.addView(carDiag);
        car.addView(ghostBtn("Enviar mensaje de prueba al coche", v -> {
            askNotifPermission(); CarMessaging.test(this);
            carDiag.setText(CarMessaging.diagnostic(this));
        }));
        car.addView(tv("Para verlo: conecta el coche con mapa y música; la "
            + "glucosa saldrá como aviso emergente arriba de la pantalla y "
            + "desaparecerá sola en unos segundos, sin tapar el mapa ni parar "
            + "la música. No hace falta tocarla: si tocas el icono de "
            + "notificaciones de Android Auto, el coche abre la conversación "
            + "a pantalla completa, eso es cosa del coche.\n\nSiendo honestos: una pantalla "
            + "permanente en el coche sin quitar la música solo es posible con "
            + "la app instalada desde Play Store (prueba interna); instalada por "
            + "APK, Android Auto oculta ese tipo de app. Para el modo Música: "
            + "Android Auto → ⋮ → Ajustes para desarrolladores → «Fuentes "
            + "desconocidas», Personalizar lanzador y marca «Mi Diabetes».",
            14, false, MUTED));


        // Chat de comida: ratio, sensibilidad, objetivo y clave de IA
        LinearLayout fc = section("💬  Chat de comida e IA");
        fc.addView(tv("Para calcular unidades necesito tus valores de verdad, los que te dio tu equipo médico. Sin confirmarlos, el chat estima gramos pero NO inventa dosis.", 13, false, MUTED));
        LinearLayout fcRatio = sliderField("Tu ratio de hidratos",
            "Gramos que cubre 1 unidad de " + HealthLog.rapidName(this) + ". Ejemplo: si te pones 1 u por cada 10 g, pon 10. Te lo da tu equipo médico; si no lo sabes, pregúntaselo antes de confirmar.",
            4, 30, HealthLog.ratio(this), 1, "g por u");
        LinearLayout fcSens = sliderField("Tu factor de corrección (sensibilidad)",
            "Cuánto baja tu glucosa 1 unidad. Ejemplo: si 1 u te baja unos 40 mg/dL, pon 40. También te lo da tu equipo médico.",
            10, 100, HealthLog.sensitivity(this), 5, "mg/dL por u");
        LinearLayout fcTarget = sliderField("Tu glucosa objetivo",
            "El valor al que quieres llegar antes de comer. Ejemplo habitual: 110 mg/dL. El que te haya marcado tu equipo médico.",
            80, 160, FoodChat.targetGlucose(this), 5, "mg/dL");
        fc.addView(fcRatio); fc.addView(fcSens); fc.addView(fcTarget);
        TextView fcStatus = tv(FoodChat.doseConfigured(this)
            ? "✓ Valores confirmados: el chat ya calcula unidades paso a paso."
            : "⚠ Aún sin confirmar: el chat no calculará unidades hasta que guardes tus valores.",
            13, true, FoodChat.doseConfigured(this) ? 0xFF4ADE80 : 0xFFFBBF24);
        fc.addView(fcStatus);
        fc.addView(btn("Confirmar mis valores", v -> {
            FoodChat.saveDoseParams(this, sliderVal(fcRatio), sliderVal(fcSens), sliderVal(fcTarget));
            fcStatus.setText("✓ Valores confirmados: el chat ya calcula unidades paso a paso.");
            fcStatus.setTextColor(0xFF4ADE80);
            Toast.makeText(this, "Valores guardados", Toast.LENGTH_SHORT).show();
        }));
        fc.addView(fieldLabel("🤖 Tu clave de IA (Gemini) para analizar fotos"));
        fc.addView(explain("Sin clave, el chat estima por texto y tus platos frecuentes; no hay reconocimiento real de foto en el móvil. Con tu clave gratuita de Google, la foto se analiza de verdad. Cómo conseguirla: entra en aistudio.google.com/apikey con tu cuenta de Google, pulsa «Create API key» y pégala aquí. Se guarda cifrada solo en este móvil. La foto solo se envía a Google cuando pulsas «Analizar comida», nunca antes. Déjalo vacío y guarda para borrarla."));
        EditText aiKey = field(FoodChat.hasAiKey(this) ? "Clave guardada ✓ (pega otra para cambiarla, vacío para borrarla)"
                : "Pega aquí tu clave de Gemini",
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        fc.addView(aiKey);
        TextView aiStatus = tv(FoodChat.hasAiKey(this) ? "Clave de IA guardada en este móvil ✓" : "Sin clave de IA.",
            13, false, MUTED);
        fc.addView(aiStatus);
        fc.addView(tv(FoodChat.decisionModelText(), 13, false, MUTED));
        fc.addView(btn("Guardar clave de IA", v -> {
            FoodChat.saveAiKey(this, aiKey.getText().toString());
            aiKey.setText("");
            aiStatus.setText(FoodChat.hasAiKey(this)
                ? "Clave guardada cifrada en este móvil ✓ Ya puedes analizar fotos."
                : "Clave borrada. El chat estimará por texto.");
            Toast.makeText(this, "Hecho", Toast.LENGTH_SHORT).show();
        }));
        fc.addView(fieldLabel("🧠 Platos que he aprendido de tus correcciones"));
        TextView learnedTv = tv(FoodChat.learnedText(this), 13, false, MUTED);
        fc.addView(learnedTv);
        fc.addView(ghostBtn("Olvidar platos aprendidos", v -> {
            FoodChat.clearLearned(this); learnedTv.setText(FoodChat.learnedText(this));
        }));
        fc.addView(fieldLabel("⚡ Caché de platos conocidos"));
        TextView cacheTv = tv("Platos/fotos ya estimados guardados: " + FoodChat.cacheCount(this)
            + ". Si repites el mismo plato o la misma foto, te respondo al instante sin llamar a la IA (puedes corregir los gramos igual).",
            13, false, MUTED);
        fc.addView(cacheTv);
        fc.addView(ghostBtn("Vaciar caché de platos", v -> {
            FoodChat.clearCache(this);
            cacheTv.setText("Caché vaciada. La próxima estimación de cada plato volverá a analizarse.");
        }));

        // Actividad Google Fit vía Health Connect (v2.4)
        LinearLayout stp = section("👣  Actividad (Google Fit)");
        stepsStatusLine = tv(stepsStatusText(), 14, false, MUTED); stp.addView(stepsStatusLine);
        stp.addView(btn("Conectar actividad (todos los tipos)", v -> connectSteps()));
        stp.addView(ghostBtn("Actualizar actividad ahora", v -> refreshSteps(true)));
        stp.addView(ghostBtn("Abrir Health Connect", v -> {
            Intent i = Steps.manageIntent(this);
            try { if (i != null) startActivity(i); else throw new Exception(); }
            catch (Exception e) {
                Toast.makeText(this, "No se pudo abrir Health Connect", Toast.LENGTH_LONG).show();
            }
        }));
        if (Steps.status(this) == Steps.UNAVAILABLE)
            stp.addView(ghostBtn("Instalar Health Connect (Play Store)", v -> {
                try { startActivity(Steps.installIntent()); }
                catch (Exception e) {
                    Toast.makeText(this, "Busca «Health Connect» de Google en Play Store",
                            Toast.LENGTH_LONG).show();
                }
            }));
        stp.addView(tv(Steps.helpText(), 13, false, MUTED));
        stp.addView(tv("Tu actividad se usa como contexto: pasos, distancia, sesiones y calorías activas recientes empujan la predicción a la baja con prudencia (sin duplicar si ya registraste ejercicio), y salen en tu informe para el equipo médico. El dashboard completo está en Patrones.", 13, false, MUTED));

        // Ayuda
        LinearLayout help = section("ℹ️  Ayuda");
        help.addView(tv("LibreLink sigue siendo tu app principal: alarmas y datos para tu equipo médico. No la desinstales. El chat de comida estima y muestra el cálculo con tus valores; la decisión de pincharte es tuya.\n\nBatería: sin servicios permanentes; se actualiza sola cada 5 minutos por defecto (cada minuto solo si lo activas en «Pantalla de bloqueo y reloj») y al abrirla o tocar el widget.", 14, false, MUTED));
        // Acerca de / About: firma de autor
        LinearLayout about = section("✍️  Acerca de");
        about.addView(tv("Mi Diabetes · Versión 2.5", 16, true, TXT));
        about.addView(tv("Creada por Mario Berlanga (DekTool)", 15, true, ACCENT));
        about.addView(tv("Tu glucosa de un vistazo: widget, pantalla de bloqueo, barra de estado, banner en Android Auto y ordenador, vía tu cuenta seguidora de LibreLinkUp. Pensada para consumir muy poca batería, con colores por rango, predicción, insulina e hidratos activos, registro en segundos y chat de comidas.", 14, false, MUTED));
        about.addView(tv("App no oficial y complementaria: LibreLink sigue siendo tu app principal, con sus alarmas y el envío de datos a tu equipo médico. No la desinstales por usar esta.\n\n© 2026 Mario Berlanga (DekTool) · Licencia MIT", 14, false, MUTED));
        help.addView(ghostBtn("Desconectar y borrar credenciales", v -> {
            secure.clear(); getSharedPreferences("state", MODE_PRIVATE).edit().clear().apply();
            GlucoseWidget.updateAll(this); GlucoseGraphWidget.updateAll(this); GlucoseNotification.cancel(this); build();
        }));
        updateDashboard();
        // v2.5: al reconstruir (refresh/cámara) quedarse en la pestaña
        // donde estabas, no echarte a Inicio.
        showPage(currentTabIndex);
    }

    /** Registro rápido de un toque (inicio y pestaña Registro). */
    private void buildQuickCard(LinearLayout page){
        LinearLayout quick = card(); page.addView(quick);
        quick.addView(tv("⚡ Registro rápido", 17, true, TXT));
        LinearLayout row1 = chipRow(); quick.addView(row1);
        row1.addView(chip("🍞 15 g", v -> quickLog("carbs", 15, "rápido")));
        row1.addView(chip("🍞 30 g", v -> quickLog("carbs", 30, "rápido")));
        row1.addView(chip("🍞 45 g", v -> quickLog("carbs", 45, "rápido")));
        LinearLayout row2 = chipRow(); quick.addView(row2);
        row2.addView(chip("💉 " + HealthLog.rapidName(this) + " 1 u", v -> quickLog("rapid", 1, "")));
        row2.addView(chip("💉 " + HealthLog.rapidName(this) + " 2 u", v -> quickLog("rapid", 2, "")));
        row2.addView(chip("💉 " + HealthLog.rapidName(this) + " 4 u", v -> quickLog("rapid", 4, "")));
        row2.addView(chip("🌙 " + HealthLog.basalName(this) + " " + fmtNum(HealthLog.basalDose(this)) + " u",
                v -> quickLog("basal", HealthLog.basalDose(this), "")));
        LinearLayout row3 = chipRow(); quick.addView(row3);
        row3.addView(chip("🏃 Ejercicio", v -> quickLog("exercise", 0, "")));
        row3.addView(chip("🍺 Alcohol", v -> quickLog("context", 0, "Alcohol")));
        row3.addView(chip("🤒 Enfermo", v -> quickLog("context", 0, "Enfermedad")));
        LinearLayout row4 = chipRow(); quick.addView(row4);
        row4.addView(chip("😴 Mala noche", v -> quickLog("context", 0, "Mala noche")));
        row4.addView(chip("😖 Estrés", v -> quickLog("context", 0, "Estrés")));
        row4.addView(chip("🍔 Comida grasa", v -> quickLog("context", 0, "Comida grasa")));
        quick.addView(tv("Un toque y queda guardado con la hora. Editar/borrar en «Registro e historial».", 12, false, MUTED));


    }


    // ---------- Asistente personal de diabetes (v2.4) ----------
    private void buildAssistantCard(LinearLayout page){
        LinearLayout card = card(); page.addView(card);
        card.addView(tv("🤖  Tu asistente", 17, true, TXT));
        card.addView(explain("Mensajes para ti, aprendidos de tus correcciones, comidas, pasos y patrones. Solo diabetes: no cambio dosis ni ratio, y no sustituyo a tu equipo médico ni a LibreLink. "
            + (FoodChat.hasAiKey(this)
                ? "Con tu clave Gemini respondo conversando; tu contexto solo se envía cuando preguntas."
                : "Sin clave de IA funciono en local, con lo aprendido en tu móvil. Si pones tu clave Gemini en Ajustes, respondo conversando.")));
        assistantMessages = new LinearLayout(this);
        assistantMessages.setOrientation(LinearLayout.VERTICAL);
        card.addView(assistantMessages);
        refreshAssistant();
        assistantInput = field("Pregúntame: ¿cómo voy? ¿y mi noche? ¿ejercicio?",
                InputType.TYPE_CLASS_TEXT);
        card.addView(assistantInput);
        card.addView(btn("Preguntar a mi asistente", v -> askAssistant()));
        card.addView(ghostBtn("📤 Compartir resumen con Muse", v -> Assistant.share(this, null)));
        card.addView(tv("Compartir prepara un texto con tu resumen para enviarlo donde elijas (por ejemplo, pegarlo en tu chat con Muse). No hay conexión directa entre esta app y Muse: tú decides qué compartes y cuándo.", 12, false, MUTED));
    }
    private void refreshAssistant(){
        if (assistantMessages == null) return;
        assistantMessages.removeAllViews();
        for (String m : Assistant.messages(this)) {
            TextView t = tv(m, 14, false, TXT);
            t.setBackground(round(CARD2, 14));
            t.setPadding(dp(12), dp(9), dp(12), dp(9));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, dp(3), 0, dp(3)); t.setLayoutParams(lp);
            assistantMessages.addView(t);
        }
    }
    private void askAssistant(){
        String q = assistantInput == null ? "" : assistantInput.getText().toString().trim();
        if (q.isEmpty()) {
            Toast.makeText(this, "Escribe tu pregunta", Toast.LENGTH_SHORT).show();
            return;
        }
        TextView mine = tv("🙋 " + q, 14, true, ACCENT);
        assistantMessages.addView(mine);
        assistantInput.setText("");
        if (!FoodChat.hasAiKey(this)) {
            TextView ans = tv("🤖 " + Assistant.localAnswer(this, q), 14, false, TXT);
            ans.setBackground(round(CARD2, 14));
            ans.setPadding(dp(12), dp(9), dp(12), dp(9));
            assistantMessages.addView(ans);
            return;
        }
        final TextView ans = tv("🤖 Pensando…", 14, false, TXT);
        ans.setBackground(round(CARD2, 14));
        ans.setPadding(dp(12), dp(9), dp(12), dp(9));
        assistantMessages.addView(ans);
        final long t0 = System.currentTimeMillis();
        new Thread(() -> {
            try {
                String r = Assistant.askWithAi(this, q, phase -> runOnUiThread(() ->
                        ans.setText("🤖 " + phase + " · "
                                + ((System.currentTimeMillis() - t0) / 1000) + " s")));
                runOnUiThread(() -> ans.setText("🤖 " + r));
            } catch (Exception e) {
                runOnUiThread(() -> ans.setText("🤖 " + e.getMessage()
                        + "\nTe respondo en local: " + Assistant.localAnswer(this, q)));
            }
        }).start();
    }

    // ---------- Dashboard de actividad Health Connect (v2.4) ----------
    private void buildActivityDashboard(){
        if (activityDashboard == null) return;
        activityDashboard.removeAllViews();
        activityDashboard.addView(tv("🏃  Mi actividad", 19, true, TXT));
        activityDashboard.addView(tv("Google Fit → Health Connect → Mi Diabetes (solo lectura, un permiso por tipo).", 13, false, MUTED));
        long steps = Steps.todayCached(this);
        float dist = Steps.distKmToday(this);
        float ak = Steps.activeKcalToday(this), tk = Steps.totalKcalToday(this);
        long exMin = Steps.exerciseMinToday(this);
        float spdAvg = Steps.speedAvgKmh(this), spdMax = Steps.speedMaxKmh(this);
        if (!Steps.hasActivityData(this) && steps < 0) {
            activityDashboard.addView(tv(Steps.status(this) == Steps.UNAVAILABLE
                ? "Health Connect no está en este móvil: instálalo desde Play Store, conecta Google Fit y vuelve aquí (Ajustes → Actividad te lo explica paso a paso)."
                : "Aún sin datos de actividad. Pulsa «Conectar actividad», permite cada tipo en Health Connect y comprueba que Google Fit sincroniza con Health Connect.", 14, false, MUTED));
        } else {
            activityDashboard.addView(kpiRow(new String[][]{
                {steps >= 0 ? Steps.fmt(steps) : "—", "pasos hoy"},
                {dist >= 0 ? Steps.fmt1(dist) + " km" : "—", "distancia hoy"},
                {ak >= 0 ? String.valueOf(Math.round(ak)) : "—", "kcal activas"}}));
            activityDashboard.addView(kpiRow(new String[][]{
                {exMin >= 0 ? exMin + " min" : "—", "ejercicio hoy"},
                {tk >= 0 ? String.valueOf(Math.round(tk)) : "—", "kcal totales"},
                {Steps.sessionsCount7d(this) + "", "sesiones 7 días"}}));
            String inten = Steps.intensityLabel(this);
            activityDashboard.addView(tv("Intensidad de hoy: "
                    + (inten.isEmpty() ? "sin datos suficientes" : inten)
                    + "\n(Health Connect no da un dato directo de intensidad en esta librería: la estimamos con tus calorías activas y velocidad.)",
                    13, false, MUTED));
            activityDashboard.addView(tv("Velocidad hoy: "
                    + (spdAvg > 0 ? "media " + Steps.fmt1(spdAvg) + " km/h"
                            + (spdMax > 0 ? " · máxima " + Steps.fmt1(spdMax) + " km/h" : "")
                        : "sin dato (Fit o tu reloj no escriben velocidad en Health Connect; no pasa nada)"),
                    13, false, MUTED));
            long avg = Steps.avgDaily(this, 14);
            if (steps >= 0 && avg > 0)
                activityDashboard.addView(tv("Pasos: hoy " + Steps.fmt(steps)
                        + " frente a tu media de " + Steps.fmt(avg) + "/día (14 días).",
                        13, false, MUTED));
            activityDashboard.addView(fieldLabel("Distancia diaria (km, 14 días)"));
            ReportCharts.DailyBars distBars = new ReportCharts.DailyBars(this);
            distBars.set(Steps.dailyDistBars(this), dayLabels14());
            distBars.setScale(10f, " km");
            distBars.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(130)));
            activityDashboard.addView(distBars);
            String sessions = Steps.sessionsText(this);
            activityDashboard.addView(fieldLabel("Sesiones de ejercicio (7 días)"));
            activityDashboard.addView(tv(sessions.isEmpty()
                    ? "Ninguna sesión registrada en Health Connect esta semana. Si entrenas con Fit o tu reloj, comprueba que el ejercicio se sincroniza."
                    : sessions, 13, false, MUTED));
            long upd = Steps.actUpdatedAt(this);
            if (upd > 0) activityDashboard.addView(tv("Actualizado "
                    + new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(upd))
                    + " · tu actividad reciente ya cuenta en la predicción (con prudencia).",
                    12, false, MUTED));
        }
        activityDashboard.addView(tv("Permisos por tipo:\n" + Steps.permissionsText(this), 13, false, MUTED));
        activityDashboard.addView(btn("Conectar actividad (todos los tipos)", v -> connectSteps()));
        activityDashboard.addView(ghostBtn("Actualizar actividad ahora", v -> refreshSteps(true)));
        activityDashboard.addView(ghostBtn("Abrir Health Connect", v -> {
            Intent i = Steps.manageIntent(this);
            try { if (i != null) startActivity(i); else throw new Exception(); }
            catch (Exception e) {
                Toast.makeText(this, "No se pudo abrir Health Connect", Toast.LENGTH_LONG).show();
            }
        }));
    }
    private String[] dayLabels14(){
        String[] labs = new String[14];
        java.time.LocalDate today = java.time.LocalDate.now();
        for (int i = 0; i < 14; i++) {
            java.time.LocalDate d = today.minusDays(13 - i);
            labs[i] = String.format(Locale.getDefault(), "%02d/%02d",
                    d.getDayOfMonth(), d.getMonthValue());
        }
        return labs;
    }

    // ---------- Dashboard Mi patrón (v2.4) ----------
    private void buildPatternDashboard(){
        if (patternDashboard == null) return;
        patternDashboard.removeAllViews();
        patternDashboard.addView(tv("🧠  Mi patrón", 19, true, TXT));
        patternDashboard.addView(tv("Lo que la app va aprendiendo de tu diabetes en tu móvil.", 13, false, MUTED));
        Predictor.Stats st = Predictor.stats(this);
        Report.Period r14 = Report.period(this, 14);
        patternDashboard.addView(kpiRow(new String[][]{
            {st.tir24 >= 0 ? st.tir24 + "%" : "—", "en rango 24 h"},
            {st.tir7 >= 0 ? st.tir7 + "%" : "—", "en rango 7 días"},
            {st.mean24 >= 0 ? String.valueOf(st.mean24) : "—", "media 24 h"}}));
        if (r14.n > 0) {
            patternDashboard.addView(fieldLabel("En rango por franja (14 días)"));
            ReportCharts.HBars blocks = new ReportCharts.HBars(this);
            blocks.set(new String[]{"Mañana 6–12", "Tarde 12–19", "Noche 19–6"},
                    new int[]{r14.tirMorning, r14.tirAfternoon, r14.tirNight}, 100);
            patternDashboard.addView(blocks);
            patternDashboard.addView(fieldLabel("Tu perfil medio por hora (14 días)"));
            ReportCharts.HourlyProfile hourly = new ReportCharts.HourlyProfile(this);
            hourly.set(r14.hourlyMean);
            hourly.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(170)));
            patternDashboard.addView(hourly);
            ReportCharts.TirBar tir = new ReportCharts.TirBar(this);
            tir.set(r14.veryLow, r14.below, r14.tir, r14.above, r14.veryHigh);
            tir.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(76)));
            patternDashboard.addView(tir);
        }
        if (!st.lowBlock.isEmpty())
            patternDashboard.addView(tv("⬇ Más bajos: " + st.lowBlock, 14, false, TXT));
        if (!st.highBlock.isEmpty())
            patternDashboard.addView(tv("⬆ Más altos: " + st.highBlock, 14, false, TXT));
        patternDashboard.addView(tv(Predictor.patternText(this), 13, false, MUTED));
        patternDashboard.addView(ghostBtn("Actualizar mi patrón", v -> {
            refresh(); buildPatternDashboard(); refreshAssistant();
        }));
    }

    // ---------- Actividad Google Fit vía Health Connect (v2.4) ----------
    private String stepsHomeText(){
        long today = Steps.todayCached(this);
        if (today >= 0 || Steps.hasActivityData(this)) {
            String t = today >= 0 ? Steps.fmt(today) + " pasos hoy" : "Actividad de hoy";
            long avg = Steps.avgDaily(this, 14);
            if (today >= 0 && avg >= 0) t += " · media " + Steps.fmt(avg) + "/día";
            String act = Steps.activityShortLine(this);
            if (!act.isEmpty()) t += "\n" + act;
            long upd = Math.max(Steps.updatedAt(this), Steps.actUpdatedAt(this));
            if (upd > 0) t += "\nActualizado " + new SimpleDateFormat("HH:mm",
                    Locale.getDefault()).format(new Date(upd))
                    + " · Google Fit vía Health Connect";
            return t;
        }
        if (Steps.status(this) == Steps.UNAVAILABLE)
            return "Health Connect no está en este móvil: instálalo desde Play Store y conecta Google Fit (Ajustes → Pasos te lo explica).";
        if (Steps.status(this) == Steps.UPDATE_REQUIRED)
            return "Health Connect necesita actualizarse en Play Store para leer tus pasos de Google Fit.";
        if (!Steps.grantedCached(this))
            return "Conecta tu actividad de Google Fit (pasos, distancia, ejercicio, calorías): te sirve de contexto para la predicción y sale en el informe.";
        return "Aún sin actividad de hoy: revisa que Google Fit sincronice con Health Connect (Ajustes → Actividad).";
    }
    private String stepsStatusText(){
        StringBuilder b = new StringBuilder();
        int st = Steps.status(this);
        b.append(st == Steps.AVAILABLE ? "Health Connect disponible ✓"
                : st == Steps.UPDATE_REQUIRED ? "Health Connect necesita actualización en Play Store."
                : "Health Connect no disponible en este móvil (en Android 13 se instala desde Play Store).");
        b.append("\nPermisos por tipo:\n").append(Steps.permissionsText(this));
        long today = Steps.todayCached(this);
        if (today >= 0) b.append("\nHoy: ").append(Steps.fmt(today)).append(" pasos.");
        String act = Steps.activityShortLine(this);
        if (!act.isEmpty()) b.append("\n").append(act).append(".");
        String err = Steps.lastError(this);
        if (!err.isEmpty() && today < 0) b.append("\n").append(err);
        b.append("\n").append(Steps.diagnosticText(this));
        return b.toString();
    }
    private void updateStepsUi(){
        if (stepsHomeLine != null) stepsHomeLine.setText(stepsHomeText());
        if (stepsStatusLine != null) stepsStatusLine.setText(stepsStatusText());
    }
    private void connectSteps(){
        int st = Steps.status(this);
        if (st == Steps.UNAVAILABLE) {
            Toast.makeText(this, "Instala Health Connect de Google desde Play Store y vuelve aquí",
                    Toast.LENGTH_LONG).show();
            try { startActivity(Steps.installIntent()); } catch (Exception ignored) {}
            return;
        }
        if (st == Steps.UPDATE_REQUIRED) {
            Toast.makeText(this, "Actualiza Health Connect en Play Store y vuelve aquí",
                    Toast.LENGTH_LONG).show();
            try { startActivity(Steps.installIntent()); } catch (Exception ignored) {}
            return;
        }
        Intent i = Steps.permissionIntentAll(this);
        if (i == null) {
            Toast.makeText(this, "No se pudo abrir Health Connect", Toast.LENGTH_LONG).show();
            return;
        }
        try { startActivityForResult(i, 43); }
        catch (Exception e) {
            Toast.makeText(this, "No se pudo abrir la pantalla de permiso de Health Connect",
                    Toast.LENGTH_LONG).show();
        }
    }
    private void refreshSteps(boolean userInitiated){
        new Thread(() -> {
            Steps.Fetch f = Steps.fetch(this);
            Steps.ActivityFetch af = Steps.fetchActivity(this);
            runOnUiThread(() -> {
                updateStepsUi(); updateDashboard();
                if (f.ok || af.ok) {
                    if (reportDashboard != null) buildReportDashboard();
                    buildActivityDashboard();
                }
                if (userInitiated)
                    Toast.makeText(this, (f.ok || af.ok)
                            ? "👣 " + Steps.fmt(Math.max(0, f.today)) + " pasos hoy"
                                + (Steps.activityShortLine(this).isEmpty() ? ""
                                    : " · " + Steps.activityShortLine(this))
                            : (!f.error.isEmpty() ? f.error : af.error),
                            Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    // ---------- Informe dashboard para el equipo médico (v2.3) ----------
    private LinearLayout kpiRow(String[][] kpis){
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.setMargins(0, dp(6), 0, dp(6)); row.setLayoutParams(rlp);
        for (String[] k : kpis) {
            LinearLayout mini = new LinearLayout(this); mini.setOrientation(LinearLayout.VERTICAL);
            mini.setBackground(round(CARD2, 14));
            mini.setPadding(dp(10), dp(10), dp(10), dp(10));
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, -2, 1);
            mlp.setMargins(dp(3), 0, dp(3), 0); mini.setLayoutParams(mlp);
            TextView val = tv(k[0], 24, true, TXT); val.setGravity(Gravity.CENTER);
            TextView lab = tv(k[1], 12, false, MUTED); lab.setGravity(Gravity.CENTER);
            mini.addView(val); mini.addView(lab); row.addView(mini);
        }
        return row;
    }
    private void buildReportDashboard(){
        if (reportDashboard == null) return;
        reportDashboard.removeAllViews();
        reportDashboard.addView(tv("📋  Informe para mi equipo médico", 19, true, TXT));
        String pname = GlucoseNotification.patientName(this);
        reportDashboard.addView(tv((pname.isEmpty() ? "" : pname + " · ")
                + "Sensor Libre 2 vía LibreLinkUp · rango " + RangeColors.low(this)
                + "–" + RangeColors.high(this) + " mg/dL", 13, false, MUTED));
        LinearLayout periodRow = chipRow(); reportDashboard.addView(periodRow);
        for (int d : new int[]{7, 14, 30}) {
            final int days = d;
            Button b = chip((reportDays == d ? "● " : "") + d + " días", v -> {
                reportDays = days; buildReportDashboard();
            });
            periodRow.addView(b);
        }
        Report.Period r = Report.period(this, reportDays);
        if (r.n == 0) {
            reportDashboard.addView(tv("Aún sin datos suficientes en este periodo: deja la app unos días y el informe se rellena solo.", 14, false, MUTED));
        } else {
            reportDashboard.addView(kpiRow(new String[][]{
                {r.tir + "%", "en rango"},
                {String.valueOf(r.mean), "media mg/dL"},
                {String.format(Locale.getDefault(), "%.1f%%", r.gmi), "GMI"}}));
            reportDashboard.addView(kpiRow(new String[][]{
                {r.below + "%", "bajo"},
                {r.above + "%", "alto"},
                {String.valueOf(r.hypos), "bajadas"}}));
            reportDashboard.addView(tv("Variabilidad " + Math.round(r.cv)
                    + "% (desviación " + Math.round(r.sd) + " mg/dL) · muy bajo "
                    + r.veryLow + "% · muy alto " + r.veryHigh + "%", 13, false, MUTED));
            ReportCharts.TirBar tir = new ReportCharts.TirBar(this);
            tir.set(r.veryLow, r.below, r.tir, r.above, r.veryHigh);
            tir.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(76)));
            reportDashboard.addView(tir);
            reportDashboard.addView(fieldLabel("En rango por franja"));
            ReportCharts.HBars blocks = new ReportCharts.HBars(this);
            blocks.set(new String[]{"Mañana 6–12", "Tarde 12–19", "Noche 19–6"},
                    new int[]{r.tirMorning, r.tirAfternoon, r.tirNight}, 100);
            reportDashboard.addView(blocks);
            reportDashboard.addView(fieldLabel("Perfil medio por hora"));
            ReportCharts.HourlyProfile hourly = new ReportCharts.HourlyProfile(this);
            hourly.set(r.hourlyMean);
            hourly.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(170)));
            reportDashboard.addView(hourly);
        }
        // Insulina e hidratos registrados
        double[] avg = HealthLog.dailyAverages(this, reportDays);
        reportDashboard.addView(fieldLabel("💉 Insulina e hidratos registrados"));
        if (avg[3] > 0)
            reportDashboard.addView(tv(String.format(Locale.getDefault(),
                    "%s %.1f u/día · %s %.1f u/día · hidratos %.0f g/día · %d días con registro",
                    HealthLog.rapidName(this), avg[0], HealthLog.basalName(this), avg[1],
                    avg[2], (int) avg[3]), 14, false, TXT));
        else
            reportDashboard.addView(tv("Sin registros todavía: con el registro rápido salen aquí tu insulina e hidratos medios.", 13, false, MUTED));
        // Pasos
        reportDashboard.addView(fieldLabel("👣 Pasos (Google Fit)"));
        if (Steps.hasDailyData(this)) {
            long today = Steps.todayCached(this), avgSteps = Steps.avgDaily(this, 14);
            reportDashboard.addView(tv((today >= 0 ? "Hoy " + Steps.fmt(today) + " · " : "")
                    + (avgSteps >= 0 ? "media " + Steps.fmt(avgSteps) + "/día (14 días)" : ""),
                    14, false, TXT));
            java.util.LinkedHashMap<String, Long> series = Steps.dailySeries(this);
            long[] vals = new long[series.size()];
            String[] labs = new String[series.size()];
            int i = 0;
            for (java.util.Map.Entry<String, Long> e : series.entrySet()) {
                vals[i] = e.getValue();
                labs[i] = e.getKey().substring(8) + "/" + e.getKey().substring(5, 7);
                i++;
            }
            ReportCharts.DailyBars bars = new ReportCharts.DailyBars(this);
            bars.set(vals, labs);
            bars.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(130)));
            reportDashboard.addView(bars);
        } else {
            reportDashboard.addView(tv("Sin datos de pasos: conecta Google Fit vía Health Connect en Ajustes → Pasos y saldrán aquí.", 13, false, MUTED));
        }
        reportDashboard.addView(fieldLabel("En qué fijarse"));
        for (String s : Report.improvements(this))
            reportDashboard.addView(tv("· " + s, 13, false, MUTED));
        reportDashboard.addView(btn("Compartir informe (texto)", v -> Report.share(this)));
        reportDashboard.addView(ghostBtn("Compartir informe como imagen", v -> shareReportImage()));
        reportDashboard.addView(ghostBtn("Actualizar informe", v -> {
            refresh(); refreshSteps(false); buildReportDashboard();
        }));
    }
    /** Renderiza el dashboard a imagen y lo comparte (para el equipo médico). */
    private void shareReportImage(){
        try {
            int width = reportDashboard.getWidth();
            if (width <= 0) width = getResources().getDisplayMetrics().widthPixels - dp(36);
            reportDashboard.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int height = reportDashboard.getMeasuredHeight();
            reportDashboard.layout(0, 0, width, height);
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                    width, height, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(bmp);
            canvas.drawColor(BG);
            reportDashboard.draw(canvas);
            java.io.File dir = new java.io.File(getCacheDir(), "informes");
            dir.mkdirs();
            java.io.File file = new java.io.File(dir, "informe-mi-diabetes.png");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
            }
            android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", file);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("image/png");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.putExtra(Intent.EXTRA_SUBJECT, "Informe Mi Diabetes");
            i.putExtra(Intent.EXTRA_TEXT, Report.text(this));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Compartir informe"));
            buildReportDashboard(); // re-layout normal tras renderizar fuera de pantalla
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo crear la imagen; comparte el texto",
                    Toast.LENGTH_LONG).show();
        }
    }

    /** Perspectiva, IOB/COB con hora de agotamiento y resumen del día. */
    private void updateDashboard(){
        if (outlookLine == null) return;
        String[] out = Predictor.outlook(this);
        outlookLine.setText("Próximas 2 horas: " + out[0]);
        nightLine.setText("Noche: " + out[1]);
        SimpleDateFormat hf = new SimpleDateFormat("HH:mm", Locale.getDefault());
        double iob = HealthLog.iob(this), cob = HealthLog.cob(this);
        long iobClear = HealthLog.iobClearsAt(this), cobClear = HealthLog.cobClearsAt(this);
        iobCardLine.setText(String.format(Locale.getDefault(), "%.1f U", iob)
            + (iobClear > 0 ? "   ·   se agota ≈ " + hf.format(new Date(iobClear)) : ""));
        cobCardLine.setText("🍞 Hidratos activos: " + String.format(Locale.getDefault(), "%.0f g", cob)
            + (cobClear > 0 ? " · se agotan ≈ " + hf.format(new Date(cobClear)) : "")
            + "\n🌙 " + HealthLog.basalName(this) + ": "
            + String.format(Locale.getDefault(), "%.1f u", HealthLog.basalActive(this))
            + " activas (habitual " + fmtNum(HealthLog.basalDose(this)) + " u a las "
            + HealthLog.basalTime(this) + ")");
        updateStepsUi();
        refreshAssistant();
        Predictor.Stats st = Predictor.stats(this);
        double[] today = HealthLog.todayTotals(this);
        dayLine.setText((st.tir24 >= 0 ? "En rango 24 h: " + st.tir24 + "%" : "En rango 24 h: aprendiendo")
            + (st.mean24 >= 0 ? " · media " + st.mean24 + " mg/dL" : "")
            + "\nHoy: 💉 " + fmtNum((float) today[0]) + " u rápida · 🌙 "
            + fmtNum((float) today[1]) + " u " + HealthLog.basalName(this)
            + " · 🍞 " + fmtNum((float) today[2]) + " g"
            + (today[3] > 0 ? " · 📌 " + (int) today[3] + " contexto(s)" : ""));
    }



    // ---------- Chat de comida (v2.2) ----------
    private TextView addChatBubble(String text, boolean mine){
        if (chatMessages == null) return null;
        TextView t = tv(text, 15, false, mine ? 0xFF082F49 : TXT);
        t.setBackground(round(mine ? ACCENT : CARD2, 16));
        t.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.gravity = mine ? Gravity.END : Gravity.START;
        lp.setMargins(mine ? dp(40) : 0, dp(4), mine ? 0 : dp(40), dp(4));
        t.setLayoutParams(lp); chatMessages.addView(t);
        return t;
    }
    private void takePhoto(){
        currentTabIndex = 1; // Registro: al volver de la cámara, quedarse aquí
        try { startActivityForResult(new Intent("android.media.action.IMAGE_CAPTURE"), 41); }
        catch (Exception e) { Toast.makeText(this, "No se pudo abrir la cámara", Toast.LENGTH_SHORT).show(); }
    }
    private void pickPhoto(){
        currentTabIndex = 1;
        try {
            Intent i = new Intent(Intent.ACTION_PICK,
                android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            startActivityForResult(i, 42);
        } catch (Exception e) { Toast.makeText(this, "No se pudo abrir la galería", Toast.LENGTH_SHORT).show(); }
    }
    @Override protected void onActivityResult(int req, int res, Intent data){
        super.onActivityResult(req, res, data);
        if (req == 43) { // permisos de actividad de Health Connect (por tipo)
            int n = Steps.parsePermissionResultAll(this, res, data);
            Toast.makeText(this, n > 0
                    ? "Actividad conectada ✓ (" + n + " de " + Steps.ACTIVITY_PERMS.length + " tipos)"
                    : "Sin permisos de actividad: puedes darlos en Ajustes → Actividad",
                    Toast.LENGTH_LONG).show();
            if (n > 0) refreshSteps(true);
            else { updateStepsUi(); buildActivityDashboard(); }
            return;
        }
        if (req == 41 || req == 42) showPage(1); // foto: quedarse en Registro
        if (res != RESULT_OK || data == null) return;
        try {
            android.graphics.Bitmap bmp = null;
            if (req == 41 && data.getExtras() != null)
                bmp = (android.graphics.Bitmap) data.getExtras().get("data");
            else if (req == 42 && data.getData() != null)
                bmp = decodeSampled(data.getData(), 1024);
            if (bmp == null) return;
            int max = 1024;
            if (bmp.getWidth() > max || bmp.getHeight() > max) {
                float sc = Math.min((float) max / bmp.getWidth(), (float) max / bmp.getHeight());
                bmp = android.graphics.Bitmap.createScaledBitmap(bmp,
                        Math.round(bmp.getWidth() * sc), Math.round(bmp.getHeight() * sc), true);
            }
            chatPhoto = bmp;
            if (chatPhotoView != null) {
                chatPhotoView.setImageBitmap(bmp);
                chatPhotoView.setVisibility(View.VISIBLE);
            }
            addChatBubble("📷 Foto adjunta. Pulsa «Analizar comida» cuando quieras.", true);
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo cargar la foto", Toast.LENGTH_SHORT).show();
        }
    }
    /** Decodifica la foto ya reducida: abrir una foto de 12 MP entera
     *  tardaba y gastaba memoria; para estimar basta ~1024 px. */
    private android.graphics.Bitmap decodeSampled(android.net.Uri uri, int maxPx){
        try {
            android.graphics.BitmapFactory.Options bounds =
                    new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (java.io.InputStream is = getContentResolver().openInputStream(uri)) {
                android.graphics.BitmapFactory.decodeStream(is, null, bounds);
            }
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx)
                sample *= 2;
            android.graphics.BitmapFactory.Options opts =
                    new android.graphics.BitmapFactory.Options();
            opts.inSampleSize = sample;
            try (java.io.InputStream is = getContentResolver().openInputStream(uri)) {
                return android.graphics.BitmapFactory.decodeStream(is, null, opts);
            }
        } catch (Exception e) { return null; }
    }
    private void analyzeFood(){
        String text = chatInput == null ? "" : chatInput.getText().toString().trim();
        if (text.isEmpty() && chatPhoto == null) {
            Toast.makeText(this, "Escribe qué vas a comer o adjunta una foto", Toast.LENGTH_SHORT).show();
            return;
        }
        addChatBubble(text.isEmpty() ? "📷 (foto del plato)" : text, true);
        final android.graphics.Bitmap photo = chatPhoto;
        // Caché primero (v2.4): plato/foto ya conocido = respuesta inmediata.
        new Thread(() -> {
            FoodChat.Estimate cached = FoodChat.cachedEstimate(this, text, photo);
            if (cached != null) {
                runOnUiThread(() -> {
                    addChatBubble("⚡ Plato conocido: te respondo al instante desde tu caché, sin llamar a la IA. Corrige los gramos si hoy es distinto.", false);
                    showFoodEstimate(cached);
                });
                return;
            }
            runOnUiThread(() -> analyzeFoodRemote(text, photo));
        }).start();
    }
    private void analyzeFoodRemote(String text, android.graphics.Bitmap photo){
        if (FoodChat.hasAiKey(this)) {
            final TextView progress = addChatBubble("⏳ Analizando… · 0 s", false);
            final long t0 = System.currentTimeMillis();
            final String[] phase = {"Analizando con tu IA…"};
            final boolean[] done = {false};
            final android.os.Handler handler =
                    new android.os.Handler(android.os.Looper.getMainLooper());
            Runnable ticker = new Runnable(){
                @Override public void run(){
                    if (done[0] || progress == null) return;
                    long secs = (System.currentTimeMillis() - t0) / 1000;
                    progress.setText("⏳ " + phase[0] + " · " + secs + " s");
                    handler.postDelayed(this, 500);
                }
            };
            handler.post(ticker);
            new Thread(() -> {
                try {
                    FoodChat.Estimate e = FoodChat.analyzeWithAi(this, text, photo,
                            ph -> phase[0] = ph);
                    long secs = Math.max(1,
                            Math.round((System.currentTimeMillis() - t0) / 1000.0));
                    runOnUiThread(() -> {
                        done[0] = true;
                        if (progress != null)
                            progress.setText("✓ Analizado en " + secs + " s"
                                    + (e.fromCache ? " (caché)" : " con Gemini"));
                        showFoodEstimate(e);
                    });
                } catch (Exception ex) {
                    runOnUiThread(() -> {
                        done[0] = true;
                        if (progress != null) progress.setText("🤖 " + ex.getMessage());
                        addChatBubble("Te estimo por el texto mientras tanto:", false);
                        showFoodEstimate(FoodChat.estimateFromText(this,
                                text.isEmpty() ? "comida" : text));
                    });
                }
            }).start();
        } else {
            if (photo != null && text.isEmpty())
                addChatBubble("Sin clave de IA no puedo reconocer la foto: dime qué es el plato y te lo estimo por el texto, o pon tu clave gratuita en Ajustes → Chat de comida.", false);
            showFoodEstimate(FoodChat.estimateFromText(this, text.isEmpty() ? "comida" : text));
        }
    }
    private void showFoodEstimate(FoodChat.Estimate e){
        chatEstimate = e;
        addChatBubble("🍽 " + (e.name.isEmpty() ? "Tu comida" : e.name)
            + "\nHidratos estimados: " + Math.round(e.low) + "–" + Math.round(e.high)
            + " g (punto medio " + Math.round(e.grams) + " g)"
            + (e.detail.isEmpty() ? "" : "\n" + e.detail)
            + "\nCorrige los gramos si tú lo ves distinto: aprenderé tu valor para este plato.", false);
        chatResultBox.removeAllViews(); chatResultBox.setVisibility(View.VISIBLE);
        chatGramsSlider = sliderField("Hidratos que confirmas",
            "Ajusta a lo que tú creas que lleva el plato. Tu corrección se recuerda para este plato.",
            0, 150, (float) e.grams, 5, "g");
        chatResultBox.addView(chatGramsSlider);
        chatCalcLine = tv("", 14, false, TXT); chatResultBox.addView(chatCalcLine);
        chatUnitsSlider = sliderField("Unidades de " + HealthLog.rapidName(this) + " que te pondrás",
            "Puedes cambiarlas: la decisión es tuya. Se registra lo que dejes aquí.",
            0, 20, 0, 0.5f, "u");
        chatResultBox.addView(chatUnitsSlider);
        ((SeekBar) chatGramsSlider.getChildAt(2)).setOnSeekBarChangeListener(
            new SeekBar.OnSeekBarChangeListener(){
                public void onProgressChanged(SeekBar b, int prog, boolean user){
                    float g = prog * 5f;
                    ((float[]) chatGramsSlider.getTag())[0] = g;
                    ((TextView) chatGramsSlider.getChildAt(0))
                        .setText("Hidratos que confirmas:  " + Math.round(g) + " g");
                    updateFoodCalc(g);
                }
                public void onStartTrackingTouch(SeekBar b){}
                public void onStopTrackingTouch(SeekBar b){}
            });
        updateFoodCalc((float) e.grams);
        chatResultBox.addView(btn("Registrar gramos y unidades", v -> registerFood(true)));
        chatResultBox.addView(ghostBtn("Registrar solo los gramos", v -> registerFood(false)));
        chatResultBox.addView(ghostBtn("📤 Compartir esta comida con Muse", v -> {
            float g = sliderVal(chatGramsSlider);
            float u = sliderVal(chatUnitsSlider);
            String meal = (e.name.isEmpty() ? "Comida" : e.name) + ": ≈" + Math.round(g)
                    + " g de hidratos (estimación " + Math.round(e.low) + "–"
                    + Math.round(e.high) + " g)"
                    + (u > 0 ? ", cálculo " + fmtNum(u) + " u de "
                        + HealthLog.rapidName(this) : "")
                    + (e.detail.isEmpty() ? "" : ". " + e.detail);
            Assistant.share(this, meal);
        }));
        chatResultBox.addView(tv("Esto es una estimación con margen, no una orden: tú decides cuánto te pinchas. Nada se ha registrado todavía.", 12, true, 0xFFFBBF24));
    }
    private void updateFoodCalc(float grams){
        if (chatCalcLine == null) return;
        int glucose = getSharedPreferences("state", MODE_PRIVATE).getInt("lastValue", 0);
        long lastTime = getSharedPreferences("state", MODE_PRIVATE).getLong("lastTime", 0);
        if (System.currentTimeMillis() - lastTime > 30 * 60000L) glucose = 0;
        FoodChat.Dose d = FoodChat.dose(this, grams, glucose);
        if (d == null) {
            chatCalcLine.setText("Sin tu ratio y sensibilidad guardados no calculo unidades (no me los invento). Guárdalos en Ajustes → Mis insulinas o → 💬 Chat de comida e IA, o registra solo los gramos.");
            return;
        }
        chatCalcLine.setText("🧮 Cálculo paso a paso (glucosa "
            + (glucose > 0 ? glucose + " mg/dL" : "sin lectura reciente") + "):\n" + d.steps);
        ((float[]) chatUnitsSlider.getTag())[0] = (float) d.total;
        ((SeekBar) chatUnitsSlider.getChildAt(2)).setProgress(Math.round((float) d.total / 0.5f));
    }
    private void registerFood(boolean withUnits){
        if (chatEstimate == null) return;
        float grams = sliderVal(chatGramsSlider);
        float units = withUnits ? sliderVal(chatUnitsSlider) : 0;
        String name = chatEstimate.name.isEmpty() ? "comida" : chatEstimate.name;
        if (grams > 0) {
            HealthLog.add(this, "carbs", grams, name);
            FoodChat.learnCorrection(this, chatEstimate, grams);
        }
        if (units > 0) HealthLog.add(this, "rapid", units, "");
        Predictor.recompute(this); afterFetch(); showLogs(); updateIobLine(); updateDashboard();
        addChatBubble("✓ Registrado: " + Math.round(grams) + " g"
            + (units > 0 ? " y " + fmtNum(units) + " u de " + HealthLog.rapidName(this) : "")
            + " (" + name + "). Lo recordaré para la próxima vez.", false);
        chatResultBox.setVisibility(View.GONE);
        chatPhoto = null; chatPhotoView.setVisibility(View.GONE);
        chatInput.setText(""); chatEstimate = null;
        Toast.makeText(this, "Registrado ✓", Toast.LENGTH_SHORT).show();
    }

    private LinearLayout chipRow(){
        LinearLayout r = new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(4), 0, dp(4)); return r;
    }
    private Button chip(String label, View.OnClickListener l){
        Button b = new Button(this); b.setText(label); b.setAllCaps(false);
        b.setTextSize(15); b.setTextColor(TXT); b.setBackground(round(CARD2, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1);
        lp.setMargins(dp(3), 0, dp(3), 0); b.setLayoutParams(lp);
        b.setOnClickListener(l); return b;
    }
    private double parseD(String s){
        try { return Double.parseDouble(s.trim().replace(",", ".")); } catch (Exception e) { return 0; }
    }
    private EditText numField(String label, float value){
        EditText e = field(label, InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setText(String.valueOf(value).replace(".0", "")); return e;
    }
    private void quickLog(String type, double amount, String note){
        HealthLog.add(this, type, amount, note);
        Predictor.recompute(this); afterFetch(); showLogs(); updateIobLine(); updateDashboard();
        Toast.makeText(this, "Guardado ✓", Toast.LENGTH_SHORT).show();
    }
    private void basalDialog(){
        EditText e = field("Unidades de " + HealthLog.basalName(this),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setText(fmtNum(HealthLog.basalDose(this)));
        new android.app.AlertDialog.Builder(this)
            .setTitle("🌙 Insulina lenta")
            .setView(e)
            .setPositiveButton("Guardar", (d, w) -> {
                double u = parseD(e.getText().toString());
                if (u > 0) quickLog("basal", u, "");
            })
            .setNegativeButton("Cancelar", null).show();
    }
    private void editLogDialog(int idx){
        try {
            org.json.JSONObject o = HealthLog.entries(this).getJSONObject(idx);
            LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(20), dp(10), dp(20), 0);
            EditText amt = field("Cantidad", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            amt.setText(String.valueOf(o.optDouble("amount", 0)).replace(".0", ""));
            EditText note = field("Nota", InputType.TYPE_CLASS_TEXT);
            note.setText(o.optString("note", ""));
            box.addView(tv(HealthLog.describe(this, o), 15, true, 0xFF111111));
            box.addView(amt); box.addView(note);
            new android.app.AlertDialog.Builder(this)
                .setTitle("Editar registro").setView(box)
                .setPositiveButton("Guardar", (d, w) -> {
                    HealthLog.editAt(this, idx, parseD(amt.getText().toString()), note.getText().toString());
                    Predictor.recompute(this); afterFetch(); showLogs(); updateIobLine();
                })
                .setNeutralButton("Borrar", (d, w) -> {
                    HealthLog.deleteAt(this, idx);
                    Predictor.recompute(this); afterFetch(); showLogs(); updateIobLine();
                })
                .setNegativeButton("Cancelar", null).show();
        } catch (Exception ignored) {}
    }
    private void saveAlarms(LinearLayout al){
        try {
            LinearLayout[] f = (LinearLayout[]) al.getTag();
            // Los interruptores son los hijos 1..4 de la sección
            boolean sound = ((Switch) al.getChildAt(2)).isChecked();
            boolean vibrate = ((Switch) al.getChildAt(3)).isChecked();
            boolean quiet = ((Switch) al.getChildAt(4)).isChecked();
            Alarms.save(this, sound, vibrate, quiet,
                Math.round(sliderVal(f[0])), Math.round(sliderVal(f[1])),
                Math.round(sliderVal(f[2])) % 24, Math.round(sliderVal(f[3])));
        } catch (Exception ignored) {}
    }
    private void updateIobLine(){
        if (iobLine == null) return;
        String t = HealthLog.iobCobText(this);
        double basal = HealthLog.basalActive(this);
        if (basal >= 0.1) t += (t.isEmpty() ? "" : " · ")
            + String.format(Locale.getDefault(), "🌙 %.1f u basal activa", basal);
        iobLine.setText(t);
        iobLine.setVisibility(t.isEmpty() ? View.GONE : View.VISIBLE);
    }
    private interface SwitchAction { void run(boolean on); }
    private Switch switchRow(String label, boolean checked, SwitchAction action){
        Switch sw = new Switch(this);
        sw.setText(label); sw.setTextColor(TXT); sw.setTextSize(15);
        sw.setPadding(0, dp(8), 0, dp(8));
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener((b, on) -> action.run(on));
        return sw;
    }
    private void pinWidget(Class<?> widgetClass){
        try {
            android.appwidget.AppWidgetManager m = android.appwidget.AppWidgetManager.getInstance(this);
            if (m.isRequestPinAppWidgetSupported()) {
                boolean ok = m.requestPinAppWidget(new ComponentName(this, widgetClass), null, null);
                if (ok) return;
            }
        } catch (Exception ignored) {}
        Toast.makeText(this, "Tu launcher no lo permite desde aquí: pulsación larga en inicio → Widgets → Mi Diabetes", Toast.LENGTH_LONG).show();
    }
    private void addQsTile(){
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            try {
                android.app.StatusBarManager sbm = (android.app.StatusBarManager)
                        getSystemService("statusbar");
                sbm.requestAddTileService(new ComponentName(this, GlucoseTileService.class),
                        "Glucosa", android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_tile),
                        getMainExecutor(), result -> {});
                return;
            } catch (Exception ignored) {}
        }
        Toast.makeText(this, "Baja el panel dos veces → editar (lápiz) → arrastra «Glucosa»", Toast.LENGTH_LONG).show();
    }
    private void openNotifSettings(){
        try {
            Intent i = new Intent("android.settings.APP_NOTIFICATION_SETTINGS");
            i.putExtra("android.provider.extra.APP_PACKAGE", getPackageName());
            startActivity(i);
        } catch (Exception e) {
            try { startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS",
                    android.net.Uri.parse("package:" + getPackageName()))); }
            catch (Exception ignored) {}
        }
    }
    private void openPromotionSettings(){
        try {
            Intent i = new Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS");
            i.putExtra("android.provider.extra.APP_PACKAGE", getPackageName());
            startActivity(i);
        } catch (Exception ignored) {}
    }

    private String batteryStatus(){
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            boolean exempt = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
            return "Batería: " + (exempt ? "sin restricciones (bien, no se dormirá)"
                                         : "con restricciones (el fabricante puede dormirla)");
        } catch (Exception e) { return "Batería: no se pudo comprobar."; }
    }
    private void openBatterySettings(){
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Intent i = new Intent("android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
                        android.net.Uri.parse("package:" + getPackageName()));
                startActivity(i); return;
            }
        } catch (Exception ignored) {}
        // Ya exenta o el fabricante bloquea el diálogo: ajustes de la app
        try { startActivity(new Intent("android.settings.APPLICATION_DETAILS_SETTINGS",
                android.net.Uri.parse("package:" + getPackageName()))); }
        catch (Exception ignored) {}
    }
    private void askNotifPermission(){
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 5);
    }
    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res){
        super.onRequestPermissionsResult(code, perms, res);
        GlucoseNotification.update(this);
    }
    private EditText limField(String label, int value){
        EditText e = field(label, InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(value)); return e;
    }
    private void afterFetch(){
        GlucoseWidget.updateAll(this);
        GlucoseGraphWidget.updateAll(this);
        GlucoseTileService.requestUpdate(this);
        GlucoseNotification.update(this);
        GlucoseMediaService.update(this); // solo modo Música y coche conectado
        QuickLogWidget.updateAll(this);
        Alarms.check(this);
        CarMessaging.check(this);
        BubbleService.refresh();
    }
    private void refresh(){
        if (status != null) status.setText("Actualizando…");
        new Thread(() -> {
            try {
                LibreApi.Reading r = api.fetch();
                runOnUiThread(() -> { showReading(r); afterFetch(); });
            } catch (Exception e) {
                runOnUiThread(() -> { if (status != null) status.setText("Error: " + e.getMessage()); });
            }
        }).start();
    }
    private void showReading(LibreApi.Reading r){
        if (bigValue == null) return;
        int color = RangeColors.color(this, r.value, r.trend, r.delta);
        bigValue.setText(r.value + " " + LibreApi.arrow(r.trend));
        bigValue.setTextColor(color);
        heroState.setText(RangeColors.dot(this, r.value, r.trend, r.delta) + "  "
                + RangeColors.label(this, r.value, r.trend, r.delta).toUpperCase(Locale.getDefault()));
        heroState.setTextColor(color);
        String hora = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(r.timeMillis));
        long min = (System.currentTimeMillis() - r.timeMillis) / 60000;
        detail.setText("mg/dL · " + (r.delta > 0 ? "+" + r.delta : r.delta)
                + " en 15 min · lectura " + hora + (min > 1 ? " (hace " + min + " min)" : ""));
        int p15 = Predictor.predict15(this), p30 = Predictor.predict30(this);
        String warn = Predictor.warning(this, r.value);
        predLine.setText(p15 > 0 ? "En 15 min ≈ " + p15 + " · en 30 min ≈ " + p30
                + (warn.isEmpty() ? "" : "\n⚠ " + warn) : "");
        predLine.setTextColor(warn.isEmpty() ? 0xFF9FB3A8 : RangeColors.YELLOW);
        updateIobLine();
        lastGraph = r.graph;
        chart.setData(Predictor.historyPoints(this));
        updateDashboard();
        if (status != null) status.setText("");
    }
    private void saveLog(String carbs, String insulin, String note){
        try {
            SharedPreferences p = getSharedPreferences("logs", MODE_PRIVATE);
            JSONArray a = new JSONArray(p.getString("entries", "[]"));
            JSONObject o = new JSONObject(); o.put("t", System.currentTimeMillis());
            o.put("carbs", carbs); o.put("insulin", insulin); o.put("note", note);
            JSONArray n = new JSONArray(); n.put(o);
            for (int i = 0; i < a.length(); i++) n.put(a.get(i));
            p.edit().putString("entries", n.toString()).apply();
        } catch (Exception ignored) {}
    }
    private void showLogs(){
        if (logList == null) return; logList.removeAllViews();
        try {
            JSONArray a = new JSONArray(getSharedPreferences("logs", MODE_PRIVATE).getString("entries", "[]"));
            SimpleDateFormat f = new SimpleDateFormat("dd/MM HH:mm", Locale.getDefault());
            for (int i = 0; i < Math.min(a.length(), 30); i++) {
                JSONObject o = a.getJSONObject(i);
                StringBuilder s = new StringBuilder(f.format(new Date(o.getLong("t"))));
                if (!o.optString("carbs").isEmpty()) s.append(" · ").append(o.optString("carbs")).append(" g HC");
                if (!o.optString("insulin").isEmpty()) s.append(" · ").append(o.optString("insulin")).append(" u");
                TextView row = tv(f.format(new Date(o.getLong("t"))) + "  " + HealthLog.describe(this, o), 14, false, TXT);
                row.setPadding(dp(4), dp(8), dp(4), dp(8));
                final int idx = i;
                row.setOnClickListener(v -> editLogDialog(idx));
                logList.addView(row);
            }
            if (a.length() == 0) logList.addView(tv("Sin registros todavía.", 14, false, MUTED));
        } catch (Exception ignored) {}
    }
}
