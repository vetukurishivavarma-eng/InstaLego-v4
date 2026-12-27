package in.legalverify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** mocks/scenarios/land-chain.json: the 11 fictional title scenarios from InstaLego V3 plus "no_ec". Each must raise exactly its expected codes. */
class ChainValidatorScenarioTest {
    private static final Path FILE = Path.of("..", "mocks", "scenarios", "land-chain.json");

    @TestFactory
    Stream<DynamicTest> everyScenarioRaisesExactlyItsExpectedFlags() throws Exception {
        JsonNode root = new ObjectMapper().readTree(Files.readString(FILE));
        LocalDate asOf = LocalDate.parse(root.get("as_of").asText());
        List<DynamicTest> tests = new ArrayList<>();
        root.get("cases").fields().forEachRemaining(c -> tests.add(DynamicTest.dynamicTest(c.getKey(), () -> {
            List<ChainValidator.Doc> docs = new ArrayList<>();
            c.getValue().get("documents").forEach(d -> docs.add(
                    new ChainValidator.Doc(d.get("file").asText(), d.get("tag").asText(), DocFacts.from(d.get("facts")))));
            Set<String> expected = new TreeSet<>();
            c.getValue().get("expected").forEach(e -> expected.add(e.asText()));

            var r = new ChainValidator().validate(docs, asOf);
            Set<String> got = new TreeSet<>(r.flags().stream().map(ChainValidator.Flag::code).toList());
            assertEquals(expected, got, () -> c.getKey() + " flags: " + r.flags());
            if (expected.isEmpty()) assertEquals("CLEAR", r.status());
            else assertNotEquals("CLEAR", r.status(), r.flags().toString());
        })));
        return tests.stream();
    }

    private ChainValidator.Result run(String scenario) throws Exception {
        JsonNode root = new ObjectMapper().readTree(Files.readString(FILE));
        List<ChainValidator.Doc> docs = new ArrayList<>();
        root.get("cases").get(scenario).get("documents").forEach(d -> docs.add(
                new ChainValidator.Doc(d.get("file").asText(), d.get("tag").asText(), DocFacts.from(d.get("facts")))));
        return new ChainValidator().validate(docs, LocalDate.parse(root.get("as_of").asText()));
    }

    @Test
    void consistentChainIsDrawnFromAnandToKiran() throws Exception {
        var g = run("consistent").chainOfTitle();
        assertEquals(List.of("Anand Rao", "Ramesh Rao", "Lakshmi Rao", "Madhav Reddy", "Kiran Varma"),
                g.nodes().stream().map(ChainValidator.Node::label).toList(), "mortgage and release are not owners");
    }

    @Test
    void missingGiftDeedIsBridgedByTheEc() throws Exception {
        var r = run("missing_gift");
        var missing = r.flags().stream().filter(f -> f.code().equals("MISSING_DOCUMENT")).toList();
        assertEquals(1, missing.size(), r.flags().toString());
        assertTrue(missing.get(0).message().contains("875/2004") && missing.get(0).message().contains("gift"), missing.toString());
        assertTrue(r.chainOfTitle().edges().stream().anyMatch(e -> "registry".equals(e.kind()) && "875/2004".equals(e.docNo())),
                "the gap is drawn from the EC row, not as a break");
    }

    @Test
    void missingReleaseIsNamedAsARelease() throws Exception {
        var m = run("missing_release").flags().get(0).message();
        assertTrue(m.contains("190/2022") && m.contains("release of mortgage"), m);
    }

    @Test
    void outstandingMortgageReplacesTheModelsEncumbranceLine() throws Exception {
        var flags = run("outstanding_mortgage").flags();
        assertEquals(1, flags.size(), flags.toString());
        assertTrue(flags.get(0).message().contains("451/2018") && flags.get(0).message().contains("Example Bank"));
        assertEquals(ChainValidator.CRITICAL, flags.get(0).severity());
    }

    @Test
    void doubleSaleIsDrawnAsACompetingLink() throws Exception {
        var g = run("competing_deeds").chainOfTitle();
        var last = g.edges().get(g.edges().size() - 1);
        assertEquals("competing", last.kind());
        assertEquals("6990/2026", last.docNo());
        assertEquals(List.of("Kiran Varma", "Arun Das"), g.nodes().subList(g.nodes().size() - 2, g.nodes().size()).stream().map(ChainValidator.Node::label).toList());
    }

    @Test
    void extentUnits() {
        assertEquals(240.0, ChainValidator.squareYards("240 Sq. Yards"), 1e-9);
        assertEquals(240.0, ChainValidator.squareYards("2,160 sq. ft"), 1e-9);
        assertEquals(180.0, ChainValidator.squareYards("180 చదరపు గజములు"), 1e-9);
        assertEquals(4840.0 / 2, ChainValidator.squareYards("0.50 Acres"), 1e-9);
        assertEquals(48.4 * 5, ChainValidator.squareYards("5 cents"), 1e-9);
        assertNull(ChainValidator.squareYards("240"), "a bare number has no unit: never compared");
    }
}
