package in.legalverify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * The documents a title opinion needs for land in Andhra Pradesh / Telangana, as a checklist per case.
 * An item is ticked automatically when an uploaded file matches it (by its tag or the document type read from it);
 * the case owner can mark any item received or not applicable. Items the analysis raised for this case are added after payment.
 */
final class PendingDocuments {
    static final String CRITICAL = "Critical", IMPORTANT = "Important", IF_APPLICABLE = "If applicable", NORMAL = "Normal";
    static final Set<String> STATUSES = Set.of("pending", "received", "not_applicable");

    /** when: null = every case; "mortgage" = a mortgage or bank charge was found; "apartment" = flats or a building were found. */
    record Item(String key, String group, String title, String why, String where, String priority, Set<String> tags, Pattern docType, String when) {}

    private static Pattern p(String regex) {
        return regex == null ? null : Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
    }

    private static Item item(String key, String group, String title, String why, String where, String priority, Set<String> tags, String docType) {
        return item(key, group, title, why, where, priority, tags, docType, null);
    }

    private static Item item(String key, String group, String title, String why, String where, String priority, Set<String> tags, String docType, String when) {
        return new Item(key, group, title, why, where, priority, tags, p(docType), when);
    }

    static final String TITLE = "Title deed", LINK = "Link documents (30 years)", SEARCH = "Encumbrance and court searches",
            REVENUE = "Revenue records", APPROVALS = "Layout, conversion and building approvals", BANK = "Bank mortgage",
            FLATS = "Flats, taxes and dues", SELLER = "Seller, possession and site", RAISED = "Raised for this property";

