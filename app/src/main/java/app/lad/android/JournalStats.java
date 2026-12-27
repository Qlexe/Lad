package app.lad.android;

import android.graphics.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.time.*;
import java.time.temporal.*;
import java.util.*;
import static app.lad.android.JournalStore.*;

final class JournalStats {
    final JournalUi ui;
    final MainActivity app;
    int tab;
    LocalDate until=LocalDate.now(),from=until.minusDays(29);
    int period=30;
    JournalStats(JournalUi ui) {this.ui=ui;app=ui.app;}

    int focus(LocalDate day) {
        JSONArray all=app.data.optJSONArray("focusSessions");
        long seconds=0;
        for(int i=0;all!=null && i<all.length();i++) {
            var row=all.optJSONObject(i);
            if(day.toString().equals(row.optString("date"))) seconds+=row.optLong("seconds");
        }
        return (int)(seconds/60);
    }

    static class Day {
        int count;
        final IntSummaryStatistics mood=new IntSummaryStatistics(),energy=new IntSummaryStatistics();
        void add(JSONObject entry) {
            count++;
            if(score(entry)>0) mood.accept(score(entry));
            int value=entry.optInt("energy");
            if(value>0 && value<=5) energy.accept(value);
        }
    }

    static Map<LocalDate,Day> aggregate(List<JSONObject> entries) {
        Map<LocalDate,Day> days=new TreeMap<>();
        for(var entry:entries) days.computeIfAbsent(JournalUi.date(entry),k->new Day()).add(entry);
        return days;
    }

    boolean render(LinearLayout parent) {
        LinearLayout tabs=ui.strip(parent);
        String[] labels={"Огляд","Звички","Настрій","ШІ"};
        for(int i=0;i<labels.length;i++) {
            int n=i;ui.chip(tabs,labels[n],tab==n,()->{tab=n;app.render();});
        }
        if(tab==1) return false;
        if(tab==0) new AnalyticsUi(app).section(parent);
        if(ui.locked()) {ui.unlock(parent);return true;}
        if(tab==3) {reports(parent);return true;}
        LinearLayout periods=ui.strip(parent);
        for(int n:new int[]{7,30,90,365}) ui.chip(periods,n==365?"Рік":n+" днів",period==n,()->{
            period=n;until=LocalDate.now();from=until.minusDays(n-1);app.render();
        });
        ui.chip(periods,"Дати",period==0,()->range((a,b)->{period=0;from=a;until=b;app.render();}));
        if(period>0) {until=LocalDate.now();from=until.minusDays(period-1);}
        if(!ui.prefs.getBoolean("journalAnalytics",true)) {
            parent.addView(app.action("Увімкнути аналітику в налаштуваннях",ui::settings));return true;
        }
        List<JSONObject> entries=ui.store.range(from,until);
        Map<LocalDate,Day> days=aggregate(entries);
        int duration=(int)ChronoUnit.DAYS.between(from,until)+1;
        var previous=ui.store.range(from.minusDays(duration),from.minusDays(1));
        var old=aggregate(previous);
        LinearLayout overview=app.card(parent,tab==2?"Настрій та енергія":"Огляд");
        line(overview,from+" — "+until);
        line(overview,"Записів · "+entries.size()+"   "+delta(entries.size(),previous.size())+"   Днів · "+days.size());
        for(boolean mood:new boolean[]{true,false}) {
            double current=mean(days,mood);
            line(overview,(mood?"Настрій":"Енергія")+" · "+(current==0?"—":number(current)+" / 5  "+
                (mean(old,mood)>0?delta(current,mean(old,mood)):"")));
        }
        if(!days.isEmpty()) {
            line(overview,"Зелений · настрій     Синій · енергія");
            HorizontalScrollView scroll=new HorizontalScrollView(app);
            scroll.addView(new Graph(days,duration),new FrameLayout.LayoutParams(app.dp(Math.max(275,24*duration)),app.dp(182)));
            overview.addView(scroll);
            androidx.core.view.OneShotPreDrawListener.add(scroll, () -> scroll.scrollTo(scroll.getChildAt(0).getWidth(), 0));
        }
        if(tab==2) {
            heat(parent,days,duration);
            distribution(parent,entries);
        }
        performance(parent,days,duration);
        return true;
    }

