package in.legalverify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The named advocate. The case owner names any advocate and gets a private review link to send them; the advocate's name
 * goes on the opinion only after they approve it through that link, with their own edits. Until then every report is a draft.
 * Limitation: whoever holds the link can approve; identity is not verified (advocate log-in is the next step).
 */
@RestController
@RequestMapping("/api")
public class AdvocateController {
    static final String DECLARATION = "I have examined the documents listed in this report and the opinion above, as edited by me, "
            + "is my professional opinion on the title.";
    private static final Pattern ENROLMENT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9 ./()-]{2,39}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final CaseRepository cases;
    private final CaseController caseController;
    private final ObjectMapper json;
    private final TirService tir;

    public AdvocateController(CaseRepository cases, CaseController caseController, ObjectMapper json, TirService tir) {
        this.tir = tir;
        this.cases = cases;
        this.caseController = caseController;
        this.json = json;
    }

    public record Advocate(String name, String enrolment, String address) {}

    /** Names (or renames) the advocate. Always issues a fresh review link and withdraws any earlier approval. */
    @PutMapping("/cases/{id}/advocate")
    public JsonNode name(@PathVariable UUID id, @RequestBody Advocate a) {
        CaseRecord c = find(id);
        if (!c.paid) throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED, "Unlock the report before sending it to an advocate");
        if (c.analysisJson == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "No documents analysed yet");
        String name = a == null ? "" : a.name() == null ? "" : a.name().strip();
        String enrolment = a == null || a.enrolment() == null ? "" : a.enrolment().strip();
        if (name.length() < 3 || name.length() > 120) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter the advocate's full name");
        if (!ENROLMENT.matcher(enrolment).matches())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter the Bar Council enrolment number, e.g. AP/1234/2010");
        c.advocateName = name;
        c.advocateEnrolment = enrolment;
        c.advocateAddress = a.address() == null ? null : a.address().strip();
        byte[] t = new byte[24];
        RANDOM.nextBytes(t);
        c.reviewToken = Base64.getUrlEncoder().withoutPadding().encodeToString(t);
        c.clearApproval();
        return caseController.view(cases.save(c));
    }

    /** What the advocate sees: the whole analysis (paid sections included) and the draft or approved opinion. */
    @GetMapping("/review/{token}")
    public JsonNode review(@PathVariable String token) throws IOException {
        CaseRecord c = byToken(token);
        ObjectNode out = json.createObjectNode().put("case_id", c.id.toString()).put("declaration", DECLARATION);
        out.set("advocate", advocate(c));
        JsonNode a = json.readTree(c.analysisJson);
        for (String k : List.of("status", "risk_score", "documents", "chain_of_title", "rule_flags", "critical_red_flags",
                "missing_documents_checklist", "chronological_summary"))
            if (a.has(k)) out.set(k, a.get(k));
        JsonNode approved = c.approved() ? json.readTree(c.approvedJson) : null;
        out.set("opinion", approved != null ? approved.get("opinion") : a.path("opinion"));
        out.set("requisitions", approved != null ? approved.get("requisitions") : a.path("missing_documents_checklist"));
        return out;
    }

    public record Approval(List<Section> opinion, List<String> requisitions, boolean confirm) {}
    public record Section(String heading, String body) {}

    @PostMapping("/review/{token}/approve")
    public JsonNode approve(@PathVariable String token, @RequestBody Approval body) throws IOException {
        CaseRecord c = byToken(token);
        if (body == null || !body.confirm())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tick the declaration to approve the opinion");
        List<Section> sections = body.opinion() == null ? List.of()
                : body.opinion().stream().filter(s -> s != null && s.body() != null && !s.body().isBlank()).toList();
        if (sections.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The opinion has no text to approve");
        ObjectNode approved = json.createObjectNode().put("declaration", DECLARATION);
        ArrayNode op = approved.putArray("opinion");
        sections.forEach(s -> op.addObject().put("heading", s.heading() == null ? "" : s.heading().strip()).put("body", s.body().strip()));
        ArrayNode req = approved.putArray("requisitions");
        if (body.requisitions() != null) body.requisitions().stream().filter(r -> r != null && !r.isBlank()).map(String::strip).forEach(req::add);
        if (c.tirJson != null) approved.set("tir", tir.snapshot(c)); // the TIR is signed together with the opinion
        c.approvedJson = json.writeValueAsString(approved);
        c.approvedAt = Instant.now();
        cases.save(c);
        return review(token);
    }

    /** The TIR for the advocate to edit; drafted on first opening. */
    @GetMapping("/review/{token}/tir")
    public JsonNode reviewTir(@PathVariable String token) {
        CaseRecord c = byToken(token);
        tir.ensureDrafted(c, false);
        return tir.view(c, null).put("approved", c.approved());
    }

    public record TirEdit(java.util.Map<String, String> answers, java.util.Map<String, String> details) {}

    /** Saving changes after approval withdraws it: the advocate approves the TIR and opinion again. */
    @PutMapping("/review/{token}/tir")
    public JsonNode editTir(@PathVariable String token, @RequestBody TirEdit body) {
        CaseRecord c = byToken(token);
        String before = c.tirJson;
        try {
            tir.edit(c, body == null ? null : body.answers(), body == null ? null : body.details());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
        if (c.approved() && !java.util.Objects.equals(before, c.tirJson)) {
            c.clearApproval();
            cases.save(c);
        }
        return tir.view(c, null).put("approved", c.approved());
    }

    ObjectNode advocate(CaseRecord c) {
        ObjectNode o = json.createObjectNode();
        if (c.advocateName == null) return o;
        o.put("name", c.advocateName).put("enrolment", c.advocateEnrolment).put("address", c.advocateAddress)
                .put("approved_at", c.approvedAt == null ? null : c.approvedAt.toString());
        return o;
    }

    private CaseRecord byToken(String token) {
        CaseRecord c = cases.findByReviewToken(token).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "This review link is no longer valid. Ask for a new one."));
        if (c.analysisJson == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "No documents analysed yet");
        return c;
    }

    private CaseRecord find(UUID id) {
        return cases.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Case not found"));
    }
}
