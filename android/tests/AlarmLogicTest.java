import com.midiabetes.app.AlarmLogic;
/** Reproduce secuencias de lecturas y cuenta avisos (v2.6). */
public class AlarmLogicTest {
    static int alerts, fails;
    static AlarmLogic.State s;
    static void step(String type,int level,int v,int pred,boolean can,int expect,String label){
        int r=AlarmLogic.decide(s,type,level,v,pred,70,180,can,0);
        if(r==AlarmLogic.ALERT) alerts++;
        String rn=r==1?"ALERT":r==2?"SILENT":r==3?"CLEAR":"NONE";
        String en=expect==1?"ALERT":expect==2?"SILENT":expect==3?"CLEAR":"NONE";
        System.out.printf("%-46s v=%3d pred=%3d -> %s%n",label,v,pred,rn);
        if(r!=expect){ fails++; System.out.println("  FALLO: esperaba "+en); }
    }
    public static void main(String[] a){
        // Caso real de el usuario 22-12: 08:15 189 amarillo, 08:26 177 pred 181
        s=new AlarmLogic.State(); alerts=0;
        step("high",1,189,195,true,AlarmLogic.ALERT,"08:15 alto amarillo");
        step("high",1,177,181,true,AlarmLogic.SILENT,"08:26 flap 177 pred181");
        step("high",1,177,181,true,AlarmLogic.SILENT,"flap repetido");
        step("high",1,192,200,true,AlarmLogic.SILENT,"sigue alto sin cambio grande");
        step(null,0,177,179,true,AlarmLogic.SILENT,"justo dentro: no rearma");
        step("high",1,183,188,true,AlarmLogic.SILENT,"vuelve a cruzar: mismo episodio");
        step(null,0,165,170,true,AlarmLogic.CLEAR,"claramente en rango: rearma");
        step("high",1,185,192,true,AlarmLogic.ALERT,"nuevo episodio alto");
        step("high",2,215,255,true,AlarmLogic.ALERT,"salto amarillo->rojo");
        step("high",2,220,262,true,AlarmLogic.SILENT,"rojo sin cambio grande");
        step("high",2,245,290,true,AlarmLogic.ALERT,"cambio grande pred +35");
        step(null,0,150,148,true,AlarmLogic.CLEAR,"vuelta a rango");
        System.out.println("Avisos secuencia alta: "+alerts+" (esperados 4)");
        if(alerts!=4) fails++;
        // Bajo + silencio nocturno
        s=new AlarmLogic.State(); alerts=0;
        step("low",1,68,62,false,AlarmLogic.SILENT,"bajo en silencio nocturno");
        step("low",1,66,60,false,AlarmLogic.SILENT,"sigue bajo en silencio");
        step("low",2,58,48,true,AlarmLogic.ALERT,"rojo urgente avisa");
        step("low",2,55,46,true,AlarmLogic.SILENT,"rojo repetido: silencio");
        step(null,0,75,78,true,AlarmLogic.SILENT,"75: justo dentro, no rearma");
        step("low",1,69,64,true,AlarmLogic.SILENT,"flap bajo: mismo episodio");
        step(null,0,95,100,true,AlarmLogic.CLEAR,"en rango claro: rearma");
        step("low",1,67,61,true,AlarmLogic.ALERT,"nuevo episodio bajo");
        System.out.println("Avisos secuencia baja: "+alerts+" (esperados 2)");
        if(alerts!=2) fails++;
        // Señal
        s=new AlarmLogic.State(); alerts=0;
        step("signal",1,140,140,true,AlarmLogic.ALERT,"sin señal");
        step("signal",1,140,140,true,AlarmLogic.SILENT,"sin señal repetido");
        step(null,0,142,143,true,AlarmLogic.CLEAR,"vuelve la señal");
        step("signal",1,142,142,true,AlarmLogic.ALERT,"sin señal otra vez");
        System.out.println("Avisos señal: "+alerts+" (esperados 2)");
        if(alerts!=2) fails++;
        System.out.println(fails==0?"TODOS LOS TESTS OK":"FALLOS: "+fails);
        if(fails>0) System.exit(1);
    }
}
