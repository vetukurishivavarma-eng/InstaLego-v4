package in.legalverify;

import com.fasterxml.jackson.databind.JsonNode;
import com.lowagie.text.*;
import com.lowagie.text.pdf.*;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Approved: "Opinion of <advocate>" with the advocate's own text and approval date.
 * Not approved: the AI draft, no advocate name anywhere, and DRAFT across every page.
 */
final class ReportPdf {
    private static final Font H1 = new Font(Font.HELVETICA, 16, Font.BOLD);
    private static final Font H2 = new Font(Font.HELVETICA, 12, Font.BOLD);
    private static final Font BODY = new Font(Font.HELVETICA, 10);
    private static final Font SMALL = new Font(Font.HELVETICA, 8, Font.ITALIC, Color.DARK_GRAY);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd MMM yyyy").withZone(ZoneId.of("Asia/Kolkata"));

    private ReportPdf() {}

    static byte[] render(CaseRecord c, JsonNode a, JsonNode approved, JsonNode pending) {
        var out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 50, 50, 50, 50);
        PdfWriter writer = PdfWriter.getInstance(doc, out);
        if (approved == null) writer.setPageEvent(new Watermark());
        doc.open();
        if (approved != null) {
            doc.add(new Paragraph(c.advocateName + ", Advocate", H1));
            doc.add(new Paragraph("Enrolment No. " + c.advocateEnrolment + (c.advocateAddress == null || c.advocateAddress.isBlank() ? "" : "\n" + c.advocateAddress), BODY));
            doc.add(new Paragraph("\nLEGAL OPINION ON TITLE", H2));
        } else {
            doc.add(new Paragraph("DRAFT title report: not reviewed by an advocate", H1));
        }
        doc.add(new Paragraph("Case " + c.id + "  |  " + c.createdAt.toString().substring(0, 10), SMALL));
        doc.add(new Paragraph("Status: " + a.path("status").asText() + "    Risk score: " + a.path("risk_score").asInt() + " / 100", H2));

        section(doc, "Documents scrutinised");
        a.path("documents").forEach(d -> line(doc, "- " + d.path("doc_type").asText("Document") + "  No. " + d.path("doc_no").asText("-")
                + "  dated " + d.path("date").asText("-") + "  (" + d.path("file_name").asText() + ")"));
        section(doc, "Chronology");
        a.path("chronological_summary").forEach(s -> line(doc,
                s.path("date").asText("") + "  Doc " + s.path("doc_no").asText("") + ": " + s.path("event").asText("")));
        section(doc, "Critical red flags");
        a.path("critical_red_flags").forEach(f -> line(doc, "- " + f.asText()));
        JsonNode opinion = approved != null ? approved.path("opinion") : a.path("opinion");
        opinion.forEach(s -> {
            section(doc, s.path("heading").asText(""));
            line(doc, s.path("body").asText(""));
        });
        if (approved != null && approved.path("requisitions").size() > 0) {
            section(doc, "Requisitions");
            approved.path("requisitions").forEach(f -> line(doc, "[ ] " + f.asText()));
        }

        if (pending != null && pending.path("items").size() > 0) {
            section(doc, "Pending documents: " + pending.path("received").asInt() + " of " + pending.path("total").asInt() + " received");
            String group = null;
            for (JsonNode i : pending.path("items")) {
                if (!i.path("group").asText().equals(group)) {
                    group = i.path("group").asText();
                    doc.add(new Paragraph(group, new Font(Font.HELVETICA, 10, Font.BOLD)));
                }
                String box = switch (i.path("status").asText()) { case "received" -> "[x]"; case "not_applicable" -> "[n/a]"; default -> "[ ]"; };
                line(doc, box + " " + i.path("title").asText() + "  (" + i.path("priority").asText() + ")"
                        + (i.hasNonNull("matched_file") && "received".equals(i.path("status").asText()) ? "  - " + i.path("matched_file").asText() : "")
                        + (i.has("note") ? "  - " + i.path("note").asText() : ""));
            }
        }

        if (approved != null) {
            doc.add(new Paragraph("\n" + approved.path("declaration").asText(), BODY));
            doc.add(new Paragraph("\n" + c.advocateName + ", Advocate  (Enrolment No. " + c.advocateEnrolment + ")", H2));
            doc.add(new Paragraph("Approved on " + DAY.format(c.approvedAt) + " through the InstaLego review link. Prepared with AI "
                    + "assistance from copies of the documents; the advocate's approval covers the text above as edited by them.", SMALL));
        } else {
            doc.add(new Paragraph("\nAI-assisted draft prepared from the uploaded copies. It is not a legal opinion: it must be checked "
                    + "against the originals and approved by an enrolled advocate before it is relied on.", SMALL));
        }
        doc.close();
        return out.toByteArray();
    }

    private static final class Watermark extends PdfPageEventHelper {
        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            PdfContentByte cb = writer.getDirectContentUnder();
            PdfGState gs = new PdfGState();
            gs.setFillOpacity(0.12f);
            cb.saveState();
            cb.setGState(gs);
            ColumnText.showTextAligned(cb, Element.ALIGN_CENTER, new Phrase("DRAFT - NOT REVIEWED BY AN ADVOCATE",
                    new Font(Font.HELVETICA, 34, Font.BOLD, Color.RED)), 297, 421, 55);
            cb.restoreState();
        }
    }

    private static void section(Document doc, String title) {
        Paragraph p = new Paragraph(title, H2);
        p.setSpacingBefore(12);
        doc.add(p);
    }

    private static void line(Document doc, String text) {
        doc.add(new Paragraph(text, BODY));
    }
}