    void reports(LinearLayout parent) {
        var panel=app.card(parent,"Підсумок щоденника");
        LinearLayout choices=ui.strip(panel);
        for(int n:new int[]{1,7,30,365}) {
            String label=switch(n){case 1->"День";case 7->"Тиждень";case 30->"Місяць";default->"Рік";};
            ui.chip(choices,label,false,()->{
                LocalDate now=LocalDate.now();
                LocalDate start=n==30?now.minusMonths(1).plusDays(1):n==365?now.minusYears(1).plusDays(1):now.minusDays(n-1);
                ui.reflection.choose(null,start,now);
            });
        }
        panel.addView(app.action("Довільний період",()->range((a,b)->ui.reflection.choose(null,a,b))));
        for(JSONObject item:ui.store.rows("report")) panel.addView(app.action(item.optString("title"),()->ui.reflection.report(item)));
        LadReview.section(app,parent);
    }

    void range(java.util.function.BiConsumer<LocalDate,LocalDate> chosen) {
        app.pickDate(from,a->app.pickDate(until,b->{
            if(b.isBefore(a)) app.toast("Кінцева дата раніше початкової");else chosen.accept(a,b);
        }));
    }

    static double mean(Map<LocalDate,Day> days,boolean mood) {
        return days.values().stream().mapToDouble(day->(mood?day.mood:day.energy).getAverage())
            .filter(x->x>0).average().orElse(0);
    }

    String number(double n) {return String.format(Locale.forLanguageTag("uk"),"%.1f",n);}
    String delta(double a,double b) {return (a>b?"↑ ":a<b?"↓ ":"± ")+number(Math.abs(a-b));}
    void line(LinearLayout panel,String text) {
        var label=app.label(text,15,app.INK,false);label.setPadding(0,app.dp(4),0,app.dp(4));panel.addView(label);
    }

    void heat(LinearLayout parent,Map<LocalDate,Day> days,int length) {
        var panel=app.card(parent,"Карта настрою");
        LinearLayout row=null;
        for(int i=0;i<length;i++) {
            if(i%14==0) {row=app.row();panel.addView(row);}
            LocalDate day=from.plusDays(i);
            var value=days.get(day);
            int level=value==null?0:(int)Math.round(value.mood.getAverage());
            View cell=new View(app);
            cell.setBackground(app.shape(level==0?app.PAPER:JournalUi.COLORS[level],5));
            cell.setContentDescription(day+" "+MOODS[level]);
            cell.setOnClickListener(v->app.journalDate(day));
            var params=new LinearLayout.LayoutParams(0,app.dp(20),1);params.setMargins(2,2,2,2);
            row.setWeightSum(14);row.addView(cell,params);
        }
    }

    void distribution(LinearLayout parent,List<JSONObject> entries) {
        for(String key:List.of("emotions","factors")) {
            var panel=app.card(parent,key.equals("emotions")?"Емоції":"Чинники настрою");
            Map<String,Integer> counts=new HashMap<>();
            for(var entry:entries) for(String word:entry.optString(key).split(",")) {
                if(!word.isBlank()) counts.merge(word.strip().toLowerCase(Locale.ROOT),1,Integer::sum);
            }
            if(counts.isEmpty()) line(panel,"Немає позначок за цей період");
            counts.entrySet().stream().sorted(Map.Entry.<String,Integer>comparingByValue().reversed())
                .forEach(e->line(panel,e.getKey()+" · "+e.getValue()));
        }
        var panel=app.card(parent,"Настрій протягом тижня й дня");
        String[] names={"Пн","Вт","Ср","Чт","Пт","Сб","Нд","Ранок","Обід","Вечір"};
        Map<Integer,IntSummaryStatistics> groups=new TreeMap<>();
        for(var item:entries) {
            if(score(item)==0) continue;
            groups.computeIfAbsent(JournalUi.date(item).getDayOfWeek().getValue()-1,k->new IntSummaryStatistics()).accept(score(item));
            if(item.optString("time").isEmpty()) continue;
            int hour=LocalTime.parse(item.optString("time")).getHour();
            groups.computeIfAbsent(hour<12?7:hour<18?8:9,k->new IntSummaryStatistics()).accept(score(item));
        }
        groups.forEach((key,v)->line(panel,names[key]+" · "+number(v.getAverage())+" / 5  ("+v.getCount()+")"));
    }

