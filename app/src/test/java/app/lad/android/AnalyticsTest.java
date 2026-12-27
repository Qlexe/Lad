package app.lad.android;

import org.json.*;
import org.junit.Test;
import java.time.*;
import java.util.*;
import static org.junit.Assert.*;
import static app.lad.android.UsageTimeline.Kind.*;

public class AnalyticsTest {
    private final LocalDate today = LocalDate.of(2026, 12, 23);
    private final LadAnalytics data = new LadAnalytics(today, new DigitalBalance());
    private final long t = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();

    @Test public void switchingIgnoresDuplicateResumesAndStalePauses() {
        var events = new UsageTimeline(ZoneOffset.UTC, "lad", List.of());
        events.accept(t, ON, null);
        events.accept(t, ENTER, "a");
        events.accept(t + 100, ENTER, "a");
        events.accept(t + 250, ENTER, "b");
        events.accept(t + 300, EXIT, "a");
        events.accept(t + 400, EXIT, "b");
        events.accept(t + 550, LOCK, null);
        events.accept(t + 560, ENTER, "c");
        events.accept(t + 600, UNLOCK, null);
        events.accept(t + 650, OFF, null);
        events.finish(t + 1000);
        var d = events.days.get(today);
        assertEquals(600, d.screen);
        assertEquals(1, d.switches);
        assertEquals(250L, (long)d.apps.get("a"));
        assertEquals(150L, (long)d.apps.get("b"));
        assertEquals(50L, (long)d.apps.get("c"));
    }

    @Test public void delayedAlarmSkipsBreaksAndRespectsResumedSegment() {
        JSONArray trace = new JSONArray().put(100).put(150);
        long next = FocusTrace.advance(trace, 200, 0, 4, 250, 100, 20);
        assertEquals("[100,150,200,250,270,370]", trace.toString());
        assertEquals(390, next);
    }

    @Test public void workOverlapExcludesBreaksSelfAndScreenOff() {
        var events = new UsageTimeline(ZoneOffset.UTC, "lad", List.of(
            new UsageTimeline.Span(t + 600, t + 900), new UsageTimeline.Span(t, t + 300),
            new UsageTimeline.Span(t + 100, t + 400)));
        events.accept(t, ON, null);
        events.accept(t, ENTER, "lad");
        events.accept(t + 150, ENTER, "app");
        events.accept(t + 750, OFF, null);
        events.finish(t + 1000);
        var d = events.days.get(today);
        assertEquals(700, d.focus);
        assertEquals(400, d.other);
    }

    @Test public void midnightSplitsScreenAppAndSessionAndOmitsTruncatedDay() {
        var events = new UsageTimeline(ZoneOffset.UTC, "lad", List.of(new UsageTimeline.Span(t-100, t+500)));
        events.accept(t-90000000, OFF, null);
        events.accept(t-200, ON, null);
        events.accept(t-200, ENTER, "video");
        events.finish(t + 600);
        assertEquals(2, events.days.size());
        assertEquals(200, events.days.get(today.minusDays(1)).screen);
        assertEquals(100, events.days.get(today.minusDays(1)).other);
        assertEquals(500, events.days.get(today).other);
        assertEquals(600L, (long)events.days.get(today).apps.get("video"));
    }

    @Test public void dstUsesLocalMidnightAndNotFixed24Hours() {
        var zone = ZoneId.of("Europe/Berlin");
        var sunday = LocalDate.of(2026,3,29);
        long start = sunday.atStartOfDay(zone).toInstant().toEpochMilli();
        var events = new UsageTimeline(zone,"lad",List.of());
        events.accept(start-1, OFF,null);
        events.accept(start, ON,null);
        events.finish(start+86400000);
        assertEquals(23*3600000,events.days.get(sunday).screen);
        assertEquals(3600000,events.days.get(sunday.plusDays(1)).screen);
    }

    @Test public void noScreenEventsAreUnknown() {
        var events = new UsageTimeline(ZoneOffset.UTC, "lad", List.of());
        events.accept(t, ENTER,"a");
        events.finish(t+1000);
        assertTrue(events.days.isEmpty());
    }

    @Test public void cacheKeepsOnlyAggregatesAndSumsDays() throws Exception {
        var d = new UsageTimeline.Day();
        d.apps.put("pkg", 1000L);
        d.entertainment = 1000;
        d.screen = 2000;
        d.switches = 2;
        d.focus = 500;
        d.other = 250;
        var copy = DigitalBalance.decode(DigitalBalance.encode(d));
        copy.add(d);
        assertEquals(4000, copy.screen);
        assertEquals(2000, copy.entertainment);
        assertEquals(4, copy.switches);
        assertEquals(500, copy.other);
        assertEquals(1000, copy.focus);
        assertEquals(2000L, (long)copy.apps.get("pkg"));
    }

    @Test public void completedByInstantAndPendingByDueDate() throws Exception {
        data.tasks(new JSONObject("{savedAt:1,tasks:{list:[{status:'completed',completed:'2026-12-20T23:00:00Z'},"
            + "{due:'2026-12-21T00:00:00Z'},{deleted:true,due:'2026-12-22'},"
            + "{status:'completed',due:'2026-12-21'}, {due:'2026-12-24'}]}}"), ZoneOffset.ofHours(2));
        assertEquals(1, data.days.get(today.minusDays(2)).morning);
        assertTrue(data.undatedCompletions);
        var current = new WeeklyReport(data,false);
        assertTrue(current.facts[0].contains("Виконано за тиждень · 1"));
        assertTrue(current.facts[0].contains("цей період · 1"));
        var past = new WeeklyReport(data,true);
        assertEquals(today.minusDays(3),past.end);
        assertTrue(past.facts[0].contains("Виконано за тиждень · 0"));
    }

