import { CheckCircle2, CircleAlert, History } from "lucide-react";
import type { ThirtyYears } from "../api";
import { fmt } from "./ChainOfTitle";

/** The first thing a bank asks: is title traced through link documents, and searched in an EC, for 30 years? */
export default function ThirtyYearCheck({ check }: { check: ThirtyYears }) {
  const year = check.required_from.slice(0, 4);
  const rows = [
    {
      ok: check.title_ok,
      label: "Title traced back 30 years",
      detail: check.title_from
        ? `From ${check.title_from_doc ?? "the oldest deed"} dated ${fmt(check.title_from)}: ${check.title_years} year${check.title_years === 1 ? "" : "s"}. Needed: back to ${fmt(check.required_from)}.`
        : `No dated title deed yet. Needed: deeds back to ${fmt(check.required_from)}.`,
    },
    { ok: check.chain_unbroken, label: "No break in the chain", detail: check.chain_unbroken ? "Each buyer is the next seller." : "A buyer and the next seller do not match. See the chain of title." },
    {
      ok: check.ec_ok,
      label: `EC from ${year} to date`,
      detail: check.ec_from ? `The EC searches ${fmt(check.ec_from)} to ${check.ec_to ? fmt(check.ec_to) : "?"}.` : "No Encumbrance Certificate yet.",
    },
  ];
  return (
    <section className={`rounded-xl border p-5 ${check.established ? "border-clear/40 bg-clear/5" : "border-cond/40 bg-cond/5"}`} aria-labelledby="thirty-title">
      <div className="flex items-center gap-2">
        <History className="h-5 w-5 text-navy" aria-hidden />
        <h2 id="thirty-title" className="text-lg font-semibold">30-year link check: {check.established ? "established" : "not yet established"}</h2>
      </div>
      <ul className="mt-3 space-y-2">
        {rows.map((r) => (
          <li key={r.label} className="flex items-start gap-2 text-sm">
            {r.ok ? <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-clear" aria-label="Done" /> : <CircleAlert className="mt-0.5 h-4 w-4 shrink-0 text-cond" aria-label="Not yet" />}
            <span><span className="font-medium">{r.label}.</span> <span className="text-ink/75">{r.detail}</span></span>
          </li>
        ))}
      </ul>
      {check.next_document && (
        <p className="mt-3 rounded-md bg-card px-3 py-2 text-sm"><span className="font-semibold">Ask for next:</span> {check.next_document}. Use “Ask on WhatsApp” in Pending documents below.</p>
      )}
    </section>
  );
}
