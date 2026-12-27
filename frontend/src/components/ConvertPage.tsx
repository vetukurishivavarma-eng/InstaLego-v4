import { useState } from "react";
import { Download, FileText, Loader2, Upload } from "lucide-react";

/** Standalone tool: a legal PDF (typed or scanned, Telugu or English) in, an editable Word file with the INSTALEGO mark out. */
export default function ConvertPage() {
  const [file, setFile] = useState<File | null>(null);
  const [mask, setMask] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<{ url: string; name: string } | null>(null);

  async function convert() {
    if (!file) return;
    setBusy(true);
    setError(null);
    setDone(null);
    const form = new FormData();
    form.append("file", file);
    form.append("mask", String(mask));
    try {
      const res = await fetch("/api/convert/word", { method: "POST", body: form });
      if (!res.ok) {
        const body = await res.json().catch(() => null);
        throw new Error(body?.error ?? `Conversion failed (${res.status})`);
      }
      const name = file.name.replace(/\.(pdf|jpe?g|png)$/i, "") + " - INSTALEGO.docx";
      const url = URL.createObjectURL(await res.blob());
      setDone({ url, name });
      const a = document.createElement("a");
      a.href = url;
      a.download = name;
      a.click();
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className="mx-auto max-w-2xl px-4 py-8">
      <section className="rounded-xl border border-rule bg-card p-6">
        <div className="flex items-center gap-2">
          <FileText className="h-5 w-5 text-navy" aria-hidden />
          <h1 className="text-xl font-semibold">PDF to Word for legal documents</h1>
        </div>
        <p className="mt-1 text-sm text-muted">
          Sale deeds, ECs, pattas, loan papers, court orders: typed or scanned, Telugu or English. You get an editable Word file
          marked INSTALEGO on every page. Your file is not saved.
        </p>

        <label className={`mt-5 flex cursor-pointer flex-col items-center justify-center gap-2 rounded-lg border-2 border-dashed px-4 py-8 text-center text-sm transition
          ${file ? "border-navy/60 bg-navy/5" : "border-rule hover:border-navy/40"}`}>
          <Upload className="h-6 w-6 text-navy" aria-hidden />
          {file ? <span className="font-medium">{file.name} · {(file.size / 1048576).toFixed(1)} MB</span>
            : <span>Choose a PDF, JPG or PNG (up to 25 MB, 40 pages)</span>}
          <input type="file" accept=".pdf,.jpg,.jpeg,.png" className="sr-only"
            onChange={(e) => { setFile(e.target.files?.[0] ?? null); setDone(null); setError(null); }} />
        </label>

        <label className="mt-4 flex items-start gap-2 text-sm">
          <input type="checkbox" checked={mask} onChange={(e) => setMask(e.target.checked)} className="mt-1 accent-navy" />
          <span>Hide Aadhaar, PAN and phone numbers in the Word file <span className="text-muted">(show only the last 4 digits)</span></span>
        </label>

        <button type="button" disabled={!file || busy} onClick={convert}
          className="mt-5 inline-flex items-center gap-2 rounded-lg bg-navy px-5 py-2.5 text-sm font-medium text-white disabled:opacity-50">
          {busy ? <><Loader2 className="h-4 w-4 animate-spin" aria-hidden /> Converting… scanned pages take about 10 seconds each</>
            : "Convert to Word"}
        </button>

        {error && <p className="mt-3 text-sm text-defect" role="alert">{error}</p>}
        {done && (
          <p className="mt-4 flex flex-wrap items-center gap-2 rounded-md bg-clear/10 px-3 py-2 text-sm text-clear" role="status">
            Done.
            <a href={done.url} download={done.name} className="inline-flex items-center gap-1 font-medium underline">
              <Download className="h-4 w-4" aria-hidden /> {done.name}
            </a>
          </p>
        )}
        <p className="mt-5 text-xs text-muted">
          Scanned pages are read by machine (OCR). Check names, survey numbers, amounts and dates against the original before you use the Word file.
        </p>
      </section>
    </main>
  );
}
