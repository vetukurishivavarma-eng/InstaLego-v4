package in.legalverify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DocumentReaderServiceTest {
    private final ObjectMapper json = new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);

    @SuppressWarnings("unchecked")
    private DocumentReaderService reader(LlmRouterService llm) {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        return new DocumentReaderService(mock(CaseDocumentRepository.class), llm, redis, json);
    }

    private static List<DocumentReaderService.Line> deed() {
        return List.of(new DocumentReaderService.Line(1, 1, "SALE DEED - DOCUMENT NO. 2345/2012"),
                new DocumentReaderService.Line(1, 2, "ప్రతిఫలం మొత్తం రూ. 42,00,000/- పూర్తిగా ముట్టినది."),
                new DocumentReaderService.Line(1, 3, "Survey No. 123/4A, Plot No. 17"));
    }

    @Test
    void everyLineIsExplainedOrMarkedAndOnlyGroundedFactsAreVerified() throws Exception {
        LlmRouterService llm = mock(LlmRouterService.class);
        List<String> asked = new ArrayList<>();
        when(llm.completeJson(eq("read"), anyString(), anyString(), anyDouble())).thenAnswer(inv -> {
            String input = inv.getArgument(2);
            asked.add(input);
            if (asked.size() == 1) // first answer drops p1l2, rewrites p1l1's text, invents a fact and cites a line that does not exist
                return json.readTree("""
                        {"lines":[{"id":"p1l1","text":"SALE DEED No. 9999","kind":"heading","translation":"విక్రయ దస్తావేజు","explanation":"Title: a sale deed, registered as 2345/2012."},
                                  {"id":"p1l3","kind":"property","translation":"సర్వే నెం. 123/4A","explanation":"Identifies the land sold."}],
                         "facts":[{"label":"Document no.","value":"2345/2012","line_ids":["p1l1"]},
                                  {"label":"Survey no.","value":"123/4B","line_ids":["p1l3"]},
                                  {"label":"Plot","value":"17","line_ids":["p9l9"]}]}""");
            return json.readTree("""
                    {"lines":[{"id":"p1l2","kind":"amount","translation":"Total consideration Rs. 42,00,000/- received in full.","explanation":"The full price was paid."}],
                     "facts":[{"label":"Consideration","value":"Rs. 42,00,000","line_ids":["p1l2"]}]}""");
        });
        CaseDocument d = new CaseDocument();
        d.id = 1L;
        d.sha256 = "abc";
        reader(llm).run(d, deed());

        assertEquals(2, asked.size(), "the missing line is asked for again");
        assertTrue(asked.get(1).contains("p1l2") && !asked.get(1).contains("p1l1"), "only the missing line: " + asked.get(1));
        JsonNode r = json.readTree(d.readingJson);
        assertEquals("done", r.path("state").asText());
        assertEquals(0, r.path("not_explained").asInt());
        assertEquals(3, r.path("lines").size());
        assertEquals("SALE DEED - DOCUMENT NO. 2345/2012", r.at("/lines/0/text").asText(), "the OCR text is shown, never the model's copy");
        assertEquals("amount", r.at("/lines/1/kind").asText());

        var facts = new ArrayList<JsonNode>();
        r.path("facts").forEach(facts::add);
        assertTrue(fact(facts, "2345/2012").path("verified").asBoolean());
        assertFalse(fact(facts, "123/4B").path("verified").asBoolean(), "the line says 123/4A");
        assertFalse(fact(facts, "17").path("verified").asBoolean(), "p9l9 does not exist, so the fact has no source");
        assertEquals(0, fact(facts, "17").path("line_ids").size());
        assertTrue(fact(facts, "Rs. 42,00,000").path("verified").asBoolean());
    }

    @Test
    void aLineTheModelNeverExplainsIsMarkedNotDropped() throws Exception {
        LlmRouterService llm = mock(LlmRouterService.class);
        when(llm.completeJson(eq("read"), anyString(), anyString(), anyDouble())).thenAnswer(inv ->
                json.readTree("{\"lines\":[{\"id\":\"p1l1\",\"kind\":\"heading\",\"translation\":\"x\",\"explanation\":\"A heading.\"}],\"facts\":[]}"));
        CaseDocument d = new CaseDocument();
        d.id = 2L;
        d.sha256 = "def";
        reader(llm).run(d, deed());
        JsonNode r = json.readTree(d.readingJson);
        assertEquals(3, r.path("lines").size(), "all lines stay in the reading");
        assertEquals(2, r.path("not_explained").asInt());
        assertEquals("not_explained", r.at("/lines/1/status").asText());
        assertEquals("ప్రతిఫలం మొత్తం రూ. 42,00,000/- పూర్తిగా ముట్టినది.", r.at("/lines/1/text").asText());
    }

    @Test
    void factMatching() {
        assertTrue(DocumentReaderService.foundIn("4200000", "రూ. 42,00,000/-"));
        assertTrue(DocumentReaderService.foundIn("Sy. No. 287/3B", "సర్వే నెం. 287/3B లో"));
        assertFalse(DocumentReaderService.foundIn("287/38", "సర్వే నెం. 287/3B లో"));
        assertFalse(DocumentReaderService.foundIn("1", "Plot No. 17"), "a digit group must match whole");
    }

    private static JsonNode fact(List<JsonNode> facts, String value) {
        return facts.stream().filter(f -> f.path("value").asText().equals(value)).findFirst().orElseThrow(() -> new AssertionError(value));
    }
}
