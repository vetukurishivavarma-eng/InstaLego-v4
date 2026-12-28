"""OCR + sanitisation service: PDF/JPG/PNG in, cleaned masked text out."""
import csv
import hashlib
import hmac
import io
import os
import re
import subprocess
import tempfile
import threading

import pymupdf
from fastapi import Body, FastAPI, Form, Header, HTTPException, Response, UploadFile
from PIL import Image, ImageChops, ImageFilter

from clean import clean, numbered_lines
from numfix import TEL_DIGITS, repair
from tir import build_tir
from word import build_docx, ocr_paragraphs, text_layer_paragraphs

MAX_BYTES = int(os.getenv("OCR_MAX_FILE_MB", "25")) * 1024 * 1024
MIN_TEXT_CHARS = int(os.getenv("OCR_MIN_TEXT_CHARS", "200"))  # below this a PDF page is treated as scanned
OCR_ENGINE = os.getenv("OCR_ENGINE", "tesseract")  # tesseract (fits 512 MB) | paddle (needs ~1.5 GB, build with OCR_ENGINE=paddle)
OCR_LANG = os.getenv("OCR_LANG", "te")  # PaddleOCR script model; the te/ta/kn/hi dicts also read Latin
TESSERACT_CMD = os.getenv("TESSERACT_CMD", "tesseract")
TESSERACT_LANGS = os.getenv("TESSERACT_LANGS", "tel+eng")
TESSERACT_PSM = os.getenv("TESSERACT_PSM", "6")  # 6 = one uniform text block: keeps deed lines that auto layout (3) drops
TESSDATA_DIR = os.getenv("TESSDATA_DIR", "")  # Dockerfile points this at tessdata_best (more accurate Telugu than the apt model)
OCR_DESPECKLE = int(os.getenv("OCR_DESPECKLE", "5"))  # median filter size in px at OCR_DPI; odd, 1 = off
MAX_SKEW = 3  # degrees searched each way when deskewing
OCR_DPI = int(os.getenv("OCR_DPI", "300"))
OCR_TOKEN = os.getenv("OCR_TOKEN", "")  # set when the service is reachable from the internet
TYPES = {".pdf": "pdf", ".jpg": "jpg", ".jpeg": "jpg", ".png": "png"}

app = FastAPI(title="ocr-service")
_ocr = None
_ocr_lock = threading.Lock()  # ponytail: one OCR at a time (Paddle isn't thread-safe, 512 MB can't hold two); run more replicas to scale


def _ocr_page(page: pymupdf.Page) -> tuple[str, list[dict]]:
    """Scanned page -> (text, number fixes). Fixes are the arithmetic-justified repairs from numfix, reported to the caller."""
    if OCR_ENGINE == "paddle":
        pix = page.get_pixmap(dpi=OCR_DPI, colorspace=pymupdf.csRGB)
        with _ocr_lock:
            return repair(_paddle(pix))
    png = preprocess(page.get_pixmap(dpi=OCR_DPI, colorspace=pymupdf.csGRAY).tobytes("png"))
    with _ocr_lock:
        return repair(_tesseract(png))


