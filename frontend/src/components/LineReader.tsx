import { useEffect, useMemo, useState } from "react";
import { AlertTriangle, BadgeCheck, BookOpenText, CircleHelp, Loader2, Search } from "lucide-react";
import { api, type CaseFile, type ReadFact, type Reading } from "../api";

const KIND_LABEL: Record<string, string> = {
  heading: "Heading", party: "Party", property: "Property", amount: "Amount", date: "Date", clause: "Clause",
  obligation: "Obligation", signature: "Signature", stamp: "Stamp", boilerplate: "Boilerplate", table: "Table", other: "Text",
};
const KIND_STYLE: Record<string, string> = {
  party: "bg-navy/10 text-navy", property: "bg-clear/15 text-clear", amount: "bg-cond/15 text-cond", date: "bg-cond/15 text-cond",
  obligation: "bg-defect/10 text-defect", boilerplate: "bg-rule/60 text-muted", stamp: "bg-rule/60 text-muted",
};

/** Every line of a document beside its translation and explanation. Nothing is hidden unless the reader chooses to. */
export default function LineReader({ caseId, refresh }: { caseId: string; refresh: number }) {
  const [files, setFiles] = useState<CaseFile[]>([]);
  const [open, setOpen] = useState<number | null>(null);
  const [reading, setReading] = useState<Reading | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [poll, setPoll] = useState(0); // bumped to restart polling after Read is pressed

  useEffect(() => {
    api.files(caseId).then(setFiles).catch(() => setFiles([]));
  }, [caseId, refresh]);

  useEffect(() => {
    if (open === null) return;
    let stop = false;
    const tick = async () => {
      try {
        const r = await api.reading(caseId, open);
        if (stop) return;
        setReading(r);
        if (r.state === "running") setTimeout(tick, 3000);
        else if (r.state === "done") setFiles((fs) => fs.map((x) => (x.id === open ? { ...x, reading: "done" } : x)));
      } catch (e) {
        if (!stop) setError((e as Error).message);
      }
    };
    tick();
    return () => { stop = true; };
  }, [caseId, open, poll]);

  async function start(f: CaseFile) {
    setError(null);
    setOpen(f.id);
    try {
      setReading(await api.read(caseId, f.id));
      setPoll((p) => p + 1);
      setFiles((fs) => fs.map((x) => (x.id === f.id ? { ...x, reading: "running" } : x)));
    } catch (e) {
      setError((e as Error).message);
    }
  }

  if (files.length === 0) return null;
  return (
    <section className="rounded-xl border border-rule bg-card p-5">
      <div className="flex items-center gap-2">
        <BookOpenText className="h-5 w-5 text-navy" aria-hidden />
        <h2 className="text-lg font-semibold">Read line by line</h2>
      </div>
      <p className="mt-1 text-sm text-muted">Every line of the document as it was read, with a translation and what it means. No line is skipped: any line the AI could not explain is marked.</p>
      <ul className="mt-3 flex flex-wrap gap-2">
        {files.map((f) => (
          <li key={f.id}>
            <button type="button" onClick={() => (f.reading === "done" ? setOpen(f.id) : start(f))} disabled={!f.has_lines}
              title={f.has_lines ? undefined : "Uploaded before line reading existed: upload the file again"}
              className={`rounded-md border px-3 py-1.5 text-sm transition disabled:opacity-50
                ${open === f.id ? "border-navy bg-navy text-white" : "border-rule hover:border-navy/50"}`}>
              {f.file_name}
            </button>
          </li>
        ))}
      </ul>
      {error && <p className="mt-3 text-sm text-defect" role="alert">{error}</p>}
      {open !== null && reading && <ReadingView reading={reading} onResume={() => { const f = files.find((x) => x.id === open); if (f) start(f); }} />}
    </section>
  );
}

