package in.legalverify;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Deterministic checks over Map-phase facts. No LLM: everything here is reproducible and explainable. */
@Component
public class ChainValidator {

    public record Doc(String fileName, String tag, DocFacts facts) {}
    public record Flag(String code, String severity, String message, List<String> docs) {}
    public record Node(String id, String label, String since) {}
    /** kind: transfer (uploaded deed) | registry (EC row only, deed not uploaded) | competing (double sale) | break. */
    public record Edge(String from, String to, String docNo, String date, String docType, String kind, String note) {}
    public record Graph(List<Node> nodes, List<Edge> edges) {}
    /**
     * The 30-year check banks require: title must be traced through uploaded deeds back to required_from, without a break,
     * and an EC must search from required_from to date. next_document: what to ask for first.
     */
    public record ThirtyYears(String requiredFrom, String titleFrom, String titleFromDoc, int titleYears, boolean titleOk,
                              boolean chainUnbroken, String ecFrom, String ecTo, boolean ecOk, boolean established, String nextDocument) {}
    public record Result(List<Doc> ordered, List<Flag> flags, Graph chainOfTitle, int riskScore, String status, ThirtyYears thirtyYears) {}

    public static final String CRITICAL = "CRITICAL", WARNING = "WARNING";
    private static final Map<String, Integer> WEIGHT = Map.of(CRITICAL, 30, WARNING, 10);

    private static final Pattern CONVEYANCE = Pattern.compile("(?i)sale|gift|settlement|partition|release|relinquish|\\bwill\\b|conveyance|exchange");
    private static final Pattern NOT_CONVEYANCE = Pattern.compile("(?i)encumbrance|\\bec\\b|mortgage|patta|pahani|khata|7/12|adangal|aadhaar|\\bpan\\b|tax");
    private static final Pattern EC_TYPE = Pattern.compile("(?i)encumbrance|\\bec\\b|form\\s*1[56]");
    private static final Pattern MORTGAGE = Pattern.compile("(?i)mortgage|hypothecat|deposit of title|equitable");
    private static final Pattern RELEASE_OF_MORTGAGE = Pattern.compile("(?i)(?:release|discharge|redemption|reconvey|satisfaction|receipt|closure)"
            + ".{0,40}(?:mortgage|loan|hypothecat)|(?:mortgage|loan|hypothecat).{0,40}(?:release|discharge|redemption|reconvey|satisfaction|closure)");
    private static final Pattern GIFT = Pattern.compile("(?i)gift|settlement|dana");
    private static final Pattern SALE = Pattern.compile("(?i)\\bsale\\b|conveyance|sale deed");
    // number + unit: 240 Sq. Yards, 2160 sft, 0.50 acres, 12 cents, 3 guntas, 180 చదరపు గజములు
    private static final Pattern EXTENT = Pattern.compile("(?i)(\\d+(?:\\.\\d+)?)\\s*(sq(?:uare)?\\.?\\s*(?:y(?:ar)?ds?|yards?|ft|feet|foot|m(?:e?t(?:er|re)?s?|trs?)?\\b)"
            + "|sft|syd|sqm|acres?|ac\\b|cents?|gunt(?:h)?as?|చదరపు\\s*(?:గజ|అడుగ|మీ)\\S*|గజ\\S*|ఎకర\\S*|సెంట\\S*|గుంట\\S*)");
    private static final Map<String, String> KIND_LABEL = Map.of("sale", "sale", "gift", "gift/settlement", "mortgage", "mortgage",
            "release", "release of mortgage", "other", "conveyance");
    static final int EC_MAX_AGE_DAYS = 30;
    private static final Set<String> REQUISITIONS = Set.of("MISSING_DOCUMENT", "EC_MISSING", "DOCUMENT_UNREADABLE", "EC_NOT_CURRENT", "EC_COVERAGE_GAP",
            "TITLE_UNDER_30_YEARS", "EC_UNDER_30_YEARS");
    /** Documents still to be obtained, not defects: they hold the status at CONDITIONAL but add nothing to the risk score. */
    private static final Set<String> UNSCORED = Set.of("TITLE_UNDER_30_YEARS", "EC_UNDER_30_YEARS");
    static final int TITLE_YEARS = 30;
    private static final Pattern DOC_NO = Pattern.compile("(?<!\\d)(\\d{1,6})\\s*/\\s*((?:19|20)\\d{2})(?!\\d)");
    private static final Map<String, Pattern> PROPERTY_PARTS = new LinkedHashMap<>();
    static {
        // "No." is optional after the full word: models write both "Survey No. 123/4A" and "Survey 123/4A"
        PROPERTY_PARTS.put("Survey No.", Pattern.compile("(?i)\\b(?:(?:sy|survey)\\.?(?:\\s*no\\.?)?|s\\.?\\s*no\\.?)\\s*[:.]?\\s*(\\d+[0-9A-Z/-]*)"));
        PROPERTY_PARTS.put("Plot No.", Pattern.compile("(?i)\\bplot(?:\\s*no\\.?)?\\s*[:.]?\\s*(\\d+[0-9A-Z/-]*)"));
        PROPERTY_PARTS.put("Door No.", Pattern.compile("(?i)\\b(?:door(?:\\s*no\\.?)?|h\\.?\\s*no\\.?)\\s*[:.]?\\s*(\\d+[0-9A-Z/-]*)"));
    }
    private static final Set<String> HONORIFICS = Set.of("SRI", "SHRI", "SMT", "SMTI", "KUM", "KUMARI", "MR", "MRS", "MS", "DR", "LATE", "MESSRS");
    private static final Pattern RELATION = Pattern.compile("(?i)\\s*,?\\s*\\b(?:[SDWC]\\s*/\\s*O|SON OF|WIFE OF|DAUGHTER OF|AGED)\\b.*$");
    private static final String[][] PHONETIC = {{"KSH", "X"}, {"SH", "S"}, {"TH", "T"}, {"DH", "D"}, {"BH", "B"}, {"PH", "F"},
            {"KH", "K"}, {"GH", "G"}, {"CH", "C"}, {"W", "V"}, {"Z", "J"}, {"EE", "I"}, {"OO", "U"}, {"AA", "A"}};

