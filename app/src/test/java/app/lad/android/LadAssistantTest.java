package app.lad.android;

import org.json.*;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;
import static app.lad.android.LadAssistant.object;

public class LadAssistantTest {
    private static JSONObject request() {
        return object("contents", new JSONArray().put(object("role", "user", "parts",
            new JSONArray().put(object("text", "Тест")))));
    }

    private static JSONObject response(JSONObject... parts) {
        JSONArray array = new JSONArray();
        for (JSONObject part : parts) array.put(part);
        return object("candidates", new JSONArray().put(object("content", object("role", "model", "parts", array))),
            "usageMetadata", object("totalTokenCount", 10));
    }

    private static JSONObject call(String name, JSONObject args) {
        return object("thoughtSignature", "opaque", "functionCall", object("name", name, "args", args));
    }

    private static JSONObject toolResult(JSONObject payload, int which) throws Exception {
        JSONArray contents = payload.getJSONArray("contents");
        return contents.getJSONObject(contents.length() - 1).getJSONArray("parts")
            .getJSONObject(which).getJSONObject("functionResponse").getJSONObject("response");
    }

    @Test public void generalQuestionOmitsPersonalData() {
        JSONObject allowed = object("tasks", object("title", "private"), "journal", object("text", "private"));
        assertEquals(0, LadAssistant.select(allowed, LadAssistant.relevantModules("Скільки планет у Сонячній системі?")).length());
        assertFalse(LadAssistant.select(allowed, LadAssistant.relevantModules("Склади мій план на сьогодні")).has("journal"));
        assertFalse(LadAssistant.actionRequested("Які справи я прострочив?"));
        assertTrue(LadAssistant.actionRequested("Додай завдання купити продукти"));
    }

    @Test public void explicitHabitCreationProducesAConfirmationWithoutReadingHabits() throws Exception {
        String intent = LadAssistant.creationIntent("Створи звичку читати у будні");
        assertEquals("create_habit", intent);
        assertEquals("", LadAssistant.creationIntent("Як створити звичку?"));
        var result = new LadAssistant(new JSONObject(), true, false, false, intent).run(
            (payload, initial) -> {
                assertTrue(initial);
                return response(call("create_habit", object("title", "Читати", "frequency", "weekdays")));
            }, request());
        assertEquals("create_habit", result.proposal().name());
        assertEquals(java.time.LocalDate.now().toString(), result.proposal().args().optString("date"));
    }

    @Test public void eventJsonFallbackRequiresMatchingIntentAndPermission() throws Exception {
        String intent = LadAssistant.creationIntent("Заплануй зустріч");
        assertEquals("create_event", intent);
        JSONObject body = object("name", intent, "args", object("title", "Зустріч", "date",
            java.time.LocalDate.now().plusDays(1).toString(), "start", "10:00", "end", "11:00"));
        LadAssistant.Provider provider = (payload, initial) -> response(object("text", body.toString()));
        assertEquals(intent, new LadAssistant(new JSONObject(), true, false, false, intent)
            .run(provider, request()).proposal().name());
        assertNull(new LadAssistant(new JSONObject(), false, false, false, intent).run(provider, request()).proposal());
        assertNull(new LadAssistant(new JSONObject(), true, false, false, "create_habit").run(provider, request()).proposal());
    }

    @Test public void unauthorizedToolDoesNotReadOrPropose() throws Exception {
        LadAssistant.Result result = new LadAssistant(new JSONObject(), false, false).run((payload, initial) -> {
            if (initial) return response(call("get_journal_entries", new JSONObject()),
                call("delete_task", object("title", "Test")));
            assertEquals("not_allowed", toolResult(payload, 0).getString("status"));
            assertEquals("not_allowed", toolResult(payload, 1).getString("status"));
            return response(object("text", "Доступ недоступний."));
        }, request());
        assertNull(result.proposal());
        assertEquals(20, result.tokens());
    }

    @Test public void validProposalsRemainPendingAndDuplicatesAreRejected() throws Exception {
        LadAssistant.Result result = new LadAssistant(object("tasks", object("due_today", 1)), true, false)
            .run((payload, initial) -> {
                if (initial) {
                    JSONObject action = call("create_task", object("title", "Купити продукти"));
                    return response(action, action);
                }
                JSONArray contents = payload.getJSONArray("contents");
                assertEquals("opaque", contents.getJSONObject(1).getJSONArray("parts")
                    .getJSONObject(0).getString("thoughtSignature"));
                assertEquals("pending_confirmation", toolResult(payload, 0).getString("status"));
                assertEquals("duplicate", toolResult(payload, 1).getString("status"));
                return response(object("text", "Є пропозиція."));
            }, request());
        assertEquals("create_task", result.proposal().name());
    }

    @Test public void rejectsUntrustedArgumentsAndInvalidTimes() {
        assertNull(LadAssistant.validate("delete_task", object("title", "Test", "id", "injected")));
        assertNull(LadAssistant.validate("start_focus_session", object("minutes", "40")));
        assertNull(LadAssistant.validate("start_focus_session", object("minutes", 0)));
        assertNotNull(LadAssistant.validate("start_focus_session", object("minutes", 40)));
        assertNull(LadAssistant.validate("open_screen", object("screen", "https://example.test")));
        assertNull(LadAssistant.validate("create_event", object("title", "Test", "date", java.time.LocalDate.now().toString(),
            "start", "11:00", "end", "10:00")));
    }

    @Test public void toolLoopIsBoundedEvenIfProviderRepeatsCalls() {
        int[] invoked = {0};
        assertThrows(IllegalStateException.class, () -> new LadAssistant(new JSONObject(), true, false)
            .run((payload, initial) -> {
                invoked[0]++;
                return response(call("get_current_datetime", new JSONObject()));
            }, request()));
        assertEquals(5, invoked[0]);
    }

    @Test public void timeoutCannotExecuteProposal() {
        assertThrows(java.io.IOException.class, () -> new LadAssistant(object("tasks", new JSONObject()), true, false)
            .run((payload, initial) -> {
                if (initial) return response(call("create_task", object("title", "Купити хліб")));
                throw new java.io.IOException("timeout");
            }, request()));
    }

    @Test public void hiddenMemoryModeExposesOnlyMemoryActions() throws Exception {
        LadAssistant.Result result = new LadAssistant(object("tasks", object("due_today", 1)), true, true, true)
            .run((payload, initial) -> {
                JSONArray names = payload.getJSONArray("tools").getJSONObject(0)
                    .getJSONArray("functionDeclarations");
                boolean hasMemory = false;
                boolean hasTasks = false;
                for (int i = 0; i < names.length(); i++) {
                    String name = names.getJSONObject(i).getString("name");
                    if (name.equals("save_user_memory")) hasMemory = true;
                    if (name.equals("create_task")) hasTasks = true;
                }
                assertTrue(hasMemory);
                assertFalse(hasTasks);
                if (initial) return response(call("create_task", object("title", "Самочинне завдання")));
                assertEquals("not_allowed", toolResult(payload, 0).getString("status"));
                return response(object("text", "Готово."));
            }, request());
        assertNull(result.proposal());
    }
}

