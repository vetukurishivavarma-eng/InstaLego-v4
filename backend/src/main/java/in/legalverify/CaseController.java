package in.legalverify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/cases")
public class CaseController {
    private static final List<String> FREE = List.of("risk_score", "status", "chain_of_title", "documents", "reduce_error", "thirty_year_check");
    private static final List<String> PAID = List.of("critical_red_flags", "missing_documents_checklist", "chronological_summary", "opinion", "rule_flags");

    private final CaseRepository cases;
    private final VerificationOrchestratorService orchestrator;
    private final PaymentService payments;
    private final ObjectMapper json;
    private final CaseDocumentRepository documents;
    private final DocumentReaderService reader;

    public CaseController(CaseRepository cases, VerificationOrchestratorService orchestrator, PaymentService payments, ObjectMapper json,
                          CaseDocumentRepository documents, DocumentReaderService reader) {
        this.documents = documents;
        this.reader = reader;
        this.cases = cases;
        this.orchestrator = orchestrator;
        this.payments = payments;
        this.json = json;
    }

    @PostMapping
    public JsonNode create() {
        return view(cases.save(new CaseRecord()));
    }

    @GetMapping("/{id}")
    public JsonNode get(@PathVariable UUID id) {
        return view(find(id));
    }

    @PostMapping(path = "/{id}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public JsonNode upload(@PathVariable UUID id, @RequestParam("files") List<MultipartFile> files,
                           @RequestParam(value = "tags", required = false) List<String> tags) throws IOException {
        if (files.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No files");
        List<VerificationOrchestratorService.Upload> uploads = new ArrayList<>();
        for (int i = 0; i < files.size(); i++)
            uploads.add(new VerificationOrchestratorService.Upload(files.get(i).getOriginalFilename(),
                    tags != null && i < tags.size() ? tags.get(i) : "OTHER", files.get(i).getBytes()));
        return view(orchestrator.addDocuments(find(id), uploads));
    }

    /** The case's files, for the line-by-line reader. */
    @GetMapping("/{id}/files")
    public List<Map<String, Object>> files(@PathVariable UUID id) {
        find(id);
        return documents.findByCaseIdOrderById(id).stream().map(d -> Map.<String, Object>of("id", d.id, "file_name", d.fileName,
                "tag", d.tag, "reading", reader.status(d).path("state").asText(), "has_lines", d.linesJson != null)).toList();
    }

    /** Starts or resumes reading one file line by line; poll GET .../reading for progress and the result. */
    @PostMapping("/{id}/files/{docId}/read")
    public JsonNode read(@PathVariable UUID id, @PathVariable Long docId) {
        return reader.start(file(id, docId));
    }

    @GetMapping("/{id}/files/{docId}/reading")
    public JsonNode reading(@PathVariable UUID id, @PathVariable Long docId) {
        return reader.status(file(id, docId));
    }

    private CaseDocument file(UUID caseId, Long docId) {
        find(caseId);
        return documents.findById(docId).filter(d -> caseId.equals(d.caseId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found in this case"));
    }

    public record Mark(String status, String note) {}

    /** Marks one checklist item received, not applicable, or pending again (which also clears an automatic tick). */
    @PutMapping("/{id}/checklist/{key}")
    public JsonNode mark(@PathVariable UUID id, @PathVariable String key, @RequestBody Mark m) throws IOException {
        CaseRecord c = find(id);
        if (m == null || !PendingDocuments.STATUSES.contains(m.status()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "status must be pending, received or not_applicable");
        if (!PendingDocuments.knownKey(key, raised(c)))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such checklist item in this case");
        String note = m.note() == null ? "" : m.note().strip();
        if (note.length() > 300) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Note is too long (300 characters at most)");
        ObjectNode marks = c.checklistJson == null ? json.createObjectNode() : (ObjectNode) json.readTree(c.checklistJson);
        marks.putObject(key).put("status", m.status()).put("note", note);
        c.checklistJson = marks.toString();
        return view(cases.save(c));
    }

    /** The analysis' missing-documents items, shown in the checklist only once the report is unlocked. */
    private List<String> raised(CaseRecord c) {
        if (!c.paid || c.analysisJson == null) return null;
        try {
            List<String> out = new ArrayList<>();
            json.readTree(c.analysisJson).path("missing_documents_checklist").forEach(n -> out.add(n.asText()));
            return out;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    JsonNode pending(CaseRecord c) {
        try {
            List<PendingDocuments.Upload> uploads = documents.findByCaseIdOrderById(c.id).stream().map(d -> {
                String type = null;
                try {
                    if (d.factsJson != null) type = json.readTree(d.factsJson).path("doc_type").asText(null);
                } catch (IOException ignored) { }
                return new PendingDocuments.Upload(d.fileName, d.tag, type);
            }).toList();
            int locked = 0;
            if (!c.paid && c.analysisJson != null) locked = json.readTree(c.analysisJson).path("missing_documents_checklist").size();
            return PendingDocuments.build(json, uploads, c.checklistJson == null ? null : json.readTree(c.checklistJson), raised(c), locked, c.analysisJson);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @PostMapping("/{id}/reanalyze")
    public JsonNode reanalyze(@PathVariable UUID id) {
        return view(orchestrator.analyze(find(id)));
    }

    @PostMapping("/{id}/checkout")
    public Map<String, Object> checkout(@PathVariable UUID id) {
        CaseRecord c = find(id);
        if (!c.paid && !payments.isMock()) {
            c.orderId = payments.createOrder(c.id.toString());
            cases.save(c);
        }
        return Map.of("mode", payments.isMock() ? "mock" : "razorpay", "key_id", payments.keyId,
                "order_id", c.orderId == null ? "" : c.orderId, "amount_inr", payments.priceInr);
    }

    public record PaymentConfirmation(String razorpayPaymentId, String razorpaySignature) {}

    @PostMapping("/{id}/payment")
    public JsonNode confirm(@PathVariable UUID id, @RequestBody(required = false) PaymentConfirmation p) {
        CaseRecord c = find(id);
        if (!c.paid) {
            boolean ok = payments.verify(c.orderId, p == null ? null : p.razorpayPaymentId(), p == null ? null : p.razorpaySignature());
            if (!ok) throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED, "Payment could not be verified");
            c.paid = true;
            cases.save(c);
        }
        return view(c);
    }

    @GetMapping(value = "/{id}/report.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> report(@PathVariable UUID id) throws IOException {
        CaseRecord c = find(id);
        if (!c.paid) throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED, "Unlock the report first");
        if (c.analysisJson == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "No documents analysed yet");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"title-report-" + id + ".pdf\"")
                .body(ReportPdf.render(c, json.readTree(c.analysisJson), c.approved() ? json.readTree(c.approvedJson) : null, pending(c)));
    }

    /** Paid sections never leave the server before payment; any blur in the UI is cosmetic only. */
    JsonNode view(CaseRecord c) {
        ObjectNode out = json.createObjectNode().put("case_id", c.id.toString()).put("paid", c.paid)
                .put("price_inr", payments.priceInr).put("payment_mode", payments.isMock() ? "mock" : "razorpay");
        out.set("pending_documents", pending(c));
        if (c.analysisJson == null) return out;
        JsonNode a;
        try {
            a = json.readTree(c.analysisJson);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        FREE.forEach(k -> { if (a.has(k)) out.set(k, a.get(k)); });
        out.put("red_flag_count", a.path("critical_red_flags").size());
        out.put("missing_document_count", a.path("missing_documents_checklist").size());
        if (c.paid) PAID.forEach(k -> { if (a.has(k)) out.set(k, a.get(k)); });
        if (c.advocateName != null) {
            ObjectNode adv = out.putObject("advocate").put("name", c.advocateName).put("enrolment", c.advocateEnrolment)
                    .put("address", c.advocateAddress).put("approved_at", c.approvedAt == null ? null : c.approvedAt.toString());
            if (c.paid) adv.put("review_token", c.reviewToken);
        }
        if (c.paid && c.approved()) {
            try {
                JsonNode approved = json.readTree(c.approvedJson);
                out.set("opinion", approved.get("opinion")); // the advocate's text replaces the AI draft
                out.set("requisitions", approved.get("requisitions"));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return out;
    }

    private CaseRecord find(UUID id) {
        return cases.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Case not found"));
    }

    @ExceptionHandler(LlmRouterService.AllProvidersFailedException.class)
    ResponseEntity<Map<String, String>> llmDown(LlmRouterService.AllProvidersFailedException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error",
                "All AI providers are busy or out of free quota. Files already read are saved; retry the upload in a few minutes."));
    }

    /** Only the OCR service is called through a throwing RestClient here; LLM errors are absorbed by the router. */
    @ExceptionHandler(RestClientResponseException.class)
    ResponseEntity<Map<String, String>> upstream(RestClientResponseException e) {
        String detail = e.getResponseBodyAsString();
        try {
            detail = json.readTree(detail).path("detail").asText(detail);
        } catch (IOException ignored) { }
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(Map.of("error", detail));
    }
}