    enum Match { EXACT, VARIANT, NONE }

    private final Clock clock;

    public ChainValidator() {
        this(Clock.system(ZoneId.of("Asia/Kolkata")));
    }

    /** Tests pass a fixed clock: EC currency is judged against "today". */
    public ChainValidator(Clock clock) {
        this.clock = clock;
    }

    public Result validate(List<Doc> docs) {
        return validate(docs, LocalDate.now(clock));
    }

    /** asOf = the day the EC must be current on (today in production, fixed in tests). */
    public Result validate(List<Doc> docs, LocalDate asOf) {
        List<Doc> ordered = new ArrayList<>(docs);
        ordered.sort(Comparator.comparing((Doc d) -> parseDate(d.facts().date()), Comparator.nullsLast(Comparator.naturalOrder())));
        List<Flag> flags = new ArrayList<>();
        List<Doc> readable = new ArrayList<>();
        boolean anyUnreadable = false;

        for (Doc d : ordered) {
            if (d.facts().unreadable()) {
                anyUnreadable = true;
                flags.add(new Flag("DOCUMENT_UNREADABLE", WARNING, "Nothing usable could be read from " + d.fileName()
                        + "; upload a clearer scan or a certified copy.", List.of(d.fileName())));
                continue;
            }
            readable.add(d);
            if (parseDate(d.facts().date()) == null)
                flags.add(new Flag("UNDATED", WARNING, "Date could not be read for " + label(d) + "; it is placed last in the chain.", List.of(label(d))));
            for (String e : d.facts().encumbrances())
                flags.add(new Flag("ENCUMBRANCE", WARNING, "Encumbrance recorded in " + label(d) + ": " + e, List.of(label(d))));
            Set<String> encumbered = new HashSet<>();
            d.facts().encumbrances().forEach(e -> encumbered.addAll(docNumbers(e)));
            for (String r : d.facts().missingOrRedFlags())
                if (docNumbers(r).stream().noneMatch(encumbered::contains)) // models repeat "no release of 801/2021" here; count it once
                    flags.add(new Flag("DOCUMENT_RED_FLAG", WARNING, label(d) + ": " + r, List.of(label(d))));
        }

        Registry reg = new Registry(readable);
        List<Doc> chain = readable.stream().filter(d -> isConveyance(d) && !reg.isMortgageInstrument(d)).toList();
        Graph graph = checkContinuity(chain, reg, flags);
        checkPropertyIds(readable, reg, flags);
        checkExtents(readable, reg, flags);
        checkDuplicates(readable, flags);
        checkEncumbranceCertificates(readable, chain, reg, asOf, flags);
        checkMortgages(reg, flags);
        checkMissingReferences(readable, reg, anyUnreadable, flags);
        ThirtyYears thirty = readable.isEmpty() ? null : checkThirtyYears(chain, reg, asOf, flags);

        int score = Math.min(100, flags.stream().filter(f -> !UNSCORED.contains(f.code())).mapToInt(f -> WEIGHT.getOrDefault(f.severity(), 0)).sum());
        return new Result(ordered, flags, graph, score, status(score, flags), thirty);
    }

