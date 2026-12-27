package app.lad.android;

import org.junit.Test;
import org.json.*;
import java.time.LocalDate;
import java.util.*;
import static org.junit.Assert.*;

public class JournalTest {
    @Test public void journalDictationDefaultsToTranscribingAfterRecording() {
        assertEquals(LadAi.VoiceMode.CLOUD_RECORD,JournalUi.dictationMode(""));
        assertEquals(LadAi.VoiceMode.CLOUD_RECORD,JournalUi.dictationMode("unknown"));
        assertEquals(LadAi.VoiceMode.CLOUD_LIVE,JournalUi.dictationMode("CLOUD_LIVE"));
        assertEquals(LadAi.VoiceMode.LOCAL,JournalUi.dictationMode("LOCAL"));
    }

    @Test public void journalLiveWhisperRequestsVoiceDetection() throws Exception {
        JSONObject request=LadVoice.transcriptionRequest("dGVzdA==","uk",true);
        assertEquals("transcribe",request.getString("task"));
        assertEquals("uk",request.getString("language"));
        assertTrue(request.getBoolean("vad_filter"));
        assertFalse(request.getBoolean("condition_on_previous_text"));

        JSONObject defaultRequest=LadVoice.transcriptionRequest("dGVzdA==","uk",false);
        assertFalse(defaultRequest.has("vad_filter"));
        assertFalse(defaultRequest.has("condition_on_previous_text"));
    }

    @Test public void oldJournalHasStableIdsAndKeepsText() throws Exception {
        JSONObject root=LadData.parse(null);
        root.getJSONObject("journal").put("2025-12-12",new JSONObject().put("mood","Спокійно").put("text","Спогад"));
        JSONObject row=JournalStore.decode(LadData.parse(root.toString())).get(0);
        assertEquals("legacy-2025-12-12",row.getString("id"));
        assertEquals("Спокійно",row.getString("mood"));
        assertEquals("Спогад",row.getString("text"));
        assertEquals(3,JournalStore.score(row));
        assertEquals("",row.getString("time"));
    }

    @Test public void meanSkipsUnratedEntriesAndMissingDays() throws Exception {
        LocalDate day=LocalDate.of(2026,12,12);
        var entries=List.of(JournalStore.entry(day).put("score",2),JournalStore.entry(day).put("score",5),
            JournalStore.entry(day).put("energy",3),JournalStore.entry(day.plusDays(2)));
        var days=JournalStats.aggregate(entries);
        assertEquals(3,days.get(day).count);
        assertEquals(2,days.get(day).mood.getMin());
        assertEquals(5,days.get(day).mood.getMax());
        assertEquals(3.5,JournalStats.mean(days,true),0.01);
        assertEquals(3,JournalStats.mean(days,false),0.01);
        assertFalse(days.containsKey(day.plusDays(1)));
    }

    @Test public void snapshotKeepsMultipleRecordsAndConversations() throws Exception {
        JSONObject root=LadData.parse(null).put("journalVersion",2);
        for(int i=0;i<3;i++) {
            var entry=JournalStore.entry(LocalDate.now()).put("kind","entry")
                .put("turns",new JSONArray().put(new JSONObject().put("answer","Відповідь")));
            root.getJSONObject("journal").put(entry.getString("id"),entry);
        }
        var rows=JournalStore.decode(LadData.parse(root.toString()));
        assertEquals(3,rows.size());
        assertEquals("Відповідь",rows.get(0).getJSONArray("turns").getJSONObject(0).getString("answer"));
    }

    @Test public void onlyTextIsIncludedInReflection() throws Exception {
        var item=JournalStore.entry(LocalDate.now()).put("text","Тиша").put("transcript","Сьогодні")
            .put("media",new JSONArray().put("../unsafe.jpg").put("a".repeat(64)+".mp4"));
        assertEquals(1,JournalStore.files(item).size());
        assertTrue(JournalReflection.excerpt(item).contains("Сьогодні"));
        assertFalse(JournalReflection.excerpt(item).contains("mp4"));
        assertTrue(JournalReflection.rank(JournalReflection.terms("тиша"),item)>0);
    }
}
