import { useState } from "react";
import { BadgeCheck, Copy, Gavel, Send } from "lucide-react";
import { api, type CaseView } from "../api";
import { fmt } from "./ChainOfTitle";

/** The case owner names any advocate; the site gives a private link to send them. Their name goes on the opinion only once they approve it. */
export default function AdvocatePanel({ view, onChange }: { view: CaseView; onChange: (v: CaseView) => void }) {
  const a = view.advocate;
  const [editing, setEditing] = useState(!a);
  const [form, setForm] = useState({ name: a?.name ?? "", enrolment: a?.enrolment ?? "", address: a?.address ?? "" });
  const [error, setError] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  const link = a?.review_token ? `${location.origin}${location.pathname}#/review/${a.review_token}` : null;

  async function save() {
    setError(null);
    try {
      onChange(await api.nameAdvocate(view.case_id, form));
      setEditing(false);
    } catch (e) {
      setError((e as Error).message);
    }
  }

  return (
    <section className="rounded-xl border border-rule bg-card p-5">
      <div className="flex items-center gap-2">
        <Gavel className="h-5 w-5 text-navy" aria-hidden />
        <h2 className="text-lg font-semibold">Advocate's opinion</h2>
      </div>
      <p className="mt-1 text-sm text-muted">Name the advocate who will give the opinion. They get a private link to review, edit and approve it. Their name appears on the report only after they approve; until then it is a draft.</p>

      {editing ? (
        <form className="mt-3 grid gap-2 sm:grid-cols-2" onSubmit={(e) => { e.preventDefault(); save(); }}>
          <label className="text-sm">Advocate's full name
            <input required value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} className="mt-1 w-full rounded-md border border-rule px-2 py-1.5" />
          </label>
          <label className="text-sm">Bar Council enrolment no.
            <input required value={form.enrolment} placeholder="AP/1234/2010" onChange={(e) => setForm({ ...form, enrolment: e.target.value })} className="mt-1 w-full rounded-md border border-rule px-2 py-1.5" />
          </label>
          <label className="text-sm sm:col-span-2">Office address (printed on the opinion)
            <input value={form.address} onChange={(e) => setForm({ ...form, address: e.target.value })} className="mt-1 w-full rounded-md border border-rule px-2 py-1.5" />
          </label>
          {a && <p className="text-xs text-cond sm:col-span-2">Saving issues a new link and withdraws any approval already given.</p>}
          <div className="flex gap-2 sm:col-span-2">
            <button type="submit" className="inline-flex items-center gap-1.5 rounded-md bg-navy px-3 py-1.5 text-sm font-medium text-white"><Send className="h-4 w-4" aria-hidden /> Create review link</button>
            {a && <button type="button" onClick={() => setEditing(false)} className="rounded-md border border-rule px-3 py-1.5 text-sm">Cancel</button>}
          </div>
          {error && <p className="text-sm text-defect sm:col-span-2" role="alert">{error}</p>}
        </form>
      ) : a && (
        <div className="mt-3 space-y-3 text-sm">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span><span className="font-medium">{a.name}</span> · Enrolment {a.enrolment}</span>
            <button type="button" onClick={() => setEditing(true)} className="text-xs text-navy underline">Change advocate</button>
          </div>
          {a.approved_at ? (
            <p className="flex items-center gap-2 rounded-md bg-clear/10 px-3 py-2 text-clear"><BadgeCheck className="h-4 w-4" aria-hidden /> Approved by {a.name} on {fmt(a.approved_at)}. The opinion and PDF now carry their name and their text.</p>
          ) : (
            <p className="rounded-md bg-cond/10 px-3 py-2 text-cond">Waiting for {a.name} to review and approve. Send them this link:</p>
          )}
          {link && !a.approved_at && (
            <div className="flex items-center gap-2">
              <input readOnly value={link} className="min-w-0 flex-1 rounded-md border border-rule bg-paper px-2 py-1.5 text-xs" onFocus={(e) => e.target.select()} />
              <button type="button" onClick={() => { navigator.clipboard?.writeText(link); setCopied(true); }}
                className="inline-flex items-center gap-1 rounded-md border border-navy px-2 py-1.5 text-xs font-medium text-navy"><Copy className="h-3.5 w-3.5" aria-hidden />{copied ? "Copied" : "Copy"}</button>
            </div>
          )}
          <p className="text-xs text-muted">Anyone with the link can approve, so send it only to the advocate.</p>
        </div>
      )}
    </section>
  );
}
