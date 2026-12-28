package in.legalverify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** The case owner's side of the SBI Title Investigation Report: bank details, AI draft, and the Word file. */
@RestController
@RequestMapping("/api/cases/{id}/tir")
public class TirController {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd-MM-yyyy").withZone(ZoneId.of("Asia/Kolkata"));
    private final CaseRepository cases;
    private final TirService tir;
    private final ObjectMapper json;
    private final RestClient ocr;

    public TirController(CaseRepository cases, TirService tir, ObjectMapper json, RestClient.Builder builder,
                         @Value("${ocr.url}") String ocrUrl, @Value("${ocr.token:}") String ocrToken) {
        this.cases = cases;
        this.tir = tir;
        this.json = json;
        this.ocr = builder.baseUrl(ocrUrl).defaultHeader("X-OCR-Token", ocrToken).build();
    }

    /** Drafted on first opening; once approved, the owner sees exactly what the advocate signed. */
    @GetMapping
    public JsonNode get(@PathVariable UUID id) throws IOException {
        CaseRecord c = ready(id);
        JsonNode signed = signed(c);
        if (signed == null) tir.ensureDrafted(c, false);
        ObjectNode v = tir.view(c, signed).put("approved", signed != null);
        if (c.advocateName != null) v.putObject("advocate").put("name", c.advocateName).put("enrolment", c.advocateEnrolment)
                .put("approved_at", c.approvedAt == null ? null : c.approvedAt.toString());
        return v;
    }

    public record Details(Map<String, String> details) {}

    /** Bank, reference, borrower and loan. Changing them after approval withdraws it: the advocate signs these too. */
    @PutMapping("/details")
    public JsonNode details(@PathVariable UUID id, @RequestBody Details body) throws IOException {
        CaseRecord c = ready(id);
        String before = c.tirJson;
        try {
            tir.edit(c, null, body == null ? null : body.details());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
        if (c.approved() && !Objects.equals(before, c.tirJson)) {
            c.clearApproval();
            cases.save(c);
        }
        return get(id);
    }

    @PostMapping("/redraft")
    public JsonNode redraft(@PathVariable UUID id) throws IOException {
        CaseRecord c = ready(id);
        if (c.approved()) throw new ResponseStatusException(HttpStatus.CONFLICT, "The advocate has approved this report; ask them to edit it instead");
        tir.ensureDrafted(c, true);
        return get(id);
    }

    @GetMapping("/word")
    public ResponseEntity<byte[]> word(@PathVariable UUID id) throws IOException {
        JsonNode v = get(id);
        CaseRecord c = ready(id);
        ObjectNode payload = (ObjectNode) v.deepCopy();
        payload.remove("advocate"); // the name goes on the Word file only once approved (added below)
        payload.put("date", c.approvedAt != null && v.path("approved").asBoolean() ? DAY.format(c.approvedAt) : "");
        if (v.path("approved").asBoolean() && "certified".equals(v.path("c1_status").asText()))
            payload.set("certificate", json.valueToTree(TirTemplate.certificate(text(v.at("/details/borrower")), text(v.path("c1_owner")),
                    text(v.path("c1_ec_period")), v.path("c1_encumbrances").asText(""), text(v.path("c1_minor")))));
        if (v.path("approved").asBoolean()) payload.putObject("advocate").put("name", c.advocateName).put("enrolment", c.advocateEnrolment)
                .put("address", Objects.toString(c.advocateAddress, ""));
        byte[] docx = ocr.post().uri("/api/ocr/tir").contentType(MediaType.APPLICATION_JSON).body(json.writeValueAsString(payload))
                .retrieve().body(byte[].class);
        String name = "Title Investigation Report " + (v.path("approved").asBoolean() ? "" : "DRAFT ") + "- INSTALEGO.docx";
        return ResponseEntity.ok().contentType(ConvertController.DOCX)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
                .body(docx);
    }

    private static String text(JsonNode n) {
        String s = n == null ? "" : n.asText("");
        return s.isBlank() ? "________" : s;
    }

    private JsonNode signed(CaseRecord c) throws IOException {
        return c.approved() ? json.readTree(c.approvedJson).get("tir") : null;
    }

    private CaseRecord ready(UUID id) {
        CaseRecord c = cases.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Case not found"));
        if (!c.paid) throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED, "Unlock the report to get the SBI format");
        if (c.analysisJson == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "No documents analysed yet");
        return c;
    }
}
