package app.lad.android.weather;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

public final class Forecast {
    private static final DateTimeFormatter FORECAST_TIME = DateTimeFormatter.ofPattern("dd.MM HH:mm",Locale.ROOT);
    public enum Mode { AUTO, OUTDOOR, PARTIAL, INDOOR }
    private static final Pattern OUT = Pattern.compile("прогуля|гуляти|велосип|велопрог|пробіж|бігати|надворі|на вулиці|на дворі|пікнік|городі|outdoor|cycling|walking");
    private static final Pattern TRIP = Pattern.compile("магазин|аптек|поїзд|дорог|пошту|до лікаря|зупинк|вокзал|супермаркет|commute|shopping");
    public static Mode resolve(Mode mode, String title, String category, String note) {
        if(mode!=Mode.AUTO) return mode;
        String s=(title+" "+category+" "+note).toLowerCase(Locale.ROOT);
        if(s.matches("(?s).*(зум|zoom|онлайн|вдома|удома|тренажер|у приміщенні).*")) return Mode.INDOOR;
        return OUT.matcher(s).find()? Mode.OUTDOOR : TRIP.matcher(s).find()? Mode.PARTIAL : Mode.INDOOR;
    }
    public static final class Hour {
        public final long at;
        public final double temp,feel,prob,mm,rain,snow,wind,gust,humidity,uv,visibility;
        public final int code;
        public final boolean day;
        public Hour(long epochSeconds,int code,boolean day,double temp,double feel,double prob,
                    double mm,double rain,double snow,double wind,double gust,double humidity,double uv,double visibility) {
            at=epochSeconds; this.code=code; this.day=day; this.temp=temp; this.feel=feel;
            this.prob=prob; this.mm=mm; this.rain=rain; this.snow=snow; this.wind=wind;
            this.gust=gust; this.humidity=humidity; this.uv=uv; this.visibility=visibility;
        }
        boolean wet(){return prob>=50 || mm>=0.1 || rain>0 || snow>0 || code>=51;}
        boolean dry(){return prob>=0 && prob<30 && mm==0 && !wet() && code>=0;}
        int priority(){
            if(code>=95) return 10;
            if(code==56||code==57||code==66||code==67) return 9;
            if(gust>=50||wind>=35) return 8;
            if(wet()) return 7;
            if(visibility<1000||code==45||code==48) return 6;
            if(feel<=-5||feel>=30||uv>=6) return 5;
            if(!day) return 2;
            return 1;
        }
        public String label(){
            switch(priority()){
                case 10:return "⛈ Гроза";
                case 9:return "🌧 Переохолоджені опади";
                case 8:return "💨 Вітер";
                case 7:
                    if(snow>0||code>=71&&code<=77||code==85||code==86) return "❄ Сніг";
                    if(code>=51&&code<=55) return "🌦 Мряка";
                    return code>=61||rain>0?"🌧 Дощ":"☂ Можливі опади";
                case 6:return code==45||code==48?"🌫 Туман":"🌫 Погана видимість";
                case 5:return feel>=30?"🌡 Спека":feel<=-5?"❄ Мороз":"☀ Високий УФ";
                case 2:return "☾ Ніч";
                default:return code<0?"— Немає даних":code==0?"☀ Ясно":code<=2?"🌤 Мінлива хмарність":"☁ Хмарно";
            }
        }
        String detail(){
            return label()+" · "+num(temp)+"° (відч. "+num(feel)+"°), опади "+num(prob)+"%, "+decimal(mm)+" мм, дощ "+decimal(rain)+" мм, сніг "+decimal(snow)+" см, вітер "+num(wind)+" км/год, пориви "+num(gust)+" км/год, вологість "+num(humidity)+"%, УФ "+decimal(uv)+", видимість "+num(visibility)+" м";
        }
    }
    public static String num(double d){return Double.isNaN(d)?"—":Long.toString(Math.round(d));}
    public static String decimal(double d){return Double.isNaN(d)?"—":Double.toString(d);}
    public static final class Day {
        public final long sunrise,sunset;
        public final String summary;
        public final LocalDate date;
        public final String temperature, precipitation, details;
        public final double high;
        public final int code;
        public Day(long rise, long set, String summary) {
            this(rise, set, null, "", "", "", summary, Double.NaN, -1);
        }
        Day(long rise, long set, LocalDate date, String temperature, String precipitation,
                String details, String summary, double high, int code) {
            sunrise = rise;
            sunset = set;
            this.date = date;
            this.temperature = temperature;
            this.precipitation = precipitation;
            this.details = details;
            this.summary = summary;
            this.high = high;
            this.code = code;
        }
    }
    public final ZoneId zone;
    public final long fetched;
    public final List<Hour> hours;
    public final List<Day> days;
    public final String current;
    public Forecast(ZoneId zone,long fetched,List<Hour> hours,List<Day> days,String current){
        this.zone=zone; this.fetched=fetched; this.hours=Collections.unmodifiableList(new ArrayList<>(hours));
        this.days=Collections.unmodifiableList(new ArrayList<>(days)); this.current=current;
    }
    public String time(long at){return Instant.ofEpochSecond(at).atZone(zone).format(FORECAST_TIME);}
    public boolean stale(long now){return now-fetched>10800||now<fetched-300;}
    public List<Hour> slice(long start,long end){
        List<Hour> a=new ArrayList<>();
        if(end<=start)return a;
        for(Hour h:hours)if(h.at<end&&h.at+3600>start)a.add(h);
        return a;
    }
    public boolean covers(List<Hour> a,long start,long end){
        long cursor=start;
        for(Hour h:a){if(h.at>cursor)return false;cursor=h.at+3600;}
        return start<end&&cursor>=end;
    }
    public int risk(Mode mode, long start, long end) {
        if (mode == Mode.INDOOR || mode == Mode.AUTO) return 0;
        List<Hour> hours = slice(start, end);
        if (!covers(hours, start, end)) return 0;
        int risk = 0;
        for (Hour hour : hours) risk = Math.max(risk, hour.priority());
        return mode == Mode.PARTIAL && risk < 7 ? 0 : risk;
    }
    public String badge(Mode mode,long start,long end){
        if(mode==Mode.INDOOR||mode==Mode.AUTO)return "";
        List<Hour> a=slice(start,end);
        if(!covers(a,start,end))return "";
        Hour top=a.get(0);
        for(Hour h:a)if(h.priority()>top.priority()||h.priority()==top.priority()&&h.prob>top.prob)top=h;
        if(mode==Mode.PARTIAL&&top.priority()<5)return "";
        if(top.priority()<5)for(Day d:days)if(start<d.sunset&&d.sunset<end)return "🌇 "+time(d.sunset).substring(6);
        return top.label().split(" ")[0]+" "+(top.priority()==7&&!Double.isNaN(top.prob)?num(top.prob)+"%":num(top.temp)+"°");
    }
    public String details(long start,long end){
        List<Hour>a=slice(start,end);
        StringBuilder b=new StringBuilder();
        if(!covers(a,start,end))b.append("Прогноз неповний\n");
        for(Hour h:a)b.append(time(h.at)).append("  ").append(h.detail()).append("\n\n");
        return b.append(drierWindow(a,start,end)).toString();
    }
    public String drierWindow(List<Hour> selected,long start,long end){
        if(selected.stream().anyMatch(Hour::wet)){
            long from=-1,to=-1;
            for(Hour h:hours){
                if(h.at<end)continue;
                if(!h.dry()){from=-1;continue;}
                if(from<0||to!=h.at)from=h.at;
                to=h.at+3600;
                if(to-from>=end-start)return "Менша ймовірність опадів · "+time(from)+" – "+time(to);
            }
        }
        return "";
    }
    public String compact(long start,long end){
        if(start>=end)return "";
        StringBuilder data=new StringBuilder();
        for(Day d:days)if(d.sunrise>0){
            LocalDate date=Instant.ofEpochSecond(d.sunrise).atZone(zone).toLocalDate();
            if(date.atStartOfDay(zone).toEpochSecond()<end&&date.plusDays(1).atStartOfDay(zone).toEpochSecond()>start)
                data.append(d.summary).append('\n');
        }
        List<Hour> selected=slice(start,end);
        if(end-start>3*86400L && !days.isEmpty())return data.toString();
        for(int i=0;i<selected.size();){
            Hour first=selected.get(i),last=first,peak=first;
            int j=i+1;
            while(j<selected.size()&&j-i<3){
                Hour next=selected.get(j);
                if(next.at!=last.at+3600||next.priority()!=first.priority()||next.code!=first.code
                    || Math.abs(first.feel-next.feel)>3 || next.dry()!=first.dry())break;
                if(next.priority()==8 ? next.gust>peak.gust : next.prob>peak.prob)peak=next;
                last=next;
                j++;
            }
            data.append(time(first.at)).append("–").append(time(last.at+3600).substring(6))
                .append(" ").append(peak.label()).append(" ").append(num(peak.temp)).append("° відч.")
                .append(num(peak.feel)).append("° опади ").append(num(peak.prob)).append("% ")
                .append(decimal(peak.mm)).append("мм вітер/пориви ").append(num(peak.wind)).append("/")
                .append(num(peak.gust)).append("км/год");
            if(peak.uv>=3)data.append(" УФ ").append(decimal(peak.uv));
            if(peak.visibility<2000)data.append(" видимість ").append(num(peak.visibility)).append("м");
            data.append('\n');
            i=j;
        }
        return data.toString();
    }
    public String context(long now,long start,long end){
        if(stale(now)||start>=end)return "";
        StringBuilder b=new StringBuilder();
        for(Hour h:slice(start,end)){
            b.append(time(h.at)+" "+h.label()+" "+num(h.temp)+"/"+num(h.feel)+"° "+num(h.prob)+"% "+decimal(h.mm)+"мм "+num(h.wind)+"/"+num(h.gust)+"км/год");
            if(h.uv>=3)b.append(" УФ "+decimal(h.uv));
            if(h.visibility<2000)b.append(" "+num(h.visibility)+"м");
            b.append('\n');
        }
        for(Day d:days)if(d.sunrise>0){
            LocalDate date=Instant.ofEpochSecond(d.sunrise).atZone(zone).toLocalDate();
            if(date.atStartOfDay(zone).toEpochSecond()<end&&date.plusDays(1).atStartOfDay(zone).toEpochSecond()>start)
                b.append(d.summary).append('\n');
        }
        if(b.length()==0)return "";
        return "Прогноз "+zone+", отримано "+time(fetched)+". Температура/відчутна, ймовірність і кількість опадів, вітер/пориви. — означає невідомо. Враховуй увесь час справ надворі та дорогу, вільні проміжки і графік світла. Не перенось справи без згоди. Не вигадуй пропущені години чи офіційні попередження.\n"+b;
    }
}
