package in.legalverify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The link the case owner sends on WhatsApp to the seller or owner. Whoever has it sees only the list of pending documents
 * and can upload them into the case; the report, risk score and other findings are never shown through it.
 */
@RestController
@RequestMapping("/api")
public class ShareController {
    private static final SecureRandom RANDOM = new SecureRandom();
    static final int MAX_FILES = 10;
    private final CaseRepository cases;
    private final CaseController caseController;
    private final VerificationOrchestratorService orchestrator;
    private final ObjectMapper json;

    public ShareController(CaseRepository cases, CaseController caseController, VerificationOrchestratorService orchestrator, ObjectMapper json) {
        this.cases = cases;
        this.caseController = caseController;
        this.orchestrator = orchestrator;
        this.json = json;
    }

    /** Creates the upload link once and returns it; the same link is reused until it is withdrawn. */
    @PostMapping("/cases/{id}/share")
    public Map<String, String> share(@PathVariable UUID id) {
        CaseRecord c = cases.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Case not found"));
        if (c.shareToken == null) {
            byte[] t = new byte[18];
            RANDOM.nextBytes(t);
            c.shareToken = Base64.getUrlEncoder().withoutPadding().encodeToString(t);
            cases.save(c);
        }
        return Map.of("token", c.shareToken);
    }

    @DeleteMapping("/cases/{id}/share")
    public Map<String, String> withdraw(@PathVariable UUID id) {
        CaseRecord c = cases.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Case not found"));
        c.shareToken = null;
        cases.save(c);
        return Map.of("token", "");
    }

    @GetMapping("/share/{token}")
    public JsonNode pending(@PathVariable String token) {
        return publicView(byToken(token));
    }

    @PostMapping(path = "/share/{token}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public JsonNode upload(@PathVariable String token, @RequestParam("files") List<MultipartFile> files,
                           @RequestParam(value = "tags", required = false) List<String> tags) throws IOException {
        CaseRecord c = byToken(token);
        if (files.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No files");
        if (files.size() > MAX_FILES) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Send at most " + MAX_FILES + " files at a time");
        List<VerificationOrchestratorService.Upload> uploads = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            String tag = tags != null && i < tags.size() && VerificationOrchestratorService.TAGS.contains(tags.get(i)) ? tags.get(i) : "OTHER";
            uploads.add(new VerificationOrchestratorService.Upload(files.get(i).getOriginalFilename(), tag, files.get(i).getBytes()));
        }
        return publicView(orchestrator.addDocuments(c, uploads));
    }

    /** Titles of what is still needed, and the 30-year requirement. Nothing else from the case. */
    private ObjectNode publicView(CaseRecord c) {
        JsonNode p = caseController.pending(c);
        ObjectNode out = json.createObjectNode();
        ArrayNode items = out.putArray("pending");
        for (JsonNode i : p.path("items"))
            if ("pending".equals(i.path("status").asText()))
                items.addObject().put("title", i.path("title").asText()).put("where", i.path("where").asText()).put("priority", i.path("priority").asText());
        out.put("received", p.path("received").asInt()).put("total", p.path("total").asInt());
        return out;
    }

    private CaseRecord byToken(String token) {
        return cases.findByShareToken(token).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "This upload link is no longer valid. Ask for a new one."));
    }
}
