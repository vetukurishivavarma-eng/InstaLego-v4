"""SBI Title Investigation Report -> Word, in the bank's layout. Content comes from the backend; this file only lays it out.
Unapproved reports carry a red DRAFT line and the INSTALEGO watermark; approved ones carry the advocate's letterhead."""
import io

from docx import Document
from docx.enum.table import WD_TABLE_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH, WD_BREAK
from docx.oxml import parse_xml
from docx.oxml.ns import nsdecls, qn
from docx.shared import Cm, Pt, RGBColor

from word import INDIC_FONT, LATIN_FONT, MARK, WATERMARK, _font, _page_field

RED = RGBColor(0xB0, 0x24, 0x24)
GREY = RGBColor(0x55, 0x5F, 0x6D)
NAVY = RGBColor(0x1F, 0x3A, 0x5F)


def _para(doc, text="", bold=False, center=False, size=10, underline=False, color=None, justify=False, right=False):
    p = doc.add_paragraph()
    p.alignment = (WD_ALIGN_PARAGRAPH.CENTER if center else WD_ALIGN_PARAGRAPH.RIGHT if right
                   else WD_ALIGN_PARAGRAPH.JUSTIFY if justify else WD_ALIGN_PARAGRAPH.LEFT)
    if text:
        r = p.add_run(text)
        _font(r, size, bold=bold, color=color)
        r.underline = underline or None
    return p


def _table(doc, rows, widths, header=True, size=9.5):
    t = doc.add_table(rows=0, cols=len(widths))
    t.style = "Table Grid"
    t.alignment = WD_TABLE_ALIGNMENT.CENTER
    t.autofit = False
    for gc, w in zip(t._tbl.tblGrid.findall(qn("w:gridCol")), widths):
        gc.set(qn("w:w"), str(int(w.twips)))
    for i, row in enumerate(rows):
        r = t.add_row()
        r._tr.get_or_add_trPr().append(parse_xml(f"<w:cantSplit {nsdecls('w')}/>"))
        if header and i == 0:
            r._tr.get_or_add_trPr().append(parse_xml(f"<w:tblHeader {nsdecls('w')}/>"))
        for j, (text, w) in enumerate(zip(row, widths)):
            c = r.cells[j]
            c.width = w
            _font(c.paragraphs[0].add_run(str(text or "")), size, bold=header and i == 0)
    return t


def _break(doc):
    doc.paragraphs[-1].add_run().add_break(WD_BREAK.PAGE)


