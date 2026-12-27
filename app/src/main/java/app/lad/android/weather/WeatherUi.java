package app.lad.android.weather;

import app.lad.android.AppExecutors;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import org.json.*;
import static app.lad.android.weather.WeatherStore.*;

public final class WeatherUi {
    private static final AppExecutors.Serial REQUESTS = new AppExecutors.Serial(AppExecutors.NETWORK);
    private WeatherUi(){}
    public static final int LOCATION_REQUEST=6213;
    private static boolean alive(Activity a){return !a.isFinishing()&&!a.isDestroyed();}
    private static void message(Activity a,String s){Toast.makeText(a,s,Toast.LENGTH_LONG).show();}
    private static void open(Activity a,String url){
        try{a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}
        catch(ActivityNotFoundException e){message(a,"Немає браузера");}
    }
    public static void settings(Activity a){
        String[] options={"Знайти місто в Open-Meteo","Визначити приблизне місце один раз","Оновити прогноз","Попередження Укргідрометцентру","Дані Open-Meteo","Вимкнути й очистити прогноз"};
        new AlertDialog.Builder(a).setTitle("Погода · "+prefs(a).getString("label","вимкнено"))
            .setItems(options,(dialog,index)->{
                switch(index){
                    case 0: cityInput(a);break;
                    case 1:
                        new AlertDialog.Builder(a).setTitle("Приблизне місце")
                            .setMessage("Open-Meteo отримає округлені координати для прогнозу. Місце визначається один раз. Доступ ШІ до прогнозу вмикається окремо в «Дані для ШІ».")
                            .setNegativeButton("Скасувати",null).setPositiveButton("Продовжити",(d,i)->{
                        if(a.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED)
                            a.requestPermissions(new String[]{android.Manifest.permission.ACCESS_COARSE_LOCATION},LOCATION_REQUEST);
                        else automatic(a);
                        }).show();break;
                    case 2:
                        if(!prefs(a).contains("point")){cityInput(a);break;}
                        refresh(a);break;
                    case 3:open(a,"https://www.meteo.gov.ua/ua/Meteorolohichni-poperedzhennya");break;
                    case 4:open(a,"https://open-meteo.com/");break;
                    case 5:disable(a);break;
                }
            }).show();
    }
    public static void refresh(Activity activity) {
        if (!enabled(activity)) return;
        REQUESTS.execute(() -> {
            String result;
            try {
                update(activity, true);
                result = "Прогноз оновлено";
            } catch (Exception error) {
                result = "Не вдалося оновити прогноз";
            }
            String message = result;
            activity.runOnUiThread(() -> {
                if (alive(activity)) message(activity, message);
            });
        });
    }
    public static void automatic(Activity a){
        locate(a,loc->{
            if(!alive(a))return;
            if(loc==null){message(a,"Місце недоступне. Введи місто вручну.");cityInput(a);return;}
            select(a,"Моє місце",loc.getLatitude(),loc.getLongitude());
        });
    }
    private static void cityInput(Activity a){
        EditText input=new EditText(a);input.setSingleLine();input.setHint("Наприклад, Пирятин");
        new AlertDialog.Builder(a).setTitle("Місто · Open-Meteo").setView(input)
          .setPositiveButton("Знайти",(dialog,i)->{
            String q=input.getText().toString().trim();
            if(q.length()<2){message(a,"Введи назву міста");return;}
            REQUESTS.execute(()->{
                try{
                    JSONArray results=cities(q);
                    if(results==null||results.length()==0){a.runOnUiThread(()->{if(alive(a))message(a,"Місто не знайдено");});return;}
                    String[] names=new String[results.length()];
                    double[] lat=new double[names.length],lon=new double[names.length];
                    for(int j=0;j<names.length;j++){
                        JSONObject city=results.getJSONObject(j);
                        names[j]=city.getString("name")+" · "+city.optString("admin1")+" · "+city.optString("country");
                        lat[j]=city.getDouble("latitude");lon[j]=city.getDouble("longitude");
                    }
                    a.runOnUiThread(()->{if(alive(a))new AlertDialog.Builder(a).setTitle("Обери місто")
                        .setItems(names,(d,k)->select(a,names[k],lat[k],lon[k])).show();});
                }catch(Exception e){a.runOnUiThread(()->{if(alive(a))message(a,"Пошук недоступний");});}
            });
          }).setNegativeButton("Скасувати",null).show();
    }
    public static void warnings(Activity a) {
        new MaterialAlertDialogBuilder(a)
            .setTitle("Попередження по Україні")
            .setMessage(bulletin(a))
            .setNegativeButton("УкрГМЦ", (d,i) -> open(a,"https://www.meteo.gov.ua/ua/Meteorolohichni-poperedzhennya"))
            .setPositiveButton("Закрити", null).show();
    }
    public static void bind(Activity a,TextView view,Forecast f,Forecast.Mode resolved,long start,long end,Runnable ask){
        String badge=f==null||f.stale(now())?"":f.badge(resolved,start,end);
        view.setText(badge);view.setOnClickListener(null);view.setContentDescription(null);
        view.setVisibility(badge.isEmpty()?View.GONE:View.VISIBLE);
        if(badge.isEmpty())return;
        view.setContentDescription("Погода · "+f.details(start,end));
        view.setOnClickListener(v->{
            AlertDialog.Builder dialog=new AlertDialog.Builder(a).setTitle("Погода · "+f.time(start))
                .setMessage(f.details(start,end)+"\n\nOpen-Meteo · оновлено "+f.time(f.fetched))
                .setPositiveButton("Закрити",null)
                .setNeutralButton("Попередження",(d,i)->open(a,"https://www.meteo.gov.ua/ua/Meteorolohichni-poperedzhennya"));
            if(ask!=null)dialog.setNegativeButton("Запитати ШІ",(d,i)->{
                if(f.stale(now())){message(a,"Спочатку онови прогноз");return;}
                ask.run();
            });
            dialog.show();
        });
    }
}