    /** Title through uploaded deeds, and an EC, for at least 30 years up to asOf. */
    private ThirtyYears checkThirtyYears(List<Doc> chain, Registry reg, LocalDate asOf, List<Flag> flags) {
        LocalDate required = asOf.minusYears(TITLE_YEARS);
        Doc oldest = chain.stream().filter(d -> parseDate(d.facts().date()) != null)
                .min(Comparator.comparing((Doc d) -> parseDate(d.facts().date()))).orElse(null);
        LocalDate from = oldest == null ? null : parseDate(oldest.facts().date());
        boolean titleOk = from != null && !from.isAfter(required);
        boolean unbroken = flags.stream().noneMatch(f -> "CHAIN_BREAK".equals(f.code()) || "DOUBLE_SALE".equals(f.code()));
        String next;
        if (oldest == null) {
            next = "the title deed of the present owner, and every earlier deed back to " + required.getYear();
            flags.add(new Flag("TITLE_UNDER_30_YEARS", WARNING, "No dated title deed was uploaded, so title cannot be traced. Upload the "
                    + "present owner's title deed and the link documents back to at least " + required + " (" + TITLE_YEARS + " years).", List.of()));
        } else if (!titleOk) {
            String sellers = oldest.facts().executants().isEmpty() ? "the vendor" : String.join(", ", oldest.facts().executants());
            next = "the deed by which " + sellers + " acquired the property (before " + label(oldest) + "), and earlier deeds back to " + required.getYear();
            flags.add(new Flag("TITLE_UNDER_30_YEARS", WARNING, "Title is traced only from " + label(oldest) + " dated " + from + " ("
                    + Period.between(from, asOf).getYears() + " years). " + TITLE_YEARS + " years are required, back to " + required
                    + ": upload " + next + ".", List.of(label(oldest))));
        } else next = unbroken ? null : "the deed that closes the break in the chain (see the chain of title)";

        LocalDate ecFrom = null, ecTo = null;
        for (Doc ec : reg.ecs) {
            LocalDate f = parseDate(ec.facts().ecPeriodFrom()), t = parseDate(ec.facts().ecPeriodTo());
            if (f != null && (ecFrom == null || f.isBefore(ecFrom))) ecFrom = f;
            if (t != null && (ecTo == null || t.isAfter(ecTo))) ecTo = t;
        }
        boolean ecOk = ecFrom != null && !ecFrom.isAfter(required) && ecTo != null && !ecTo.isBefore(asOf.minusDays(EC_MAX_AGE_DAYS));
        if (ecFrom != null && ecFrom.isAfter(required))
            flags.add(new Flag("EC_UNDER_30_YEARS", WARNING, "The EC search starts only on " + ecFrom + ". Obtain an EC from " + required
                    + " or earlier up to date (" + TITLE_YEARS + " years).", reg.ecs.stream().map(ChainValidator::label).toList()));
        if (next == null && !ecOk) next = "an Encumbrance Certificate from " + required + " to date";
        return new ThirtyYears(required.toString(), from == null ? null : from.toString(), oldest == null ? null : label(oldest),
                from == null ? 0 : Period.between(from, asOf).getYears(), titleOk, unbroken,
                ecFrom == null ? null : ecFrom.toString(), ecTo == null ? null : ecTo.toString(), ecOk, titleOk && unbroken && ecOk, next);
    }

    static String status(int score, List<Flag> flags) {
        boolean critical = flags.stream().anyMatch(f -> CRITICAL.equals(f.severity()));
        boolean requisition = flags.stream().anyMatch(f -> REQUISITIONS.contains(f.code())); // something must still be obtained
        if (score >= 60) return "DEFECTIVE";
        return critical || requisition || score >= 20 ? "CONDITIONAL" : "CLEAR";
    }

    static boolean isConveyance(Doc d) {
        if (d.tag() != null) switch (d.tag()) {
            case "SALE_DEED", "LINK_DEED" -> { return true; }
            case "EC", "PATTA", "ID" -> { return false; }
            default -> { }
        }
        String type = Objects.toString(d.facts().docType(), "");
        return CONVEYANCE.matcher(type).find() && !NOT_CONVEYANCE.matcher(type).find();
    }

    static boolean isEc(Doc d) {
        return "EC".equals(d.tag()) || EC_TYPE.matcher(Objects.toString(d.facts().docType(), "")).find();
    }

    /** sale | gift | mortgage | release (of a mortgage) | other (another conveyance) | null. Plain "release" is resolved by {@link Registry}. */
    static String kindOf(String text) {
        String t = Objects.toString(text, "");
        if (RELEASE_OF_MORTGAGE.matcher(t).find()) return "release";
        if (MORTGAGE.matcher(t).find()) return "mortgage";
        if (GIFT.matcher(t).find()) return "gift";
        if (SALE.matcher(t).find()) return "sale";
        return CONVEYANCE.matcher(t).find() ? "other" : null;
    }

    static boolean isTransfer(String kind) {
        return "sale".equals(kind) || "gift".equals(kind) || "other".equals(kind);
    }

    /** One registered event, from an uploaded deed or from an EC row. */
    record Instrument(String no, LocalDate date, String kind, List<String> from, List<String> to, List<String> refs, String source, String extent) {}

