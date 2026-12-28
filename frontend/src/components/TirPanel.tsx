import { useState } from "react";
import { BadgeCheck, Download, FileText, Loader2, RefreshCw } from "lucide-react";
import { api, type CaseView, type Tir, type TirDetails } from "../api";

const FIELDS: [keyof TirDetails, string, string][] = [
  ["branch", "Branch / office seeking opinion", "State Bank of India, SME Branch, Visakhapatnam"],
  ["reference", "Reference no. and date of the bank's letter", "Ref/2026/123 dt. 28-12-2026"],
  ["borrower", "Name of the borrower", "As in the loan application"],
  ["loan_type", "Type of loan", "Term loan / Home loan / CC"],
  ["loan_value", "Value of loan (Rs. in crores)", "1.20"],
  ["place", "Place", "Visakhapatnam"],
];

/** The case owner's side of the SBI Title Investigation Report: the bank's details, the AI draft's progress, and the Word file. */
export default function TirPanel({ view }: { view: CaseView }) {
  const [tir, setTir] = useState<Tir | null>(null);
  const [form, setForm] = useState<TirDetails>({});
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function run(label: string, task: () => Promise<Tir>) {
    setBusy(label);
    setError(null);
    try {
      const t = await task();
      setTir(t);
      setForm(t.details ?? {});
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(null);
    }
  }

  return (
    <section className="rounded-xl border border-rule bg-card p-5" aria-labelledby="tir-title">
      <div className="flex items-center gap-2">
        <FileText className="h-5 w-5 text-navy" aria-hidden />
        <h2 id="tir-title" className="text-lg font-semibold">SBI format: Title Investigation Report</h2>
      </div>
      <p className="mt-1 text-sm text-muted">Annexure-B (39 points), list of documents, flow of title and flow chart, Annexure C-1 certificate, schedule and the Annexure to TIR, drafted from this case. Your advocate edits and approves it with the opinion; until then the Word file is marked DRAFT.</p>

      {!tir ? (
        <button type="button" disabled={busy !== null} onClick={() => run("Drafting the report", () => api.tir(view.case_id))}
          className="mt-3 inline-flex items-center gap-2 rounded-lg bg-navy px-4 py-2 text-sm font-medium text-white disabled:opacity-60">
          {busy ? <Loader2 className="h-4 w-4 animate-spin" aria-hidden /> : <FileText className="h-4 w-4" aria-hidden />}
          {busy ? "Drafting the report… up to a minute" : "Prepare the SBI report"}
        </button>
      ) : (
        <div className="mt-3 space-y-3">
          {tir.approved ? (
            <p className="flex items-center gap-2 rounded-md bg-clear/10 px-3 py-2 text-sm text-clear"><BadgeCheck className="h-4 w-4" aria-hidden /> Approved by {tir.advocate?.name}. The Word file carries their name and letterhead.</p>
          ) : (
            <p className="rounded-md bg-cond/10 px-3 py-2 text-sm text-cond">Draft: {tir.answered} points answered, {tir.to_verify} marked “to be verified”. {view.advocate ? `Waiting for ${view.advocate.name} to review it.` : "Name your advocate below to have it reviewed."}</p>
          )}
          {tir.draft_error && <p className="text-sm text-cond">{tir.draft_error}</p>}

          <form className="grid gap-2 sm:grid-cols-2" onSubmit={(e) => { e.preventDefault(); run("Saving", () => api.tirDetails(view.case_id, form)); }}>
            {FIELDS.map(([k, label, ph]) => (
              <label key={k} className="text-sm">{label}
                <input value={form[k] ?? ""} placeholder={ph} maxLength={300} onChange={(e) => setForm({ ...form, [k]: e.target.value })}
                  className="mt-1 w-full rounded-md border border-rule px-2 py-1.5" />
              </label>
            ))}
            {tir.approved && <p className="text-xs text-cond sm:col-span-2">Changing these withdraws the advocate's approval: they sign these details too.</p>}
            <div className="flex flex-wrap gap-2 sm:col-span-2">
              <button type="submit" disabled={busy !== null} className="rounded-md border border-navy px-3 py-1.5 text-sm font-medium text-navy disabled:opacity-50">Save bank details</button>
              <a href={api.tirWordUrl(view.case_id)} className="inline-flex items-center gap-1.5 rounded-md bg-navy px-3 py-1.5 text-sm font-medium text-white">
                <Download className="h-4 w-4" aria-hidden /> Download Word{tir.approved ? "" : " (draft)"}
              </a>
              {!tir.approved && (
                <button type="button" disabled={busy !== null} onClick={() => run("Redrafting", () => api.tirRedraft(view.case_id))}
                  className="inline-flex items-center gap-1.5 rounded-md border border-rule px-3 py-1.5 text-sm disabled:opacity-50">
                  <RefreshCw className={`h-4 w-4 ${busy === "Redrafting" ? "animate-spin" : ""}`} aria-hidden /> Redraft with AI
                </button>
              )}
            </div>
          </form>
          <details className="text-sm">
            <summary className="cursor-pointer text-navy">Preview the answers</summary>
            <ol className="mt-2 max-h-96 space-y-2 overflow-y-auto pr-1">
              {tir.rows.filter((r) => r.section === "B").map((r) => (
                <li key={r.key} className="rounded-md bg-paper p-2">
                  <p className="text-xs text-muted">{r.no} {r.question}</p>
                  <p className={r.answer.includes("To be verified") ? "text-cond" : ""}>{r.answer}</p>
                </li>
              ))}
            </ol>
          </details>
        </div>
      )}
      {error && <p className="mt-2 text-sm text-defect" role="alert">{error}</p>}
    </section>
  );
}