    void performance(LinearLayout parent,Map<LocalDate,Day> days,int duration) {
        LinearLayout panel=app.card(parent,"Справи та звички");
        JSONArray habits=LadStats.active(app.data);
        int[][] totals=new int[2][4];
        var calendar=app.journalRange(from,until);
        Map<String,DoubleSummaryStatistics> groups=new LinkedHashMap<>();
        for(int i=0;i<duration;i++) {
            LocalDate date=from.plusDays(i);
            var value=days.get(date);
            var entries=calendar.get(date);
            int[] sums=totals[i<duration/2?0:1];
            for(var entry:entries) if(entry.toggle()!=null) {sums[1]++;if(entry.done()) sums[0]++;}
            for(var list:app.tasks.entrySet()) for(int j=0;j<list.getValue().length();j++) {
                var task=list.getValue().optJSONObject(j);
                if(task==null || task.optBoolean("deleted") || !date.equals(MainActivity.taskDay(task))
                    || app.powerUi.taskTime(list.getKey(),task.optString("id"))!=null) continue;
                sums[1]++;
                if(app.taskDone(list.getKey(),task)) sums[0]++;
            }
            for(int j=0;j<habits.length();j++) {
                var habit=habits.optJSONObject(j);
                if(!HabitPlan.scheduled(habit,date)) continue;
                boolean done=HabitPlan.done(habit,date);
                sums[3]++;if(done) sums[2]++;
                group(groups,habit.optString("name")+(done?" · виконано":" · пропущено"),value);
            }
            group(groups,focus(date)>0?"З фокусом":"Без фокусу",value);
            group(groups,DayScheduleUi.occupiedMinutes(entries)>=240?"Зайнято від 4 год":"Зайнято до 4 год",value);
        }
        for(int i=0;i<2;i++) {
            int[] s=totals[i];line(panel,(i==0?"Перша":"Друга")+" половина · справи "+s[0]+"/"+s[1]+" · звички "+s[2]+"/"+s[3]);
        }
        var links=app.card(parent,"Середній настрій за умовами");
        groups.forEach((name,v)->line(links,name+" · "+number(v.getAverage())+" / 5  ("+v.getCount()+" дн.)"));
        if(groups.isEmpty()) line(links,"Додай оцінки настрою для порівняння");
    }

    void group(Map<String,DoubleSummaryStatistics> groups,String key,Day value) {
        if(value!=null && value.mood.getCount()>0) groups.computeIfAbsent(key,k->new DoubleSummaryStatistics()).accept(value.mood.getAverage());
    }

    final class Graph extends View {
        final Map<LocalDate,Day> days;
        final int length;
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Graph(Map<LocalDate,Day> days,int length) {
            super(app);this.days=days;this.length=length;
            paint.setTextSize(app.dp(11));paint.setTextAlign(Paint.Align.CENTER);
            setOnTouchListener((v,e)->{
                if(e.getAction()==MotionEvent.ACTION_UP) {
                    v.performClick();
                    int index=Math.min(length-1,Math.max(0,(int)(e.getX()*length/getWidth())));
                    app.journalDate(from.plusDays(index));
                }
                return true;
            });
        }
        float y(double value) {return app.dp(144)-(float)(value-1)*app.dp(30);}
        @Override protected void onDraw(Canvas canvas) {
            float step=(float)getWidth()/length;
            paint.setStrokeWidth(app.dp(1));paint.setColor(app.PAPER);
            for(int n=1;n<=5;n++) canvas.drawLine(0,y(n),getWidth(),y(n),paint);
            for(int i=0;i<length;i++) {
                float x=step*(i+.5f);LocalDate day=from.plusDays(i);
                paint.setColor(app.MUTED);canvas.drawText(""+day.getDayOfMonth(),x,app.dp(169),paint);
                Day value=days.get(day);
                if(value==null) continue;
                Day previous=days.get(day.minusDays(1));
                for(int series=0;series<2;series++) {
                    var points=series==0?value.mood:value.energy;
                    if(points.getCount()==0) continue;
                    float pos=y(points.getAverage());
                    paint.setColor(series==0?app.GREEN:0xff5189dc);paint.setStrokeWidth(app.dp(2));
                    canvas.drawLine(x,y(points.getMin()),x,y(points.getMax()),paint);
                    canvas.drawCircle(x,pos,app.dp(4),paint);
                    if(previous!=null) {
                        var old=series==0?previous.mood:previous.energy;
                        if(old.getCount()>0) canvas.drawLine(x-step,y(old.getAverage()),x,pos,paint);
                    }
                }
            }
        }
    }
}
