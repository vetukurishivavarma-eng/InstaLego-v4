"""PDF pages -> editable Word (.docx) with the INSTALEGO mark: a diagonal watermark on every page, a header and a footer."""
import io
import re

from docx import Document
from docx.enum.text import WD_ALIGN_PARAGRAPH, WD_BREAK
from docx.oxml import OxmlElement, parse_xml
from docx.oxml.ns import nsdecls, qn
from docx.shared import Pt, RGBColor

from clean import mask_pii

MARK = "INSTALEGO"
LATIN_FONT = "Times New Roman"
INDIC_FONT = "Nirmala UI"  # ships with Windows and Office; covers Telugu, Hindi, Tamil, Kannada
SENTENCE_END = re.compile(r"[.:;?!।)\]]\s*$")
LIST_START = re.compile(r"^\s*(?:\(?\d{1,3}[.)]|\(?[a-zA-Z][.)]|\(?[ivxIVX]{1,4}[.)]|[•\-–*])\s+")

_VML = 'xmlns:v="urn:schemas-microsoft-com:vml" xmlns:o="urn:schemas-microsoft-com:office:office"'
WATERMARK = f"""<w:r {nsdecls('w')} {_VML}><w:pict>
<v:shapetype id="_x0000_t136" coordsize="21600,21600" o:spt="136" adj="10800" path="m@7,l@8,m@5,21600l@6,21600e">
<v:formulas><v:f eqn="sum #0 0 10800"/><v:f eqn="prod #0 2 1"/><v:f eqn="sum 21600 0 @1"/><v:f eqn="sum 0 0 @2"/>
<v:f eqn="sum 21600 0 @3"/><v:f eqn="if @0 @3 0"/><v:f eqn="if @0 21600 @1"/><v:f eqn="if @0 0 @2"/><v:f eqn="if @0 @4 21600"/>
<v:f eqn="mid @5 @6"/><v:f eqn="mid @8 @5"/><v:f eqn="mid @7 @8"/><v:f eqn="mid @6 @7"/><v:f eqn="sum @6 0 @5"/></v:formulas>
<v:path textpathok="t" o:connecttype="custom" o:connectlocs="@9,0;@10,10800;@11,21600;@12,10800" o:connectangles="270,180,90,0"/>
<v:textpath on="t" fitshape="t"/><o:lock v:ext="edit" text="t" shapetype="t"/></v:shapetype>
<v:shape id="InstalegoWatermark" o:spid="_x0000_s2049" type="#_x0000_t136"
 style="position:absolute;margin-left:0;margin-top:0;width:460pt;height:115pt;rotation:315;z-index:-251654144;mso-position-horizontal:center;mso-position-horizontal-relative:margin;mso-position-vertical:center;mso-position-vertical-relative:margin"
 o:allowincell="f" fillcolor="#1f3a5f" stroked="f"><v:fill opacity="0.12"/>
<v:textpath style="font-family:&quot;Arial&quot;;font-size:1pt;font-weight:bold" string="{MARK}"/></v:shape>
</w:pict></w:r>"""


def paragraphs_from_lines(lines: list[str]) -> list[str]:
    """OCR gives one string per printed line; Word wants paragraphs. A line continues the previous one unless the previous
    ended a sentence, this one starts a numbered item, or the previous was short (a heading or the last line of a paragraph)."""
    lines = [ln.strip() for ln in lines]
    longest = max((len(ln) for ln in lines if ln), default=0)
    out: list[str] = []
    prev = ""
    for ln in lines:
        if not ln:
            prev = ""
            continue
        joins = (prev and out and not SENTENCE_END.search(prev) and not LIST_START.match(ln)
                 and len(prev) >= 0.6 * longest)
        if joins:
            out[-1] = out[-1][:-1] + ln if out[-1].endswith("-") else out[-1] + " " + ln
        else:
            out.append(ln)
        prev = ln
    return out


def _font(run, size: float | None = None, bold: bool = False, color: RGBColor | None = None) -> None:
    run.font.name = LATIN_FONT
    rpr = run._element.get_or_add_rPr()
    fonts = rpr.find(qn("w:rFonts"))
    fonts.set(qn("w:cs"), INDIC_FONT)
    fonts.set(qn("w:eastAsia"), INDIC_FONT)
    if size:
        run.font.size = Pt(size)
        _twin(rpr, "w:sz", "w:szCs", str(int(size * 2)))  # Telugu text uses the complex-script size
    if bold:
        run.bold = True
        _twin(rpr, "w:b", "w:bCs")
    if color:
        run.font.color.rgb = color


