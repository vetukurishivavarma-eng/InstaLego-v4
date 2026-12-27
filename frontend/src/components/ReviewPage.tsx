import { useEffect, useState } from "react";
import { AlertTriangle, BadgeCheck, Gavel, Loader2, Plus, Trash2 } from "lucide-react";
import { api, type OpinionSection, type Review } from "../api";
import { fmt } from "./ChainOfTitle";
import LineReader from "./LineReader";

/** The named advocate's page: read the documents, edit the draft opinion and requisitions, then approve with the declaration. */
export default function ReviewPage({ token }: { token: string }) {
  const [review, setReview] = useState<Review | null>(null);
  const [opinion, setOpinion] = useState<OpinionSection[]>([]);
  const [requisitions, setRequisitions] = useState<string[]>([]);
  const [confirm, setConfirm] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    api.review(token).then((r) => { setReview(r); setOpinion(r.opinion ?? []); setRequisitions(r.requisitions ?? []); })
      .catch((e) => setError((e as Error).message));
  }, [token]);

  async function approve() {
    setSaving(true);
    setError(null);
    try {
      const r = await api.approve(token, { opinion, requisitions, confirm });
      setReview(r);
      setConfirm(false);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setSaving(false);
    }
  }

  if (!review) return <main className="mx-auto max-w-4xl px-4 py-10 text-sm">{error ?? <Loader2 className="h-5 w-5 animate-spin" aria-label="Loading" />}</main>;
  const a = review.advocate;
  return (
    <main className="mx-auto max-w-4xl space-y-5 px-4 py-6">
      <section className="rounded-xl border border-rule bg-card p-5">
        <div className="flex items-center gap-2"><Gavel className="h-5 w-5 text-navy" aria-hidden /><h1 className="text-xl font-semibold">Review and approve the title opinion</h1></div>
        <p className="mt-1 text-sm text-muted">For {a.name}, Advocate (Enrolment {a.enrolment}). The draft below was prepared with AI from copies of the documents. Edit anything you disagree with. Your name goes on the opinion only when you approve it.</p>
        {a.approved_at && <p className="mt-3 flex items-center gap-2 rounded-md bg-clear/10 px-3 py-2 text-sm text-clear"><BadgeCheck className="h-4 w-4" aria-hidden /> You approved this opinion on {fmt(a.approved_at)}. Approving again replaces it with your latest edits.</p>}
        <p className="mt-3 text-sm">Status found by the checks: <span className="font-semibold">{review.status}</span> · risk {review.risk_score}/100</p>
        {review.critical_red_flags && review.critical_red_flags.length > 0 && (
          <ul className="mt-2 space-y-1">
            {review.critical_red_flags.map((f) => <li key={f} className="flex gap-2 text-sm"><AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-defect" aria-hidden />{f}</li>)}
          </ul>
        )}
      </section>

      <LineReader caseId={review.case_id} refresh={0} />

      <section className="space-y-4 rounded-xl border border-rule bg-card p-5">
        <h2 className="text-lg font-semibold">Opinion</h2>
        {opinion.map((s, i) => (
          <div key={i} className="space-y-1">
            <input value={s.heading} onChange={(e) => setOpinion(opinion.map((x, j) => (j === i ? { ...x, heading: e.target.value } : x)))}
              className="w-full rounded-md border border-rule px-2 py-1 font-semibold" aria-label={`Section ${i + 1} heading`} />
            <textarea value={s.body} rows={Math.min(14, Math.max(4, Math.ceil(s.body.length / 90)))}
              onChange={(e) => setOpinion(opinion.map((x, j) => (j === i ? { ...x, body: e.target.value } : x)))}
              className="w-full rounded-md border border-rule px-2 py-1.5 text-sm leading-relaxed" aria-label={`Section ${i + 1} text`} />
          </div>
        ))}
        <h2 className="pt-2 text-lg font-semibold">Requisitions</h2>
        <ul className="space-y-1.5">
          {requisitions.map((r, i) => (
            <li key={i} className="flex gap-2">
              <input value={r} onChange={(e) => setRequisitions(requisitions.map((x, j) => (j === i ? e.target.value : x)))} className="min-w-0 flex-1 rounded-md border border-rule px-2 py-1 text-sm" aria-label={`Requisition ${i + 1}`} />
              <button type="button" onClick={() => setRequisitions(requisitions.filter((_, j) => j !== i))} aria-label="Remove requisition" className="rounded-md border border-rule px-2"><Trash2 className="h-4 w-4" /></button>
            </li>
          ))}
        </ul>
        <button type="button" onClick={() => setRequisitions([...requisitions, ""])} className="inline-flex items-center gap-1 text-sm text-navy"><Plus className="h-4 w-4" aria-hidden /> Add requisition</button>

        <label className="flex items-start gap-2 rounded-md bg-paper p-3 text-sm">
          <input type="checkbox" checked={confirm} onChange={(e) => setConfirm(e.target.checked)} className="mt-1 accent-navy" />
          <span>{review.declaration}</span>
        </label>
        {error && <p className="text-sm text-defect" role="alert">{error}</p>}
        <button type="button" disabled={!confirm || saving} onClick={approve}
          className="rounded-lg bg-navy px-5 py-2.5 text-sm font-medium text-white disabled:opacity-50">
          {saving ? "Approving…" : `Approve and sign as ${a.name}`}
        </button>
      </section>
    </main>
  );
}
