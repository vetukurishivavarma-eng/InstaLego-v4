export type Tag = "SALE_DEED" | "LINK_DEED" | "EC" | "PATTA" | "ID" | "OTHER";
export type Status = "CLEAR" | "CONDITIONAL" | "DEFECTIVE";

export const TAG_LABELS: Record<Tag, string> = {
  SALE_DEED: "Sale Deed",
  LINK_DEED: "Link Deed",
  EC: "Encumbrance Cert.",
  PATTA: "Patta / 7/12",
  ID: "ID proof",
  OTHER: "Other",
};

export interface ChainNode { id: string; label: string; since: string | null }
export interface ChainEdge {
  from: string; to: string; doc_no: string | null; date: string | null; doc_type: string | null;
  kind: "transfer" | "registry" | "competing" | "break"; note: string | null;
}
export interface CaseDoc { file_name: string; tag: Tag; doc_type: string | null; doc_no: string | null; date: string | null }
export interface RuleFlag { code: string; severity: "CRITICAL" | "WARNING"; message: string; docs: string[] }

export interface CaseView {
  case_id: string;
  paid: boolean;
  price_inr: number;
  payment_mode: "mock" | "razorpay";
  risk_score?: number;
  status?: Status;
  chain_of_title?: { nodes: ChainNode[]; edges: ChainEdge[] };
  documents?: CaseDoc[];
  reduce_error?: string;
  red_flag_count?: number;
  missing_document_count?: number;
  // paid only
  critical_red_flags?: string[];
  missing_documents_checklist?: string[];
  chronological_summary?: { date: string; doc_no: string; event: string }[];
  opinion?: { heading: string; body: string }[];
  rule_flags?: RuleFlag[];
  requisitions?: string[]; // the advocate's, once approved
  advocate?: Advocate;
  pending_documents?: Checklist;
  thirty_year_check?: ThirtyYears;
}

export interface ThirtyYears {
  required_from: string; title_from: string | null; title_from_doc: string | null; title_years: number; title_ok: boolean;
  chain_unbroken: boolean; ec_from: string | null; ec_to: string | null; ec_ok: boolean; established: boolean; next_document: string | null;
}

export interface TirRow { key: string; section: "B" | "X"; no: string; question: string; answer: string; from_details: boolean }
export interface TirDetails { branch?: string; reference?: string; borrower?: string; loan_type?: string; loan_value?: string; place?: string }
export interface Tir {
  approved: boolean; details: TirDetails; rows: TirRow[]; answered: number; to_verify: number; draft_error?: string;
  flow_of_title: string; schedule: string; c1_status: "certified" | "not_certified"; c1_ec_period: string; c1_encumbrances: string;
  c1_minor: string; c1_owner: string; c1_reasons: string; documents: string[][]; flow_chart: string[][]; edited: string[];
  advocate?: { name: string; enrolment: string; approved_at: string | null };
}
export interface SharedRequest { pending: { title: string; where: string; priority: string }[]; received: number; total: number }

export type ChecklistStatus = "pending" | "received" | "not_applicable";
export interface ChecklistItem {
  key: string; group: string; title: string; why: string; where: string;
  priority: "Critical" | "Important" | "If applicable" | "Normal"; status: ChecklistStatus;
  source: "uploaded" | "marked" | null; matched_file: string | null; note?: string;
}
export interface Checklist { items: ChecklistItem[]; total: number; received: number; pending: number; critical_pending: number; raised_locked: number }

export interface Advocate { name: string; enrolment: string; address: string | null; approved_at: string | null; review_token?: string }
export interface OpinionSection { heading: string; body: string }
export interface Review {
  case_id: string; declaration: string; advocate: Advocate; status?: Status; risk_score?: number;
  documents?: CaseDoc[]; critical_red_flags?: string[]; missing_documents_checklist?: string[];
  chronological_summary?: { date: string; doc_no: string; event: string }[];
  opinion: OpinionSection[]; requisitions: string[];
}

export interface CaseFile { id: number; file_name: string; tag: Tag; reading: ReadingState; has_lines: boolean }
export type ReadingState = "not_started" | "running" | "paused" | "done" | "unavailable";
export type LineKind = "heading" | "party" | "property" | "amount" | "date" | "clause" | "obligation" | "signature" | "stamp" | "boilerplate" | "table" | "other";
export interface ReadLine {
  id: string; page: number; line: number; text: string; kind: LineKind;
  status: "ok" | "not_explained"; translation?: string; explanation?: string;
}
export interface ReadFact { label: string; value: string; line_ids: string[]; verified: boolean }
export interface Reading {
  state: ReadingState; done_lines: number; total_lines: number; message?: string;
  not_explained?: number; lines?: ReadLine[]; facts?: ReadFact[];
}

