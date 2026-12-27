package in.legalverify;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads one document line by line: every OCR line gets a translation and a plain explanation, and the facts found are tied
 * to the lines they came from. What makes it trustworthy:
 * - the original text shown is always the OCR line, never the model's copy of it;
 * - every line id sent must come back: missing ones are asked for again, and any still missing are marked, never dropped;
 * - a fact counts as verified only if its value can be found in the lines it cites.
 * Runs in the background (a long deed takes minutes on free-tier rate limits); each chunk is cached by file hash, so a
 * paused or failed reading resumes where it stopped.
 */
@Service
public class DocumentReaderService {
    private static final Logger log = LoggerFactory.getLogger(DocumentReaderService.class);
    static final int CHUNK = 25;
    static final int CONTEXT = 3; // preceding lines sent for meaning only
    static final String VERSION = "read-v1";
    static final Set<String> KINDS = Set.of("heading", "party", "property", "amount", "date", "clause", "obligation", "signature",
            "stamp", "boilerplate", "table", "other");

    static final String READ_PROMPT = """
            You read Indian documents (property, bank/loan, court/legal or any other; Telugu, English or mixed) LINE BY LINE for a \
            reader who must not miss anything. Input JSON: "lines" = [{"id","text"}] to read, "context" = the lines just before them \
            (for meaning only, do not return them). Reply with STRICT minified JSON only:
            {"lines":[{"id":"","kind":"","translation":"","explanation":""}],"facts":[{"label":"","value":"","line_ids":[""]}]}
            Rules: exactly one entry for EVERY input id, in input order; never skip, merge or split lines; never invent text. \
            kind: one of heading, party, property, amount, date, clause, obligation, signature, stamp, boilerplate, table, other. \
            translation: a faithful translation of that one line: Telugu or mixed lines into English, English lines into Telugu; \
            copy names, numbers, document/survey/plot/account numbers, dates and amounts exactly as written. \
            explanation: one or two plain-English sentences: what the line says and why it matters (rights, obligations, \
            deadlines, risks); for stamp-paper or page boilerplate just say so. If a line is garbled OCR, write "Unclear OCR" \
            and do not guess. Masked values such as XXXX-XXXX-1234 stay masked. \
            facts: every party, document/survey/plot/account number, date, amount, extent, obligation or deadline in these lines; \
            value copied exactly as written in the line; line_ids = the ids it appears in. [] if none.""";

    private final CaseDocumentRepository documents;
    private final LlmRouterService llm;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final Set<Long> running = ConcurrentHashMap.newKeySet();

    public DocumentReaderService(CaseDocumentRepository documents, LlmRouterService llm, StringRedisTemplate redis, ObjectMapper json) {
        this.documents = documents;
        this.llm = llm;
        this.redis = redis;
        this.json = json;
    }

    public record Line(int page, int line, String text) {
        String id() {
            return "p" + page + "l" + line;
        }
    }

    /** Starts (or resumes) the reading in the background. Idempotent: a finished or running reading is left alone. */
    public JsonNode start(CaseDocument d) {
        JsonNode current = status(d);
        if ("done".equals(current.path("state").asText()) || !running.add(d.id)) return current;
        List<Line> lines = lines(d);
        if (lines.isEmpty()) {
            running.remove(d.id);
            return save(d, progress("unavailable", 0, 0, "This file has no stored lines. Upload it again to read it line by line."));
        }
        save(d, progress("running", 0, lines.size(), null));
        Thread.ofVirtual().name("reader-" + d.id).start(() -> {
            try {
                run(d, lines);
            } catch (RuntimeException e) {
                log.warn("Reading of document {} stopped: {}", d.id, e.getMessage());
                save(d, progress("paused", 0, lines.size(), e instanceof LlmRouterService.AllProvidersFailedException
                        ? "All AI providers are busy or out of free quota. Press Read again in a few minutes; finished parts are kept."
                        : "Reading stopped unexpectedly. Press Read again to resume."));
            } finally {
                running.remove(d.id);
            }
        });
        return status(d);
    }