def build_tir(r: dict) -> bytes:
    approved = bool(r.get("approved"))
    adv = r.get("advocate") or {}
    details = r.get("details") or {}
    doc = Document()
    st = doc.styles["Normal"]
    st.font.name = LATIN_FONT
    st.font.size = Pt(10)
    st.element.get_or_add_rPr().find(qn("w:rFonts")).set(qn("w:cs"), INDIC_FONT)
    st.paragraph_format.space_after = Pt(3)
    sec = doc.sections[0]
    sec.left_margin = sec.right_margin = Cm(2)
    h = sec.header.paragraphs[0]
    h.alignment = WD_ALIGN_PARAGRAPH.RIGHT
    _font(h.add_run(MARK), 8, bold=True, color=NAVY)
    _font(h.add_run("  |  Title Investigation Report" + ("" if approved else " (DRAFT)")), 8, color=GREY)
    if not approved:
        h._p.append(parse_xml(WATERMARK))
    f = sec.footer.paragraphs[0]
    f.alignment = WD_ALIGN_PARAGRAPH.CENTER
    _font(f.add_run(("Approved by the advocate through INSTALEGO. " if approved else
                     "DRAFT prepared by INSTALEGO with AI from copies of documents. Not a legal opinion until approved by the advocate. ")
                    + " Page "), 7.5, color=GREY)
    _page_field(f)

    lh = doc.add_table(rows=1, cols=2)
    left = lh.cell(0, 0).paragraphs[0]
    if approved:
        _font(left.add_run(adv.get("name", "")), 11, bold=True)
        _font(left.add_run("\nAdvocate, Enrolment No. " + adv.get("enrolment", "")), 9.5)
        _font(left.add_run("\nPanel Advocate: State Bank of India"), 9.5, bold=True)
        right = lh.cell(0, 1).paragraphs[0]
        right.alignment = WD_ALIGN_PARAGRAPH.RIGHT
        _font(right.add_run(adv.get("address", "")), 9.5)
    else:
        _font(left.add_run("[Name of Advocate]\nPanel Advocate: State Bank of India"), 10, bold=True)
    _para(doc, "Date: " + (r.get("date") or "____________"), right=True)
    if not approved:
        _para(doc, "DRAFT: NOT REVIEWED BY AN ADVOCATE", bold=True, center=True, color=RED, size=9)
    _para(doc, "TITLE INVESTIGATION REPORT", bold=True, center=True, underline=True, size=12)
    _para(doc, "Annexure-B", bold=True, center=True)

    rows = r.get("rows") or []
    _table(doc, [[x["no"], x["question"], x["answer"]] for x in rows if x["section"] == "B"],
           [Cm(1.0), Cm(8.6), Cm(7.4)], header=False)

    _para(doc)
    _para(doc, "LIST OF DOCUMENTS SCRUTINIZED", bold=True, center=True, underline=True)
    _table(doc, [["S. No", "Date", "Name / Nature of the Document", "Original / certified copy / certified extract / photocopy, etc.",
                  "In case of copies, whether the original was scrutinized by the Advocate"]] + (r.get("documents") or []),
           [Cm(1.1), Cm(2.2), Cm(6.4), Cm(3.6), Cm(3.7)])

    _para(doc)
    _para(doc, "FLOW OF TITLE:", bold=True)
    for block in (r.get("flow_of_title") or "").split("\n\n"):
        if block.strip():
            p = _para(doc, block.strip(), justify=True)
            p.paragraph_format.first_line_indent = Cm(1.2)
    _para(doc)
    _para(doc, "FLOW CHART", bold=True, center=True, underline=True)
    _table(doc, [["S. No", "Date", "Doct. No", "Executants / Claimants", "Extent"]] + (r.get("flow_chart") or []),
           [Cm(1.1), Cm(2.2), Cm(3.6), Cm(6.8), Cm(3.3)])

    _break(doc)
    _para(doc, "Annexure C-1: Certificate of title", bold=True, center=True)
    if r.get("certificate"):
        for t in r["certificate"]:
            _para(doc, t, justify=True)
    else:
        _para(doc, "CERTIFICATE OF TITLE NOT ISSUED AT PRESENT", bold=True, center=True, color=RED)
        _para(doc, r.get("c1_reasons") or "Title has not yet been verified from the originals, certified copies, link documents "
              "and the Encumbrance Certificate.", justify=True)

    _para(doc)
    _para(doc, "SCHEDULE OF THE PROPERTY", bold=True, center=True, underline=True)
    for block in (r.get("schedule") or "To be filled in.").split("\n"):
        if block.strip():
            _para(doc, block.strip(), justify=True)
    _para(doc)
    _para(doc, "Date: " + (r.get("date") or "____________") + "\nPlace: " + (details.get("place") or "____________"))
    _signature(doc, approved, adv)

    _break(doc)
    _para(doc, "ANNEXURE TO TITLE INVESTIGATION REPORT", bold=True, center=True)
    annex = [[x["no"], x["question"], x["answer"]] for x in rows if x["section"] == "X"]
    annex.append(["17", "Date of reference by / Date of TIR submitted",
                  "Ref: " + (details.get("reference") or "______") + "   TIR Dt.: " + (r.get("date") or "______")])
    _table(doc, [["S.No.", "OBSERVATION", "OPINION"]] + annex, [Cm(1.2), Cm(9.0), Cm(6.8)])
    _para(doc)
    _para(doc, "Place: " + (details.get("place") or "____________") + "          Date: " + (r.get("date") or "____________"))
    _signature(doc, approved, adv, panel=True)
    out = io.BytesIO()
    doc.save(out)
    return out.getvalue()


def _signature(doc, approved, adv, panel=False):
    who = ("PANEL ADVOCATE" if panel else "Signature of Advocate")
    if approved:
        p = _para(doc, who, right=True)
        _font(p.add_run("\n" + adv.get("name", "") + ", Advocate\nEnrolment No. " + adv.get("enrolment", "")), 10, bold=True)
    else:
        _para(doc, who + ": ______________________\n[Name, Enrolment No., Address]", right=True)