    static final List<Item> CATALOGUE = List.of(
            item("title-deed", TITLE, "Certified copy of the full current title deed, all pages", "Shows the seller, buyer, how the seller got title, price and covenants",
                    "Sub-Registrar Office (certified copy) / owner", CRITICAL, Set.of("SALE_DEED"), "sale deed|conveyance|gift|settlement|partition"),
            item("registration", TITLE, "Registration endorsements of the title deed", "Confirms the deed was registered and matches the copy given",
                    "Sub-Registrar Office / IGRS portal", CRITICAL, Set.of(), "registration endorsement|certified copy"),
            item("link-deeds", LINK, "All earlier deeds for the survey numbers, back at least 30 years", "Traces the chain of title to the present seller",
                    "Owner / Sub-Registrar Office", CRITICAL, Set.of("LINK_DEED"), null),
            item("layout-owner-title", LINK, "Title deed of the layout owner or developer", "Shows the layout owner had title to sell the plots",
                    "Owner / layout developer", IF_APPLICABLE, Set.of(), null),
            item("heirs", LINK, "Legal heir certificate, death certificates and wills, if an owner in the chain has died", "Confirms all heirs joined the sale",
                    "Tahsildar / Municipal or Panchayat office", IF_APPLICABLE, Set.of(), "legal heir|family member|death certificate|will\\b|probate|succession"),
            item("ec", SEARCH, "Encumbrance Certificate for 30 years up to date", "Shows every sale, mortgage and charge registered on the land",
                    "Sub-Registrar Office / IGRS portal", CRITICAL, Set.of("EC"), "encumbrance"),
            item("litigation", SEARCH, "Search for pending cases, attachments and lis pendens (civil court, DRT)", "Confirms no litigation or court attachment",
                    "Advocate's search at local courts / DRT", IMPORTANT, Set.of(), null),
            item("ror", REVENUE, "1-B / ROR and Adangal (Pahani), current", "Shows whom the revenue records name as owner, and the land type",
                    "MeeBhoomi / Dharani portal / Tahsildar", CRITICAL, Set.of("PATTA"), "patta|pahani|adangal|\\bror\\b|1-?b|khata|passbook"),
            item("fmb", REVENUE, "FMB sketch and sub-division records of the survey numbers", "Confirms the location and extent of the part sold",
                    "Survey and Land Records / Tahsildar", IMPORTANT, Set.of(), "fmb|tippan|survey sketch|sub-?division"),
            item("prohibited", REVENUE, "Check that the land is not in the prohibited list under Section 22-A", "Assigned, government, endowment or Wakf land cannot be validly sold",
                    "Sub-Registrar / Tahsildar / IGRS 22-A list", CRITICAL, Set.of(), "22-?a|prohibited"),
            item("layout", APPROVALS, "Layout approval and the approved layout plan", "Confirms the plots are in an approved layout",
                    "Gram Panchayat / Municipality", CRITICAL, Set.of(), "layout"),
            item("layout-technical", APPROVALS, "DTCP / UDA technical approval, or LRS regularisation", "A Panchayat-only layout usually needs this",
                    "DTCP / Urban Development Authority", IMPORTANT, Set.of(), "dtcp|\\blrs\\b|regularis|regulariz|hmda|vmrda|cda\\b"),
            item("open-space", APPROVALS, "Gift deed of roads and open spaces to the local body", "Confirms the land sold is not open space or road land",
                    "Gram Panchayat / Sub-Registrar", IF_APPLICABLE, Set.of(), "open space|gift.*panchayat"),
            item("nala", APPROVALS, "NALA order converting agricultural land to non-agricultural use", "Needed to build on land recorded as agricultural",
                    "RDO / Tahsildar", CRITICAL, Set.of(), "nala|conversion|non-?agricultural"),
            item("building", APPROVALS, "Building permission and sanctioned plan", "Shows the building was approved, with its floors and flats",
                    "Gram Panchayat / DTCP / Municipality", CRITICAL, Set.of(), "building permi|sanction", "apartment"),
            item("occupancy", APPROVALS, "Occupancy certificate", "Shows the building was completed as approved",
                    "Gram Panchayat / Municipality", IMPORTANT, Set.of(), "occupancy", "apartment"),
            item("rera", APPROVALS, "RERA registration, or proof the project is exempt", "Required for projects over 500 sq. m or more than 8 flats",
                    "RERA portal / developer", IMPORTANT, Set.of(), "rera", "apartment"),
            item("loan-statement", BANK, "Loan account statement and amount due, from the bank", "Shows what must be paid to clear the bank's charge",
                    "The lending bank", CRITICAL, Set.of(), "loan statement|statement of account", "mortgage"),
            item("sarfaesi", BANK, "Any SARFAESI notices: demand u/s 13(2), possession u/s 13(4), sale notice", "Shows whether the owner can still sell",
                    "The bank / owner", CRITICAL, Set.of(), "sarfaesi|13\\s*\\(\\s*[24]\\s*\\)|possession notice|auction|sale notice", "mortgage"),
            item("deposited-deeds", BANK, "List of original title deeds deposited with the bank", "The originals are with the bank until the loan is closed",
                    "The bank", CRITICAL, Set.of(), "memorandum of deposit|deposit of title", "mortgage"),
            item("release", BANK, "Bank's no-due certificate and release deed, or the bank's sale certificate", "Needed to get title free of the bank's charge",
                    "The bank / Sub-Registrar", CRITICAL, Set.of(), "release|no.?due|discharge|sale certificate", "mortgage"),
            item("loan-cases", BANK, "Details of any DRT or court case on the loan", "Pending proceedings can affect the sale",
                    "The bank / DRT", IMPORTANT, Set.of(), "\\bdrt\\b|recovery", "mortgage"),
            item("flats", FLATS, "List of all flats with owners and occupants, and their sale deeds or agreements", "Flat buyers may have rights in the land",
                    "Owner / developer", CRITICAL, Set.of(), "agreement of sale|list of flats", "apartment"),
            item("tax", FLATS, "Latest property tax receipts and no-dues certificate", "Unpaid tax is a charge on the property",
                    "Gram Panchayat / Municipality", IMPORTANT, Set.of(), "tax"),
            item("utilities", FLATS, "Electricity and water bills, and association dues", "Confirms no arrears pass to the buyer",
                    "Power company / local body / association", NORMAL, Set.of(), "electricity|water bill|association"),
            item("seller-id", SELLER, "Seller's ID and PAN; authority if the seller is a company, firm or attorney holder", "Confirms who is signing and their authority",
                    "Seller", CRITICAL, Set.of("ID"), "aadhaar|\\bpan\\b|power of attorney|board resolution"),
            item("site-survey", SELLER, "Survey report by a licensed surveyor, with site photographs", "Confirms the boundaries and measurements on the ground",
                    "Licensed surveyor", IMPORTANT, Set.of(), "survey report"),
            item("possession", SELLER, "Who is in possession, and copies of any leases", "Shows tenants or occupants who must be dealt with",
                    "Owner / site visit", IMPORTANT, Set.of(), "lease|rental|tenan"));

    private static final Pattern MORTGAGE = p("mortgage|hypothecat|sarfaesi|deposit of title|\\bbank\\b");
    private static final Pattern APARTMENT = p("apartment|\\bflats?\\b|building|enclave|residency|towers");

    private static final Set<String> DEEDS = Set.of("SALE_DEED", "LINK_DEED");

    record Upload(String fileName, String tag, String docType) {}

