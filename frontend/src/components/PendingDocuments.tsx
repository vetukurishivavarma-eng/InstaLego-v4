import { useState } from "react";
import { Check, ChevronDown, ClipboardList, Copy, FileCheck2, Lock, MessageCircle, MinusCircle, Upload } from "lucide-react";
import { api, type CaseView, type ChecklistItem, type ChecklistStatus } from "../api";

const PRIORITY_STYLE: Record<string, string> = {
  Critical: "bg-defect/10 text-defect",
  Important: "bg-cond/10 text-cond",
  "If applicable": "bg-paper text-ink/70",
  Normal: "bg-paper text-ink/70",
};

/** Every document the opinion still needs, ticked automatically by uploads and by hand by the owner. */
export default function PendingDocuments({ view, onChange, onUnlock }: { view: CaseView; onChange: (v: CaseView) => void; onUnlock: () => void }) {
  const p = view.pending_documents;
  const [onlyPending, setOnlyPending] = useState(true);
  const [open, setOpen] = useState<string | null>(null);
  const [saving, setSaving] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  if (!p) return null;

  async function mark(item: ChecklistItem, status: ChecklistStatus, note?: string) {
    setSaving(item.key);
    setError(null);
    try {
      onChange(await api.mark(view.case_id, item.key, status, note ?? item.note ?? ""));
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setSaving(null);
    }
  }

  const groups: [string, ChecklistItem[]][] = [];
  for (const i of p.items) {
    if (onlyPending && i.status !== "pending") continue;
    const g = groups.find(([name]) => name === i.group);
    if (g) g[1].push(i); else groups.push([i.group, [i]]);
  }
  const done = p.total - p.pending;
  const pct = p.total ? Math.round((done / p.total) * 100) : 0;

  return (
    <section className="rounded-xl border border-rule bg-card p-5" aria-labelledby="pending-title">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex items-center gap-2">
          <ClipboardList className="h-5 w-5 text-navy" aria-hidden />
          <div>
            <h2 id="pending-title" className="text-lg font-semibold">Pending documents</h2>
            <p className="text-sm text-muted">
              {p.pending === 0 ? "Every document is in." : <><span className="font-medium text-ink">{p.pending} still needed</span>{p.critical_pending > 0 && <>, <span className="font-medium text-defect">{p.critical_pending} critical</span></>}. The opinion stays a draft until they are checked.</>}
            </p>
          </div>
        </div>
        <label className="flex items-center gap-2 text-sm">
          <input type="checkbox" checked={onlyPending} onChange={(e) => setOnlyPending(e.target.checked)} className="accent-navy" />
          Show pending only
        </label>
      </div>

      <div className="mt-3" aria-label={`${done} of ${p.total} dealt with`}>
        <div className="h-2 overflow-hidden rounded-full bg-paper"><div className="h-full rounded-full bg-clear transition-all" style={{ width: `${pct}%` }} /></div>
        <p className="mt-1 text-xs text-muted">{p.received} received · {p.total - p.pending - p.received} not applicable · {p.pending} pending, of {p.total}</p>
      </div>

      {p.pending > 0 && <AskOnWhatsApp view={view} />}

      {p.raised_locked > 0 && (
        <button type="button" onClick={onUnlock} className="mt-3 flex w-full items-center gap-2 rounded-lg border border-navy/30 bg-navy/5 px-3 py-2 text-left text-sm">
          <Lock className="h-4 w-4 shrink-0 text-navy" aria-hidden />
          <span><span className="font-medium">{p.raised_locked} more document{p.raised_locked === 1 ? "" : "s"}</span> found missing in your papers. Unlock the report to add {p.raised_locked === 1 ? "it" : "them"} here.</span>
        </button>
      )}
      {error && <p className="mt-2 text-sm text-defect" role="alert">{error}</p>}

      <div className="mt-4 space-y-4">
        {groups.length === 0 && <p className="text-sm text-muted">Nothing pending. Untick “Show pending only” to see the full list.</p>}
        {groups.map(([name, items]) => (
          <div key={name}>
            <h3 className="mb-1.5 text-xs font-semibold uppercase tracking-wide text-ink/60">{name}</h3>
            <ul className="divide-y divide-rule rounded-lg border border-rule">
              {items.map((i) => (
                <li key={i.key} className={`px-3 py-2.5 ${i.status !== "pending" ? "bg-paper/60" : ""}`}>
                  <div className="flex items-start gap-3">
                    <StatusIcon status={i.status} />
                    <div className="min-w-0 flex-1">
                      <button type="button" onClick={() => setOpen(open === i.key ? null : i.key)} aria-expanded={open === i.key}
                        className="flex w-full items-start justify-between gap-2 text-left">
                        <span className={`text-sm ${i.status === "pending" ? "font-medium" : "text-ink/70"}`}>{i.title}</span>
                        <ChevronDown className={`mt-0.5 h-4 w-4 shrink-0 text-muted transition ${open === i.key ? "rotate-180" : ""}`} aria-hidden />
                      </button>
                      <div className="mt-1 flex flex-wrap items-center gap-1.5 text-xs">
                        <span className={`rounded px-1.5 py-0.5 font-medium ${PRIORITY_STYLE[i.priority] ?? PRIORITY_STYLE.Normal}`}>{i.priority}</span>
                        {i.status === "received" && i.source === "uploaded" && i.matched_file && (
                          <span className="inline-flex items-center gap-1 text-clear"><FileCheck2 className="h-3 w-3" aria-hidden />from {i.matched_file}</span>
                        )}
                        {i.note && <span className="text-muted">· {i.note}</span>}
                      </div>
                      {open === i.key && (
                        <div className="mt-2 space-y-2 rounded-md bg-paper p-2.5 text-xs">
                          <p><span className="font-medium">Why: </span>{i.why}</p>
                          <p><span className="font-medium">Where to get it: </span>{i.where}</p>
                          <NoteBox item={i} disabled={saving === i.key} onSave={(note) => mark(i, i.status, note)} />
                        </div>
                      )}
                    </div>
                  </div>
                  <div className="mt-2 flex flex-wrap gap-1.5 pl-8" role="group" aria-label={`Status of ${i.title}`}>
                    <Choice on={i.status === "received"} disabled={saving === i.key} onClick={() => mark(i, "received")}>Received</Choice>
                    <Choice on={i.status === "not_applicable"} disabled={saving === i.key} onClick={() => mark(i, "not_applicable")}>Not applicable</Choice>
                    <Choice on={i.status === "pending"} disabled={saving === i.key} onClick={() => mark(i, "pending")}>Pending</Choice>
                    {i.status === "pending" && (
                      <button type="button" onClick={() => document.getElementById("uploader")?.scrollIntoView({ behavior: "smooth" })}
                        className="inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs font-medium text-navy hover:bg-navy/5">
                        <Upload className="h-3 w-3" aria-hidden /> Upload it
                      </button>
                    )}
                  </div>
                </li>
              ))}
            </ul>
          </div>
        ))}
      </div>
      <p className="mt-3 text-xs text-muted">Uploaded files tick their item automatically. You can change any tick. The list follows usual Andhra Pradesh and Telangana practice; your advocate may ask for more.</p>
    </section>
  );
}

