package app.lad.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** Перевірка конвертації Gemini ↔ OpenAI для провайдера NVIDIA NIM. */
public class LadNvidiaProviderTest {

    @Test
    public void journalCorrectionUsesLightningAndOnlyTheDictatedText() throws Exception {
        String text = "Сьогодні прийшов о 7";
        JSONObject request = LadNvidiaProvider.journalCorrectionRequest(text);
        assertEquals("nvidia/nemotron-3.5-lightning-30b-a3b", request.getString("model"));
        assertEquals(false, request.getJSONObject("chat_template_kwargs").getBoolean("enable_thinking"));
        JSONArray messages = request.getJSONArray("messages");
        assertEquals(2, messages.length());
        JSONObject input = new JSONObject(messages.getJSONObject(1).getString("content"));
        assertEquals(1, input.length());
        assertEquals(text, input.getString("dictated"));
    }

    @Test
    public void journalCorrectionRejectsChangedNumbersAndUnexpectedResponses() throws Exception {
        String text = "сьогодні випив 2 кави";
        assertEquals("Сьогодні випив 2 кави.",
            LadNvidiaProvider.correctedJournalPart(text, "{\"text\":\"Сьогодні випив 2 кави.\"}"));
        assertThrows(java.io.IOException.class,
            () -> LadNvidiaProvider.correctedJournalPart(text, "{\"text\":\"Сьогодні випив 3 кави.\"}"));
        assertThrows(java.io.IOException.class,
            () -> LadNvidiaProvider.correctedJournalPart(text, "{\"text\":\"\"}"));
    }

    @Test
    public void convertsGeminiPayloadToOpenAiRequest() throws Exception {
        JSONObject payload = new JSONObject()
            .put("systemInstruction", new JSONObject().put("parts", new JSONArray()
                .put(new JSONObject().put("text", "Ти — «Лад»."))))
            .put("contents", new JSONArray()
                .put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                    .put(new JSONObject().put("text", "Додай задачу")))));
        payload.put("tools", new JSONArray().put(new JSONObject().put("functionDeclarations",
            new JSONArray().put(new JSONObject()
                .put("name", "create_task")
                .put("description", "Propose one task action.")
                .put("parameters", new JSONObject().put("type", "object"))))));
        payload.put("generationConfig", new JSONObject().put("maxOutputTokens", 2048));

        JSONObject request = LadNvidiaProvider.toOpenAiRequest(payload);

        assertEquals("nvidia/nemotron-3.5-super-vl-120b-a12b", request.getString("model"));
        assertEquals(false, request.getBoolean("stream"));
        assertEquals(16384, request.getInt("max_tokens"));
        JSONArray messages = request.getJSONArray("messages");
        assertEquals(2, messages.length());
        assertEquals("system", messages.getJSONObject(0).getString("role"));
        assertEquals("Ти — «Лад».", messages.getJSONObject(0).getString("content"));
        assertEquals("user", messages.getJSONObject(1).getString("role"));
        assertEquals("Додай задачу", messages.getJSONObject(1).getString("content"));
        JSONArray tools = request.getJSONArray("tools");
        assertEquals("function", tools.getJSONObject(0).getString("type"));
        assertEquals("create_task", tools.getJSONObject(0).getJSONObject("function").getString("name"));
    }

    @Test
    public void convertsToolLoopRoundTrip() throws Exception {
        // Хід моделі з викликом інструмента + відповідь користувача з результатом.
        JSONObject payload = new JSONObject().put("contents", new JSONArray()
            .put(new JSONObject().put("role", "model").put("parts", new JSONArray()
                .put(new JSONObject().put("functionCall", new JSONObject()
                    .put("name", "create_task")
                    .put("args", new JSONObject().put("title", "Полити квіти"))))))
            .put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                .put(new JSONObject().put("functionResponse", new JSONObject()
                    .put("name", "create_task")
                    .put("response", new JSONObject().put("status", "pending_confirmation")))))));

        JSONObject request = LadNvidiaProvider.toOpenAiRequest(payload);
        JSONArray messages = request.getJSONArray("messages");
        assertEquals(2, messages.length());
        JSONObject assistant = messages.getJSONObject(0);
        assertEquals("assistant", assistant.getString("role"));
        JSONObject call = assistant.getJSONArray("tool_calls").getJSONObject(0);
        String callId = call.getString("id");
        assertEquals("create_task", call.getJSONObject("function").getString("name"));
        assertEquals("Полити квіти", new JSONObject(call.getJSONObject("function").getString("arguments")).getString("title"));
        JSONObject tool = messages.getJSONObject(1);
        assertEquals("tool", tool.getString("role"));
        assertEquals(callId, tool.getString("tool_call_id"));
        assertEquals("pending_confirmation", new JSONObject(tool.getString("content")).getString("status"));

        // Відповідь NVIDIA з tool_calls → формат Gemini.
        JSONObject message = new JSONObject()
            .put("role", "assistant")
            .put("content", "")
            .put("tool_calls", new JSONArray().put(new JSONObject()
                .put("id", "call_42")
                .put("type", "function")
                .put("function", new JSONObject()
                    .put("name", "create_task")
                    .put("arguments", "{\"title\":\"Полити квіти\"}"))));
        JSONObject openAi = new JSONObject()
            .put("choices", new JSONArray().put(new JSONObject()
                .put("finish_reason", "tool_calls")
                .put("message", message)))
            .put("usage", new JSONObject().put("total_tokens", 321));
        JSONObject response = LadNvidiaProvider.toGeminiResponse(openAi.toString());
        JSONObject candidate = response.getJSONArray("candidates").getJSONObject(0);
        JSONArray parts = candidate.getJSONObject("content").getJSONArray("parts");
        assertEquals(1, parts.length());
        JSONObject functionCall = parts.getJSONObject(0).getJSONObject("functionCall");
        assertEquals("create_task", functionCall.getString("name"));
        assertEquals("call_42", functionCall.getString("id"));
        assertEquals("Полити квіти", functionCall.getJSONObject("args").getString("title"));
        assertEquals(321, response.getJSONObject("usageMetadata").getInt("totalTokenCount"));
    }

    @Test
    public void nemotronSuperKeepsLargeCompletionBudget() throws Exception {
        JSONObject payload = new JSONObject().put("contents", new JSONArray()
            .put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                .put(new JSONObject().put("text", "привіт")))))
            .put("generationConfig", new JSONObject().put("maxOutputTokens", 2048));
        JSONObject request = LadNvidiaProvider.toOpenAiRequest(payload);
        assertEquals(16384, request.getInt("max_tokens"));
    }

    @Test
    public void textResponseBecomesGeminiParts() throws Exception {
        JSONObject openAi = new JSONObject()
            .put("choices", new JSONArray().put(new JSONObject()
                .put("message", new JSONObject().put("role", "assistant").put("content", "Готово!"))))
            .put("usage", new JSONObject().put("total_tokens", 10));
        JSONObject response = LadNvidiaProvider.toGeminiResponse(openAi.toString());
        JSONArray parts = response.getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts");
        assertEquals("Готово!", parts.getJSONObject(0).getString("text"));
        assertTrue(response.getJSONObject("usageMetadata").has("totalTokenCount"));
    }
}
