package app.lad.android.weather;

import java.io.*;
import java.time.*;
import java.util.*;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

/** National bulletin. Never infer local coverage from a city name. */
public final class Warnings {
    private static final java.time.format.DateTimeFormatter WARNING_TIME = java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm");
    static final String FEED="https://feeds.meteoalarm.org/feeds/meteoalarm-legacy-atom-ukraine";
    public static String parse(String xml,long now)throws Exception{
        if(xml.contains("<!DOCTYPE")||xml.contains("<!ENTITY"))throw new IOException();
        SAXParserFactory factory=SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        Set<String> lines=new LinkedHashSet<>();
        class Handler extends DefaultHandler {
            Map<String,String> fields;
            StringBuilder text=new StringBuilder();
            boolean feed;
            public void startElement(String ns,String tag,String q,Attributes attrs){
                if(tag.equals("feed"))feed=true;
                if(tag.equals("entry"))fields=new HashMap<>();
                text.setLength(0);
            }
            public void characters(char[] chars,int offset,int n){if(text.length()<4096)text.append(chars,offset,n);}
            public void endElement(String ns,String tag,String q){
                if(fields==null)return;
                String s=text.toString().trim().replaceAll("\\s+"," ");
                if(!s.isEmpty())fields.put(tag,s.substring(0,Math.min(220,s.length())));
                if(!tag.equals("entry"))return;
                Map<String,String> entry=fields;
                fields=null;
                if(!"Actual".equalsIgnoreCase(entry.get("status")) ||
                    "Cancel".equalsIgnoreCase(entry.get("msgType")))return;
                try{
                    long expiry=OffsetDateTime.parse(entry.getOrDefault("expires","")).toEpochSecond();
                    if(expiry<=now)return;
                    String area=entry.getOrDefault("areaDesc","");
                    String title=entry.getOrDefault("headline",entry.getOrDefault("title",entry.getOrDefault("event","")));
                    if(title.isEmpty())return;
                    lines.add(area+" · "+title+" · до "+Instant.ofEpochSecond(expiry).atZone(ZoneId.of("Europe/Kyiv")).format(WARNING_TIME)+" (Київ)");
                }catch(DateTimeException ignored){}
            }
        }
        Handler h=new Handler();
        factory.newSAXParser().parse(new InputSource(new StringReader(xml)),h);
        if(!h.feed)throw new IOException();
        return String.join("\n\n",lines);
    }
}
