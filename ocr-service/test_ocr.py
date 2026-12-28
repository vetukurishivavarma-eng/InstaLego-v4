"""Self-check: run `python test_ocr.py` (or pytest). Builds text-layer PDFs from mocks/sample-deeds, no OCR model needed."""
import pathlib
import shutil

import pymupdf
from fastapi.testclient import TestClient

from app import app
from clean import mask_pii

MOCKS = pathlib.Path(__file__).parent.parent / "mocks" / "sample-deeds"


def to_pdf(text: str) -> bytes:
    doc = pymupdf.open()
    for chunk in text.split("\f"):
        page = doc.new_page()
        page.insert_textbox(pymupdf.Rect(40, 40, 555, 800), chunk, fontsize=8)
    return doc.tobytes()


def test_masking():
    assert mask_pii("Aadhaar 4821 7730 5519") == "Aadhaar XXXX-XXXX-5519"
    assert mask_pii("PAN ABCPK1234F.") == "PAN XXXXX1234F."
    assert mask_pii("Mobile +91 9701234567") == "Mobile XXXXXX4567"
    assert mask_pii("Mobile 98480 22113") == "Mobile XXXXXX2113"
    assert mask_pii("Rs. 9800000000 paid") == "Rs. 9800000000 paid"  # money kept
    assert mask_pii("Doc No. 2345/2012 Sy 123/4A") == "Doc No. 2345/2012 Sy 123/4A"
    assert mask_pii("IN-AP48211930551922X") == "IN-AP48211930551922X"  # embedded in an id, not Aadhaar


def test_doubled_telugu_signs_collapse():
    from clean import clean
    # as extracted by PyMuPDF from a real Telugu sale deed PDF
    assert clean(["తండ్రిి వయస్సుు"]) ==         "తండ్రి వయస్సు"
    assert clean(["క్క"]) == "క్క", "a single virama is untouched"


def test_extract_mocks():
    client = TestClient(app)
    files = [("files", (p.stem + ".pdf", to_pdf(p.read_text("utf8")), "application/pdf")) for p in sorted(MOCKS.glob("*.txt"))]
    res = client.post("/api/ocr/extract", files=files)
    assert res.status_code == 200, res.text
    sale, gift, ec = res.json()

    assert sale["page_count"] == 3 and len(sale["sha256_hash"]) == 64
    t = sale["cleaned_text"]
    for gone in ["4821 7730 5519", "ABCPK1234F", "98480 22113", "9701234567", "Page 1 of 3", "INDIA NON JUDICIAL", "Stamp Vendor"]:
        assert gone not in t, gone
    for kept in ["KONDAPALLI VENKATA RAO", "POTHULA LAKSHMI", "1187/2005", "Rs. 9,50,000", "Survey No. 123/4A", "14th day of March 2012"]:
        assert kept in t, kept
    assert t.count("SCHEDULE OF PROPERTY\nAll that piece") == 1, "duplicate schedule block not removed"
    assert t.count("DOCUMENT NO. 2345/2012") == 1, "repeated header should survive exactly once"

    lines = sale["lines"]
    assert [l["page"] for l in lines][:1] == [1] and lines[0]["line"] == 1
    assert any("INDIA NON JUDICIAL" in l["text"] for l in lines), "the reader keeps boilerplate lines"
    assert sum("SCHEDULE OF PROPERTY" == l["text"] for l in lines) == 2, "the reader keeps repeated blocks"
    assert not any("4821 7730 5519" in l["text"] or "ABCPK1234F" in l["text"] for l in lines), "lines are PII-masked too"
    assert {l["page"] for l in lines} == {1, 2, 3}

    assert "123/A4" in gift["cleaned_text"] and "Certificate No." not in gift["cleaned_text"]
    assert "801/2021" in ec["cleaned_text"] and "STATE BANK OF INDIA" in ec["cleaned_text"]

    bad = client.post("/api/ocr/extract", files=[("files", ("x.docx", b"hi", "application/octet-stream"))])
    assert bad.status_code == 415
    corrupt = client.post("/api/ocr/extract", files=[("files", ("x.pdf", b"not a pdf", "application/pdf"))])
    assert corrupt.status_code == 422


