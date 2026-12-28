package in.legalverify;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * The SBI Title Investigation Report for a case. Stored in CaseRecord.tirJson as
 * {details:{...}, answers:{key: text}, edited:[keys a person changed], drafted_for: hash of the analysis, draft_error?}.
 * AI drafts the answers once per analysis; answers a person edited are kept when the analysis changes.
 */
@Service
public class TirService {
    private static final Logger log = LoggerFactory.getLogger(TirService.class);
    static final List<String> DETAIL_FIELDS = List.of("branch", "reference", "borrower", "loan_type", "loan_value", "place");

    static final String PROMPT = """
            You are a panel advocate of State Bank of India drafting the bank's Title Investigation Report (TIR) for the property \
            in the input. Input JSON: "questions" ({key: question}), "documents" (facts read from each uploaded document), \
            "analysis" (deterministic rule flags, chain of title, chronology, red flags, missing documents, draft opinion; never \
            contradict the rule flags) and "details" (bank and loan details from the case owner). Answer every question in one to \
            four short plain sentences in the style of an SBI TIR, e.g. "Not applicable.", "No minors involved.", \
            "Registered sale deed No. 2345/2012 dt. 14-03-2012.". Use only facts in the input and cite document numbers and dates \
            exactly. Where the documents do not show the answer write exactly: "Not available in the documents produced. To be \
            verified." Never say that a search, an online check, a site visit or an original document was made or seen: the \
            documents are uploaded copies. Plain text only, no markdown. Reply with STRICT JSON only:
            {"answers":{"<key>":""},"flow_of_title":"one paragraph per document in date order, separated by a blank line, each \
            starting 'It is observed from Document No.N'","schedule":"the schedule of the property: extent, survey/plot/door \
            numbers, village, mandal, district and the four boundaries","c1":{"status":"certified|not_certified",\
            "ec_period":"from DD-MM-YYYY to DD-MM-YYYY, or To be verified","encumbrances":"subsisting charges, or empty",\
            "minor":"Not applicable, or the minor's share","owner":"name(s) of the title holder(s)","reasons":"if not_certified, \
            what is missing or defective"}}
            c1.status may be "certified" only if the analysis status is CLEAR and the input has the title deed, link documents \
            and an Encumbrance Certificate; otherwise "not_certified".""";

    private final LlmRouterService llm;
    private final CaseDocumentRepository documents;
    private final CaseRepository cases;
    private final ObjectMapper json;

    public TirService(LlmRouterService llm, CaseDocumentRepository documents, CaseRepository cases, ObjectMapper json) {
        this.llm = llm;
        this.documents = documents;
        this.cases = cases;
        this.json = json;
    }