    /** Every instrument known from deeds and EC rows, with mortgage/release resolved across both. */
    static final class Registry {
        final List<Doc> ecs = new ArrayList<>();
        final Map<Doc, Instrument> deeds = new LinkedHashMap<>();
        final Map<String, List<Instrument>> ecRows = new LinkedHashMap<>(); // doc no -> rows (several ECs may list it)
        final Set<String> mortgageNos = new HashSet<>();

        Registry(List<Doc> docs) {
            for (Doc d : docs) {
                DocFacts f = d.facts();
                if (isEc(d)) {
                    ecs.add(d);
                    for (DocFacts.EcRow r : f.ecTransactions()) {
                        String no = first(docNumbers(r.docNo()));
                        if (no == null) continue;
                        ecRows.computeIfAbsent(no, k -> new ArrayList<>()).add(new Instrument(no, parseDate(r.date()), kindOf(r.nature()),
                                parties(r.executant()), parties(r.claimant()), docNumbers(r.relatedDocNo()), label(d), r.extent()));
                    }
                } else {
                    deeds.put(d, new Instrument(first(docNumbers(f.docNo())), parseDate(f.date()), kindOf(f.docType()),
                            f.executants(), f.claimants(), refs(f), label(d), f.extent()));
                }
            }
            all().filter(i -> "mortgage".equals(i.kind()) && i.no() != null).forEach(i -> mortgageNos.add(i.no()));
        }

        Stream<Instrument> all() {
            return Stream.concat(deeds.values().stream(), ecRows.values().stream().flatMap(List::stream));
        }

        /** A plain "Release" that points at a known mortgage is a discharge, not a relinquishment of title. */
        String kind(Instrument i) {
            if ("other".equals(i.kind()) && (i.refs().stream().anyMatch(mortgageNos::contains) || byLender(i))) return "release";
            return i.kind();
        }

        /** EC rows often print just "Release": executed by a mortgagee in favour of its mortgagor, it is a discharge. */
        private boolean byLender(Instrument i) {
            return !i.from().isEmpty() && all().anyMatch(m -> "mortgage".equals(m.kind()) && sameParties(m.to(), i.from()) && sameParties(m.from(), i.to()));
        }

        boolean isMortgageInstrument(Doc d) {
            Instrument i = deeds.get(d);
            return i != null && ("mortgage".equals(kind(i)) || "release".equals(kind(i)));
        }

        Set<String> deedNos() {
            Set<String> out = new HashSet<>();
            deeds.values().forEach(i -> { if (i.no() != null) out.add(i.no()); });
            return out;
        }

        private static List<String> refs(DocFacts f) {
            List<String> out = new ArrayList<>();
            f.referencedPriorDocs().forEach(r -> out.addAll(docNumbers(r)));
            return out;
        }
    }

    static List<String> parties(String s) {
        List<String> out = new ArrayList<>();
        for (String p : Objects.toString(s, "").split("\\s*(?:,|&|;|\\band\\b)\\s*"))
            if (!nameTokens(p).isEmpty()) out.add(p.strip());
        return out;
    }

    static boolean sameParties(List<String> a, List<String> b) {
        return a.stream().anyMatch(x -> b.stream().anyMatch(y -> matchNames(x, y) != Match.NONE));
    }

    private static String first(List<String> l) {
        return l.isEmpty() ? null : l.get(0);
    }

