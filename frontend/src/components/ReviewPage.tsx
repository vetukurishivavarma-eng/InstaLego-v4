import { useEffect, useState } from "react";
import { AlertTriangle, BadgeCheck, Gavel, Loader2, Plus, Trash2 } from "lucide-react";
import { api, type OpinionSection, type Review, type Tir } from "../api";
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
  const [tir, setTir] = useState<Tir | null>(null);
  const [tirEdits, setTirEdits] = useState<Record<string, string>>({});
  const [tirBusy, setTirBusy] = useState(false);

  useEffect(() => {
    api.review(token).then((r) => { setReview(r); setOpinion(r.opinion ?? []); setRequisitions(r.requisitions ?? []); })
      .catch((e) => setError((e as Error).message));
  }, [token]);

  async function approve() {
    setSaving(true);
    setError(null);
    try {
      if (Object.keys(tirEdits).length > 0) { setTir(await api.editReviewTir(token, tirEdits)); setTirEdits({}); }
      const r = await api.approve(token, { opinion, requisitions, confirm });
      if (tir) setTir(await api.reviewTir(token));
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

      <TirEditor tir={tir} edits={tirEdits} busy={tirBusy} onEdit={(k, v) => setTirEdits({ ...tirEdits, [k]: v })}
        onOpen={async () => { setTirBusy(true); try { setTir(await api.reviewTir(token)); } catch (e) { setError((e as Error).message); } finally { setTirBusy(false); } }}
        onSave={async () => { setTirBusy(true); try { setTir(await api.editReviewTir(token, tirEdits)); setTirEdits({}); } catch (e) { setError((e as Error).message); } finally { setTirBusy(false); } }} />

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

const TEXTS: [string, string][] = [
  ["flow_of_title", "Flow of title"], ["schedule", "Schedule of the property"], ["c1_ec_period", "C-1: EC period (from ... to ...)"],
  ["c1_encumbrances", "C-1: subsisting charges, if any"], ["c1_minor", "C-1: minor's interest"], ["c1_owner", "C-1: title holder(s)"],
  ["c1_reasons", "C-1: if not certified, why"],
];

/** The SBI Title Investigation Report, every answer editable. It is signed together with the opinion. */
function TirEditor({ tir, edits, busy, onEdit, onOpen, onSave }: {
  tir: Tir | null; edits: Record<string, string>; busy: boolean;
  onEdit: (key: string, value: string) => void; onOpen: () => void; onSave: () => void;
}) {
  if (!tir)
    return (
      <section className="rounded-xl border border-rule bg-card p-5">
        <h2 className="text-lg font-semibold">SBI Title Investigation Report</h2>
        <p className="mt-1 text-sm text-muted">The bank's format, drafted from these documents. Edit any answer; it is approved together with the opinion.</p>
        <button type="button" onClick={onOpen} disabled={busy} className="mt-3 inline-flex items-center gap-2 rounded-md border border-navy px-3 py-1.5 text-sm font-medium text-navy disabled:opacity-50">
          {busy && <Loader2 className="h-4 w-4 animate-spin" aria-hidden />} {busy ? "Drafting… up to a minute" : "Open the SBI report"}
        </button>
      </section>
    );
  const value = (k: string, fallback: string) => edits[k] ?? fallback;
  const texts = tir as unknown as Record<string, string>;
  const dirty = Object.keys(edits).length;
  return (
    <section className="space-y-3 rounded-xl border border-rule bg-card p-5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-lg font-semibold">SBI Title Investigation Report</h2>
        <button type="button" onClick={onSave} disabled={busy || dirty === 0} className="rounded-md bg-navy px-3 py-1.5 text-sm font-medium text-white disabled:opacity-40">
          {busy ? "Saving…" : dirty ? `Save ${dirty} change${dirty === 1 ? "" : "s"}` : "Saved"}
        </button>
      </div>
      <p className="text-sm text-muted">{tir.to_verify} answers still say “to be verified”. Bank details (points 1, 2(a) and 4) are filled by the case owner.{tir.approved ? " Saving changes withdraws your approval until you approve again." : ""}</p>
      <label className="flex items-center gap-2 text-sm">
        <input type="checkbox" className="accent-navy" checked={value("c1_status", tir.c1_status) === "certified"}
          onChange={(e) => onEdit("c1_status", e.target.checked ? "certified" : "not_certified")} />
        Issue the Annexure C-1 certificate of clear and marketable title
      </label>
      <ol className="space-y-2">
        {tir.rows.map((r) => (
          <li key={r.key} className="rounded-md bg-paper p-2.5">
            <p className="text-xs text-ink/70">{r.section === "X" ? "Annexure " : ""}{r.no} {r.question}</p>
            {r.from_details ? <p className="mt-1 text-sm">{r.answer}</p> : (
              <textarea value={value(r.key, r.answer)} onChange={(e) => onEdit(r.key, e.target.value)} rows={Math.min(6, Math.max(2, Math.ceil(r.answer.length / 80)))}
                aria-label={`Answer to ${r.section === "X" ? "annexure " : ""}point ${r.no || r.key}`}
                className="mt-1 w-full rounded-md border border-rule bg-card px-2 py-1 text-sm" />
            )}
          </li>
        ))}
      </ol>
      {TEXTS.map(([k, label]) => (
        <label key={k} className="block text-sm font-medium">{label}
          <textarea value={value(k, texts[k] ?? "")} onChange={(e) => onEdit(k, e.target.value)} rows={k === "flow_of_title" ? 8 : 3}
            className="mt-1 w-full rounded-md border border-rule px-2 py-1 text-sm font-normal" />
        </label>
      ))}
    </section>
  );
}
