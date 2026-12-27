package app.lad.android;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import org.junit.Test;
import static org.junit.Assert.*;

public class LadAiSuggestionsTest {
    private static final ZonedDateTime NOW = ZonedDateTime.parse("2026-12-11T10:00:00+02:00");

    @Test public void readsCreationFieldsAndHabitFrequency() {
        var proposals = LadAiSuggestions.parse("""
            ```json
            [
              {"kind":"task","title":"Переглянути план","details":"Вибрати одну пріоритетну справу.","date":"2026-12-11"},
              {"kind":"event","title":"Прогулянка","details":"Вийти на свіже повітря.","date":"2026-12-11","start":"13:00","end":"13:30"},
              {"kind":"habit","title":"Розминка","details":"Зробити кілька легких вправ.","date":"2026-12-12","frequency":"weekdays"}
            ]
            ```
            """, NOW, true, true);
        assertEquals(3, proposals.size());
        assertEquals(LocalDate.of(2026, 12, 11), proposals.get(0).date());
        assertEquals(LocalTime.of(13, 30), proposals.get(1).end());
        assertEquals(31, proposals.get(2).habitDraft().optInt("days"));
    }

    @Test public void rejectsUnavailablePastAndDuplicateProposals() {
        var proposals = LadAiSuggestions.parse("""
            [
              {"kind":"task","title":"Завдання","details":"Деталі","date":"2026-12-11"},
              {"kind":"event","title":"Подія","details":"Деталі","date":"2026-12-11","start":"09:00","end":"09:30"},
              {"kind":"habit","title":"Розминка","details":"Деталі","date":"2026-12-11","frequency":"daily"},
              {"kind":"habit","title":"розминка","details":"Інші деталі","date":"2026-12-11","frequency":"daily"}
            ]
            """, NOW, false, true);
        assertEquals(1, proposals.size());
    }

    @Test public void acceptsEmptyResultsAndCapsOutputAtFive() {
        assertTrue(LadAiSuggestions.parse("[]", NOW, true, true).isEmpty());
        assertNull(LadAiSuggestions.parse("broken", NOW, true, true));
        var entries = new org.json.JSONArray();
        for (int i = 0; i < 6; i++) {
            entries.put(LadAssistant.object("kind", "routine", "title", "Рутина " + i,
                "details", "Деталі", "date", "2026-12-11", "frequency", "daily"));
        }
        var proposals = LadAiSuggestions.parse(entries.toString(), NOW, true, true);
        assertEquals(5, proposals.size());
        assertTrue(proposals.get(0).habitDraft().optBoolean("routine"));
    }
}
