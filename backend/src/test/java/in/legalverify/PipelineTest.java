package in.legalverify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Upload -> OCR -> Map (Groq 429s, Cerebras answers) -> rules -> Reduce -> paywall, against fake HTTP services.
 * The fake OCR echoes the file name as text and the fake Map model answers with mocks/map-outputs/<name>.json.
 */
class PipelineTest {
    private static final Path MOCKS = Path.of("..", "mocks", "map-outputs");
    private static final List<String> FILES = List.of("2012-sale-deed", "2019-gift-deed-survey-typo", "2024-ec");

    private final ObjectMapper json = new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
    private final Map<String, String> redisData = new ConcurrentHashMap<>();
    private final Set<String> cooling = ConcurrentHashMap.newKeySet();
    private final AtomicInteger ocrFiles = new AtomicInteger(), groq = new AtomicInteger(), cerebras = new AtomicInteger(), reduce = new AtomicInteger();
    private final List<CaseDocument> docs = Collections.synchronizedList(new ArrayList<>());
    private HttpServer server;
    private CaseController controller;
    private VerificationOrchestratorService orchestrator;
    private CaseRecord saved;
    private AdvocateController advocates;
    private TirController tirs;
    private ShareController shares;
    private final AtomicInteger tirDrafts = new AtomicInteger();
    private final java.util.concurrent.atomic.AtomicReference<String> tirBody = new java.util.concurrent.atomic.AtomicReference<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ocr/api/ocr/extract", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            List<Map<String, Object>> out = new ArrayList<>();
            for (String f : FILES)
                if (body.contains("filename=\"" + f + ".pdf\"")) {
                    ocrFiles.incrementAndGet();
                    out.add(Map.of("file_name", f + ".pdf", "sha256_hash", VerificationOrchestratorService.sha256(bytes(f)),
                            "cleaned_text", f, "page_count", 1));
                }
            send(ex, 200, json.writeValueAsString(out));
        });
        server.createContext("/ocr/api/ocr/tir", ex -> { tirBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)); send(ex, 200, "PK-docx"); });
        server.createContext("/groq/chat/completions", ex -> { ex.getRequestBody().readAllBytes(); groq.incrementAndGet(); send(ex, 429, "{}"); });
        server.createContext("/cerebras/chat/completions", ex -> {
            JsonNode req = new ObjectMapper().readTree(ex.getRequestBody().readAllBytes());
            cerebras.incrementAndGet();
            send(ex, 200, chat(Files.readString(MOCKS.resolve(req.at("/messages/1/content").asText() + ".json"))));
        });
        server.createContext("/gemini/chat/completions", ex -> {
            String req = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (req.contains("Title Investigation Report")) {
                tirDrafts.incrementAndGet();
                send(ex, 200, chat("{\"answers\":{\"b5a\":\"Survey No. 123/4A, Plot No. 17\",\"b28\":\"Mortgage 801/2021 to SBI\",\"b1a\":\"invented branch\"},"
                        + "\"flow_of_title\":\"It is observed from Document No.1 ...\",\"schedule\":\"All that plot No. 17\","
                        + "\"c1\":{\"status\":\"certified\",\"ec_period\":\"from 01-01-2005 to 31-03-2024\",\"owner\":\"P. Srinivas\",\"reasons\":\"\"}}"));
                return;
            }
            reduce.incrementAndGet();
            send(ex, 200, chat("{\"risk_score\":5,\"status\":\"CLEAR\",\"chronological_summary\":[{\"date\":\"2012-03-14\",\"doc_no\":\"2345/2012\",\"event\":\"Sale to P. Lakshmi\"}],"
                    + "\"critical_red_flags\":[\"Mortgage 801/2021 to SBI is not discharged\"],\"missing_documents_checklist\":[\"Release deed for 801/2021\"],"
                    + "\"opinion\":[{\"heading\":\"Conclusion\",\"body\":\"Title is not marketable until rectified.\"}]}"));
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(i -> redisData.get(i.<String>getArgument(0)));
        doAnswer(i -> redisData.put(i.getArgument(0), i.getArgument(1))).when(ops).set(anyString(), anyString());
        doAnswer(i -> cooling.add(i.getArgument(0))).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(redis.hasKey(anyString())).thenAnswer(i -> cooling.contains(i.<String>getArgument(0)));

        CaseRepository cases = mock(CaseRepository.class);
        when(cases.save(any())).thenAnswer(i -> saved = i.getArgument(0));
        when(cases.findById(any())).thenAnswer(i -> Optional.ofNullable(saved));
        when(cases.findByShareToken(any())).thenAnswer(i -> Optional.ofNullable(saved).filter(c -> i.getArgument(0).equals(c.shareToken)));
        when(cases.findByReviewToken(any())).thenAnswer(i -> Optional.ofNullable(saved).filter(c -> i.getArgument(0).equals(c.reviewToken)));
        CaseDocumentRepository documents = mock(CaseDocumentRepository.class);
        when(documents.save(any())).thenAnswer(i -> { docs.add(i.getArgument(0)); return i.getArgument(0); });
        when(documents.findByCaseIdOrderById(any())).thenAnswer(i -> List.copyOf(docs));

        var props = new LlmProperties(Duration.ofSeconds(5), Map.of(
                "map", List.of(new LlmProperties.Provider("groq", base + "/groq", "k", "m"), new LlmProperties.Provider("cerebras", base + "/cerebras", "k", "m")),
                "reduce", List.of(new LlmProperties.Provider("gemini", base + "/gemini", "k", "m"))));
        var router = new LlmRouterService(props, redis, json, builder());
        orchestrator = new VerificationOrchestratorService(router, new ChainValidator(java.time.Clock.fixed(java.time.Instant.parse("2024-04-20T00:00:00Z"), java.time.ZoneOffset.UTC)), redis, json, cases, documents, builder(), base + "/ocr", "");
        controller = new CaseController(cases, orchestrator, new PaymentService("mock", "", "", 499, builder()), json, documents,
                new DocumentReaderService(documents, router, redis, json));
        TirService tir = new TirService(router, documents, cases, json);
        advocates = new AdvocateController(cases, controller, json, tir);
        shares = new ShareController(cases, controller, orchestrator, json);
        tirs = new TirController(cases, tir, json, builder(), base + "/ocr", "");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private RestClient.Builder builder() {
        return RestClient.builder().messageConverters(c -> {
            c.removeIf(MappingJackson2HttpMessageConverter.class::isInstance);
            c.add(new MappingJackson2HttpMessageConverter(json));
        });
    }

    private static byte[] bytes(String f) {
        return ("%PDF fake " + f).getBytes(StandardCharsets.UTF_8);
    }

    private VerificationOrchestratorService.Upload upload(String f, String tag) {
        return new VerificationOrchestratorService.Upload(f + ".pdf", tag, bytes(f));
    }

    private static String chat(String content) throws java.io.IOException {
        return new ObjectMapper().writeValueAsString(Map.of("choices", List.of(Map.of("message", Map.of("content", content)))));
    }

    private static void send(com.sun.net.httpserver.HttpExchange ex, int status, String body) throws java.io.IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }

    @Test
    void fullFlowWithFailoverCacheAndPaywall() {
        UUID id = UUID.fromString(controller.create().get("case_id").asText());

        // first two documents; Groq is rate-limited so Cerebras serves the Map phase
        orchestrator.addDocuments(saved, List.of(upload("2012-sale-deed", "SALE_DEED"), upload("2019-gift-deed-survey-typo", "OTHER")));
        int groqHits = groq.get(); // both parallel Map calls may reach Groq before the first 429 lands
        assertTrue(groqHits >= 1 && groqHits <= 2);
        assertEquals(2, cerebras.get());
        assertEquals(2, redisData.keySet().stream().filter(k -> k.startsWith("ocr:map:")).count());

        // add the missing EC later, re-sending the sale deed: only the EC is OCR'd and mapped
        orchestrator.addDocuments(saved, List.of(upload("2012-sale-deed", "SALE_DEED"), upload("2024-ec", "EC")));
        assertEquals(3, ocrFiles.get());
        assertEquals(3, cerebras.get());
        assertEquals(groqHits, groq.get(), "Groq is cooling down, so it is not called again");
        assertEquals(3, docs.size());
        assertEquals(2, reduce.get(), "one Reduce call per analysis");

        JsonNode preview = controller.get(id);
        assertEquals(90, preview.get("risk_score").asInt(), "LLM said 5; it may not lower the rule-engine score");
        assertEquals("DEFECTIVE", preview.get("status").asText());
        assertEquals(3, preview.at("/chain_of_title/nodes").size());
        assertEquals(2, preview.get("red_flag_count").asInt(), "survey mismatch + outstanding mortgage (rules); the LLM's restatement of 801/2021 is dropped");
        assertEquals(2, preview.get("missing_document_count").asInt(), "1187/2005 and 801/2021; the LLM's 'release deed for 801/2021' repeats the rule");
        assertFalse(preview.has("opinion") || preview.has("critical_red_flags"), "paid sections must not reach an unpaid client");
        assertEquals(402, assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> controller.report(id)).getStatusCode().value());

        JsonNode full = controller.confirm(id, null);
        assertTrue(full.get("paid").asBoolean());
        assertEquals("Conclusion", full.at("/opinion/0/heading").asText());
        assertTrue(full.get("critical_red_flags").toString().contains("123/A4"));
        byte[] pdf = assertDoesNotThrow(() -> controller.report(id)).getBody();
        assertTrue(pdf.length > 1000 && new String(pdf, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-"));
    }

    @Test
    void reduceOutageStillGivesTheFreePreview() throws Exception {
        server.removeContext("/gemini/chat/completions");
        server.createContext("/gemini/chat/completions", ex -> { ex.getRequestBody().readAllBytes(); send(ex, 503, "{}"); });
        UUID id = UUID.fromString(controller.create().get("case_id").asText());
        orchestrator.addDocuments(saved, List.of(upload("2012-sale-deed", "SALE_DEED"), upload("2019-gift-deed-survey-typo", "OTHER")));
        JsonNode preview = controller.get(id);
        // survey 30 + name variance 10 + missing link deed 10 + no EC 10
        assertEquals("DEFECTIVE", preview.get("status").asText());
        assertTrue(preview.has("reduce_error"));
        assertEquals(2, preview.at("/chain_of_title/edges").size());
    }

    @Test
    void anAdvocatesNameAppearsOnlyAfterTheyApprove() throws Exception {
        UUID id = UUID.fromString(controller.create().get("case_id").asText());
        orchestrator.addDocuments(saved, List.of(upload("2012-sale-deed", "SALE_DEED"), upload("2019-gift-deed-survey-typo", "OTHER"), upload("2024-ec", "EC")));
        var adv = new AdvocateController.Advocate("K. Ramesh Babu", "AP/1234/2010", "Gajuwaka, Visakhapatnam");
        var e = assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> advocates.name(id, adv));
        assertEquals(402, e.getStatusCode().value(), "the review is part of the unlocked report");
        controller.confirm(id, null);

        assertEquals(400, assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> advocates.name(id, new AdvocateController.Advocate("K. Ramesh Babu", "?", null))).getStatusCode().value());
        JsonNode view = advocates.name(id, adv);
        String token = view.at("/advocate/review_token").asText();
        assertTrue(token.length() >= 30, "an unguessable link, not the case id");
        assertTrue(view.at("/advocate/approved_at").isNull());
        String draft = pdfText(controller.report(id).getBody());
        assertTrue(draft.contains("DRAFT") && !draft.contains("Ramesh Babu"), "no advocate name on an unapproved report: " + draft);

        JsonNode review = advocates.review(token);
        assertEquals("Conclusion", review.at("/opinion/0/heading").asText(), "the advocate starts from the AI draft");
        var edited = List.of(new AdvocateController.Section("Conclusion", "Title is not marketable until the survey number is rectified."));
        assertEquals(400, assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> advocates.approve(token, new AdvocateController.Approval(edited, List.of(), false))).getStatusCode().value(),
                "approval needs the declaration");
        advocates.approve(token, new AdvocateController.Approval(edited, List.of("Rectification deed for Sy. No. 123/A4"), true));

        JsonNode owner = controller.get(id);
        assertFalse(owner.at("/advocate/approved_at").isNull());
        assertEquals("Title is not marketable until the survey number is rectified.", owner.at("/opinion/0/body").asText(), "the advocate's text, not the AI's");
        String signed = pdfText(controller.report(id).getBody());
        assertTrue(signed.contains("K. Ramesh Babu, Advocate") && signed.contains("AP/1234/2010") && !signed.contains("DRAFT"), signed);
        assertTrue(signed.contains("Rectification deed"));

        advocates.name(id, new AdvocateController.Advocate("S. Lakshmi Devi", "TS/88/2015", null));
        assertTrue(controller.get(id).at("/advocate/approved_at").isNull(), "a new advocate must approve afresh");
        assertEquals(404, assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> advocates.review(token)).getStatusCode().value(),
                "the old link stops working");
    }

    @Test
    void pendingDocumentsAreTickedByUploadsAndByTheOwner() throws Exception {
        UUID id = UUID.fromString(controller.create().get("case_id").asText());
        JsonNode fresh = controller.get(id).get("pending_documents");
        assertEquals(0, fresh.get("received").asInt(), "a new case has nothing yet");
        assertNull(item(fresh, "sarfaesi"), "bank items appear only when a mortgage is found");

        orchestrator.addDocuments(saved, List.of(upload("2012-sale-deed", "SALE_DEED"), upload("2024-ec", "EC")));
        JsonNode p = controller.get(id).get("pending_documents");
        assertEquals("received", item(p, "title-deed").get("status").asText());
        assertEquals("2012-sale-deed.pdf", item(p, "title-deed").get("matched_file").asText());
        assertEquals("pending", item(p, "ec").get("status").asText(), "uploaded, but the EC starts in 2005: not 30 years");
        assertTrue(item(p, "ec").get("note").asText().contains("2005-01-01"));
        assertEquals("pending", item(p, "link-deeds").get("status").asText());
        assertNotNull(item(p, "release"), "the EC shows a mortgage to SBI, so the bank's release is asked for");
        assertTrue(p.get("raised_locked").asInt() > 0 && !p.toString().contains("raised-"), "case-specific items stay locked before payment");

        JsonNode after = controller.mark(id, "nala", new CaseController.Mark("not_applicable", "Converted in 2010")).get("pending_documents");
        assertEquals("not_applicable", item(after, "nala").get("status").asText());
        assertEquals("Converted in 2010", item(after, "nala").get("note").asText());
        assertEquals("pending", item(controller.mark(id, "title-deed", new CaseController.Mark("pending", null)).get("pending_documents"), "title-deed").get("status").asText(),
                "the owner can reject an automatic tick");
        assertEquals(400, assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> controller.mark(id, "ec", new CaseController.Mark("maybe", null))).getStatusCode().value());
        assertEquals(404, assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> controller.mark(id, "no-such-item", new CaseController.Mark("received", null))).getStatusCode().value());

        JsonNode paid = controller.confirm(id, null).get("pending_documents");
        assertEquals(0, paid.get("raised_locked").asInt());
        JsonNode raised = null;
        for (JsonNode i : paid.get("items")) if (i.get("key").asText().startsWith("raised-")) raised = i;
        assertNotNull(raised, "the analysis' own missing documents join the list once unlocked");
        assertEquals("received", item(controller.mark(id, raised.get("key").asText(), new CaseController.Mark("received", null)).get("pending_documents"),
                raised.get("key").asText()).get("status").asText());
        String pdf = pdfText(controller.report(id).getBody());
        assertTrue(pdf.contains("Pending documents") && pdf.contains("[n/a] NALA"), pdf);
    }

    @Test
    void sbiTitleInvestigationReportIsDraftedEditedAndSignedWithTheOpinion() throws Exception {
        UUID id = UUID.fromString(controller.create().get("case_id").asText());
        orchestrator.addDocuments(saved, List.of(upload("2012-sale-deed", "SALE_DEED"), upload("2019-gift-deed-survey-typo", "OTHER"), upload("2024-ec", "EC")));
        assertEquals(402, assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> tirs.get(id)).getStatusCode().value());
        controller.confirm(id, null);

        JsonNode t = tirs.get(id);
        assertEquals(1, tirDrafts.get());
        assertEquals("Survey No. 123/4A, Plot No. 17", answer(t, "b5a"));
        assertEquals("Not furnished.", answer(t, "b1a"), "bank details come from the owner, never from the AI");
        assertEquals("not_certified", t.get("c1_status").asText(), "the AI may not certify a DEFECTIVE title");
        assertEquals(TirTemplate.TBV, answer(t, "b12"), "unanswered questions say so");
        assertEquals(3, t.get("documents").size());
        assertEquals("14.03.2012", t.at("/documents/0/1").asText());
        tirs.get(id);
        assertEquals(1, tirDrafts.get(), "drafted once per analysis");

        tirs.details(id, new TirController.Details(Map.of("branch", "SBI, Gajuwaka", "borrower", "P. Srinivas", "place", "Visakhapatnam", "hack", "x")));
        assertEquals("SBI, Gajuwaka", answer(tirs.get(id), "b1a"));

        String token = advocates.name(id, new AdvocateController.Advocate("K. Ramesh Babu", "AP/1234/2010", "Gajuwaka")).at("/advocate/review_token").asText();
        advocates.editTir(token, new AdvocateController.TirEdit(Map.of("b12", "There is a gift deed 4412/2019 in the chain.", "c1_reasons", "Survey number mismatch"), null));
        tirs.redraft(id);
        assertEquals("There is a gift deed 4412/2019 in the chain.", answer(tirs.get(id), "b12"), "a redraft keeps the advocate's edits");

        byte[] draft = tirs.word(id).getBody();
        assertEquals("PK-docx", new String(draft, StandardCharsets.UTF_8));
        JsonNode sent = json.readTree(tirBody.get());
        assertFalse(sent.get("approved").asBoolean());
        assertFalse(sent.has("advocate"), "no advocate name on an unapproved TIR");

        advocates.approve(token, new AdvocateController.Approval(List.of(new AdvocateController.Section("Conclusion", "Not marketable.")), List.of(), true));
        tirs.word(id);
        sent = json.readTree(tirBody.get());
        assertTrue(sent.get("approved").asBoolean());
        assertEquals("K. Ramesh Babu", sent.at("/advocate/name").asText());
        assertEquals(409, assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> tirs.redraft(id)).getStatusCode().value());

        advocates.editTir(token, new AdvocateController.TirEdit(Map.of("b38", "Obtain the rectification deed."), null));
        assertFalse(tirs.get(id).get("approved").asBoolean(), "editing after approval withdraws it");
    }

    @Test
    void thirtyYearCheckDrivesTheRequestSentToTheSeller() throws Exception {
        UUID id = UUID.fromString(controller.create().get("case_id").asText());
        orchestrator.addDocuments(saved, List.of(upload("2012-sale-deed", "SALE_DEED"), upload("2024-ec", "EC")));
        JsonNode v = controller.get(id);
        JsonNode t = v.get("thirty_year_check");
        assertFalse(t.get("established").asBoolean());
        assertEquals("1994-04-20", t.get("required_from").asText());
        assertEquals("2012-03-14", t.get("title_from").asText());
        assertFalse(t.get("ec_ok").asBoolean(), "the EC searches from 2005 only");
        JsonNode link = item(v.get("pending_documents"), "link-deeds");
        assertEquals("pending", link.get("status").asText());
        assertTrue(link.get("title").asText().contains("1994") && link.get("note").asText().contains("Traced only from 2012-03-14"), link.toString());
        JsonNode ec = item(v.get("pending_documents"), "ec");
        assertEquals("pending", ec.get("status").asText(), "an EC that does not reach back 30 years does not tick the item");

        String token = shares.share(id).get("token");
        assertEquals(token, shares.share(id).get("token"), "one link per case");
        JsonNode pub = shares.pending(token);
        assertTrue(pub.toString().contains("Link documents back to 1994"));
        assertFalse(pub.toString().contains("risk") || pub.toString().contains("SRINIVAS") || pub.toString().contains("note"), "the seller sees only what to send: " + pub);
        JsonNode after = shares.upload(token, List.of(new org.springframework.mock.web.MockMultipartFile("files", "2019-gift-deed-survey-typo.pdf",
                "application/pdf", bytes("2019-gift-deed-survey-typo"))), List.of("LINK_DEED"));
        assertEquals(3, docs.size(), "the seller's upload joins the case");
        assertTrue(after.get("received").asInt() >= pub.get("received").asInt());
        shares.withdraw(id);
        assertEquals(404, assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> shares.pending(token)).getStatusCode().value());
    }

    private static String answer(JsonNode tir, String key) {
        for (JsonNode r : tir.get("rows")) if (r.get("key").asText().equals(key)) return r.get("answer").asText();
        return null;
    }

    private static JsonNode item(JsonNode pending, String key) {
        for (JsonNode i : pending.get("items")) if (i.get("key").asText().equals(key)) return i;
        return null;
    }

    private static String pdfText(byte[] pdf) throws Exception {
        var reader = new com.lowagie.text.pdf.PdfReader(pdf);
        var ex = new com.lowagie.text.pdf.parser.PdfTextExtractor(reader);
        StringBuilder sb = new StringBuilder();
        for (int p = 1; p <= reader.getNumberOfPages(); p++) sb.append(ex.getTextFromPage(p)).append('\n');
        return sb.toString();
    }
}