def test_scanned_image_goes_through_tesseract():
    import app as ocr_app
    if not shutil.which(ocr_app.TESSERACT_CMD):
        print("skip: tesseract not installed")
        return
    doc = pymupdf.open()
    doc.new_page().insert_textbox(pymupdf.Rect(40, 40, 555, 800),
                                  "SALE DEED No. 2345/2012\nSurvey No. 123/4A\nAadhaar 4821 7730 5519", fontsize=14)
    png = doc[0].get_pixmap(dpi=150).tobytes("png")  # an image has no text layer, so it must be OCR'd
    t = ocr_app.extract("scan.png", png)["cleaned_text"]
    assert "2345/2012" in t and "123/4A" in t, t
    assert "4821" not in t and "XXXX-XXXX-5519" in t, t


def test_deskew_finds_tilt():
    from PIL import Image, ImageDraw
    import app as ocr_app
    img = Image.new("L", (1200, 1600), 255)
    d = ImageDraw.Draw(img)
    for y in range(100, 1500, 40):
        d.rectangle((100, y, 1100, y + 12), fill=0)  # text-like lines
    assert abs(ocr_app._skew_angle(img.rotate(2, fillcolor=255)) + 2) <= 0.25
    assert ocr_app._skew_angle(img) == 0


def test_noisy_telugu_scan():
    """mocks/scans: a Telugu sale deed rendered, tilted 1.3 deg, blurred, speckled, JPEG'd (~150 dpi).
    Fields every model/setting we ship reads correctly; 287/3B (read as 287/38) and 180 are still missed."""
    import app as ocr_app
    if not shutil.which(ocr_app.TESSERACT_CMD):
        print("skip: tesseract not installed")
        return
    scan = MOCKS.parent / "scans" / "telugu-sale-deed-noisy-scan.pdf"
    t = ocr_app.extract(scan.name, scan.read_bytes())["cleaned_text"]
    for kept in ["3561/2023", "21-06-2023", "2087/2010", "42,00,000", "వేములపల్లి పద్మావతి", "మంగళగిరి", "విక్రయ దస్తావేజు"]:
        assert kept in t, (kept, t)
    assert "5823 1190" not in t and "9848012345" not in t, "PII must be masked after OCR too"


def test_token_required_when_set():
    import app as ocr_app
    client = TestClient(app)
    ocr_app.OCR_TOKEN = "s3cret"
    try:
        f = [("files", ("x.docx", b"hi", "application/octet-stream"))]
        assert client.post("/api/ocr/extract", files=f).status_code == 401
        assert client.post("/api/ocr/extract", files=f, headers={"X-OCR-Token": "s3cret"}).status_code == 415
    finally:
        ocr_app.OCR_TOKEN = ""


def test_convert_to_word_with_mark():
    import io
    import docx
    from word import paragraphs_from_lines
    client = TestClient(app)
    pdf = to_pdf((MOCKS / "2012-sale-deed.txt").read_text())
    for mask, aadhaar in ((False, "4821 7730 5519"), (True, "XXXX-XXXX-5519")):
        r = client.post("/api/ocr/convert", files=[("file", ("deed.pdf", pdf, "application/pdf"))], data={"mask": str(mask).lower()})
        assert r.status_code == 200, r.text
        d = docx.Document(io.BytesIO(r.content))
        body = "\n".join(p.text for p in d.paragraphs)
        assert aadhaar in body, (mask, body[:400])
        assert "DOCUMENT NO. 2345/2012" in body and "Rs. 9,50,000" in body
        header = d.sections[0].header._element.xml
        assert "INSTALEGO" in d.sections[0].header.paragraphs[0].text and 'string="INSTALEGO"' in header, "watermark on every page"
        assert "Converted by INSTALEGO" in d.sections[0].footer.paragraphs[0].text
    assert paragraphs_from_lines(["This deed is executed between the parties named", "below on this day.", "1. The vendor", ""]) \
        == ["This deed is executed between the parties named below on this day.", "1. The vendor"]
    assert client.post("/api/ocr/convert", files=[("file", ("x.docx", b"hi", "application/octet-stream"))]).status_code == 415


