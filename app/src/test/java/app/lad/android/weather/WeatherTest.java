package app.lad.android.weather;
import java.time.*;
import java.util.*;
import static app.lad.android.weather.Forecast.Mode.*;
public class WeatherTest {
    static Forecast.Hour hour(int i,int code,int p,int gust){
        return new Forecast.Hour(i*3600,code,true,10,9,p,p>=50?1:0,0,0,10,gust,60,1,5000);
    }
    static int checks;
    static void check(boolean ok){if(!ok)throw new AssertionError("check "+(checks+1));checks++;}
    @org.junit.Test public void scheduleAndWarnings() throws Exception {
        Forecast f=new Forecast(ZoneId.of("Europe/Kyiv"),100,Arrays.asList(hour(0,0,0,15),hour(1,61,80,15),hour(2,0,0,15),hour(3,0,0,59),hour(4,95,90,30)),Collections.singletonList(new Forecast.Day(10,2000,"test")),"");
        check(f.badge(OUTDOOR,2400,4800).contains("80%"));
        check(f.badge(OUTDOOR,2400,3600).contains("☀"));
        check(f.badge(PARTIAL,2400,3600).isEmpty());
        check(f.badge(PARTIAL,2400,4800).contains("80%"));
        check(f.badge(INDOOR,2400,4800).isEmpty());
        check(f.badge(OUTDOOR,0,3600).contains("🌇"));
        check(f.badge(OUTDOOR,10000,12000).contains("💨"));
        check(f.badge(OUTDOOR,0,18000).contains("⛈"));
        check(f.badge(OUTDOOR,0,18001).isEmpty());
        check(f.badge(OUTDOOR,5,5).isEmpty());
        check(f.details(2400,4800).contains("Менша"));
        check(f.context(11000,0,3600).isEmpty());
        check(!f.context(100,0,3600).contains("80%"));
        check(Forecast.resolve(AUTO,"Прогулянка","","")==OUTDOOR);
        check(Forecast.resolve(AUTO,"Піти в магазин","","")==PARTIAL);
        check(Forecast.resolve(AUTO,"Зустріч Zoom","","")==INDOOR);
        check(Forecast.resolve(OUTDOOR,"Zoom","","")==OUTDOOR);
        check(!hour(0,0,40,5).dry());
        Forecast gap=new Forecast(f.zone,100,Arrays.asList(f.hours.get(0),f.hours.get(2)),f.days,"");
        check(gap.badge(OUTDOOR,0,10800).isEmpty());
        check(f.compact(0,3600).contains("Ясно"));
        check(f.compact(0,3600).indexOf("Дощ")<0);
        check(f.compact(0,7200).contains("80%"));
        check(f.compact(100,100).isEmpty());
        String atom="<feed xmlns='http://www.w3.org/2005/Atom' xmlns:cap='urn:oasis:names:tc:emergency:cap:1.2'><entry><title>Туман</title><cap:status>Actual</cap:status><cap:msgType>Alert</cap:msgType><cap:expires>2026-12-21T20:00:00+02:00</cap:expires><cap:areaDesc>Полтавська область</cap:areaDesc></entry></feed>";
        long t=Instant.parse("2026-12-21T17:00:00Z").getEpochSecond();
        check(Warnings.parse(atom,t).contains("Полтавська область"));
        check(Warnings.parse(atom,t+3600).isEmpty());
        check(Warnings.parse(atom.replace("Actual","Test"),t).isEmpty());
        check(Warnings.parse(atom.replace("Alert","Cancel"),t).isEmpty());
        boolean rejected=false;
        try{Warnings.parse("<!DOCTYPE feed>"+atom,t);}catch(java.io.IOException e){rejected=true;}
        check(rejected);
        System.out.println(checks+" checks passed");
    }
}