def _twin(rpr, after: str, tag: str, val: str | None = None) -> None:
    el = OxmlElement(tag)
    if val is not None:
        el.set(qn("w:val"), val)
    rpr.find(qn(after)).addnext(el)


def _page_field(paragraph) -> None:
    for kind, text in (("begin", None), (None, "PAGE"), ("end", None)):
        r = paragraph.add_run()
        if kind:
            r._element.append(parse_xml(f'<w:fldChar {nsdecls("w")} w:fldCharType="{kind}"/>'))
        else:
            r._element.append(parse_xml(f'<w:instrText {nsdecls("w")} xml:space="preserve">{text}</w:instrText>'))
        _font(r, 8, color=RGBColor(0x55, 0x5F, 0x6D))


def build_docx(file_name: str, pages: list[list[dict]]) -> bytes:
    """pages: per PDF page, a list of {"text", "heading"} paragraphs. Every PDF page starts a new Word page."""
    doc = Document()
    normal = doc.styles["Normal"]
    normal.font.name = LATIN_FONT
    normal.font.size = Pt(11)
    normal.element.get_or_add_rPr().find(qn("w:rFonts")).set(qn("w:cs"), INDIC_FONT)
    normal.paragraph_format.space_after = Pt(6)
    section = doc.sections[0]

    head = section.header.paragraphs[0]
    head.alignment = WD_ALIGN_PARAGRAPH.RIGHT
    _font(head.add_run(MARK), 9, bold=True, color=RGBColor(0x1F, 0x3A, 0x5F))
    _font(head.add_run("  |  " + file_name), 8, color=RGBColor(0x55, 0x5F, 0x6D))
    head._p.append(parse_xml(WATERMARK))  # header content repeats on every page, so the watermark does too

    foot = section.footer.paragraphs[0]
    foot.alignment = WD_ALIGN_PARAGRAPH.CENTER
    _font(foot.add_run(f"Converted by {MARK}. Machine-read text: check names, numbers and dates against the original.  Page "),
          8, color=RGBColor(0x55, 0x5F, 0x6D))
    _page_field(foot)

    first = True
    for page in pages:
        if not first:
            doc.paragraphs[-1].add_run().add_break(WD_BREAK.PAGE)
        first = False
        if not page:
            p = doc.add_paragraph()
            _font(p.add_run("[No text could be read on this page]"), 10, color=RGBColor(0x9A, 0x5B, 0x00))
            continue
        for para in page:
            p = doc.add_paragraph()
            if para.get("heading"):
                p.alignment = WD_ALIGN_PARAGRAPH.CENTER
                _font(p.add_run(para["text"]), 12, bold=True)
            else:
                p.alignment = WD_ALIGN_PARAGRAPH.JUSTIFY
                _font(p.add_run(para["text"]))
    out = io.BytesIO()
    doc.core_properties.author = MARK
    doc.core_properties.title = file_name
    doc.save(out)
    return out.getvalue()


def text_layer_paragraphs(page, mask: bool) -> list[dict]:
    """Typed PDF: keep the printed line breaks as evidence and rebuild paragraphs as for scans; a short line set in a
    larger or bold font is a heading of its own."""
    d = page.get_text("dict")
    lines = [ln for b in d["blocks"] if b.get("type") == 0 for ln in b["lines"]]
    sizes = [s["size"] for ln in lines for s in ln["spans"] if s["text"].strip()]
    body = sorted(sizes)[len(sizes) // 2] if sizes else 11
    out: list[dict] = []
    run: list[str] = []

    def flush():
        out.extend({"text": mask_pii(t) if mask else t, "heading": False} for t in paragraphs_from_lines(run))
        run.clear()

    for b in d["blocks"]:
        if b.get("type") != 0:
            continue
        for ln in b["lines"]:
            spans = [s for s in ln["spans"] if s["text"].strip()]
            text = "".join(s["text"] for s in ln["spans"]).strip()
            if not text:
                continue
            if len(text) < 90 and (max(s["size"] for s in spans) >= body * 1.15 or all(s["flags"] & 16 for s in spans)):
                flush()
                out.append({"text": mask_pii(text) if mask else text, "heading": True})
            else:
                run.append(text)
        run.append("")  # block boundary = paragraph boundary
    flush()
    return out


def ocr_paragraphs(text: str, mask: bool) -> list[dict]:
    out = []
    for para in paragraphs_from_lines(text.splitlines()):
        heading = len(para) < 60 and not SENTENCE_END.search(para) and (para.isupper() or len(para.split()) <= 5)
        out.append({"text": mask_pii(para) if mask else para, "heading": heading})
    return out
