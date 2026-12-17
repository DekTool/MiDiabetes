package com.midiabetes.app;
import android.content.*;
import android.graphics.Bitmap;
import android.util.Base64;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;

/**
 * Chat de comida (v2.3): estimación de hidratos con margen y cálculo de
 * unidades transparente con el ratio/sensibilidad que la persona confirme.
 * Sin clave de IA no hay reconocimiento real de foto en el móvil:
 * estimación guiada por texto + alimentos frecuentes + lo aprendido de
 * sus correcciones. Con su clave Gemini (guardada cifrada en su móvil),
 * la foto solo se envía cuando él pulsa «Analizar». Nunca registra solo:
 * La persona confirma gramos y unidades. Es una estimación; él decide.
 */
public class FoodChat {
    public static class Estimate {
        public String name = ""; public double grams; public double low; public double high;
        public String detail = ""; public boolean fromPhoto;
        public boolean fromCache; public String cacheKey = "";
    }
    /** Fases del análisis para mostrar progreso con segundos (v2.4). */
    public interface Progress { void onPhase(String phase); }
    // Alimentos frecuentes: clave -> gramos HC ración habitual
    static final String[][] FOODS = {
        {"pasta", "60"}, {"espagueti", "60"}, {"macarron", "60"}, {"arroz", "55"},
        {"pizza", "80"}, {"pan", "30"}, {"bocadillo", "55"}, {"hamburguesa", "45"},
        {"patatas fritas", "45"}, {"patatas", "35"}, {"tortilla", "25"},
        {"croqueta", "10"}, {"empanadilla", "15"}, {"paella", "65"},
        {"lentejas", "40"}, {"garbanzos", "40"}, {"judias", "40"}, {"fabada", "45"},
        {"ensalada", "10"}, {"sopa", "15"}, {"pure", "30"}, {"crema", "20"},
        {"manzana", "15"}, {"platano", "25"}, {"naranja", "15"}, {"pera", "15"},
        {"uvas", "20"}, {"melon", "15"}, {"sandia", "12"}, {"yogur", "12"},
        {"leche", "12"}, {"cereales", "45"}, {"tostada", "30"}, {"croissant", "35"},
        {"galleta", "8"}, {"chocolate", "15"}, {"helado", "25"}, {"tarta", "40"},
        {"zumo", "25"}, {"refresco", "35"}, {"cola", "35"}, {"cerveza", "13"},
        {"vino", "5"}, {"cafe con leche", "10"}, {"sandwich", "40"},
        {"burrito", "55"}, {"taco", "25"}, {"sushi", "55"}, {"ramen", "60"},
        {"kebab", "55"}, {"pollo", "5"}, {"carne", "2"}, {"pescado", "2"},
        {"huevo", "1"}, {"queso", "2"}, {"frutos secos", "10"}, {"palomitas", "25"},
        {"churros", "35"}, {"magdalena", "30"}, {"donut", "35"}, {"flan", "30"},
    };
    private static SharedPreferences prefs(Context c){
        return c.getSharedPreferences("foodchat", Context.MODE_PRIVATE);
    }
    public static String norm(String s){
        if (s == null) return "";
        String n = Normalizer.normalize(s.toLowerCase(Locale.getDefault()),
                Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
    }
    /** Lo que la persona corrigió antes para este plato (0 si nada). */
    public static double learnedGrams(Context c, String name){
        String n = norm(name); if (n.isEmpty()) return 0;
        return prefs(c).getFloat("learned:" + n, 0f);
    }
    public static void learn(Context c, String name, double grams){
        String n = norm(name);
        if (n.isEmpty() || grams <= 0) return;
        prefs(c).edit().putFloat("learned:" + n, (float) grams).apply();
    }
    public static String learnedText(Context c){
        Map<String, ?> all = prefs(c).getAll();
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, ?> e : all.entrySet())
            if (e.getKey().startsWith("learned:"))
                b.append("· ").append(e.getKey().substring(8)).append(": ")
                 .append(Math.round(((Number) e.getValue()).floatValue())).append(" g\n");
        return b.length() == 0 ? "Todavía nada: cuando corrijas los gramos de un plato y lo registres, lo recordaré para la próxima vez."
                                : b.toString().trim();
    }
    public static void clearLearned(Context c){
        SharedPreferences.Editor e = prefs(c).edit();
        for (String k : prefs(c).getAll().keySet())
            if (k.startsWith("learned:")) e.remove(k);
        e.apply();
    }
    // ---------- Caché de platos conocidos (v2.4): respuesta inmediata ----------
    private static SharedPreferences cachePrefs(Context c){
        return c.getSharedPreferences("foodcache", Context.MODE_PRIVATE);
    }
    /** Foto preparada para enviar: redimensionada y comprimida (v2.4).
     *  Antes se enviaba hasta 1024 px a calidad 80; ahora máx. 768 px y
     *  JPEG ligero (objetivo ≤180 KB): sube mucho más rápido y Gemini
     *  reconoce el plato igual. La clave de caché sale de estos bytes. */
    public static class PreparedPhoto {
        public byte[] jpeg; public int width, height; public String cacheKey = "";
        public int kb(){ return jpeg == null ? 0 : Math.max(1, jpeg.length / 1024); }
    }
    public static PreparedPhoto preparePhoto(Bitmap photo){
        PreparedPhoto pp = new PreparedPhoto();
        Bitmap bmp = photo;
        int max = 768;
        if (bmp.getWidth() > max || bmp.getHeight() > max) {
            float sc = Math.min((float) max / bmp.getWidth(), (float) max / bmp.getHeight());
            bmp = Bitmap.createScaledBitmap(bmp,
                    Math.max(1, Math.round(bmp.getWidth() * sc)),
                    Math.max(1, Math.round(bmp.getHeight() * sc)), true);
        }
        byte[] bytes = null;
        for (int q : new int[]{70, 55, 42}) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, q, bos);
            bytes = bos.toByteArray();
            if (bytes.length <= 180 * 1024) break;
        }
        if (bytes != null && bytes.length > 260 * 1024 && bmp.getWidth() > 512) {
            float sc = 512f / Math.max(bmp.getWidth(), bmp.getHeight());
            Bitmap small = Bitmap.createScaledBitmap(bmp,
                    Math.max(1, Math.round(bmp.getWidth() * sc)),
                    Math.max(1, Math.round(bmp.getHeight() * sc)), true);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            small.compress(Bitmap.CompressFormat.JPEG, 55, bos);
            bytes = bos.toByteArray(); bmp = small;
        }
        pp.jpeg = bytes; pp.width = bmp.getWidth(); pp.height = bmp.getHeight();
        pp.cacheKey = "photo:" + sha256(bytes);
        return pp;
    }
    private static String sha256(byte[] data){
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(data == null ? new byte[0] : data);
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < 16 && i < h.length; i++) s.append(String.format("%02x", h[i]));
            return s.toString();
        } catch (Exception e) { return String.valueOf(Arrays.hashCode(data)); }
    }
    public static String textCacheKey(String text){ return "text:" + norm(text); }
    /** Estimación guardada para este texto/foto exactos, o null. Si la persona
     *  corrigió ese plato, manda su corrección aprendida. */
    public static Estimate cachedEstimate(Context c, String text, Bitmap photo){
        try {
            String key = photo != null ? preparePhoto(photo).cacheKey
                    : textCacheKey(text);
            return cachedByKey(c, key);
        } catch (Exception e) { return null; }
    }
    public static Estimate cachedByKey(Context c, String key){
        if (key == null || key.isEmpty() || key.equals("text:")) return null;
        try {
            String raw = cachePrefs(c).getString(key, null);
            if (raw == null) return null;
            JSONObject j = new JSONObject(raw);
            Estimate e = new Estimate();
            e.name = j.optString("name", ""); e.grams = j.optDouble("grams", 45);
            e.low = j.optDouble("low", e.grams * 0.85);
            e.high = j.optDouble("high", e.grams * 1.15);
            e.detail = j.optString("detail", "");
            e.fromPhoto = key.startsWith("photo:");
            e.fromCache = true; e.cacheKey = key;
            double learned = learnedGrams(c, e.name);
            if (learned > 0) {
                e.grams = learned; e.low = learned * 0.85; e.high = learned * 1.15;
                e.detail = "Como lo corregiste tú la última vez para este plato.";
            }
            return e;
        } catch (Exception ex) { return null; }
    }
    public static void saveToCache(Context c, String key, Estimate e){
        if (key == null || key.isEmpty() || key.equals("text:") || e == null) return;
        try {
            JSONObject j = new JSONObject();
            j.put("name", e.name); j.put("grams", e.grams);
            j.put("low", e.low); j.put("high", e.high); j.put("detail", e.detail);
            j.put("t", System.currentTimeMillis());
            cachePrefs(c).edit().putString(key, j.toString()).apply();
            e.cacheKey = key;
        } catch (Exception ignored) {}
    }
    /** Al registrar con corrección: la caché de ese plato/foto aprende tu valor. */
    public static void learnCorrection(Context c, Estimate e, double grams){
        if (e == null || grams <= 0) return;
        learn(c, e.name, grams);
        if (e.cacheKey != null && !e.cacheKey.isEmpty()) {
            Estimate upd = new Estimate();
            upd.name = e.name; upd.grams = grams;
            upd.low = grams * 0.85; upd.high = grams * 1.15;
            upd.detail = "Como lo corregiste tú la última vez para este plato.";
            saveToCache(c, e.cacheKey, upd);
        }
    }
    public static int cacheCount(Context c){ return cachePrefs(c).getAll().size(); }
    public static void clearCache(Context c){ cachePrefs(c).edit().clear().apply(); }

    /** Estimación por texto: aprendido > alimentos frecuentes. Con margen. */
    public static Estimate estimateFromText(Context c, String text){
        Estimate e = new Estimate(); e.name = text == null ? "" : text.trim();
        double learned = learnedGrams(c, text);
        if (learned > 0) {
            e.grams = learned; e.low = learned * 0.85; e.high = learned * 1.15;
            e.detail = "Como lo corregiste tú la última vez para este plato.";
            return e;
        }
        String n = norm(text);
        // cantidad explícita tipo "2 croquetas", "medio plato"
        double qty = 1;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(\\d+(?:[.,]\\d+)?)\\s").matcher(n);
        if (m.find()) { try { qty = Double.parseDouble(m.group(1).replace(",", ".")); } catch (Exception ignored) {} }
        if (n.contains("medio") || n.contains("media")) qty = 0.5;
        if (n.contains("doble") || n.contains("grande")) qty = Math.max(qty, 1.5);
        if (n.contains("pequeno") || n.contains("pequena")) qty = Math.min(qty, 0.7);
        double total = 0; StringBuilder det = new StringBuilder();
        for (String[] f : FOODS) {
            if (n.contains(f[0])) {
                double g = Double.parseDouble(f[1]) * qty;
                total += g;
                if (det.length() > 0) det.append(" + ");
                det.append(f[0]).append(" ≈").append(Math.round(g)).append(" g");
                // evitar doble conteo: patatas fritas y patatas, cafe con leche y leche
                n = n.replace(f[0], " ");
            }
        }
        if (total <= 0) {
            e.grams = 45; e.low = 30; e.high = 65;
            e.detail = "No reconozco el plato sin IA: pongo una comida típica de partida. Ajusta los gramos con el deslizador a lo que tú creas.";
        } else {
            e.grams = total; e.low = total * 0.75; e.high = total * 1.3;
            e.detail = det.toString() + " (ración habitual; el tamaño real manda).";
        }
        return e;
    }
    // ---------- Ratio / sensibilidad / objetivo confirmados por la persona usuaria ----------
    public static boolean doseConfigured(Context c){
        SharedPreferences pr = HealthLog.profile(c);
        if (pr.getBoolean("doseConfigured", false)) return true;
        // v2.5: La persona guardó su ratio/sensibilidad en «Mis insulinas» y el
        // chat no hacía caso porque solo miraba este flag. Si esos valores
        // están guardados explícitamente (las claves existen, no son los
        // valores por defecto de fábrica), cuentan como confirmados.
        if (pr.contains("ratio") && pr.contains("sensitivity")) {
            pr.edit().putBoolean("doseConfigured", true).apply();
            return true;
        }
        return false;
    }
    /** Texto honesto sobre Gemini Decision 2 para Ajustes (v2.5). */
    public static String decisionModelText(){
        return "Gemini Decision 2: Google lo publicó el 15-12-2026 en Google AI Studio "
            + "(Decisions API, modelo gemini-decision-2, con tu misma clave). No genera texto: "
            + "responde probabilidades a preguntas cerradas en una pasada. En esta app lo uso "
            + "como clasificador previo rápido de la foto (¿es comida?, nivel de hidratos, tamaño "
            + "de ración) y la estimación de gramos sigue haciéndola el modelo rápido de siempre. "
            + "Si Decision 2 falla o tu clave no lo tiene, el chat sigue igual sin él.";
    }
    public static float targetGlucose(Context c){
        return HealthLog.profile(c).getFloat("targetGlucose", 110f);
    }
    public static void saveDoseParams(Context c, float ratio, float sens, float target){
        HealthLog.profile(c).edit().putFloat("ratio", ratio)
            .putFloat("sensitivity", sens).putFloat("targetGlucose", target)
            .putBoolean("doseConfigured", true).apply();
    }
    public static class Dose {
        public double carbsUnits, correctionUnits, iob, total; public String steps = "";
    }
    /** Cálculo transparente. Solo si la persona confirmó ratio y sensibilidad. */
    public static Dose dose(Context c, double grams, int glucose){
        if (!doseConfigured(c)) return null;
        Dose d = new Dose();
        float ratio = HealthLog.ratio(c), sens = HealthLog.sensitivity(c);
        float target = targetGlucose(c);
        d.carbsUnits = grams / Math.max(1, ratio);
        d.correctionUnits = glucose > 0 ? (glucose - target) / Math.max(5, sens) : 0;
        d.iob = HealthLog.iob(c);
        double raw = d.carbsUnits + d.correctionUnits - d.iob;
        d.total = Math.max(0, Math.round(raw * 2) / 2.0);
        StringBuilder s = new StringBuilder();
        s.append(String.format(Locale.getDefault(),
            "• Comida: %.0f g ÷ %s g/u = %.1f u\n", grams, fmt(ratio), d.carbsUnits));
        if (glucose > 0)
            s.append(String.format(Locale.getDefault(),
                "• Corrección: (%d − %s objetivo) ÷ %s mg/dL/u = %+.1f u\n",
                glucose, fmt(target), fmt(sens), d.correctionUnits));
        else s.append("• Corrección: sin lectura reciente, no se suma.\n");
        s.append(String.format(Locale.getDefault(),
            "• %s activa que ya tienes: −%.1f u\n", HealthLog.rapidName(c), d.iob));
        s.append(String.format(Locale.getDefault(),
            "= %.1f u (redondeado a medias unidades)", d.total));
        if (glucose > 0 && glucose < 70)
            s.append("\n⚠ Estás bajo (").append(glucose)
             .append("): trata primero la hipo como te enseñaron; la corrección ya resta, pero tú decides.");
        d.steps = s.toString();
        return d;
    }
    private static String fmt(float v){
        return v == Math.round(v) ? String.valueOf(Math.round(v))
            : String.format(Locale.getDefault(), "%.1f", v);
    }
    // ---------- IA con clave de la propia persona usuaria (Gemini) ----------
    public static boolean hasAiKey(Context c){
        String k = new SecureStore(c).get("geminiKey");
        return k != null && !k.trim().isEmpty();
    }
    public static void saveAiKey(Context c, String key){
        if (key == null || key.trim().isEmpty())
            c.getSharedPreferences("secure", Context.MODE_PRIVATE)
             .edit().remove("geminiKey").apply();
        else new SecureStore(c).put("geminiKey", key.trim());
    }
    /**
     * Modelos Gemini (v2.4: el rápido primero). Antes se probaba primero
     * el Flash grande y tardaba; ahora van los Lite (mucho más rápidos
     * para estimar un plato) y solo si fallan por retirado (404) o cuota
     * (429) se sube a los Flash normales. El alias gemini-flash-latest
     * sigue al Flash vigente, así un futuro retiro no rompe el chat.
     */
    static final String[] GEMINI_MODELS = {
        "gemini-3.5-flash-lite", "gemini-2.5-flash-lite",
        "gemini-flash-latest", "gemini-3.8-flash", "gemini-3.6-flash"
    };
    static String apiKey(Context c){
        String k = new SecureStore(c).get("geminiKey");
        return k == null ? "" : k.trim();
    }
    /** Analiza foto y/o texto con Gemini. Solo se llama si la persona pulsa analizar. */
    public static Estimate analyzeWithAi(Context c, String text, Bitmap photo) throws Exception {
        return analyzeWithAi(c, text, photo, null);
    }
    public static Estimate analyzeWithAi(Context c, String text, Bitmap photo,
                                         Progress progress) throws Exception {
        String key = apiKey(c);
        if (key.isEmpty())
            throw new Exception("no hay clave de IA guardada (ponla en Ajustes \u2192 Chat de comida e IA)");
        // Caché: mismo plato/foto ya estimado -> respuesta inmediata, sin red.
        String cacheKey = null; PreparedPhoto pp = null;
        if (photo != null) {
            if (progress != null) progress.onPhase("Preparando la foto\u2026");
            pp = preparePhoto(photo);
            cacheKey = pp.cacheKey;
            if (progress != null) progress.onPhase("Foto lista: " + pp.width + "\u00d7"
                    + pp.height + " px, " + pp.kb() + " KB (comprimida para ir r\u00e1pido)");
        } else if (text != null && !text.trim().isEmpty()) {
            cacheKey = textCacheKey(text);
        }
        Estimate cached = cachedByKey(c, cacheKey);
        if (cached != null) {
            if (progress != null) progress.onPhase("Plato conocido: respuesta de tu cach\u00e9");
            return cached;
        }
        String prompt = "Eres un estimador de hidratos para una persona con diabetes tipo 1. "
            + "Estima los gramos de hidratos de carbono de esta comida"
            + (text != null && !text.trim().isEmpty() ? " (descripci\u00f3n: " + text.trim() + ")" : "")
            + ". S\u00e9 prudente: da un rango realista seg\u00fan el tama\u00f1o visible. "
            + "Responde SOLO con JSON: {\"plato\":\"nombre corto\",\"gramos\":55,\"min\":45,\"max\":70,\"detalle\":\"qu\u00e9 has tenido en cuenta, en espa\u00f1ol y breve\"}";
        JSONArray parts = new JSONArray();
        parts.put(new JSONObject().put("text", prompt));
        if (pp != null) {
            parts.put(new JSONObject().put("inline_data", new JSONObject()
                .put("mime_type", "image/jpeg")
                .put("data", Base64.encodeToString(pp.jpeg, Base64.NO_WRAP))));
        }
        JSONObject body = new JSONObject().put("contents", new JSONArray()
            .put(new JSONObject().put("parts", parts)));
        // Respuesta corta = m\u00e1s r\u00e1pida. Sin temperature/top_p/top_k:
        // los Flash actuales los ignoran o rechazan.
        body.put("generationConfig", new JSONObject().put("maxOutputTokens", 2048));
        // v2.5: clasificador previo Gemini Decision 2 (solo con foto).
        // Si falla por lo que sea, se sigue con la cascada normal.
        String decisionNote = "";
        if (pp != null) {
            try {
                if (progress != null) progress.onPhase("Clasificando la foto con Gemini Decision 2\u2026");
                decisionNote = classifyWithDecision2(key, pp, text);
            } catch (Exception ignored) { decisionNote = ""; }
        }
        String lastError = "no se pudo contactar con la IA";
        for (String model : GEMINI_MODELS) {
            try {
                if (progress != null) progress.onPhase("Enviando a Gemini ("
                        + model + ", modelo r\u00e1pido primero)\u2026");
                String out = callGeminiStream(model, key, body, progress);
                Estimate e = parseEstimate(out, text, photo != null);
                if (!decisionNote.isEmpty())
                    e.detail = (e.detail.isEmpty() ? "" : e.detail + " ") + decisionNote;
                saveToCache(c, cacheKey, e);
                return e;
            } catch (AiHttpException e) {
                lastError = e.friendly;
                if (!e.retryNextModel) throw new Exception(e.friendly);
                if (progress != null) progress.onPhase(e.friendly);
            } catch (java.io.IOException e) {
                throw new Exception("sin conexi\u00f3n con Google (revisa internet) y vuelve a intentarlo");
            }
        }
        throw new Exception(lastError);
    }
    private static Estimate parseEstimate(String out, String text, boolean fromPhoto)
            throws AiHttpException {
        int a = out == null ? -1 : out.indexOf('{');
        int b = out == null ? -1 : out.lastIndexOf('}');
        if (a < 0 || b <= a)
            throw new AiHttpException("la IA no devolvi\u00f3 una estimaci\u00f3n clara; prueba describiendo el plato por texto", false);
        try {
            JSONObject j = new JSONObject(out.substring(a, b + 1));
            Estimate e = new Estimate();
            e.name = j.optString("plato", text == null ? "" : text.trim());
            e.grams = j.optDouble("gramos", 45);
            e.low = j.optDouble("min", e.grams * 0.8);
            e.high = j.optDouble("max", e.grams * 1.25);
            e.detail = j.optString("detalle", "");
            e.fromPhoto = fromPhoto;
            return e;
        } catch (Exception e) {
            throw new AiHttpException("la IA no devolvi\u00f3 una estimaci\u00f3n clara; prueba describiendo el plato por texto", false);
        }
    }
    /**
     * Texto libre con Gemini (asistente personal, v2.4): misma cascada de
     * modelos r\u00e1pidos y mismos errores claros. Devuelve el texto tal cual.
     */
    /**
     * Gemini Decision 2 (v2.5): clasificador previo de la foto vía
     * Decisions API (POST /v1beta/decisions, modelo gemini-decision-2,
     * clave del usuario en cabecera x-goog-api-key). Devuelve una nota
     * breve con probabilidades; cualquier fallo lanza y el llamador sigue
     * con la cascada generativa normal. No estima gramos ni dosis.
     */
    static String classifyWithDecision2(String key, PreparedPhoto pp, String text)
            throws Exception {
        JSONArray input = new JSONArray();
        if (text != null && !text.trim().isEmpty())
            input.put(new JSONObject().put("type", "text").put("text", text.trim()));
        input.put(new JSONObject().put("type", "image")
            .put("data", Base64.encodeToString(pp.jpeg, Base64.NO_WRAP))
            .put("mime_type", "image/jpeg").put("resolution", "low"));
        JSONObject questions = new JSONObject();
        questions.put("is_food", new JSONObject().put("type", "noul")
            .put("instructions", "Does the image show food or a drink with carbohydrates?"));
        questions.put("carb_level", new JSONObject().put("type", "score")
            .put("instructions", "Rate the carbohydrate amount in the portion shown.")
            .put("criteria", new JSONArray()
                .put("Very low carbohydrates, under 15 g")
                .put("Low, about 15-35 g")
                .put("Medium, about 35-65 g")
                .put("High, about 65-100 g")
                .put("Very high, over 100 g")));
        questions.put("portion", new JSONObject().put("type", "choice")
            .put("instructions", "Classify the portion size shown.")
            .put("criteria", new JSONObject()
                .put("small", "Small portion")
                .put("normal", "Normal portion")
                .put("large", "Large portion")));
        JSONObject body = new JSONObject().put("model", "gemini-decision-2")
            .put("input", input).put("questions", questions);
        HttpURLConnection con = (HttpURLConnection) new URL(
            "https://generativelanguage.googleapis.com/v1beta/decisions").openConnection();
        con.setRequestMethod("POST"); con.setConnectTimeout(8000); con.setReadTimeout(12000);
        con.setRequestProperty("Content-Type", "application/json");
        con.setRequestProperty("x-goog-api-key", key);
        con.setDoOutput(true);
        try (OutputStream os = con.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = con.getResponseCode();
        if (code < 200 || code >= 300) throw new Exception("decision2 http " + code);
        JSONObject r = new JSONObject(readAll(con.getInputStream()));
        JSONObject ans = r.optJSONObject("answers");
        if (ans == null) throw new Exception("decision2 sin answers");
        StringBuilder note = new StringBuilder("Decision 2:");
        JSONObject food = ans.optJSONObject("is_food");
        if (food != null && food.has("noul"))
            note.append(" comida ").append(Math.round(food.optDouble("noul", 0) * 100)).append("%");
        JSONObject carb = ans.optJSONObject("carb_level");
        if (carb != null && carb.has("score")) {
            String[] levels = {"muy bajo", "bajo", "medio", "alto", "muy alto"};
            int idx = Math.max(0, Math.min(4, (int) Math.round(carb.optDouble("score", 2))));
            note.append(" · nivel de hidratos ").append(levels[idx]);
        }
        JSONObject portion = ans.optJSONObject("portion");
        if (portion != null && portion.has("choice")) {
            String ch = portion.optString("choice", "");
            String es = ch.equals("small") ? "pequeña" : ch.equals("large") ? "grande" : "normal";
            note.append(" · ración ").append(es);
        }
        note.append(".");
        return note.toString();
    }
    public static String askGeminiText(Context c, String prompt, Progress progress)
            throws Exception {
        String key = apiKey(c);
        if (key.isEmpty()) throw new Exception("sin clave de IA");
        JSONObject body = new JSONObject().put("contents", new JSONArray()
            .put(new JSONObject().put("parts", new JSONArray()
                .put(new JSONObject().put("text", prompt)))));
        body.put("generationConfig", new JSONObject().put("maxOutputTokens", 2048));
        String lastError = "no se pudo contactar con la IA";
        for (String model : GEMINI_MODELS) {
            try {
                if (progress != null) progress.onPhase("Preguntando a Gemini (" + model + ")\u2026");
                String out = callGeminiStream(model, key, body, progress);
                if (out != null && !out.trim().isEmpty()) return out.trim();
                throw new AiHttpException("la IA no devolvi\u00f3 respuesta", true);
            } catch (AiHttpException e) {
                lastError = e.friendly;
                if (!e.retryNextModel) throw new Exception(e.friendly);
            } catch (java.io.IOException e) {
                throw new Exception("sin conexi\u00f3n con Google (revisa internet)");
            }
        }
        throw new Exception(lastError);
    }
    private static class AiHttpException extends Exception {
        final String friendly; final boolean retryNextModel;
        AiHttpException(String friendly, boolean retryNextModel){
            super(friendly); this.friendly = friendly; this.retryNextModel = retryNextModel;
        }
    }
    /**
     * Streaming (v2.4): streamGenerateContent con SSE. El texto llega por
     * trozos y se muestra el avance; la estimaci\u00f3n se lee al completarse
     * el JSON. Si el streaming no devuelve texto, se considera fallo del
     * modelo y la cascada prueba el siguiente (no se rompe el chat).
     */
    private static String callGeminiStream(String model, String key, JSONObject body,
                                           Progress progress) throws Exception {
        String url = "https://generativelanguage.googleapis.com/v1beta/models/"
            + model + ":streamGenerateContent?alt=sse&key=" + URLEncoder.encode(key, "UTF-8");
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setRequestMethod("POST"); con.setConnectTimeout(15000); con.setReadTimeout(60000);
        con.setRequestProperty("Content-Type", "application/json");
        con.setRequestProperty("Accept", "text/event-stream");
        con.setDoOutput(true);
        try (OutputStream os = con.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = con.getResponseCode();
        if (code < 200 || code >= 300) {
            String resp = readAll(con.getErrorStream());
            throw friendlyError(code, resp);
        }
        StringBuilder out = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(con.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (!line.startsWith("data:")) continue;
                String data = line.substring(5).trim();
                if (data.isEmpty() || data.equals("[DONE]")) continue;
                try {
                    JSONObject r = new JSONObject(data);
                    JSONArray cands = r.optJSONArray("candidates");
                    if (cands == null || cands.length() == 0) continue;
                    JSONObject content = cands.getJSONObject(0).optJSONObject("content");
                    if (content == null) continue;
                    JSONArray parts = content.optJSONArray("parts");
                    if (parts == null) continue;
                    for (int i = 0; i < parts.length(); i++) {
                        if (parts.getJSONObject(i).optBoolean("thought", false)) continue;
                        String t = parts.getJSONObject(i).optString("text", "");
                        if (!t.isEmpty()) out.append(t);
                    }
                    if (progress != null && out.length() > 0)
                        progress.onPhase("Recibiendo la respuesta\u2026 ("
                                + out.length() + " caracteres)");
                } catch (Exception ignored) { /* trozo parcial: se sigue leyendo */ }
            }
        }
        if (out.length() == 0)
            throw new AiHttpException("la IA no devolvi\u00f3 respuesta para esta foto; prueba con otra foto o descr\u00edbela por texto", true);
        return out.toString();
    }
    /** Error de Google -> mensaje claro, sin JSON técnico para la persona usuaria. */
    static AiHttpException friendlyError(int code, String resp){
        String msg = "";
        try { msg = new JSONObject(resp).optJSONObject("error") != null
                ? new JSONObject(resp).getJSONObject("error").optString("message", "") : ""; }
        catch (Exception ignored) {}
        String m = msg.toLowerCase(Locale.getDefault());
        if (code == 404 || m.contains("not found") || m.contains("no longer available"))
            return new AiHttpException("ese modelo de IA ya no existe en Google; pruebo con otro…", true);
        if (code == 429 || m.contains("quota") || m.contains("rate"))
            return new AiHttpException("has llegado al límite gratuito de la IA por hoy/minuto; espera un poco o estima por texto", true);
        if (code == 401 || code == 403 || m.contains("api key") || m.contains("api_key"))
            return new AiHttpException("tu clave de IA no es válida o no tiene permiso; revísala en Ajustes → Chat de comida e IA (puedes crear otra en aistudio.google.com/apikey)", false);
        if (code == 400)
            return new AiHttpException("Google rechazó la petición (foto demasiado grande o formato no válido); prueba con otra foto", false);
        if (code >= 500)
            return new AiHttpException("la IA de Google está fallando ahora mismo; inténtalo en unos minutos", true);
        return new AiHttpException("la IA respondió con un error (" + code + "); inténtalo de nuevo", true);
    }
    private static String trim(String s, int n){
        return s == null ? "" : (s.length() > n ? s.substring(0, n) + "…" : s);
    }
    private static String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n;
        while ((n = is.read(buf)) > 0) b.write(buf, 0, n);
        return b.toString("UTF-8");
    }
}