def _skew_angle(img: Image.Image) -> float:
    """Angle (degrees) that makes text lines horizontal: the rotation whose row ink profile is sharpest."""
    small = img.resize((max(1, img.width // 4), max(1, img.height // 4))).point(lambda v: 255 if v < 128 else 0)
    best, best_a = -1.0, 0.0
    for a in [x / 4 for x in range(-4 * MAX_SKEW, 4 * MAX_SKEW + 1)]:
        rows = small.rotate(a, fillcolor=0).resize((1, small.height), Image.BOX).tobytes()
        mean = sum(rows) / len(rows)
        var = sum((r - mean) ** 2 for r in rows)
        if var > best:
            best, best_a = var, a
    return best_a


SPECKLE_THRESHOLD = float(os.getenv("OCR_SPECKLE_THRESHOLD", "0.2"))


def speckle(img: Image.Image) -> float:
    """Share of dark pixels that are isolated dots (removed by a 3px median). Clean phone/CamScanner pages measure 0.04-0.16,
    salt-and-pepper photocopies ~0.28. Despeckling a clean page blurs bold digits (3 -> 8), so only noisy pages get it."""
    small = img.resize((max(1, img.width // 2), max(1, img.height // 2)))
    dark = small.point(lambda v: 255 if v < 128 else 0)
    lost = ImageChops.subtract(dark, dark.filter(ImageFilter.MedianFilter(3)))
    return sum(lost.histogram()[1:]) / max(1, sum(dark.histogram()[1:]))


def preprocess(png: bytes) -> bytes:
    """Scanned page -> greyscale PNG, despeckled only if the page is speckled, then deskewed. Noise and a 1-2 degree tilt
    roughly double Tesseract's Telugu error rate (PROGRESS.md 2026-12-14); despeckling clean real scans costs ~4% of numbers
    (PROGRESS.md 2026-12-28)."""
    img = Image.open(io.BytesIO(png)).convert("L")
    if OCR_DESPECKLE > 1 and speckle(img) > SPECKLE_THRESHOLD:
        img = img.filter(ImageFilter.MedianFilter(OCR_DESPECKLE))
    angle = _skew_angle(img)
    if angle:
        img = img.rotate(angle, resample=Image.BICUBIC, fillcolor=255)
    out = io.BytesIO()
    img.save(out, "PNG")
    return out.getvalue()


def _run_tesseract(args: list[str], stdin: bytes | None = None) -> str:
    cmd = [TESSERACT_CMD, *args] + (["--tessdata-dir", TESSDATA_DIR] if TESSDATA_DIR else [])
    try:
        r = subprocess.run(cmd, input=stdin, capture_output=True, timeout=180)
    except (OSError, subprocess.TimeoutExpired) as e:
        raise HTTPException(500, f"OCR engine failed: {e}")
    if r.returncode != 0:
        raise HTTPException(500, f"OCR engine failed: {r.stderr.decode(errors='replace')[:300]}")
    return r.stdout.decode("utf-8", errors="replace")


HAS_DIGIT = re.compile(r"[0-9౦-౯]")
NUMBER_WORD = re.compile(r"^[(\[]?[0-9][0-9.,/\-]*[)\]]?[.,;:]?$")
NUMBER_REREAD = os.getenv("OCR_NUMBER_REREAD", "1") == "1"


def _tesseract(png: bytes) -> str:
    """Pass 1: tel+eng reads the page with word boxes. Pass 2: every run of number-like words is cropped, enlarged 2x and
    re-read by the English model restricted to digits; in bold deed fonts the Telugu model confuses 3/8 and 5/6 far more.
    Measured on a real phone-scanned deed (3 pages, 96 numbers): 70 read right before, 79 after; numfix brings it to 85."""
    tsv = _run_tesseract(["stdin", "stdout", "-l", TESSERACT_LANGS, "--psm", TESSERACT_PSM, "-c", "tessedit_create_tsv=1"], png)
    rows = [r for r in csv.DictReader(io.StringIO(tsv), delimiter="\t", quoting=csv.QUOTE_NONE)
            if r.get("level") == "5" and (r.get("text") or "").strip()]
    lines: dict[tuple, list[dict]] = {}
    for r in rows:
        lines.setdefault((int(r["block_num"]), int(r["par_num"]), int(r["line_num"])), []).append(r)
    if NUMBER_REREAD:
        _reread_numbers(Image.open(io.BytesIO(png)), lines)
    out, last = [], None
    for key, line in sorted(lines.items()):
        if last is not None and key[:2] != last:
            out.append("")  # paragraph break, as in Tesseract's plain-text output
        out.append(" ".join(w["text"] for w in line if w["text"]))
        last = key[:2]
    return "\n".join(out)


def _shape(s: str) -> tuple[int, str]:
    """Digit count and separators: a re-read may change digits, never drop a dash or a decimal point."""
    core = s.strip("()[].,;: ")
    return len(re.sub(r"\D", "", core)), re.sub(r"\d+", "#", core)


def _reread_numbers(img: Image.Image, lines: dict[tuple, list[dict]]) -> None:
    groups = []  # adjacent number-like words on one line ("244." "444") are re-read as one crop
    for line in lines.values():
        run: list[dict] = []
        for w in line:
            num = HAS_DIGIT.search(w["text"]) and NUMBER_WORD.match(w["text"].translate(TEL_DIGITS))
            if num and run and int(w["left"]) - (int(run[-1]["left"]) + int(run[-1]["width"])) > int(w["height"]) * 0.6:
                groups.append(run)
                run = []
            if num:
                run.append(w)
            elif run:
                groups.append(run)
                run = []
        if run:
            groups.append(run)
    if not groups:
        return
    with tempfile.TemporaryDirectory() as d:
        paths = []
        for i, g in enumerate(groups):
            left, top = min(int(w["left"]) for w in g), min(int(w["top"]) for w in g)
            right = max(int(w["left"]) + int(w["width"]) for w in g)
            bottom = max(int(w["top"]) + int(w["height"]) for w in g)
            h = bottom - top
            pad = max(4, h // 3)
            crop = img.crop((max(0, left - pad), max(0, top - pad), right + pad, bottom + pad))
            crop = crop.resize((crop.width * 2, crop.height * 2), Image.LANCZOS)
            canvas = Image.new("L", (crop.width + 4 * h, crop.height + 2 * h), 255)
            canvas.paste(crop, (2 * h, h))
            paths.append(os.path.join(d, f"{i}.png"))
            canvas.save(paths[-1])
        listing = os.path.join(d, "crops.txt")
        with open(listing, "w") as f:
            f.write("\n".join(paths) + "\n")
        out = _run_tesseract([listing, "stdout", "-l", "eng", "--psm", "7", "-c", "tessedit_char_whitelist=0123456789.,/-()"])
    for g, new in zip(groups, (p.strip() for p in out.split("\f"))):
        old = "".join(w["text"] for w in g).translate(TEL_DIGITS)
        if new and re.fullmatch(r"[(\[]?\d[\d.,/\-]*[)\]]?", new) and _shape(new) == _shape(old):
            trail = re.search(r"[.,;:]$", g[-1]["text"])  # keep sentence punctuation the digit whitelist dropped
            g[0]["text"] = new + (trail.group(0) if trail and not new.endswith(trail.group(0)) else "")
            for w in g[1:]:
                w["text"] = ""


def _paddle(pix: pymupdf.Pixmap) -> str:
    global _ocr
    import numpy as np
    img = np.frombuffer(pix.samples, dtype=np.uint8).reshape(pix.height, pix.width, 3)
    if _ocr is None:
        from paddleocr import PaddleOCR  # lazy: text-layer PDFs never pay the model load
        _ocr = PaddleOCR(lang=OCR_LANG, use_doc_orientation_classify=False,
                         use_doc_unwarping=False, use_textline_orientation=True)
    return "\n".join(t for r in _ocr.predict(img) for t in r["rec_texts"])


def _open(name: str, data: bytes) -> tuple[pymupdf.Document, str]:
    ext = os.path.splitext(name.lower())[1]
    if ext not in TYPES:
        raise HTTPException(415, f"{name}: only PDF, JPG, PNG accepted")
    if len(data) > MAX_BYTES:
        raise HTTPException(413, f"{name}: larger than {MAX_BYTES // 1048576} MB")
    try:
        return pymupdf.open(stream=data, filetype=TYPES[ext]), TYPES[ext]
    except Exception:
        raise HTTPException(422, f"{name}: unreadable or corrupt file")


MAX_CONVERT_PAGES = int(os.getenv("OCR_MAX_CONVERT_PAGES", "40"))  # scanned pages take ~5-15 s each on a free instance


def convert(name: str, data: bytes, mask: bool) -> bytes:
    doc, kind = _open(name, data)
    with doc:
        if doc.page_count > MAX_CONVERT_PAGES:
            raise HTTPException(413, f"{name}: {doc.page_count} pages; up to {MAX_CONVERT_PAGES} can be converted at a time")
        pages = []
        for page in doc:
            text = page.get_text() if kind == "pdf" else ""
            pages.append(text_layer_paragraphs(page, mask) if len(text.strip()) >= MIN_TEXT_CHARS
                         else ocr_paragraphs(_ocr_page(page)[0], mask))
    return build_docx(name, pages)


def extract(name: str, data: bytes) -> dict:
    doc, kind = _open(name, data)
    with doc:
        pages, fixes = [], []
        for n, page in enumerate(doc, 1):
            text = page.get_text() if kind == "pdf" else ""
            if len(text.strip()) < MIN_TEXT_CHARS:
                text, page_fixes = _ocr_page(page)
                fixes += [{"page": n, **f} for f in page_fixes]
            pages.append(text)
        return {
            "file_name": name,
            "sha256_hash": hashlib.sha256(data).hexdigest(),
            "cleaned_text": clean(pages),
            "lines": numbered_lines(pages),
            "page_count": doc.page_count,
            "number_fixes": fixes,  # numbers changed after OCR, each with the arithmetic that justifies it
        }


@app.post("/api/ocr/extract")
def extract_files(files: list[UploadFile], x_ocr_token: str = Header(default="")) -> list[dict]:  # sync def -> worker thread
    if OCR_TOKEN and not hmac.compare_digest(x_ocr_token.encode(), OCR_TOKEN.encode()):
        raise HTTPException(401, "missing or wrong X-OCR-Token")
    return [extract(f.filename or "upload", f.file.read(MAX_BYTES + 1)) for f in files]


@app.post("/api/ocr/convert")
def convert_file(file: UploadFile, mask: bool = Form(default=False), x_ocr_token: str = Header(default="")) -> Response:
    """PDF/JPG/PNG -> Word. Nothing is stored: the file is read, converted and returned."""
    if OCR_TOKEN and not hmac.compare_digest(x_ocr_token.encode(), OCR_TOKEN.encode()):
        raise HTTPException(401, "missing or wrong X-OCR-Token")
    name = file.filename or "upload.pdf"
    return Response(convert(name, file.file.read(MAX_BYTES + 1), mask),
                    media_type="application/vnd.openxmlformats-officedocument.wordprocessingml.document")


@app.post("/api/ocr/tir")
def tir_file(report: dict = Body(...), x_ocr_token: str = Header(default="")) -> Response:
    """The SBI Title Investigation Report laid out in Word. The backend sends the content; nothing is stored."""
    if OCR_TOKEN and not hmac.compare_digest(x_ocr_token.encode(), OCR_TOKEN.encode()):
        raise HTTPException(401, "missing or wrong X-OCR-Token")
    return Response(build_tir(report), media_type="application/vnd.openxmlformats-officedocument.wordprocessingml.document")


@app.get("/health")
def health() -> dict:
    return {"status": "ok"}