    /**
     * The checklist for one case. marks: {key: {status, note}} set by the owner. raised: items from the analysis
     * (null before payment, when only their number is shown). analysis: the analysis JSON as text, used to decide which conditional groups apply.
     */
    static ObjectNode build(ObjectMapper json, List<Upload> uploads, JsonNode marks, List<String> raised, int raisedLocked, String analysis) {
        String context = (analysis == null ? "" : analysis) + " " + uploads.stream().map(u -> u.fileName() + " " + u.docType()).reduce("", String::concat);
        boolean mortgage = MORTGAGE.matcher(context).find(), apartment = APARTMENT.matcher(context).find();
        ObjectNode out = json.createObjectNode();
        ArrayNode items = out.putArray("items");
        int received = 0, critical = 0, open = 0;
        List<Item> all = new ArrayList<>();
        for (Item i : CATALOGUE) {
            if ("mortgage".equals(i.when()) && !mortgage) continue;
            all.add("apartment".equals(i.when()) && !apartment ? withPriority(i, IF_APPLICABLE) : i);
        }
        if (raised != null) for (String r : raised) all.add(new Item(raisedKey(r), RAISED, r, "Found by the analysis of your documents", "Seller / owner", CRITICAL, Set.of(), null, null));
        JsonNode thirty = thirtyYears(json, analysis);
        for (Item item : all) {
            Item i = item;
            Upload match = uploads.stream().filter(u -> matches(item, u)).findFirst().orElse(null);
            String autoNote = null;
            if (thirty != null && i.key().equals("link-deeds")) {
                String year = thirty.path("required_from").asText().substring(0, 4);
                i = retitle(i, "Link documents back to " + year + " (30 years), without a break");
                boolean ok = thirty.path("title_ok").asBoolean() && thirty.path("chain_unbroken").asBoolean();
                if (!ok) {
                    match = null;
                    autoNote = thirty.path("title_from").isTextual()
                            ? "Traced only from " + thirty.path("title_from").asText() + " (" + thirty.path("title_years").asInt() + " years)" : "No dated title deed yet";
                    if (thirty.path("next_document").isTextual()) autoNote += ". Next: " + thirty.path("next_document").asText();
                }
            }
            if (thirty != null && i.key().equals("ec")) {
                String year = thirty.path("required_from").asText().substring(0, 4);
                i = retitle(i, "Encumbrance Certificate from " + year + " to date (30 years)");
                if (match != null && !thirty.path("ec_ok").asBoolean()) {
                    autoNote = "The EC uploaded covers " + thirty.path("ec_from").asText("?") + " to " + thirty.path("ec_to").asText("?")
                            + "; it must start by " + thirty.path("required_from").asText() + " and be current";
                    match = null;
                }
            }
            JsonNode mark = marks == null ? null : marks.get(i.key());
            String status = mark != null && STATUSES.contains(mark.path("status").asText()) ? mark.path("status").asText() : match != null ? "received" : "pending";
            ObjectNode n = items.addObject().put("key", i.key()).put("group", i.group()).put("title", i.title()).put("why", i.why())
                    .put("where", i.where()).put("priority", i.priority()).put("status", status)
                    .put("source", mark != null && mark.has("status") ? "marked" : match != null ? "uploaded" : null)
                    .put("matched_file", match == null ? null : match.fileName());
            if (mark != null && !mark.path("note").asText().isBlank()) n.put("note", mark.path("note").asText());
            else if (autoNote != null) n.put("note", autoNote);
            if ("received".equals(status)) received++;
            if ("pending".equals(status)) { open++; if (CRITICAL.equals(i.priority())) critical++; }
        }
        out.put("total", all.size()).put("received", received).put("pending", open).put("critical_pending", critical)
                .put("raised_locked", raisedLocked);
        return out;
    }

    private static JsonNode thirtyYears(ObjectMapper json, String analysis) {
        if (analysis == null) return null;
        try {
            JsonNode t = json.readTree(analysis).get("thirty_year_check");
            return t == null || t.isNull() ? null : t;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return null;
        }
    }

    private static Item retitle(Item i, String title) {
        return new Item(i.key(), i.group(), title, i.why(), i.where(), i.priority(), i.tags(), i.docType(), i.when());
    }

    static boolean knownKey(String key, List<String> raised) {
        return CATALOGUE.stream().anyMatch(i -> i.key().equals(key)) || (raised != null && raised.stream().anyMatch(r -> raisedKey(r).equals(key)));
    }

    private static Item withPriority(Item i, String priority) {
        return new Item(i.key(), i.group(), i.title(), i.why(), i.where(), priority, i.tags(), i.docType(), i.when());
    }

    private static boolean matches(Item i, Upload u) {
        if (u.tag() != null && i.tags().contains(u.tag())) return true;
        if (DEEDS.contains(u.tag())) return false; // a deed is filed under its tag: a "sale deed of a flat" is not the list of flats
        return i.docType() != null && u.docType() != null && i.docType().matcher(u.docType()).find();
    }

    /** Stable across re-analyses as long as the wording is the same, so a tick stays with its item. */
    static String raisedKey(String text) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(text.strip().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return "raised-" + HexFormat.of().formatHex(h, 0, 5);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
