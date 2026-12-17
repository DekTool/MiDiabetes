package com.midiabetes.app;
import android.content.*;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Informe para el equipo médico + dashboard de resultados (v2.3: tarjetas,
 * gráficos TIR/franjas/perfil horario/pasos e imagen compartible).
 * Se calcula en el móvil desde el histórico local (hasta 30 días).
 * Observaciones descriptivas: nunca cambios de dosis.
 */
public class Report {
    public static class Period{
        public int days,n,tir,below,above,veryLow,veryHigh,mean,hypos;
        public double gmi,cv,sd;
        public int tirMorning=-1,tirAfternoon=-1,tirNight=-1;
        public int[] hourlyMean=new int[24]; // media por hora (0=sin dato)
    }
    public static Period period(Context c,int days){
        Period r=new Period(); r.days=days;
        List<long[]> pts=Predictor.historyPoints(c);
        if(pts.isEmpty()) return r;
        long now=System.currentTimeMillis();
        long cutoff=now-days*24L*3600_000L;
        int lo=RangeColors.low(c),hi=RangeColors.high(c);
        int rlo=RangeColors.redLow(c),rhi=RangeColors.redHigh(c);
        long sum=0; double sumSq=0;
        int[] blkN=new int[3],blkIn=new int[3];
        long[] hourSum=new long[24]; int[] hourN=new int[24];
        Calendar cal=Calendar.getInstance();
        boolean inHypo=false; long lastT=0;
        for(long[] pt:pts){
            if(pt[0]<cutoff) continue;
            long v=pt[1]; r.n++; sum+=v; sumSq+=(double)v*v;
            if(v<lo)r.below++; else if(v>hi)r.above++;
            if(v<rlo)r.veryLow++; if(v>rhi)r.veryHigh++;
            cal.setTimeInMillis(pt[0]); int h=cal.get(Calendar.HOUR_OF_DAY);
            int blk=(h>=6&&h<12)?0:(h>=12&&h<19)?1:2;
            blkN[blk]++; if(v>=lo&&v<=hi)blkIn[blk]++;
            hourSum[h]+=v; hourN[h]++;
            if(v<lo&&(!inHypo||pt[0]-lastT>30*60000L)) r.hypos++;
            inHypo=v<lo; lastT=pt[0];
        }
        if(r.n==0) return r;
        r.mean=(int)Math.round((double)sum/r.n);
        r.tir=Math.round(100f*(r.n-r.below-r.above)/r.n);
        r.below=Math.round(100f*r.below/r.n); r.above=Math.round(100f*r.above/r.n);
        r.veryLow=Math.round(100f*r.veryLow/r.n); r.veryHigh=Math.round(100f*r.veryHigh/r.n);
        r.gmi=3.31+0.02392*r.mean;
        double var=sumSq/r.n-(double)r.mean*r.mean;
        r.sd=Math.sqrt(Math.max(0,var));
        r.cv=r.mean>0?r.sd/r.mean*100:0;
        for(int h=0;h<24;h++) if(hourN[h]>0) r.hourlyMean[h]=(int)Math.round((double)hourSum[h]/hourN[h]);
        if(blkN[0]>0)r.tirMorning=Math.round(100f*blkIn[0]/blkN[0]);
        if(blkN[1]>0)r.tirAfternoon=Math.round(100f*blkIn[1]/blkN[1]);
        if(blkN[2]>0)r.tirNight=Math.round(100f*blkIn[2]/blkN[2]);
        return r;
    }
    private static String line(Period r){
        if(r.n==0) return r.days+" días: aún sin datos suficientes.";
        return String.format(Locale.getDefault(),
            "%d días: en rango %d%% · media %d mg/dL · GMI %.1f%% · bajo %d%% (muy bajo %d%%) · alto %d%% (muy alto %d%%) · variabilidad %.0f%% (DE %.0f) · %d bajadas",
            r.days,r.tir,r.mean,r.gmi,r.below,r.veryLow,r.above,r.veryHigh,r.cv,r.sd,r.hypos);
    }
    /** «En qué puedes mejorar»: observaciones de sus propios datos. */
    public static List<String> improvements(Context c){
        List<String> out=new ArrayList<>();
        Period r14=period(c,14), r7=period(c,7);
        Predictor.Stats s=Predictor.stats(c);
        if(r14.n>0){
            if(r14.tir>=70) out.add("✅ Tiempo en rango "+r14.tir+"% en 14 días: por encima del objetivo general del 70%.");
            else out.add("🎯 Tiempo en rango "+r14.tir+"% en 14 días: el objetivo general es >70%.");
            if(r14.below>4) out.add("⬇ Tiempo bajo "+r14.below+"%: por encima del 4% recomendado"
                +(s.lowBlock.isEmpty()?"":", sobre todo "+s.lowBlock)+". Coméntalo en consulta.");
            if(r14.veryLow>=1) out.add("🔴 Muy bajo (<"+RangeColors.redLow(c)+") "+r14.veryLow+"% del tiempo.");
            if(r14.above>25) out.add("⬆ Tiempo alto "+r14.above+"%"
                +(s.highBlock.isEmpty()?"":", sobre todo "+s.highBlock)+".");
            if(r14.cv>36) out.add("〰 Variabilidad "+String.format(Locale.getDefault(),"%.0f%%",r14.cv)
                +": algo alta (>36%); registrar comidas/dosis ayuda a ver el porqué.");
            if(r7.n>0&&r14.n>0&&r7.tir!=r14.tir)
                out.add((r7.tir>r14.tir?"📈":"📉")+" Última semana "+r7.tir+"% en rango frente a "+r14.tir+"% en 14 días.");
            int worst=Math.min(r14.tirMorning<0?100:r14.tirMorning,
                        Math.min(r14.tirAfternoon<0?100:r14.tirAfternoon,r14.tirNight<0?100:r14.tirNight));
            String blk=worst==r14.tirMorning?"la mañana (6–12 h)":worst==r14.tirAfternoon?"la tarde (12–19 h)":"la noche (19–6 h)";
            if(worst<100) out.add("🕐 Tu franja más floja es "+blk+": "+worst+"% en rango.");
        } else out.add("Aún aprendiendo: deja la app unos días y el informe se rellena solo.");
        double[] avg=HealthLog.dailyAverages(c,14);
        if(avg[3]==0) out.add("📝 Sin registros de insulina/hidratos: con el registro rápido la predicción y este informe mejoran mucho.");
        return out;
    }
    public static String text(Context c){
        String name=GlucoseNotification.patientName(c);
        StringBuilder b=new StringBuilder();
        b.append("Informe Mi Diabetes");
        if(!name.isEmpty()) b.append(" · ").append(name);
        b.append("\n").append(new SimpleDateFormat("dd/MM/yyyy HH:mm",Locale.getDefault()).format(new Date()));
        b.append("\nSensor Libre 2 vía LibreLinkUp · rango ").append(RangeColors.low(c))
         .append("–").append(RangeColors.high(c)).append(" mg/dL\n\n");
        b.append(line(period(c,7))).append("\n");
        b.append(line(period(c,14))).append("\n");
        b.append(line(period(c,30))).append("\n");
        Period r=period(c,14);
        if(r.n>0) b.append(String.format(Locale.getDefault(),
            "En rango por franja (14 días): mañana %s · tarde %s · noche %s\n",
            r.tirMorning<0?"—":r.tirMorning+"%",r.tirAfternoon<0?"—":r.tirAfternoon+"%",
            r.tirNight<0?"—":r.tirNight+"%"));
        double[] avg=HealthLog.dailyAverages(c,14);
        if(avg[3]>0) b.append(String.format(Locale.getDefault(),
            "Registro medio/día (14 días): %s %.1f u · %s %.1f u · hidratos %.0f g\n",
            HealthLog.rapidName(c),avg[0],HealthLog.basalName(c),avg[1],avg[2]));
        String steps=Steps.reportLine(c);
        if(!steps.isEmpty()) b.append(steps).append("\n");
        String activity=Steps.activityReportLine(c);
        if(!activity.isEmpty()) b.append(activity).append("\n");
        b.append("\nEn qué fijarse:\n");
        for(String s:improvements(c)) b.append("· ").append(s).append("\n");
        b.append("\n").append(HealthLog.effectsText(c));
        b.append("\n\nGenerado por Mi Diabetes (complementaria, no oficial). Datos de LibreLinkUp; las alarmas y decisiones son de LibreLink y el equipo médico.");
        return b.toString();
    }
    public static void share(Context c){
        Intent i=new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT,"Informe Mi Diabetes");
        i.putExtra(Intent.EXTRA_TEXT,text(c));
        c.startActivity(Intent.createChooser(i,"Compartir informe"));
    }
}