    @Test public void weeklyProgressUsesScheduledNonSkippedAndSavedTime() throws Exception {
        data.collect(new JSONObject("{habits:[{start:'2026-12-21',checks:{'2026-12-21':true,"
            + "'2026-12-22':{skip:true,done:false}}}],focusSessions:[{date:'2026-12-22',seconds:2700},"
            + "{date:'2026-12-20',seconds:3600}]}"));
        var report = new WeeklyReport(data,false);
        assertTrue(report.facts[1].contains("1 із 2"));
        assertTrue(report.facts[2].contains("45 хв"));
        assertNull(report.facts[0]);
        assertNull(report.facts[3]);
        assertNull(report.facts[4]);
        assertEquals(2, report.local.split("На наступний тиждень")[1].split("•").length - 1);
    }

    @Test public void outboundContainsOnlySelectedAggregates() throws Exception {
        data.collect(new JSONObject("{journal:{note:'secret'},focusSessions:[{date:'2026-12-22',name:'secret',seconds:900}]}"));
        var day = data.days.get(today);
        day.balance = new DayBalance(5,2,2,0,0,0,false);
        day.usage = new UsageTimeline.Day();
        day.usage.apps.put("secret",1200L);
        var report = new WeeklyReport(data,false);
        assertTrue(report.facts[4].contains("Сон · 0 хв"));
        assertTrue(report.facts[3].contains("1 із 3"));
        assertEquals("",report.selection(new boolean[5]));
        var payload = WeeklyReport.payload(report.selection(new boolean[]{false,false,true,false,false})).toString();
        assertFalse(payload.contains("secret"));
        assertFalse(payload.contains("Настрій"));
        assertFalse(payload.contains("Екран"));
        assertTrue(payload.contains("15 хв"));
    }

    @Test public void structuredResponseValidatesRecommendationCountAndContent() throws Exception {
        assertTrue(WeeklyReport.interpretation("{wins:'a',challenges:'b',tips:['c','d']}").contains("• d"));
        for (String tips : List.of("[]","['x']","['a','a']","['a',null]","['a','b','c','d']")) {
            try { WeeklyReport.interpretation("{wins:'a',challenges:'b',tips:"+tips+"}"); fail(); }
            catch (JSONException expected) { }
        }
    }

    @Test public void tiedRanksAndNoVariance() {
        assertTrue(Double.isNaN(Patterns.rho(new double[]{1,1}, new double[]{2,3},0,2)));
        assertEquals(-1, Patterns.rho(new double[]{0,0,3,4}, new double[]{3,3,2,1},0,4),1e-9);
    }

    @Test public void todayAndMissingDataNeverFillMinimumSample() {
        for (int i = 0; i < 14; i++) data.days.get(today.minusDays(i)).balance =
            new DayBalance(i%5+1,0,0,0,0,300+i%5*20,false);
        var shortSample = new Patterns(data);
        assertEquals(13,shortSample.maxPairs);
        assertTrue(shortSample.matches.isEmpty());
        data.days.get(today.minusDays(14)).balance = new DayBalance(5,0,0,0,0,380,false);
        assertEquals(1,new Patterns(data).matches.size());
    }

    @Test public void inconsistentHalvesDoNotYieldAClaim() {
        for (int i = 1; i <= 20; i++)
            data.days.get(today.minusDays(i)).balance = new DayBalance(i<=10?2:4,0,0,0,0,i*20,false);
        assertTrue(new Patterns(data).matches.isEmpty());
    }

    @Test public void focusTraceCurrentHonorsCountUpEvenWithStalePhaseAndDeadline() {
        assertEquals("[100,250]", FocusTrace.current(true, 100, 150, 1, 250, "[]"));
        assertEquals("[100,150]", FocusTrace.current(false, 100, 150, 0, 250, "[]"));
        assertEquals("[10,20]", FocusTrace.current(false, 100, 250, 1, 200, "[10,20]"));
    }

    @Test public void weeklyReportIncludesFocusAndSleepQualityWhenRecorded() {
        data.days.get(today).balance = new DayBalance(4, 3, 4, 5, 2, 420, false);
        data.days.get(today.minusDays(1)).balance = new DayBalance(0, 0, 0, 3, 4, -1, false);
        var report = new WeeklyReport(data, false);
        assertTrue(report.facts[4].contains("Концентрація · 4,0 / 5 (2 дн.)"));
        assertTrue(report.facts[4].contains("Якість сну · 3,0 / 5 (2 дн.)"));
        assertTrue(report.facts[4].contains("Сон · 7 год (1 дн.)"));
    }

    @Test public void emptyWeeklyReportHasNoOutboundSections() {
        var report = new WeeklyReport(data, false);
        for (String fact : report.facts) assertNull(fact);
        assertEquals("", report.selection(new boolean[]{true, true, true, true, true}));
        assertTrue(report.local.contains("Немає знімка Google Tasks"));
        assertTrue(report.local.contains("Немає оцінок за тиждень"));
    }
}
