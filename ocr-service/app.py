"""OCR + sanitisation service: PDF/JPG/PNG in, cleaned masked text out."""
import hashlib
import hmac
import io
import os
import subprocess
import threading

import pymupdf
from fastapi import FastAPI, Form, Header, HTTPException, Response, UploadFile
from PIL import Image, ImageFilter

from clean import clean, numbered_lines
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


def _ocr_page(page: pymupdf.Page) -> str:
    if OCR_ENGINE == "paddle":
        pix = page.get_pixmap(dpi=OCR_DPI, colorspace=pymupdf.csRGB)
        with _ocr_lock:
            return _paddle(pix)
    png = preprocess(page.get_pixmap(dpi=OCR_DPI, colorspace=pymupdf.csGRAY).tobytes("png"))
    with _ocr_lock:
        return _tesseract(png)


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


def preprocess(png: bytes) -> bytes:
    """Scanned page -> despeckled, deskewed greyscale PNG. Phone/scanner noise and a 1-2 degree tilt
    roughly double Tesseract's Telugu error rate (see PROGRESS.md 2026-12-14)."""
    img = Image.open(io.BytesIO(png)).convert("L").filter(ImageFilter.MedianFilter(OCR_DESPECKLE))
    angle = _skew_angle(img)
    if angle:
        img = img.rotate(angle, resample=Image.BICUBIC, fillcolor=255)
    out = io.BytesIO()
    img.save(out, "PNG")
    return out.getvalue()


def _tesseract(png: bytes) -> str:
    cmd = [TESSERACT_CMD, "stdin", "stdout", "-l", TESSERACT_LANGS, "--psm", TESSERACT_PSM]
    if TESSDATA_DIR:
        cmd += ["--tessdata-dir", TESSDATA_DIR]
    try:
        r = subprocess.run(cmd, input=png, capture_output=True, timeout=180)
    except (OSError, subprocess.TimeoutExpired) as e:
        raise HTTPException(500, f"OCR engine failed: {e}")
    if r.returncode != 0:
        raise HTTPException(500, f"OCR engine failed: {r.stderr.decode(errors='replace')[:300]}")
    return r.stdout.decode("utf-8", errors="replace")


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
                         else ocr_paragraphs(_ocr_page(page), mask))
    return build_docx(name, pages)


def extract(name: str, data: bytes) -> dict:
    doc, kind = _open(name, data)
    with doc:
        pages = []
        for page in doc:
            text = page.get_text() if kind == "pdf" else ""
            pages.append(text if len(text.strip()) >= MIN_TEXT_CHARS else _ocr_page(page))
        return {
            "file_name": name,
            "sha256_hash": hashlib.sha256(data).hexdigest(),
            "cleaned_text": clean(pages),
            "lines": numbered_lines(pages),
            "page_count": doc.page_count,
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


@app.get("/health")
def health() -> dict:
    return {"status": "ok"}
