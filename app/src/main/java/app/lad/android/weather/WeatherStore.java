package app.lad.android.weather;

import app.lad.android.AppExecutors;
import android.content.*;
import android.location.*;
import android.os.Looper;
import android.os.Handler;
import androidx.work.*;
import java.io.*;
import java.net.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.json.*;

public final class WeatherStore {
    private WeatherStore(){}
    private static final String JOB="lad.forecast", BASE="https://api.open-meteo.com/v1/forecast?";
    private static final String HOURS="temperature_2m,apparent_temperature,weather_code,precipitation_probability,precipitation,rain,snowfall,wind_speed_10m,wind_gusts_10m,relative_humidity_2m,uv_index,visibility,is_day";
    private static final String DAYS="temperature_2m_max,temperature_2m_min,sunrise,sunset,weather_code,precipitation_probability_max,uv_index_max,daylight_duration";
    static final AppExecutors.Serial io = new AppExecutors.Serial(AppExecutors.IO);
    static SharedPreferences prefs(Context c){return c.getSharedPreferences(JOB,Context.MODE_PRIVATE);}
    public static Forecast.Mode mode(Context c,String stableKey){
        String saved=c.getSharedPreferences(JOB+".modes",Context.MODE_PRIVATE).getString(stableKey,"AUTO");
        try{return Forecast.Mode.valueOf(saved);}catch(IllegalArgumentException e){return Forecast.Mode.AUTO;}
    }
    public static void saveMode(Context c,String stableKey,Forecast.Mode mode){
        SharedPreferences.Editor e=c.getSharedPreferences(JOB+".modes",Context.MODE_PRIVATE).edit();
        if(mode==Forecast.Mode.AUTO)e.remove(stableKey);else e.putString(stableKey,mode.name());
        e.apply();
    }
    public static final class Watch implements AutoCloseable {
        private final SharedPreferences prefs;
        private final SharedPreferences.OnSharedPreferenceChangeListener listener;
        private volatile boolean closed;
        private int generation;
        private final Consumer<Forecast> render;
        public Watch(Context c,Consumer<Forecast> render){
            Context app=c.getApplicationContext();
            this.render=render;
            prefs=prefs(app);
            listener=(p,key)->reload(app);
            prefs.registerOnSharedPreferenceChangeListener(listener);
            reload(app);
        }
        private void reload(Context app){
            int token=++generation;
            io.execute(()->{
                Forecast forecast=cached(app);
                new Handler(Looper.getMainLooper()).post(()->{
                    if(!closed&&token==generation)render.accept(forecast);
                });
            });
        }
        @Override public void close(){closed=true;prefs.unregisterOnSharedPreferenceChangeListener(listener);}
    }
    public static long now(){return System.currentTimeMillis()/1000;}
    public static boolean enabled(Context c){return prefs(c).contains("point");}
    public static boolean hasWarnings(Context c){
        long age=now()-prefs(c).getLong("warningsAt",0);
        return age>=0 && age<7200 && !prefs(c).getString("warnings","").isEmpty()
            && bulletin(c).startsWith("Укргідрометцентр");
    }
    public static String locationLabel(Context c) { return prefs(c).getString("label", "Погода"); }
    static String bulletin(Context c){
        String xml=prefs(c).getString("bulletin","");
        if(now()-prefs(c).getLong("warningsAt",0)<7200 && !xml.isEmpty()){
            try{
                String items=Warnings.parse(xml,now());
                if(!items.isEmpty())return "Укргідрометцентр · Україна · перевір свою область\n"+items;
            }catch(Exception ignored){}
        }
        return "Немає підтверджених даних про чинні попередження. Перевір сайт Укргідрометцентру.";
    }
    static JSONObject get(String url)throws Exception{return new JSONObject(download(url));}
    static String download(String url)throws Exception{
        HttpURLConnection conn=(HttpURLConnection)new URL(url).openConnection();
        conn.setConnectTimeout(10000);conn.setReadTimeout(15000);conn.setInstanceFollowRedirects(false);
        try{
            if(conn.getResponseCode()!=200)throw new IOException("HTTP "+conn.getResponseCode());
            try(InputStream in=conn.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buf=new byte[8192];int n;
                while((n=in.read(buf))!=-1){if(out.size()+n>1000000)throw new IOException();out.write(buf,0,n);}
                return out.toString("UTF-8");
            }
        }finally{conn.disconnect();}
    }
    static JSONArray cities(String name)throws Exception{
        return get("https://geocoding-api.open-meteo.com/v1/search?language=uk&count=8&name="+URLEncoder.encode(name,"UTF-8")).optJSONArray("results");
    }
    static double value(JSONObject obj,String key,int i){
        JSONArray a=obj.optJSONArray(key);return a==null?Double.NaN:a.optDouble(i,Double.NaN);
    }
    static Forecast parse(JSONObject json,long fetched)throws Exception{
        ZoneId zone=ZoneId.of(json.getString("timezone"));
        JSONObject h=json.getJSONObject("hourly"),d=json.getJSONObject("daily"),c=json.getJSONObject("current");
        JSONArray times=h.getJSONArray("time");
        List<Forecast.Hour> hours=new ArrayList<>();
        List<Forecast.Day> days=new ArrayList<>();
        long start=fetched-fetched%3600;
        for(int i=0;i+1<times.length();i++){
            long t=times.getLong(i);
            if(t<start||t>=start+72*3600||times.getLong(i+1)!=t+3600)continue;
            // Accumulations and hourly maxima are stamped at the end of the interval.
            int j=i+1;
            hours.add(new Forecast.Hour(t,h.getJSONArray("weather_code").optInt(i,-1),
                value(h,"is_day",i)==1,value(h,"temperature_2m",i),value(h,"apparent_temperature",i),
                value(h,"precipitation_probability",j),value(h,"precipitation",j),value(h,"rain",j),
                value(h,"snowfall",j),value(h,"wind_speed_10m",i),value(h,"wind_gusts_10m",j),
                value(h,"relative_humidity_2m",i),value(h,"uv_index",j),value(h,"visibility",i)));
        }
        if(hours.isEmpty())throw new IOException("Порожній прогноз");
        for(int i=0;i<d.getJSONArray("time").length();i++){
            long rise=d.getJSONArray("sunrise").optLong(i,0),set=d.getJSONArray("sunset").optLong(i,0);
            String sun=rise>0&&set>0?Instant.ofEpochSecond(rise).atZone(zone).toLocalTime().withSecond(0)+"–"+Instant.ofEpochSecond(set).atZone(zone).toLocalTime().withSecond(0):"—";
            String date=Instant.ofEpochSecond(d.getJSONArray("time").getLong(i)).atZone(zone).toLocalDate().toString();
            double high=value(d,"temperature_2m_max",i);
            int code=d.getJSONArray("weather_code").optInt(i,-1);
            days.add(new Forecast.Day(rise, set, LocalDate.parse(date),
                Forecast.num(value(d,"temperature_2m_min",i))+"°…"+Forecast.num(high)+"°",
                Forecast.num(value(d,"precipitation_probability_max",i))+"%",
                "Сонце "+sun+" · "+Forecast.num(value(d,"daylight_duration",i)/60)+" хв · УФ "+Forecast.decimal(value(d,"uv_index_max",i)),
                date+"  "+Forecast.num(value(d,"temperature_2m_min",i))+"…"+Forecast.num(high)+"° · сонце "+sun+" ("+Forecast.num(value(d,"daylight_duration",i)/60)+" хв) · опади до "+Forecast.num(value(d,"precipitation_probability_max",i))+"% · УФ "+Forecast.decimal(value(d,"uv_index_max",i))+" · WMO "+Forecast.num(value(d,"weather_code",i)),
                high,code));
        }
        Forecast.Hour current=new Forecast.Hour(c.getLong("time"),c.optInt("weather_code",-1),c.optInt("is_day")==1,c.optDouble("temperature_2m"),c.optDouble("apparent_temperature"),Double.NaN,c.optDouble("precipitation"),0,0,c.optDouble("wind_speed_10m"),c.optDouble("wind_gusts_10m"),0,0,Double.NaN);
        return new Forecast(zone,fetched,hours,days,current.label()+" "+Forecast.num(current.temp)+"° · відчувається як "+Forecast.num(current.feel)+"°");
    }
    public static synchronized Forecast cached(Context c){
        SharedPreferences p=prefs(c);
        try{return parse(new JSONObject(p.getString("json","")),p.getLong("at",0));}
        catch(Exception e){return null;}
    }
    public static synchronized void select(Context c,String label,double lat,double lon){
        if(!(Math.abs(lat)<=90&&Math.abs(lon)<=180))throw new IllegalArgumentException();
        String point=String.format(Locale.ROOT,"latitude=%.2f&longitude=%.2f",lat,lon);
        prefs(c).edit().clear().putString("point",point).putString("label",label).apply();
        Constraints net=new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        WorkManager wm=WorkManager.getInstance(c);
        wm.enqueueUniquePeriodicWork(JOB,ExistingPeriodicWorkPolicy.KEEP,new PeriodicWorkRequest.Builder(Refresh.class,1,TimeUnit.HOURS).setConstraints(net).build());
        wm.enqueueUniqueWork(JOB+".first",ExistingWorkPolicy.REPLACE,new OneTimeWorkRequest.Builder(Refresh.class).setConstraints(net).build());
    }
    public static synchronized void disable(Context c){
        prefs(c).edit().clear().putBoolean("disabled",true).apply();
        WorkManager.getInstance(c).cancelUniqueWork(JOB);
        WorkManager.getInstance(c).cancelUniqueWork(JOB+".first");
    }
    static void update(Context c,boolean force)throws Exception{
        SharedPreferences p=prefs(c);
        String point=p.getString("point",null);
        long at=now();
        long age=at-p.getLong("at",0);
        if(point==null||!force&&age>=0&&age<3300)return;
        try {
            String xml=download(Warnings.FEED);
            String alerts=Warnings.parse(xml,now());
            synchronized(WeatherStore.class){
                if(point.equals(p.getString("point",null))&&at>=p.getLong("warningsAt",0))
                    p.edit().putString("bulletin",xml).putString("warnings",alerts).putLong("warningsAt",at).apply();
            }
        } catch(Exception ignored) { /* An unavailable bulletin must not block the forecast. */ }
        if(!point.equals(p.getString("point",null)))return;
        JSONObject json=get(BASE+point+"&timezone=auto&timeformat=unixtime&forecast_days=7&hourly="+HOURS+"&daily="+DAYS+"&current=temperature_2m,apparent_temperature,weather_code,is_day,precipitation,wind_speed_10m,wind_gusts_10m");
        parse(json,at);
        synchronized(WeatherStore.class){
            if(point.equals(p.getString("point",null))&&at>=p.getLong("at",0))
                p.edit().putString("json",json.toString()).putLong("at",at).apply();
        }
    }
    public static final class Refresh extends Worker {
        public Refresh(Context c,WorkerParameters params){super(c,params);}
        @Override public Result doWork(){
            try{update(getApplicationContext(),false);return Result.success();}
            catch(Exception e){return getRunAttemptCount()<2?Result.retry():Result.failure();}
        }
    }
    // Caller requests foreground coarse permission before this one-shot lookup.
    @SuppressWarnings("deprecation")
    public static void locate(Context c,Consumer<Location> callback){
        LocationManager lm=(LocationManager)c.getSystemService(Context.LOCATION_SERVICE);
        Handler handler=new Handler(Looper.getMainLooper());
        class Once implements LocationListener {
            boolean done;
            public void onLocationChanged(Location loc){
                if(done)return;
                done=true;
                try{lm.removeUpdates(this);}catch(SecurityException ignored){}
                callback.accept(loc);
            }
            public void onStatusChanged(String p,int s,android.os.Bundle b){}
            public void onProviderEnabled(String p){}
            public void onProviderDisabled(String p){onLocationChanged((Location) null);}
        }
        Once once=new Once();
        try{
            lm.requestSingleUpdate(LocationManager.NETWORK_PROVIDER,once,Looper.getMainLooper());
            handler.postDelayed(()->once.onLocationChanged((Location) null),15000);
        }catch(RuntimeException e){once.onLocationChanged((Location) null);}
    }
}
