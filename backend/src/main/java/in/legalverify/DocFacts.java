package in.legalverify;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * One document's Map-phase output. Built leniently because LLMs drift from the schema.
 * The ec_* fields are filled only for an Encumbrance Certificate: its search period and one row per registered transaction.
 */
public record DocFacts(String docType, String docNo, String date, List<String> executants, List<String> claimants,
                       String propertyId, String extent, String considerationAmt, List<String> encumbrances,
                       List<String> missingOrRedFlags, List<String> referencedPriorDocs,
                       String ecPeriodFrom, String ecPeriodTo, List<EcRow> ecTransactions) {

    /** One registered transaction listed in an EC. relatedDocNo = the deed it releases / follows, if the EC says so. */
    public record EcRow(String docNo, String date, String nature, String executant, String claimant, String extent, String relatedDocNo) {}

    private static final Set<String> EMPTY = Set.of("", "none", "nil", "null", "n/a", "na", "-", "not applicable");

    /** A non-EC document (or an EC read without rows). */
    public DocFacts(String docType, String docNo, String date, List<String> executants, List<String> claimants,
                    String propertyId, String extent, String considerationAmt, List<String> encumbrances,
                    List<String> missingOrRedFlags, List<String> referencedPriorDocs) {
        this(docType, docNo, date, executants, claimants, propertyId, extent, considerationAmt, encumbrances,
                missingOrRedFlags, referencedPriorDocs, null, null, List.of());
    }

    public static DocFacts from(JsonNode n) {
        List<EcRow> rows = new ArrayList<>();
        JsonNode t = n.get("ec_transactions");
        if (t != null && t.isArray())
            t.forEach(r -> {
                if (!r.isObject()) return;
                EcRow row = new EcRow(text(r, "doc_no"), text(r, "date"), text(r, "nature"), text(r, "executant"),
                        text(r, "claimant"), text(r, "extent"), text(r, "related_doc_no"));
                if (row.docNo() != null || row.nature() != null) rows.add(row);
            });
        JsonNode period = n.path("ec_period"); // models sometimes nest it as {"from","to"}
        return new DocFacts(text(n, "doc_type"), text(n, "doc_no"), text(n, "date"), list(n, "executants"),
                list(n, "claimants"), text(n, "property_id"), text(n, "extent"), text(n, "consideration_amt"),
                list(n, "encumbrances"), list(n, "missing_or_red_flags"), list(n, "referenced_prior_docs"),
                first(text(n, "ec_period_from"), text(period, "from")), first(text(n, "ec_period_to"), text(period, "to")), rows);
    }

    /** Nothing usable was read: no number, date or parties. */
    public boolean unreadable() {
        return docNo == null && date == null && executants.isEmpty() && claimants.isEmpty() && propertyId == null;
    }

    private static String first(String a, String b) {
        return a != null ? a : b;
    }

    private static String asString(JsonNode v) {
        if (v == null || v.isNull() || v.isMissingNode()) return null;
        String s = (v.isValueNode() ? v.asText() : v.toString()).strip();
        return EMPTY.contains(s.toLowerCase()) ? null : s;
    }

    private static String text(JsonNode n, String field) {
        return n == null ? null : asString(n.get(field));
    }

    private static List<String> list(JsonNode n, String field) {
        JsonNode v = n.get(field);
        List<String> out = new ArrayList<>();
        if (v != null && v.isArray()) v.forEach(e -> { String s = asString(e); if (s != null) out.add(s); });
        else { String s = asString(v); if (s != null) out.add(s); }
        return out;
    }
}