    /**
     * Claimants of deed N must be the executants of deed N+1. Builds the owner graph as it goes.
     * A gap is bridged by EC rows (the registry shows the missing deeds; MISSING_DOCUMENT asks for copies);
     * an owner who conveys again after already conveying away is a DOUBLE_SALE.
     */
    private Graph checkContinuity(List<Doc> chain, Registry reg, List<Flag> flags) {
        List<Node> nodes = new ArrayList<>();
        List<Edge> edges = new ArrayList<>();
        Node holders = null;
        Doc prev = null;
        for (int i = 0; i < chain.size(); i++) {
            Doc d = chain.get(i);
            DocFacts f = d.facts();
            Node from = holders;
            String note = null, kind = "transfer";
            if (prev != null) {
                List<String> refs = List.of(label(prev), label(d));
                LocalDate pd = parseDate(prev.facts().date()), dd = parseDate(f.date());
                if (pd != null && pd.equals(dd))
                    flags.add(new Flag("CHAIN_ORDER_UNCERTAIN", WARNING, label(prev) + " and " + label(d)
                            + " are registered on the same date; confirm which came first.", refs));
                Match worst = Match.EXACT;
                List<String> strangers = new ArrayList<>();
                for (String ex : f.executants()) {
                    Match best = prev.facts().claimants().stream().map(c -> matchNames(c, ex)).min(Comparator.naturalOrder()).orElse(Match.NONE);
                    if (best == Match.NONE) strangers.add(ex);
                    else if (best == Match.VARIANT) worst = Match.VARIANT;
                }
                if (f.executants().isEmpty() || strangers.size() == f.executants().size()) {
                    int earlier = earlierSeller(chain, i, f.executants());
                    List<Instrument> bridge = f.executants().isEmpty() ? null : bridge(reg, prev.facts().claimants(), f.executants(), pd, dd);
                    if (earlier >= 0) {
                        Doc first = chain.get(earlier);
                        flags.add(new Flag("DOUBLE_SALE", CRITICAL, f.executants() + " conveyed the property again in " + label(d)
                                + " after already conveying it in " + label(first) + " to " + first.facts().claimants()
                                + ". Competing transfers: only one buyer can hold title.", List.of(label(first), label(d))));
                        // drawn as a red link after the first buyer: the chart is a line, and the last node must not read as a clean owner
                        kind = "competing";
                        note = "competing transfer by " + String.join(", ", f.executants());
                    } else if (bridge != null) {
                        for (Instrument r : bridge) {
                            Node next = new Node("n" + nodes.size(), String.join(", ", r.to()), r.date() == null ? null : r.date().toString());
                            nodes.add(next);
                            edges.add(new Edge(from.id(), next.id(), r.no(), r.date() == null ? null : r.date().toString(), r.kind(),
                                    "registry", "per " + r.source() + "; deed not uploaded"));
                            from = next;
                        }
                    } else {
                        flags.add(new Flag("CHAIN_BREAK", CRITICAL, "Break in title: executant(s) of " + label(d) + " " + f.executants()
                                + " are not the claimant(s) of " + label(prev) + " " + prev.facts().claimants() + ".", refs));
                        from = null;
                    }
                } else {
                    if (!strangers.isEmpty())
                        flags.add(new Flag("EXTRA_EXECUTANT", WARNING, strangers + " executed " + label(d)
                                + " but did not acquire title in " + label(prev) + "; confirm their capacity.", refs));
                    if (worst == Match.VARIANT) {
                        note = "name spelt differently";
                        flags.add(new Flag("NAME_VARIANCE", WARNING, "Name spelt differently between " + label(prev) + " " + prev.facts().claimants()
                                + " and " + label(d) + " " + f.executants() + "; an identity affidavit is advisable.", refs));
                    }
                }
            }
            if (from == null) {
                from = new Node("n" + nodes.size(), String.join(", ", f.executants().isEmpty() ? List.of("Unknown") : f.executants()), null);
                nodes.add(from);
                if (holders != null)
                    edges.add(new Edge(holders.id(), from.id(), null, null, null, "break", "no deed connects these owners"));
            }
            holders = new Node("n" + nodes.size(), String.join(", ", f.claimants().isEmpty() ? List.of("Unknown") : f.claimants()), f.date());
            nodes.add(holders);
            edges.add(new Edge(from.id(), holders.id(), f.docNo(), f.date(), f.docType(), kind, note));
            prev = d;
        }
        return new Graph(nodes, edges);
    }

    /** Index of an earlier deed in the chain executed by the same people, i.e. they had already conveyed the property away. */
    private static int earlierSeller(List<Doc> chain, int i, List<String> executants) {
        if (executants.isEmpty()) return -1;
        for (int j = 0; j < i; j++)
            if (sameParties(chain.get(j).facts().executants(), executants)
                    && chain.subList(j + 1, i).stream().noneMatch(k -> sameParties(k.facts().claimants(), executants))) // not re-acquired
                return j;
        return -1;
    }

    /** EC transfers dated between two deeds that carry title from holders to the next executants, or null. */
    private static List<Instrument> bridge(Registry reg, List<String> holders, List<String> executants, LocalDate after, LocalDate before) {
        if (after == null || before == null) return null;
        List<Instrument> rows = reg.ecRows.values().stream().map(l -> l.get(0))
                .filter(r -> isTransfer(reg.kind(r)) && r.date() != null && r.date().isAfter(after) && r.date().isBefore(before))
                .sorted(Comparator.comparing(Instrument::date)).toList();
        List<Instrument> path = new ArrayList<>();
        List<String> current = holders;
        for (Instrument r : rows)
            if (sameParties(current, r.from())) {
                path.add(r);
                current = r.to();
            }
        return !path.isEmpty() && sameParties(current, executants) ? path : null;
    }

    private void checkPropertyIds(List<Doc> docs, Registry reg, List<Flag> flags) {
        for (var part : PROPERTY_PARTS.entrySet()) {
            Map<String, List<String>> seen = new LinkedHashMap<>(); // normalised value -> docs
            for (Doc d : docs) {
                Matcher m = part.getValue().matcher(Objects.toString(d.facts().propertyId(), ""));
                if (m.find()) seen.computeIfAbsent(m.group(1).toUpperCase().replaceAll("[-/]+$", ""), k -> new ArrayList<>()).add(label(d));
            }
            if (seen.size() > 1) {
                StringBuilder sb = new StringBuilder(part.getKey() + " differs across documents: ");
                seen.forEach((v, ds) -> sb.append(v).append(" in ").append(ds).append("; "));
                flags.add(new Flag("PROPERTY_ID_MISMATCH", CRITICAL, sb.toString().replaceAll("; $", ".") + " A rectification deed may be required.",
                        seen.values().stream().flatMap(List::stream).distinct().toList()));
            }
        }
        for (Doc d : docs)
            if (d.facts().propertyId() == null && isConveyance(d) && !reg.isMortgageInstrument(d))
                flags.add(new Flag("PROPERTY_ID_MISSING", WARNING, "No survey/plot/door number found in " + label(d) + ".", List.of(label(d))));
    }

