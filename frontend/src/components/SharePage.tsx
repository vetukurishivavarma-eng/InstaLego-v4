import { useEffect, useState } from "react";
import { CheckCircle2, FileUp, Loader2 } from "lucide-react";
import { api, type SharedRequest } from "../api";
import Uploader, { type Staged } from "./Uploader";

/** What the seller or owner opens from WhatsApp: the documents asked for, and a place to upload them. Nothing else from the case. */
export default function SharePage({ token }: { token: string }) {
  const [req, setReq] = useState<SharedRequest | null>(null);
  const [busy, setBusy] = useState(false);
  const [sent, setSent] = useState(0);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => { api.shared(token).then(setReq).catch((e) => setError((e as Error).message)); }, [token]);

  async function upload(files: Staged[]) {
    setBusy(true);
    setError(null);
    try {
      setReq(await api.sharedUpload(token, files));
      setSent((n) => n + files.length);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  if (!req) return <main className="mx-auto max-w-2xl px-4 py-10 text-sm">{error ?? <Loader2 className="h-5 w-5 animate-spin" aria-label="Loading" />}</main>;
  return (
    <main className="mx-auto max-w-2xl space-y-5 px-4 py-6">
      <section className="rounded-xl border border-rule bg-card p-5">
        <div className="flex items-center gap-2"><FileUp className="h-5 w-5 text-navy" aria-hidden /><h1 className="text-xl font-semibold">Documents requested for legal verification</h1></div>
        <p className="mt-1 text-sm text-muted">Please upload clear photos or PDFs of the documents below. Certified copies from the Sub-Registrar are best. Aadhaar and PAN numbers are masked when the files are read.</p>
        {sent > 0 && <p className="mt-3 flex items-center gap-2 rounded-md bg-clear/10 px-3 py-2 text-sm text-clear"><CheckCircle2 className="h-4 w-4" aria-hidden /> Thank you: {sent} file{sent === 1 ? "" : "s"} received and read. The list below is updated.</p>}
        {req.pending.length === 0 ? (
          <p className="mt-4 text-sm font-medium">Nothing more is needed at the moment. Thank you.</p>
        ) : (
          <ol className="mt-4 space-y-2">
            {req.pending.map((p, i) => (
              <li key={p.title} className="flex gap-3 rounded-lg border border-rule px-3 py-2 text-sm">
                <span className="font-semibold text-navy">{i + 1}.</span>
                <span><span className="font-medium">{p.title}</span>{p.priority === "Critical" && <span className="ml-2 rounded bg-defect/10 px-1.5 py-0.5 text-xs text-defect">Required</span>}
                  <span className="block text-xs text-muted">From: {p.where}</span></span>
              </li>
            ))}
          </ol>
        )}
      </section>
      <Uploader busy={busy} hasDocuments={sent > 0} onSubmit={upload} action="Send" />
      {busy && <p className="flex items-center gap-2 text-sm" role="status"><Loader2 className="h-4 w-4 animate-spin" aria-hidden /> Reading your documents. This can take a minute or two.</p>}
      {error && <p className="text-sm text-defect" role="alert">{error}</p>}
    </main>
  );
}