    ObjectNode state(CaseRecord c) {
        try {
            ObjectNode s = c.tirJson == null ? json.createObjectNode() : (ObjectNode) json.readTree(c.tirJson);
            if (!s.has("details")) s.putObject("details");
            if (!s.has("answers")) s.putObject("answers");
            if (!s.has("edited")) s.putArray("edited");
            return s;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Drafts (or re-drafts after new documents) and saves. force: draft again even if the analysis is unchanged. */
    ObjectNode ensureDrafted(CaseRecord c, boolean force) {
        ObjectNode s = state(c);
        String hash = hash(c.analysisJson);
        if (!force && hash.equals(s.path("drafted_for").asText()) && !s.has("draft_error")) return s;
        Set<String> edited = new HashSet<>();
        s.path("edited").forEach(e -> edited.add(e.asText()));
        ObjectNode answers = (ObjectNode) s.get("answers");
        s.remove("draft_error");
        try {
            JsonNode r = llm.completeJson("reduce", PROMPT, json.writeValueAsString(input(c, s)), 0.1);
            Map<String, String> drafted = new LinkedHashMap<>();
            r.path("answers").fields().forEachRemaining(e -> { if (e.getValue().isTextual()) drafted.put(e.getKey(), e.getValue().asText().strip()); });
            drafted.put("flow_of_title", r.path("flow_of_title").asText("").strip());
            drafted.put("schedule", r.path("schedule").asText("").strip());
            JsonNode c1 = r.path("c1");
            String status = c1.path("status").asText();
            drafted.put("c1_status", "certified".equals(status) && "CLEAR".equals(analysis(c).path("status").asText()) ? "certified" : "not_certified");
            for (String k : List.of("ec_period", "encumbrances", "minor", "owner", "reasons")) drafted.put("c1_" + k, c1.path(k).asText("").strip());
            drafted.forEach((k, v) -> { if (TirTemplate.known(k) && !edited.contains(k) && !TirTemplate.DETAIL_KEYS.contains(k)) answers.put(k, v); });
        } catch (LlmRouterService.AllProvidersFailedException | JsonProcessingException e) {
            log.warn("TIR draft failed for case {}: {}", c.id, e.getMessage());
            s.put("draft_error", "The AI draft could not be prepared right now (all AI providers busy). Try \u201cRedraft\u201d in a few minutes; the questions can still be answered by hand.");
        }
        s.put("drafted_for", hash);
        save(c, s);
        return s;
    }

    /** A person's edits. Keys they change are never overwritten by a later AI draft. */
    void edit(CaseRecord c, Map<String, String> answers, Map<String, String> details) {
        ObjectNode s = state(c);
        ObjectNode a = (ObjectNode) s.get("answers");
        Set<String> edited = new LinkedHashSet<>();
        s.path("edited").forEach(e -> edited.add(e.asText()));
        if (answers != null) answers.forEach((k, v) -> {
            if (!TirTemplate.known(k) || TirTemplate.DETAIL_KEYS.contains(k)) return;
            String text = v == null ? "" : v.strip();
            if (text.length() > 4000) throw new IllegalArgumentException("Answer " + k + " is too long");
            if (!text.equals(a.path(k).asText(null))) { a.put(k, text); edited.add(k); }
        });
        if (details != null) {
            ObjectNode d = (ObjectNode) s.get("details");
            details.forEach((k, v) -> {
                if (!DETAIL_FIELDS.contains(k)) return;
                String text = v == null ? "" : v.strip();
                if (text.length() > 300) throw new IllegalArgumentException("Detail " + k + " is too long");
                d.put(k, text);
            });
        }
        s.set("edited", json.valueToTree(edited));
        save(c, s);
    }

    /** The report as the page, the advocate's editor and the Word file show it. approved: the snapshot the advocate signed. */
    ObjectNode view(CaseRecord c, JsonNode approvedSnapshot) {
        ObjectNode s = approvedSnapshot != null ? (ObjectNode) approvedSnapshot.deepCopy() : state(c);
        JsonNode details = s.path("details"), answers = s.path("answers");
        ObjectNode out = json.createObjectNode();
        out.set("details", details);
        if (s.has("draft_error")) out.put("draft_error", s.get("draft_error").asText());
        ArrayNode rows = out.putArray("rows");
        int answered = 0, open = 0;
        for (TirTemplate.Row r : TirTemplate.ROWS) {
            String a = switch (r.key()) {
                case "b1a" -> orNot(details.path("branch").asText(""));
                case "b1b" -> orNot(details.path("reference").asText(""));
                case "b1c" -> orNot(details.path("borrower").asText(""));
                case "b2a" -> orNot(details.path("loan_type").asText(""));
                case "b4" -> orNot(details.path("loan_value").asText(""));
                case "b6a" -> "List of documents enclosed in separate sheet.";
                default -> answers.path(r.key()).asText("");
            };
            if (a.isBlank()) a = TirTemplate.TBV;
            if (a.contains("To be verified") || a.equals("Not furnished.")) open++; else answered++;
            rows.addObject().put("key", r.key()).put("section", r.section()).put("no", r.no()).put("question", r.question())
                    .put("answer", a).put("from_details", TirTemplate.DETAIL_KEYS.contains(r.key()));
        }
        out.put("answered", answered).put("to_verify", open);
        for (String k : TirTemplate.TEXT_KEYS) out.put(k, answers.path(k).asText(""));
        if (out.path("c1_status").asText().isBlank()) out.put("c1_status", "not_certified");
        out.set("documents", documentRows(c));
        out.set("flow_chart", flowChart(c));
        out.set("edited", s.path("edited"));
        return out;
    }

    /** Snapshot stored with the advocate's approval. */
    ObjectNode snapshot(CaseRecord c) {
        ObjectNode s = state(c).deepCopy();
        s.remove("draft_error");
        return s;
    }

    private static String orNot(String v) {
        return v == null || v.isBlank() ? "Not furnished." : v;
    }

    private ObjectNode input(CaseRecord c, ObjectNode s) {
        ObjectNode in = json.createObjectNode();
        ObjectNode q = in.putObject("questions");
        TirTemplate.ROWS.stream().filter(r -> !TirTemplate.DETAIL_KEYS.contains(r.key()) && !"b6a".equals(r.key()))
                .forEach(r -> q.put(r.key(), r.question()));
        ArrayNode docs = in.putArray("documents");
        for (CaseDocument d : documents.findByCaseIdOrderById(c.id)) {
            try {
                ((ObjectNode) docs.addObject().put("file_name", d.fileName).put("tag", d.tag)).set("facts", json.readTree(d.factsJson));
            } catch (JsonProcessingException e) {
                throw new IllegalStateException(e);
            }
        }
        JsonNode a = analysis(c);
        ObjectNode an = in.putObject("analysis");
        for (String k : List.of("status", "risk_score", "rule_flags", "chain_of_title", "chronological_summary", "critical_red_flags",
                "missing_documents_checklist", "opinion")) if (a.has(k)) an.set(k, a.get(k));
        in.set("details", s.path("details"));
        return in;
    }

    private JsonNode analysis(CaseRecord c) {
        try {
            return c.analysisJson == null ? json.createObjectNode() : json.readTree(c.analysisJson);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<DocFacts> facts(CaseRecord c, List<String> names) {
        List<DocFacts> out = new ArrayList<>();
        for (CaseDocument d : documents.findByCaseIdOrderById(c.id)) {
            try {
                out.add(DocFacts.from(json.readTree(d.factsJson)));
                names.add(d.fileName);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException(e);
            }
        }
        return out;
    }

    /** List of Documents Scrutinized: every uploaded document, in date order. They are copies uploaded to the site. */
    private ArrayNode documentRows(CaseRecord c) {
        List<String> names = new ArrayList<>();
        List<DocFacts> facts = facts(c, names);
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < facts.size(); i++) order.add(i);
        order.sort(Comparator.comparing(i -> Objects.toString(facts.get(i).date(), "9999")));
        ArrayNode rows = json.createArrayNode();
        int n = 1;
        for (int i : order) {
            DocFacts f = facts.get(i);
            String name = Objects.toString(f.docType(), "Document") + (f.docNo() == null ? "" : " No. " + f.docNo());
            rows.addArray().add(String.valueOf(n++)).add(day(f.date())).add(name).add("Copy").add("No");
        }
        return rows;
    }

    /** Flow chart: each transfer in date order, from the deeds and EC rows read. */
    private ArrayNode flowChart(CaseRecord c) {
        List<String> names = new ArrayList<>();
        List<DocFacts> facts = new ArrayList<>(facts(c, names));
        facts.removeIf(f -> f.docType() != null && f.docType().toLowerCase(Locale.ROOT).contains("encumbrance"));
        facts.sort(Comparator.comparing(f -> Objects.toString(f.date(), "9999")));
        ArrayNode rows = json.createArrayNode();
        int n = 1;
        for (DocFacts f : facts) {
            String parties = "Executant: " + (f.executants().isEmpty() ? "not read" : String.join(", ", f.executants()))
                    + "\nClaimant: " + (f.claimants().isEmpty() ? "not read" : String.join(", ", f.claimants()));
            rows.addArray().add(String.valueOf(n++)).add(day(f.date()))
                    .add(Objects.toString(f.docNo(), "-") + " " + Objects.toString(f.docType(), "")).add(parties).add(Objects.toString(f.extent(), "-"));
        }
        return rows;
    }

    /** 2012-03-14 -> 14.03.2012, as the bank writes dates. */
    static String day(String iso) {
        if (iso == null) return "-";
        var m = java.util.regex.Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})").matcher(iso);
        return m.matches() ? m.group(3) + "." + m.group(2) + "." + m.group(1) : iso;
    }

    private void save(CaseRecord c, ObjectNode s) {
        c.tirJson = s.toString();
        cases.save(c);
    }

    private static String hash(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Objects.toString(s, "").getBytes(StandardCharsets.UTF_8)), 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