    /** The same extent must appear in every deed, mortgage and EC row (compared in square yards, 1% tolerance). */
    private void checkExtents(List<Doc> docs, Registry reg, List<Flag> flags) {
        Map<String, List<String>> seen = new LinkedHashMap<>(); // printed value -> where
        List<Double> yards = new ArrayList<>();
        java.util.function.BiConsumer<String, String> add = (extent, where) -> {
            Double y = squareYards(extent);
            if (y == null) return;
            yards.add(y);
            seen.computeIfAbsent(String.format(Locale.ROOT, "%.2f", y).replaceAll("\\.?0+$", "") + " sq. yd", k -> new ArrayList<>()).add(where);
        };
        for (Doc d : docs) {
            if ("PATTA".equals(d.tag()) || "ID".equals(d.tag())) continue; // a patta records the whole holding
            if (isEc(d)) {
                for (DocFacts.EcRow r : d.facts().ecTransactions()) add.accept(r.extent(), label(d) + " row " + r.docNo());
                if (d.facts().ecTransactions().isEmpty()) add.accept(d.facts().extent(), label(d));
            } else if (isConveyance(d) || reg.isMortgageInstrument(d)) add.accept(d.facts().extent(), label(d));
        }
        if (yards.isEmpty() || Collections.max(yards) <= Collections.min(yards) * 1.01) return;
        StringBuilder sb = new StringBuilder("Extent differs across documents: ");
        seen.forEach((v, where) -> sb.append(v).append(" in ").append(where).append("; "));
        flags.add(new Flag("EXTENT_MISMATCH", CRITICAL, sb.toString().replaceAll("; $", ".")
                + " Confirm the schedule against the survey sketch; a rectification deed may be required.",
                seen.values().stream().flatMap(List::stream).map(w -> w.replaceAll(" row .*", "")).distinct().toList()));
    }

    static Double squareYards(String extent) {
        Matcher m = EXTENT.matcher(Objects.toString(extent, "").replace(",", ""));
        if (!m.find()) return null;
        double v = Double.parseDouble(m.group(1));
        String u = m.group(2).toLowerCase(Locale.ROOT);
        double perUnit = u.matches("(?s).*(ft|feet|foot|sft|అడుగ).*") ? 1 / 9.0
                : u.matches("(?s).*(mtr|met|sq\\.?\\s*m\\b|sqm|చ\\.?\\s*మీ).*") ? 1.19599
                : u.matches("(?s).*(acre|ఎకర).*") ? 4840 : u.matches("(?s).*(cent|సెంట).*") ? 48.4
                : u.matches("(?s).*(gunt|గుంట).*") ? 121 : 1;
        return v > 0 ? v * perUnit : null;
    }

    private void checkDuplicates(List<Doc> docs, List<Flag> flags) {
        Map<String, List<String>> byNo = new LinkedHashMap<>();
        for (Doc d : docs)
            if (!isEc(d)) for (String no : docNumbers(d.facts().docNo())) byNo.computeIfAbsent(no, k -> new ArrayList<>()).add(d.fileName());
        byNo.forEach((no, files) -> {
            if (files.size() > 1)
                flags.add(new Flag("DUPLICATE_INSTRUMENT", WARNING, "Doc No. " + no + " appears in more than one uploaded file " + files
                        + "; compare them with the certified copy.", List.copyOf(files)));
        });
    }

