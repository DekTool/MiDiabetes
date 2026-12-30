package com.midiabetes.app;
import android.content.Context; import android.graphics.*; import android.view.View;
import java.text.SimpleDateFormat; import java.util.*;
/** Gráfica por segmentos de color (v1.8): verde en rango, amarillo fuera,
 *  rojo muy al límite, tramo a tramo, con banda y líneas de límite. */
public class ChartView extends View {
    private List<long[]> data; private int rangeHours = 12;
    /** Compatibilidad: el tema lo decide Theme, no la vista. */
    public void setDark(boolean d){ invalidate(); }
    public ChartView(Context c){ super(c); }
    public void setData(List<long[]> d){ data=d; invalidate(); }
    public void setRangeHours(int h){ rangeHours=h; invalidate(); }
    @Override protected void onDraw(Canvas cv){
        super.onDraw(cv);
        float w=getWidth(), h=getHeight(), padL=44f, padR=16f, padT=18f, padB=34f;
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Context c=getContext();
        Theme.Palette th=Theme.of(c);
        // Fondo suave teal de la propuesta, como panel de la gráfica
        p.setColor(th.accentSoft);
        cv.drawRoundRect(0,0,w,h,28f,28f,p);
        int lo=RangeColors.low(c), hi=RangeColors.high(c);
        int rlo=RangeColors.redLow(c), rhi=RangeColors.redHigh(c);
        float yHi=mapY(hi,h,padT,padB), yLo=mapY(lo,h,padT,padB);
        p.setColor(Theme.withAlpha(th.green,0x2E)); cv.drawRect(padL,yHi,w-padR,yLo,p);
        // líneas de límite: rango punteado amarillo, rojo punteado rojo
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2f);
        p.setPathEffect(new DashPathEffect(new float[]{8f,7f},0));
        p.setColor(Theme.withAlpha(th.yellow,0x88));
        cv.drawLine(padL,yHi,w-padR,yHi,p); cv.drawLine(padL,yLo,w-padR,yLo,p);
        p.setColor(Theme.withAlpha(th.red,0x88));
        cv.drawLine(padL,mapY(rhi,h,padT,padB),w-padR,mapY(rhi,h,padT,padB),p);
        cv.drawLine(padL,mapY(rlo,h,padT,padB),w-padR,mapY(rlo,h,padT,padB),p);
        p.setPathEffect(null); p.setStyle(Paint.Style.FILL);
        p.setColor(th.muted); p.setTextSize(24f); p.setTextAlign(Paint.Align.RIGHT);
        cv.drawText(String.valueOf(rhi),padL-6,mapY(rhi,h,padT,padB)+8,p);
        cv.drawText(String.valueOf(hi),padL-6,yHi+8,p);
        cv.drawText(String.valueOf(lo),padL-6,yLo+8,p);
        cv.drawText(String.valueOf(rlo),padL-6,mapY(rlo,h,padT,padB)+8,p);
        if(data==null||data.isEmpty()){ p.setTextAlign(Paint.Align.CENTER);
            cv.drawText("Sin datos todavía",w/2,h/2,p); return; }
        long t1=data.get(data.size()-1)[0];
        long t0=t1-rangeHours*3600_000L;
        List<long[]> pts=new ArrayList<>();
        for(long[] pt:data) if(pt[0]>=t0-3600_000L) pts.add(pt);
        if(pts.size()<2){ p.setTextAlign(Paint.Align.CENTER);
            cv.drawText("Aún no hay datos de este periodo",w/2,h/2,p); return; }
        // eje de horas
        p.setTextSize(22f);
        SimpleDateFormat hf=new SimpleDateFormat(rangeHours>=48?"dd/MM":"HH:mm",Locale.getDefault());
        for(int i=0;i<=4;i++){
            long tt=t0+(t1-t0)*i/4;
            float x=padL+(w-padL-padR)*i/4f;
            p.setTextAlign(i==0?Paint.Align.LEFT:i==4?Paint.Align.RIGHT:Paint.Align.CENTER);
            cv.drawText(hf.format(new Date(tt)),x,h-8,p);
        }
        // segmentos de color tramo a tramo (color del punto de llegada)
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(5f);
        p.setStrokeJoin(Paint.Join.ROUND); p.setStrokeCap(Paint.Cap.ROUND);
        for(int i=1;i<pts.size();i++){
            long[] a=pts.get(i-1), b=pts.get(i);
            if(b[0]-a[0]>2*3600_000L) continue; // hueco de señal: no unir
            float x1=padL+(w-padL-padR)*(a[0]-t0)/(float)(t1-t0);
            float x2=padL+(w-padL-padR)*(b[0]-t0)/(float)(t1-t0);
            p.setColor(RangeColors.segmentColor(c,(int)b[1]));
            cv.drawLine(x1,mapY(a[1],h,padT,padB),x2,mapY(b[1],h,padT,padB),p);
        }
        long[] last=pts.get(pts.size()-1);
        p.setStyle(Paint.Style.FILL);
        p.setColor(RangeColors.segmentColor(c,(int)last[1]));
        float lx=padL+(w-padL-padR)*(last[0]-t0)/(float)(t1-t0);
        cv.drawCircle(lx,mapY(last[1],h,padT,padB),8f,p);
        p.setColor(th.surface); cv.drawCircle(lx,mapY(last[1],h,padT,padB),3.5f,p);
    }
    private float mapY(long v,float h,float padT,float padB){
        float min=40,max=300; float vv=Math.max(min,Math.min(max,v));
        return padT+(h-padT-padB)*(1-(vv-min)/(max-min));
    }
}