function ReadingView({ reading, onResume }: { reading: Reading; onResume: () => void }) {
  const [query, setQuery] = useState("");
  const [hideBoilerplate, setHideBoilerplate] = useState(false);
  const lines = reading.lines ?? [];
  const shown = useMemo(() => {
    const q = query.trim().toLowerCase();
    return lines.filter((l) => !(hideBoilerplate && (l.kind === "boilerplate" || l.kind === "stamp"))
      && (!q || [l.text, l.translation, l.explanation].some((t) => t?.toLowerCase().includes(q))));
  }, [lines, query, hideBoilerplate]);

  if (reading.state !== "done") {
    const pct = reading.total_lines ? Math.round((100 * reading.done_lines) / reading.total_lines) : 0;
    return (
      <div className="mt-4 rounded-lg bg-paper p-4 text-sm" role="status">
        {reading.state === "running" ? (
          <>
            <div className="flex items-center gap-2"><Loader2 className="h-4 w-4 animate-spin text-navy" aria-hidden />
              Reading line {reading.done_lines} of {reading.total_lines}… long documents take a few minutes on the free AI tier.</div>
            <div className="mt-2 h-2 overflow-hidden rounded bg-rule"><div className="h-full bg-navy transition-all" style={{ width: `${pct}%` }} /></div>
          </>
        ) : (
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span>{reading.message ?? `${reading.total_lines} lines ready to read.`}</span>
            {reading.state !== "unavailable" && (
              <button type="button" onClick={onResume} className="rounded-md bg-navy px-3 py-1.5 font-medium text-white">
                {reading.state === "paused" ? "Resume reading" : "Read this document"}
              </button>
            )}
          </div>
        )}
      </div>
    );
  }

  return (
    <div className="mt-4 grid gap-4 xl:grid-cols-[1fr_16rem]">
      <div className="min-w-0">
        <div className="mb-2 flex flex-wrap items-center gap-3 text-sm">
          <label className="flex flex-1 items-center gap-2 rounded-md border border-rule px-2 py-1">
            <Search className="h-4 w-4 text-muted" aria-hidden />
            <input value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Search the document" className="w-full bg-transparent outline-none" />
          </label>
          <label className="flex items-center gap-1.5"><input type="checkbox" checked={hideBoilerplate} onChange={(e) => setHideBoilerplate(e.target.checked)} /> Hide stamp/boilerplate</label>
          <span className="text-muted">{shown.length} of {lines.length} lines</span>
        </div>
        {(reading.not_explained ?? 0) > 0 && (
          <p className="mb-2 flex items-center gap-2 rounded-md bg-cond/10 px-3 py-2 text-sm text-cond">
            <AlertTriangle className="h-4 w-4" aria-hidden /> {reading.not_explained} line(s) could not be explained by the AI. They are shown below; read them yourself.
          </p>
        )}
        <ol className="divide-y divide-rule rounded-lg border border-rule">
          {shown.map((l) => (
            <li key={l.id} id={`line-${l.id}`} className={`grid gap-1 px-3 py-2 text-sm md:grid-cols-[4.5rem_1fr_1fr] md:gap-3 ${l.status === "not_explained" ? "bg-cond/5" : ""}`}>
              <div className="text-xs text-muted">p{l.page} · {l.line}
                <span className={`mt-1 block w-fit rounded px-1.5 text-[10px] font-medium ${KIND_STYLE[l.kind] ?? "bg-rule/40 text-ink/70"}`}>{KIND_LABEL[l.kind] ?? "Text"}</span>
              </div>
              <div>
                <p className="font-medium leading-snug">{l.text}</p>
                {l.translation && <p className="mt-0.5 text-ink/70">{l.translation}</p>}
              </div>
              <p className="text-ink/80">{l.status === "ok" ? l.explanation : <span className="flex items-center gap-1 text-cond"><CircleHelp className="h-4 w-4" aria-hidden /> Not explained: read this line yourself.</span>}</p>
            </li>
          ))}
        </ol>
      </div>
      <Facts facts={reading.facts ?? []} />
    </div>
  );
}

function Facts({ facts }: { facts: ReadFact[] }) {
  if (facts.length === 0) return null;
  return (
    <aside className="h-fit rounded-lg border border-rule p-3 text-sm xl:sticky xl:top-4">
      <h3 className="font-semibold">Key facts</h3>
      <p className="mb-2 text-xs text-muted">Click to jump to the line. ✓ = the value was found in that line.</p>
      <ul className="max-h-[32rem] space-y-1.5 overflow-y-auto">
        {facts.map((f, i) => (
          <li key={i}>
            <button type="button" disabled={f.line_ids.length === 0}
              onClick={() => document.getElementById(`line-${f.line_ids[0]}`)?.scrollIntoView({ behavior: "smooth", block: "center" })}
              className="w-full rounded px-1.5 py-1 text-left hover:bg-paper disabled:cursor-default">
              <span className="block text-xs text-muted">{f.label}</span>
              <span className="flex items-start gap-1">
                {f.verified ? <BadgeCheck className="mt-0.5 h-3.5 w-3.5 shrink-0 text-clear" aria-label="found in the line" />
                  : <AlertTriangle className="mt-0.5 h-3.5 w-3.5 shrink-0 text-cond" aria-label="not found in the cited line" />}
                <span className={f.verified ? "" : "text-cond"}>{f.value}</span>
              </span>
            </button>
          </li>
        ))}
      </ul>
    </aside>
  );
}