    /** Every deed must appear in an EC covering its date, with the same date, nature and parties; the EC must be current. */
    private void checkEncumbranceCertificates(List<Doc> docs, List<Doc> chain, Registry reg, LocalDate asOf, List<Flag> flags) {
        if (reg.ecs.isEmpty()) {
            if (!chain.isEmpty())
                flags.add(new Flag("EC_MISSING", WARNING, "No Encumbrance Certificate uploaded: the deeds cannot be checked against the "
                        + "registry and mortgages or attachments cannot be ruled out. Obtain an EC for at least 30 years up to date.", List.of()));
            return;
        }
        record Period(Doc ec, LocalDate from, LocalDate to, Set<String> rows) {}
        List<Period> periods = new ArrayList<>();
        LocalDate latestEnd = null;
        for (Doc ec : reg.ecs) {
            LocalDate from = parseDate(ec.facts().ecPeriodFrom()), to = parseDate(ec.facts().ecPeriodTo());
            Set<String> rows = new HashSet<>();
            ec.facts().ecTransactions().forEach(r -> rows.addAll(docNumbers(r.docNo())));
            if (from == null || to == null || from.isAfter(to)) {
                if (!ec.facts().ecTransactions().isEmpty())
                    flags.add(new Flag("EC_PERIOD_UNREADABLE", WARNING, "Search period of " + label(ec)
                            + " could not be read; check that it covers every deed.", List.of(label(ec))));
                continue;
            }
            if (rows.isEmpty())
                flags.add(new Flag("EC_ROWS_UNREADABLE", WARNING, "No transactions could be read from " + label(ec)
                        + "; check the certificate's entries against the deeds by hand.", List.of(label(ec))));
            periods.add(new Period(ec, from, to, rows));
            if (latestEnd == null || to.isAfter(latestEnd)) latestEnd = to;
        }
        if (periods.isEmpty()) return;
        if (latestEnd.isBefore(asOf.minusDays(EC_MAX_AGE_DAYS)))
            flags.add(new Flag("EC_NOT_CURRENT", WARNING, "The latest EC search ends on " + latestEnd + "; obtain an EC up to the current date "
                    + "to rule out transactions registered since.", reg.ecs.stream().map(ChainValidator::label).toList()));

        for (var e : reg.deeds.entrySet()) {
            Doc d = e.getKey();
            Instrument deed = e.getValue();
            if (deed.no() == null || deed.date() == null || !(isConveyance(d) || reg.isMortgageInstrument(d))) continue;
            List<Period> covering = periods.stream().filter(p -> !deed.date().isBefore(p.from()) && !deed.date().isAfter(p.to())).toList();
            if (covering.isEmpty()) {
                flags.add(new Flag("EC_COVERAGE_GAP", WARNING, label(d) + " (" + deed.date() + ") falls outside every uploaded EC's search period; "
                        + "obtain an EC covering that date.", List.of(label(d))));
                continue;
            }
            List<Period> withRows = covering.stream().filter(p -> !p.rows().isEmpty()).toList();
            if (!withRows.isEmpty() && withRows.stream().noneMatch(p -> p.rows().contains(deed.no())))
                flags.add(new Flag("DEED_NOT_IN_EC", CRITICAL, label(d) + " is dated " + deed.date() + ", inside the EC search period, but the EC "
                        + "does not list it. Verify registration with a certified copy from the Sub-Registrar.",
                        List.of(label(d), label(withRows.get(0).ec()))));
            List<Instrument> rows = reg.ecRows.getOrDefault(deed.no(), List.of());
            if (!rows.isEmpty()) checkAgainstEc(d, deed, rows.get(0), reg, flags);
        }
    }

    private void checkAgainstEc(Doc d, Instrument deed, Instrument row, Registry reg, List<Flag> flags) {
        List<String> diff = new ArrayList<>();
        if (deed.date() != null && row.date() != null && !deed.date().equals(row.date()))
            diff.add("date " + deed.date() + " vs " + row.date() + " in the EC");
        String dk = reg.kind(deed), rk = reg.kind(row);
        if (dk != null && rk != null && !dk.equals(rk) && !"other".equals(dk) && !"other".equals(rk))
            diff.add("nature " + dk + " vs " + rk + " in the EC");
        if (!deed.from().isEmpty() && !row.from().isEmpty() && !sameParties(deed.from(), row.from()))
            diff.add("executant " + deed.from() + " vs " + row.from() + " in the EC");
        if (!deed.to().isEmpty() && !row.to().isEmpty() && !sameParties(deed.to(), row.to()))
            diff.add("claimant " + deed.to() + " vs " + row.to() + " in the EC");
        if (!diff.isEmpty())
            flags.add(new Flag("EC_DEED_CONFLICT", CRITICAL, label(d) + " does not match its registry entry in " + row.source() + ": "
                    + String.join("; ", diff) + ". The copy supplied may not be the registered instrument.", List.of(label(d), row.source())));
    }

    /** A mortgage (deed or EC row) needs a later release by the mortgagee; one without it is outstanding. */
    private void checkMortgages(Registry reg, List<Flag> flags) {
        Map<String, Instrument> mortgages = new LinkedHashMap<>();
        reg.all().filter(i -> "mortgage".equals(reg.kind(i)) && i.no() != null).forEach(i -> mortgages.putIfAbsent(i.no(), i));
        List<Instrument> releases = reg.all().filter(i -> "release".equals(reg.kind(i))).toList();
        for (Instrument m : mortgages.values()) {
            boolean released = releases.stream().anyMatch(r -> r.refs().contains(m.no())
                    || (r.refs().isEmpty() && sameParties(r.from(), m.to()) && sameParties(r.to(), m.from())
                        && (m.date() == null || r.date() == null || r.date().isAfter(m.date()))));
            if (released) continue;
            flags.removeIf(f -> ("ENCUMBRANCE".equals(f.code()) || "DOCUMENT_RED_FLAG".equals(f.code())) && docNumbers(f.message()).contains(m.no()));
            flags.add(new Flag("MORTGAGE_OUTSTANDING", CRITICAL, "Mortgage Doc No. " + m.no() + (m.date() == null ? "" : " dated " + m.date())
                    + " by " + m.from() + " in favour of " + m.to() + " has no recorded release or discharge. Obtain the release deed "
                    + "and the lender's no-dues letter, or have the loan closed from the sale price.", List.of(m.source())));
        }
    }