export interface Checkout { mode: "mock" | "razorpay"; key_id: string; order_id: string; amount_inr: number }

async function call<T>(path: string, init?: RequestInit, root = "/api/cases"): Promise<T> {
  const res = await fetch(`${root}${path}`, init);
  if (!res.ok) {
    const body = await res.json().catch(() => null);
    throw new Error(body?.error ?? body?.message ?? `Request failed (${res.status})`);
  }
  return res.json();
}

export const api = {
  create: () => call<CaseView>("", { method: "POST" }),
  get: (id: string) => call<CaseView>(`/${id}`),
  upload(id: string, files: { file: File; tag: Tag }[]) {
    const form = new FormData();
    files.forEach(({ file, tag }) => { form.append("files", file); form.append("tags", tag); });
    return call<CaseView>(`/${id}/documents`, { method: "POST", body: form });
  },
  reanalyze: (id: string) => call<CaseView>(`/${id}/reanalyze`, { method: "POST" }),
  checkout: (id: string) => call<Checkout>(`/${id}/checkout`, { method: "POST" }),
  confirm: (id: string, payment?: { razorpay_payment_id: string; razorpay_signature: string }) =>
    call<CaseView>(`/${id}/payment`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payment ?? {}),
    }),
  reportUrl: (id: string) => `/api/cases/${id}/report.pdf`,
  nameAdvocate: (id: string, a: { name: string; enrolment: string; address: string }) =>
    call<CaseView>(`/${id}/advocate`, { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(a) }),
  review: (token: string) => call<Review>(`/review/${token}`, undefined, "/api"),
  approve: (token: string, body: { opinion: OpinionSection[]; requisitions: string[]; confirm: boolean }) =>
    call<Review>(`/review/${token}/approve`, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) }, "/api"),
  mark: (id: string, key: string, status: ChecklistStatus, note: string) =>
    call<CaseView>(`/${id}/checklist/${encodeURIComponent(key)}`, { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ status, note }) }),
  tir: (id: string) => call<Tir>(`/${id}/tir`),
  tirDetails: (id: string, details: TirDetails) =>
    call<Tir>(`/${id}/tir/details`, { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ details }) }),
  tirRedraft: (id: string) => call<Tir>(`/${id}/tir/redraft`, { method: "POST" }),
  tirWordUrl: (id: string) => `/api/cases/${id}/tir/word`,
  reviewTir: (token: string) => call<Tir>(`/review/${token}/tir`, undefined, "/api"),
  editReviewTir: (token: string, answers: Record<string, string>, details?: TirDetails) =>
    call<Tir>(`/review/${token}/tir`, { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ answers, details }) }, "/api"),
  share: (id: string) => call<{ token: string }>(`/${id}/share`, { method: "POST" }),
  unshare: (id: string) => call<{ token: string }>(`/${id}/share`, { method: "DELETE" }),
  shared: (token: string) => call<SharedRequest>(`/share/${token}`, undefined, "/api"),
  sharedUpload(token: string, files: { file: File; tag: Tag }[]) {
    const form = new FormData();
    files.forEach(({ file, tag }) => { form.append("files", file); form.append("tags", tag); });
    return call<SharedRequest>(`/share/${token}/documents`, { method: "POST", body: form }, "/api");
  },
  files: (id: string) => call<CaseFile[]>(`/${id}/files`),
  read: (id: string, fileId: number) => call<Reading>(`/${id}/files/${fileId}/read`, { method: "POST" }),
  reading: (id: string, fileId: number) => call<Reading>(`/${id}/files/${fileId}/reading`),
};

/** Best guess from the file name; the user can always change it. */
export function guessTag(name: string): Tag {
  const n = name.toLowerCase();
  if (/\bec\b|encumbrance|form.?15/.test(n)) return "EC";
  if (/patta|pahani|adangal|7.?12|khata|passbook|ror/.test(n)) return "PATTA";
  if (/link|parent|mother/.test(n)) return "LINK_DEED";
  if (/aadhaar|aadhar|pan|voter|id/.test(n)) return "ID";
  if (/sale|deed|gift|settlement|partition/.test(n)) return "SALE_DEED";
  return "OTHER";
}