function StatusIcon({ status }: { status: ChecklistStatus }) {
  if (status === "received") return <span className="mt-0.5 flex h-5 w-5 shrink-0 items-center justify-center rounded-full bg-clear text-white"><Check className="h-3.5 w-3.5" aria-label="Received" /></span>;
  if (status === "not_applicable") return <MinusCircle className="mt-0.5 h-5 w-5 shrink-0 text-muted" aria-label="Not applicable" />;
  return <span className="mt-0.5 h-5 w-5 shrink-0 rounded-full border-2 border-rule" aria-label="Pending" />;
}

function Choice({ on, disabled, onClick, children }: { on: boolean; disabled: boolean; onClick: () => void; children: string }) {
  return (
    <button type="button" aria-pressed={on} disabled={disabled || on} onClick={onClick}
      className={`rounded-md border px-2 py-1 text-xs ${on ? "border-navy bg-navy text-white" : "border-rule hover:border-navy/50"} disabled:cursor-default`}>
      {children}
    </button>
  );
}

function NoteBox({ item, disabled, onSave }: { item: ChecklistItem; disabled: boolean; onSave: (note: string) => void }) {
  const [note, setNote] = useState(item.note ?? "");
  return (
    <form className="flex gap-1.5" onSubmit={(e) => { e.preventDefault(); onSave(note); }}>
      <label className="sr-only" htmlFor={`note-${item.key}`}>Note for {item.title}</label>
      <input id={`note-${item.key}`} value={note} maxLength={300} placeholder="Note, e.g. asked seller on 2 Jan"
        onChange={(e) => setNote(e.target.value)} className="min-w-0 flex-1 rounded border border-rule bg-card px-2 py-1" />
      <button type="submit" disabled={disabled || note === (item.note ?? "")} className="rounded border border-navy px-2 py-1 font-medium text-navy disabled:opacity-40">Save</button>
    </form>
  );
}