    private void checkMissingReferences(List<Doc> docs, Registry reg, boolean anyUnreadable, List<Flag> flags) {
        Set<String> uploaded = reg.deedNos();
        Map<String, Set<String>> missing = new TreeMap<>();
        for (Doc d : docs)
            for (String ref : d.facts().referencedPriorDocs())
                for (String no : docNumbers(ref))
                    if (!uploaded.contains(no)) missing.computeIfAbsent(no, k -> new LinkedHashSet<>()).add(label(d));
        reg.ecRows.forEach((no, rows) -> {
            if (!uploaded.contains(no)) missing.computeIfAbsent(no, k -> new LinkedHashSet<>()).add(rows.get(0).source());
        });
        String notUploaded = anyUnreadable ? " but was not uploaded or could not be read." : " but was not uploaded.";
        missing.forEach((no, by) -> {
            List<Instrument> rows = reg.ecRows.getOrDefault(no, List.of());
            String what = rows.isEmpty() || reg.kind(rows.get(0)) == null ? "" : " (" + KIND_LABEL.get(reg.kind(rows.get(0))) + " per the EC)";
            flags.add(new Flag("MISSING_DOCUMENT", WARNING, "Doc No. " + no + what + " is referred to in " + by + notUploaded, List.copyOf(by)));
        });
    }

    static List<String> docNumbers(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = DOC_NO.matcher(Objects.toString(s, ""));
        while (m.find()) out.add(Integer.parseInt(m.group(1)) + "/" + m.group(2));
        return out;
    }

    static LocalDate parseDate(String s) {
        if (s == null) return null;
        for (String fmt : List.of("yyyy-MM-dd", "dd-MM-yyyy", "dd/MM/yyyy", "dd.MM.yyyy", "d-M-yyyy", "d/M/yyyy")) {
            try { return LocalDate.parse(s.strip(), DateTimeFormatter.ofPattern(fmt)); } catch (Exception ignored) { }
        }
        return null;
    }

    static String label(Doc d) {
        String no = d.facts().docNo();
        return no != null ? "Doc " + no : d.fileName();
    }

    // ---- names ----

    static List<String> nameTokens(String name) {
        String n = RELATION.matcher(Objects.toString(name, "")).replaceAll("").toUpperCase().replaceAll("\\bM/S\\b", " ");
        List<String> out = new ArrayList<>();
        for (String t : n.split("[^A-Z]+"))
            if (!t.isEmpty() && !HONORIFICS.contains(t)) out.add(t);
        return out;
    }

    static String phonetic(String t) {
        for (String[] r : PHONETIC) t = t.replace(r[0], r[1]);
        return t.replaceAll("(.)\\1+", "$1");
    }

    static Match matchTokens(String a, String b) {
        if (a.equals(b)) return Match.EXACT;
        if ((a.length() == 1 && b.startsWith(a)) || (b.length() == 1 && a.startsWith(b))) return Match.EXACT; // initial
        if (a.length() == 1 || b.length() == 1) return Match.NONE;
        String pa = phonetic(a), pb = phonetic(b);
        return pa.equals(pb) || (Math.min(pa.length(), pb.length()) >= 5 && levenshtein(pa, pb) <= 1) ? Match.VARIANT : Match.NONE;
    }

    /** Every token of the shorter name must match a distinct token of the longer, and at least one must be a full word. */
    static Match matchNames(String x, String y) {
        List<String> a = nameTokens(x), b = nameTokens(y);
        if (a.isEmpty() || b.isEmpty()) return Match.NONE;
        if (a.size() > b.size()) { var t = a; a = b; b = t; }
        List<String> pool = new ArrayList<>(b);
        Match worst = Match.EXACT;
        boolean fullWord = false;
        for (String t : a) {
            String chosen = null;
            Match chosenMatch = Match.NONE;
            for (String c : pool) {
                Match m = matchTokens(t, c);
                if (m.compareTo(chosenMatch) < 0) { chosen = c; chosenMatch = m; }
                if (m == Match.EXACT) break;
            }
            if (chosen == null) return Match.NONE;
            pool.remove(chosen);
            if (chosenMatch == Match.VARIANT) worst = Match.VARIANT;
            if (t.length() > 1 && chosen.length() > 1) fullWord = true;
        }
        return fullWord ? worst : Match.NONE;
    }

    static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++)
                cur[j] = Math.min(Math.min(cur[j - 1], prev[j]) + 1, prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }
}