def test_tir_word_layout():
    import docx, io
    from tir import build_tir
    rows = [{"key": "b1a", "section": "B", "no": "1.", "question": "(a) Name of the Branch", "answer": "SBI, Gajuwaka"},
            {"key": "x01", "section": "X", "no": "01", "question": "Who is competent", "answer": "NA"}]
    base = {"rows": rows, "details": {"place": "Visakhapatnam", "reference": "R/1"}, "documents": [["1", "14.03.2012", "Sale Deed No. 2345/2012", "Copy", "No"]],
            "flow_of_title": "It is observed from Document No.1 ...", "flow_chart": [["1", "14.03.2012", "2345/2012 Sale", "Executant: A\nClaimant: B", "200 sq yds"]],
            "schedule": "All that plot ...", "c1_reasons": "EC missing"}
    draft = build_tir(dict(base, approved=False))
    text = "\n".join(p.text for p in docx.Document(io.BytesIO(draft)).paragraphs)
    assert "DRAFT" in text and "CERTIFICATE OF TITLE NOT ISSUED" in text and "EC missing" in text
    assert b"InstalegoWatermark" in _part(draft, "word/header1.xml")
    signed = build_tir(dict(base, approved=True, date="01-01-2027", advocate={"name": "K. Ramesh Babu", "enrolment": "AP/1/2010", "address": "Vizag"},
                            certificate=["1. I have examined ..."]))
    d = docx.Document(io.BytesIO(signed))
    text = "\n".join(p.text for p in d.paragraphs) + "\n".join(c.text for t in d.tables for r in t.rows for c in r.cells)
    assert "K. Ramesh Babu" in text and "I have examined" in text and "NOT REVIEWED" not in text and "SBI, Gajuwaka" in text
    assert b"InstalegoWatermark" not in _part(signed, "word/header1.xml")


def _part(docx_bytes, name):
    import zipfile, io
    return zipfile.ZipFile(io.BytesIO(docx_bytes)).read(name)


def test_number_repairs():
    from numfix import repair
    text, fixes = repair("ఉత్తర - దక్షిణలకు : 66 అడుగులు (16.764 మీటర్లు)\n"
                         "కొలతలు అనగా 244. 444 చదరపు గజములు (204.85చ॥మీ॥లు)\n"
                         "తూర్పు - పడమరలకు మధ్యలో : 120 అడుగులు (36.676 మీటర్లు)\n"
                         "Site 1) 244.444 చ॥గ॥ R8.5,000/- ౧౨ \n"
                         "40 అడుగులు (12.192 మీటర్లు) and 1099 Sq. Yds. or 918.764 Sq. Mts.")
    lines = text.splitlines()
    assert lines[0].endswith("55 అడుగులు (16.764 మీటర్లు)"), lines[0]
    assert "244.444 చదరపు గజములు (204.35" in lines[1], lines[1]
    assert "120 అడుగులు (36.576" in lines[2], lines[2]
    assert "Rs.5,000/-" in lines[3] and "12" in lines[3], lines[3]
    assert lines[4] == "40 అడుగులు (12.192 మీటర్లు) and 1099 Sq. Yds. or 918.764 Sq. Mts.", "consistent pairs are left alone"
    assert [(f["from"], f["to"]) for f in fixes] == [("66", "55"), ("204.85", "204.35"), ("36.676", "36.576")], fixes
    _, none = repair("33 అడుగులు వెడల్పు గల రోడ్డు; సర్వే నెం. 08/1")  # no pair to check against: never guessed
    assert none == []


def test_reread_keeps_number_shape():
    from app import _shape
    assert _shape("21-06-2023") != _shape("2106200"), "a re-read that drops the dashes of a date is refused"
    assert _shape("(16.764") == _shape("16.764)") and _shape("66") == _shape("55")


if __name__ == "__main__":
    test_masking()
    test_doubled_telugu_signs_collapse()
    test_extract_mocks()
    test_scanned_image_goes_through_tesseract()
    test_deskew_finds_tilt()
    test_noisy_telugu_scan()
    test_token_required_when_set()
    test_convert_to_word_with_mark()
    test_number_repairs()
    test_tir_word_layout()
    test_reread_keeps_number_shape()
    print("ok")
