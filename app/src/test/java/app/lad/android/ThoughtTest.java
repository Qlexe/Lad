package app.lad.android;

import org.json.*;
import org.junit.Test;
import java.time.*;
import java.util.*;
import static org.junit.Assert.*;
import static app.lad.android.LadAssistant.object;

public class ThoughtTest {
    private final LocalDate day = LocalDate.of(2026,12,23);

    @Test public void memoryRequiresExplicitPerRecordConsentEvenOnOverview() {
        JSONArray input = new JSONArray()
            .put(object("category","Уподобання","text","старий запис"))
            .put(object("category","Цілі","text","приватний", "shared",false))
            .put(object("category","Цілі","text","рядок", "shared","true"))
            .put(object("category","Цілі","text","дозволено", "shared",true, "id","secret-id", "source","chat"));
        var result = LadAssistantStore.selectMemory(input, "", true);
        assertEquals(1,result.length());
        assertEquals(2,result.optJSONObject(0).length());
        assertEquals("дозволено",result.optJSONObject(0).optString("text"));
        assertEquals(4,input.length());
        LadData.put(input.optJSONObject(3),"shared",false);
        assertEquals(0,LadAssistantStore.selectMemory(input,"дозволено",true).length());
    }

    @Test public void relevantApprovedMemoryIsBoundedAndPrioritized() {
        JSONArray entries = new JSONArray();
        entries.put(object("category","Розпорядок дня","text","Ранкова прогулянка", "shared",true));
        for(int i=0;i<20;i++) entries.put(object("category","Планування","text","Ранкова справа "+i,"shared",true));
        var found = LadAssistantStore.selectMemory(entries, "Ранкова прогулянка", false);
        assertEquals(4,found.length());
        assertEquals("Ранкова прогулянка",found.optJSONObject(0).optString("text"));
        assertEquals(0,LadAssistantStore.selectMemory(entries,"покупки",false).length());
        for(int i=0;i<entries.length();i++) LadData.put(entries.optJSONObject(i),"text","а".repeat(280));
        assertTrue(LadAssistantStore.selectMemory(entries,"",true).toString().length() <= 1000);
    }

    @Test public void newAndLegacyCategoriesCoexist() {
        assertTrue(Arrays.asList(LadAssistant.CATEGORIES).containsAll(Arrays.asList("Уподобання","Особисті цілі",
            "Розпорядок дня","Повторювані обставини","Обмеження","Особливості планування","Цілі","Планування")));
    }

    @Test public void onlyUserTextAndClockEnterSingleTurnRequest() throws Exception {
        var payload = Thought.payload("Думка: \"текст\"\nще одна",day.atStartOfDay(ZoneOffset.UTC));
        assertFalse(payload.has("tools"));
        assertEquals(1,payload.getJSONArray("contents").length());
        var user = new JSONObject(payload.getJSONArray("contents").getJSONObject(0)
            .getJSONArray("parts").getJSONObject(0).getString("text"));
        assertEquals(2,user.length());
        assertEquals("Думка: \"текст\"\nще одна",user.getString("text"));
        assertTrue(user.has("local_time"));
    }

    @Test public void allSevenKindsParseWithoutPerformingActions() {
        JSONArray answer = new JSONArray();
        for (var kind : Thought.Kind.values()) answer.put(object("kind",kind.name().toLowerCase(Locale.ROOT),
            "title","Запис", "start","09:00","end","09:30","frequency","weekdays","shared",true));
        var items = Thought.parse("```json\n"+answer+"\n```",day);
        assertEquals(7,items.size());
        for (var draft : items) {
            assertEquals("",draft.validation(day.atStartOfDay()));
            assertEquals(day,draft.date());
            if (draft.kind().privateList()) assertFalse(draft.localRow("x").has("shared"));
            if (draft.kind()==Thought.Kind.HABIT) assertTrue(draft.suggestion().weekdays());
        }
    }

    @Test public void invalidResponseNeverSilentlyBecomesAnAction() {
        for (String answer : Arrays.asList("[]", "hello", "[null]", "[{\"kind\":\"delete_task\",\"title\":\"x\"}]",
            "[{\"kind\":\"idea\",\"title\":3}]", "[{\"kind\":\"task\",\"title\":\"x\",\"date\":\"2026-02-30\"}]",
            "[{\"kind\":\"event\",\"title\":\"x\",\"start\":\"24:10\"}]")) {
            assertThrows(IllegalArgumentException.class, () -> Thought.parse(answer,day));
        }
        JSONArray many = new JSONArray();
        for (int i=0;i<=Thought.LIMIT;i++) many.put(object("kind","goal","title","x"+i));
        assertThrows(IllegalArgumentException.class, () -> Thought.parse(many.toString(),day));
    }

    @Test public void incompleteTimesRemainEditableButCannotBeSaved() {
        var reminder = Thought.decode(object("kind","reminder","title","Вода"),day);
        assertFalse(reminder.validation(day.atStartOfDay()).isEmpty());
        var expired = Thought.decode(object("kind","reminder","title","Вода","start","10:30"),day);
        assertFalse(expired.validation(day.atTime(10,30)).isEmpty());
        assertEquals("",expired.validation(day.atTime(10,29)));
        var reversed = Thought.decode(object("kind","event","title","Зустріч","start","10:00","end","09:00"),day);
        assertFalse(reversed.validation(day.atStartOfDay()).isEmpty());
    }

    @Test public void shelfRoundTripsWithoutBeingConvertedToGoogleObjects() {
        var reminder = new Thought(Thought.Kind.REMINDER,"Тест","деталі",day,LocalTime.NOON,null,false);
        assertEquals(reminder, Thought.decode(reminder.localRow("key"),day.plusDays(3)));
        assertThrows(IllegalStateException.class,reminder::suggestion);
        assertThrows(IllegalStateException.class, () -> Thought.decode(object("kind","journal","title","текст"),day).localRow("key"));
    }

    @Test public void offlineSplitRetainsAllSevenCategoriesAndLocalTime() {
        var result = Thought.local("Завдання: Купити хліб; Подія: Зустріч о 14:30\nНагадай завтра о 15:45 зателефонувати\n"
            + "Ідея: Маршрут\nЩоденник: Чудовий день\nЗвичка: Вода щодня\nМета: Навчитися плавати");
        assertEquals(7,result.size());
        for (int i=0;i<7;i++) assertEquals(Thought.Kind.values()[i],result.get(i).kind());
        assertEquals(LocalTime.of(14,30),result.get(1).start());
        assertEquals(LocalTime.of(15,45),result.get(2).start());
        assertEquals("Чудовий день",result.get(4).title());
        assertThrows(IllegalArgumentException.class, () -> Thought.local("ідея;".repeat(21)));
    }
}
