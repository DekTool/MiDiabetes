package com.midiabetes.app;

/**
 * Máquina de estados pura de la alerta predictiva (v2.6): una vez por
 * episodio, con margen/histéresis alrededor del límite.
 *
 * Reglas acordadas con el usuario (20 y 22-12-2026):
 *  - Se avisa una vez al empezar el episodio y luego silencio.
 *  - Un flap en el límite (p. ej. 177 mg/dL con predicción 181 sobre un
 *    límite de 180) pertenece al episodio ya avisado: no reavisa.
 *  - Solo se repite si hay salto de nivel (amarillo -> rojo) o un cambio
 *    grande (la predicción se aleja >=30 mg/dL más allá del extremo ya
 *    avisado, o el valor >=40 mg/dL más allá).
 *  - Se rearma solo tras volver claramente a rango: valor dentro de
 *    [bajo+10, alto-10] y predicción dentro de [bajo+5, alto-5]. Estar
 *    justo dentro del límite (177) no rearma.
 *  - La pérdida de señal es su propio episodio: avisa una vez y se
 *    rearma cuando vuelve la señal.
 * Sin dependencias Android para poder probarla reproduciendo secuencias.
 */
public class AlarmLogic {
    public static final int NONE = 0, ALERT = 1, SILENT = 2, CLEAR = 3;
    public static final int MARGIN_VALUE = 10;  // mg/dL dentro del límite
    public static final int MARGIN_PRED = 5;
    public static final int BIG_PRED_MOVE = 30; // cambio grande de predicción
    public static final int BIG_VALUE_MOVE = 40;

    public static class State {
        public String type = "";      // "low" | "high" | "signal" | ""
        public int level = 0;         // 1 amarillo, 2 rojo
        public int extremePred = 0;   // predicción más extrema ya avisada
        public int extremeValue = 0;  // valor más extremo ya avisado
        public boolean alerted = false;
        public long startT = 0;
        public void clear(){ type=""; level=0; extremePred=0; extremeValue=0;
                             alerted=false; startT=0; }
        public boolean active(){ return !type.isEmpty(); }
    }

    /**
     * Decide qué hacer con una lectura.
     * @param candType "low"/"high"/"signal" o null si no hay candidato
     * @param candLevel 1 amarillo, 2 rojo (signal: 1)
     * @param value valor actual, pred predicción en el horizonte
     * @param lo/hi límites de rango configurados
     * @param canAlert false en silencio nocturno no urgente: el episodio
     *        queda registrado sin avisar y avisará cuando pueda.
     * @return ALERT (notificar con sonido), SILENT (actualizar en silencio
     *         o no hacer nada), CLEAR (episodio terminado, cancelar aviso),
     *         NONE (sin episodio ni candidato)
     */
    public static int decide(State s, String candType, int candLevel,
                             int value, int pred, int lo, int hi,
                             boolean canAlert, long now){
        if (candType == null) {
            if (!s.active()) return NONE;
            if ("signal".equals(s.type)) { s.clear(); return CLEAR; }
            boolean clearlyIn = value >= lo + MARGIN_VALUE
                    && value <= hi - MARGIN_VALUE
                    && pred >= lo + MARGIN_PRED
                    && pred <= hi - MARGIN_PRED;
            if (clearlyIn) { s.clear(); return CLEAR; }
            return SILENT; // justo dentro del límite: mismo episodio, silencio
        }
        boolean newEpisode = !candType.equals(s.type);
        if (newEpisode) {
            s.type = candType; s.level = candLevel;
            s.extremePred = pred; s.extremeValue = value;
            s.alerted = false; s.startT = now;
            if (canAlert) { s.alerted = true; return ALERT; }
            return SILENT;
        }
        // Mismo episodio.
        if (!s.alerted) { // estaba en silencio nocturno y aún no ha avisado
            s.level = Math.max(s.level, candLevel);
            updateExtremes(s, value, pred);
            if (canAlert) { s.alerted = true; return ALERT; }
            return SILENT;
        }
        boolean levelJump = candLevel > s.level;
        boolean bigMove = false;
        if ("high".equals(candType))
            bigMove = pred >= s.extremePred + BIG_PRED_MOVE
                   || value >= s.extremeValue + BIG_VALUE_MOVE;
        else if ("low".equals(candType))
            bigMove = pred <= s.extremePred - BIG_PRED_MOVE
                   || value <= s.extremeValue - BIG_VALUE_MOVE;
        if (levelJump || bigMove) {
            s.level = Math.max(s.level, candLevel);
            updateExtremes(s, value, pred);
            if (canAlert) return ALERT;
            return SILENT;
        }
        return SILENT;
    }
    private static void updateExtremes(State s, int value, int pred){
        if ("high".equals(s.type)) {
            s.extremePred = Math.max(s.extremePred, pred);
            s.extremeValue = Math.max(s.extremeValue, value);
        } else if ("low".equals(s.type)) {
            s.extremePred = Math.min(s.extremePred, pred);
            s.extremeValue = Math.min(s.extremeValue, value);
        }
    }
}