    public JsonNode status(CaseDocument d) {
        try {
            return d.readingJson == null ? progress("not_started", 0, lines(d).size(), null) : json.readTree(d.readingJson);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    void run(CaseDocument d, List<Line> lines) {
        ArrayNode outLines = json.createArrayNode();
        ArrayNode facts = json.createArrayNode();
        int missing = 0;
        for (int from = 0; from < lines.size(); from += CHUNK) {
            List<Line> chunk = lines.subList(from, Math.min(lines.size(), from + CHUNK));
            List<Line> context = lines.subList(Math.max(0, from - CONTEXT), from);
            JsonNode reply = readChunk(d.sha256, from / CHUNK, chunk, context);
            Map<String, JsonNode> byId = new HashMap<>();
            reply.path("lines").forEach(n -> byId.putIfAbsent(n.path("id").asText(), n));
            for (Line l : chunk) {
                JsonNode n = byId.get(l.id());
                ObjectNode o = outLines.addObject().put("id", l.id()).put("page", l.page()).put("line", l.line()).put("text", l.text());
                if (n == null || n.path("explanation").asText("").isBlank()) {
                    missing++;
                    o.put("status", "not_explained").put("kind", "other");
                    continue;
                }
                String kind = n.path("kind").asText("other").toLowerCase(Locale.ROOT);
                o.put("status", "ok").put("kind", KINDS.contains(kind) ? kind : "other")
                        .put("translation", n.path("translation").asText("")).put("explanation", n.path("explanation").asText(""));
            }
            Map<String, String> textById = new HashMap<>();
            chunk.forEach(l -> textById.put(l.id(), l.text()));
            reply.path("facts").forEach(f -> {
                if (!f.isObject() || f.path("value").asText("").isBlank()) return;
                List<String> ids = new ArrayList<>();
                f.path("line_ids").forEach(i -> { if (textById.containsKey(i.asText())) ids.add(i.asText()); }); // cited lines must exist
                String cited = String.join("\n", ids.stream().map(textById::get).toList());
                ObjectNode o = facts.addObject().put("label", f.path("label").asText("")).put("value", f.path("value").asText());
                ids.forEach(o.putArray("line_ids")::add);
                o.put("verified", !ids.isEmpty() && foundIn(f.path("value").asText(), cited));
            });
            save(d, progress("running", Math.min(lines.size(), from + CHUNK), lines.size(), null));
        }
        ObjectNode done = progress("done", lines.size(), lines.size(), null);
        done.put("version", VERSION).put("not_explained", missing);
        done.set("lines", outLines);
        done.set("facts", facts);
        save(d, done);
    }

    /** One chunk, cached by file hash. Lines missing from the reply are asked for once more on their own. */
    private JsonNode readChunk(String sha, int index, List<Line> chunk, List<Line> context) {
        String key = "read:" + VERSION + ":" + sha + ":" + index;
        String hit = redis.opsForValue().get(key);
        try {
            if (hit != null) return json.readTree(hit);
            ObjectNode reply = (ObjectNode) ask(chunk, context);
            Set<String> got = new HashSet<>();
            reply.path("lines").forEach(n -> { if (!n.path("explanation").asText("").isBlank()) got.add(n.path("id").asText()); });
            List<Line> missing = chunk.stream().filter(l -> !got.contains(l.id())).toList();
            if (!missing.isEmpty()) {
                log.info("Reader: {} of {} lines missing in chunk {} of {}; asking again", missing.size(), chunk.size(), index, sha);
                JsonNode again = ask(missing, context);
                ArrayNode merged = reply.withArray("lines");
                again.path("lines").forEach(merged::add);
                ArrayNode facts = reply.withArray("facts");
                again.path("facts").forEach(facts::add);
            }
            redis.opsForValue().set(key, json.writeValueAsString(reply));
            return reply;
        } catch (LlmRouterService.AllProvidersFailedException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode ask(List<Line> lines, List<Line> context) throws Exception {
        ObjectNode input = json.createObjectNode();
        ArrayNode in = input.putArray("lines");
        lines.forEach(l -> in.addObject().put("id", l.id()).put("text", l.text()));
        ArrayNode ctx = input.putArray("context");
        context.forEach(l -> ctx.add(l.text()));
        JsonNode r = llm.completeJson("read", READ_PROMPT, json.writeValueAsString(input), 0.0);
        if (!r.path("lines").isArray()) ((ObjectNode) r).putArray("lines");
        return r;
    }

    // an identifier/number token: anything containing a digit, e.g. 287/3B, 42,00,000/-, 2345/2012, 14-08-2024
    private static final Pattern NUMBER_TOKEN = Pattern.compile("[\\p{L}\\p{N}]*\\d[\\p{L}\\p{N}/,.\\-]*");

    /**
     * Is the value really in the cited lines? Numbers and identifiers in it must each appear as a whole token
     * (123/4B never matches 123/4A, 1 never matches 17); a value with no digits must occur as normalised text.
     */
    static boolean foundIn(String value, String lines) {
        Set<String> want = numberTokens(value);
        if (want.isEmpty()) {
            String v = norm(value);
            return !v.isEmpty() && norm(lines).contains(v);
        }
        return numberTokens(lines).containsAll(want);
    }

    static Set<String> numberTokens(String s) {
        Set<String> out = new HashSet<>();
        Matcher m = NUMBER_TOKEN.matcher(Normalizer.normalize(Objects.toString(s, ""), Normalizer.Form.NFKC));
        while (m.find()) {
            String t = m.group().toLowerCase(Locale.ROOT).replace(",", "").replaceAll("[-.]", "/").replaceAll("[/]+$", "");
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    static String norm(String s) {
        return Normalizer.normalize(Objects.toString(s, ""), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[\\s.,:;'\"()\\-/]+", "");
    }

    List<Line> lines(CaseDocument d) {
        if (d.linesJson == null) return List.of();
        try {
            return json.readValue(d.linesJson, new TypeReference<List<Line>>() {});
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private ObjectNode progress(String state, int done, int total, String message) {
        ObjectNode o = json.createObjectNode().put("state", state).put("done_lines", done).put("total_lines", total);
        if (message != null) o.put("message", message);
        return o;
    }

    private JsonNode save(CaseDocument d, ObjectNode state) {
        try {
            d.readingJson = json.writeValueAsString(state);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        documents.save(d);
        return state;
    }
}