const RANK: Record<string, number> = { Critical: 0, Important: 1, "If applicable": 2, Normal: 3 };

/** One message listing what is still needed, with a private upload link, sent from the user's own WhatsApp. */
function AskOnWhatsApp({ view }: { view: CaseView }) {
  const [phone, setPhone] = useState("");
  const [link, setLink] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const items = (view.pending_documents?.items ?? []).filter((i) => i.status === "pending" && i.priority !== "If applicable")
    .sort((a, b) => (RANK[a.priority] ?? 9) - (RANK[b.priority] ?? 9));

  async function uploadLink() {
    if (link) return link;
    const { token } = await api.share(view.case_id);
    const url = `${location.origin}${location.pathname}#/send/${token}`;
    setLink(url);
    return url;
  }

  function message(url: string) {
    const lines = items.slice(0, 20).map((i, n) => `${n + 1}. ${i.title}`);
    const more = items.length > 20 ? `\n...and ${items.length - 20} more on the link.` : "";
    return `Namaste. For the legal verification of the property, please send these documents:\n\n${lines.join("\n")}${more}\n\n`
      + `Upload them here (clear photos or PDFs): ${url}\nOr reply on WhatsApp with clear photos. Thank you.`;
  }

  async function send() {
    setError(null);
    try {
      const text = message(await uploadLink());
      const digits = phone.replace(/\D/g, "");
      const to = digits.length === 10 ? `91${digits}` : digits;
      window.open(`https://wa.me/${to}?text=${encodeURIComponent(text)}`, "_blank", "noopener");
    } catch (e) {
      setError((e as Error).message);
    }
  }

  async function copy() {
    setError(null);
    try {
      await navigator.clipboard.writeText(message(await uploadLink()));
      setCopied(true);
    } catch (e) {
      setError((e as Error).message);
    }
  }

  return (
    <div className="mt-3 rounded-lg border border-[#25D366]/40 bg-[#25D366]/5 p-3">
      <p className="flex items-center gap-2 text-sm font-medium"><MessageCircle className="h-4 w-4 text-[#128C7E]" aria-hidden /> Ask for the {items.length} pending documents on WhatsApp</p>
      <p className="mt-0.5 text-xs text-muted">The message lists them and includes a private upload link. The link shows only this list: never the report or its findings.</p>
      <div className="mt-2 flex flex-wrap gap-2">
        <label className="sr-only" htmlFor="wa-phone">Seller's WhatsApp number</label>
        <input id="wa-phone" inputMode="tel" placeholder="Seller's number (optional)" value={phone} onChange={(e) => setPhone(e.target.value)}
          className="min-w-0 flex-1 rounded-md border border-rule bg-card px-2 py-1.5 text-sm" />
        <button type="button" onClick={send} className="inline-flex items-center gap-1.5 rounded-md bg-[#128C7E] px-3 py-1.5 text-sm font-medium text-white">
          <MessageCircle className="h-4 w-4" aria-hidden /> Send on WhatsApp
        </button>
        <button type="button" onClick={copy} className="inline-flex items-center gap-1.5 rounded-md border border-rule bg-card px-3 py-1.5 text-sm">
          <Copy className="h-4 w-4" aria-hidden /> {copied ? "Copied" : "Copy message"}
        </button>
      </div>
      {link && (
        <p className="mt-2 text-xs text-muted">
          Upload link: <span className="break-all">{link}</span>{" "}
          <button type="button" className="text-navy underline" onClick={async () => { await api.unshare(view.case_id); setLink(null); setCopied(false); }}>Withdraw link</button>
        </p>
      )}
      {error && <p className="mt-1 text-xs text-defect" role="alert">{error}</p>}
    </div>
  );
}
