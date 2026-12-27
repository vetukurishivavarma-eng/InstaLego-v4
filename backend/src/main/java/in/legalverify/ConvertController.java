package in.legalverify;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** PDF (typed or scanned) to Word with the INSTALEGO mark. A standalone tool: nothing is saved to a case or the database. */
@RestController
@RequestMapping("/api/convert")
public class ConvertController {
    static final MediaType DOCX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
    private final RestClient ocr;

    public ConvertController(RestClient.Builder builder, @Value("${ocr.url}") String ocrUrl, @Value("${ocr.token:}") String ocrToken) {
        this.ocr = builder.baseUrl(ocrUrl).defaultHeader("X-OCR-Token", ocrToken).build();
    }

    @PostMapping(value = "/word", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> word(@RequestParam("file") MultipartFile file,
                                       @RequestParam(value = "mask", defaultValue = "false") boolean mask) throws IOException {
        if (file.isEmpty()) return error(HttpStatus.BAD_REQUEST, "Choose a PDF to convert");
        String name = file.getOriginalFilename() == null ? "document.pdf" : file.getOriginalFilename();
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("file", new ByteArrayResource(file.getBytes()) {
            @Override public String getFilename() { return name; }
        });
        form.add("mask", String.valueOf(mask));
        byte[] docx;
        try {
            docx = ocr.post().uri("/api/ocr/convert").contentType(MediaType.MULTIPART_FORM_DATA).body(form).retrieve().body(byte[].class);
        } catch (RestClientResponseException e) { // pass the OCR service's reason (wrong type, too many pages) to the user
            String detail = e.getResponseBodyAsString(StandardCharsets.UTF_8);
            var m = java.util.regex.Pattern.compile("\"detail\"\\s*:\\s*\"([^\"]*)\"").matcher(detail);
            return error(HttpStatus.valueOf(e.getStatusCode().value()), m.find() ? m.group(1) : "Conversion failed, please try again");
        }
        String out = name.replaceAll("(?i)\\.(pdf|jpe?g|png)$", "") + " - INSTALEGO.docx";
        return ResponseEntity.ok().contentType(DOCX)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(out, StandardCharsets.UTF_8).build().toString())
                .body(docx);
    }

    private static ResponseEntity<java.util.Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(java.util.Map.of("error", message));
    }
}
