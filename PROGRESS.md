# legal-verify — progress

Multi-document Indian property-title verification + opinion. Spec = user's pasted prompt (2026-11-19).
Separate from D:\INSTALEGO and ~/landtitle-diligence-engine by user's choice (option B: full Java/Python/React stack).

## RESUME HERE
- DONE: repo layout, docker-compose.yml, .env.example, ocr-service (FastAPI + PyMuPDF + PaddleOCR + cleaning/PII mask),
  mocks/sample-deeds (2012 sale, 2019 gift w/ Sy 123/A4 typo + donor spelt LAXMI, 2024 EC w/ undischarged SBI mortgage;
  link deed 1187/2005 referenced but not uploaded). `cd ocr-service && python test_ocr.py` -> ok.
- NOT VERIFIED: docker build (no docker on this machine), PaddleOCR on real scans (not installed locally).
- DONE 2026-11-19: backend/ (Spring Boot 3.5, Java 21). `cd backend && ./mvnw test` -> 7 green (router failover, chain rules on mocks,
  full pipeline vs fake OCR/LLM servers incl. cache-skip, paywall, PDF). mocks/map-outputs/*.json = expected Map output per sample deed.
  API: POST /api/cases | GET /api/cases/{id} | POST /{id}/documents (files[], tags[]: SALE_DEED|LINK_DEED|EC|PATTA|ID|OTHER)
  | POST /{id}/reanalyze | POST /{id}/checkout | POST /{id}/payment {razorpay_payment_id, razorpay_signature} | GET /{id}/report.pdf
  Paid fields are stripped server-side. Chain graph + base risk score are computed in Java; LLM may raise score/status, never lower.
- NOT VERIFIED: Spring context boot against real Postgres+Redis (no Redis here, no docker), any live provider call.
- DONE 2026-11-19: frontend/ (Vite 6 + React 18 + TS + Tailwind 4 + lucide). `npm run build` clean (tsc strict). Screenshots checked vs a
  mock API: desktop locked/paid + 504px mobile. Case id lives in the URL hash (#/case/<uuid>). nginx proxies /api (600s timeout).
- LIVE 2026-11-19 (Groq key in .env, gitignored; key was pasted in chat -> rotate later):
  llama-3.3-70b-versatile is GONE from Groq -> map+reduce use openai/gpt-oss-120b (also added to reduce pool). Cerebras model
  set to gpt-oss-120b UNVERIFIED; OpenRouter llama :free UNVERIFIED. Groq free limit for gpt-oss-120b = 8000 tokens/min, 1000 req/day;
  one 3-doc case ~7k tokens -> router now waits out a <=60s 429 and retries once when no provider is left.
  Live results on mocks: Map 1.3-2.4s/doc, survey typo caught 3/3 runs, rules 70/DEFECTIVE, Reduce ~5s, opinion good.
  Fixed from live run: survey regex needed optional "No."; prompt now forces all property ids, null consideration for gifts,
  EC parties [], no markdown, no repeating rule flags; Java drops a red flag repeating an encumbrance doc no; merge drops non-object entries.
- LIVE GEMINI 2026-11-19 (GEMINI_API_KEY in .env, "AQ." format works; pasted in chat -> rotate): gemini-2.5-* closed to new keys (404);
  3.1-pro-preview / pro-latest have free quota 0 (router now benches "limit: 0" 1h, never waits on it). Map fallback = gemini-3.5-flash-lite
  (1.3-2.4s, same rule result 70/DEFECTIVE; once returned [{...}] -> router unwraps single-object arrays). Reduce primary = gemini-3.8-flash:
  best legal drafting but 209s under "high demand" (several 503s) -> 90s timeout hands Reduce to Groq (~5s). 11 JUnit green.
- NOT VERIFIED YET: `docker compose up` (no docker here), a real upload end-to-end, PaddleOCR on real scans, live provider keys, Razorpay test checkout.
- NEXT: on a machine with Docker: cp .env.example .env, add a Groq + Gemini key, `docker compose up --build`, upload mocks as PDFs
  (ocr-service/test_ocr.py's to_pdf) and a real scanned deed; then tune MAP prompt / PaddleOCR lang on real Telugu scans.
- Decisions: one key per provider (no multi-key quota rotation). (Earlier claim that gemini-3.8-flash is not real was WRONG; it exists and is the Reduce primary.)

## Render deploy (2026-11-19/20) - workspace "Appilication Dev" (tea-d7veehugvqtc73cjtc40), Singapore, all FREE
- titleproof-cache  Key Value red-dbvk01mc6qcc739mbhm0 -> internal redis://red-dbvk01mc6qcc739mbhm0:6379 (no persistence)
- titleproof-ocr    srv-dbvk03u0tbcc738obdv0 https://titleproof-ocr.onrender.com (Tesseract tel+eng, X-OCR-Token required;
                    token in local .env OCR_TOKEN). LIVE-TESTED: 401 without token, scanned PNG read + masked in 12s.
- titleproof srv-dbvk61gn74is739r3t00 https://titleproof.onrender.com (backend + bundled UI, root Dockerfile, PAYMENT_MODE=mock).
  DB = Neon (us-east-2, NOT Singapore -> ~1s extra per page; user may recreate in Singapore), direct (non-pooler) endpoint.
  LIVE E2E 2026-11-20 (scratchpad e2e_live.py): 3 sample PDFs -> 70/DEFECTIVE, chain + name variance, no paid leak, 402 before pay,
  mock pay -> 6-section opinion + 22 KB PDF, re-upload 6s (cache). Upload took 108s: gemini-3.8-flash timed out (90s) -> Groq wrote
  the opinion -> timeout now 45s and a timed-out model is skipped 5 min. Cold start ~55s (free plan sleeps after 15 min).
  Re-test after 1dec0a5 (live): first case 62s (Gemini 45s timeout -> Groq), next case 6s (Gemini skipped 5 min). Works as designed;
  user chose Groq first for opinions (6a31e1a): uncached 3-deed case now 16s end to end, no 429/timeouts in logs; Gemini 3.8 = fallback.
- Free-hours risk accepted by user: InstaFin runs 24/7 in this workspace (750 h/month shared).

## 2026-11-20 first real Telugu deed (user upload on live site)
- File: Downloads/"Telugu Sale Deed (Complete Chain of Title).pdf" (2 pages, TEXT layer, so Tesseract not used). Case cf387940-f903-4980-82d3-3d157e1ff371.
- Extraction checked field by field vs the rendered PDF: doc 4128/2024, 14-08-2024, Kandukuri Venkateswara Rao -> Bommanaboyina Sujata,
  Sy 142/2A Plot 18 Ward 4 Chinakakani, 240 sq yd, Rs 30,00,000, prior 1194/2012, EC 8892/2024 -> ALL CORRECT. Result 40/CONDITIONAL
  (2 referenced docs not uploaded - correct, user uploaded only one file).
- Found: Telugu PDF text layers repeat vowel signs/anusvara (తండ్రిి, డాక్యుుమెంంట్) -> clean.py now collapses repeated signs (test added).
- NEXT: upload the sibling "Telugu Sale Deed (Missing Link Document).pdf" + a real SCANNED Telugu deed (Tesseract path still untested on real scans).
  EC referenced as "Doc No. 8892/2024 ... not uploaded" reads slightly odd for an EC - consider wording.

## 2026-12-14 scanned Telugu deed (Tesseract path) - SIMULATED scan, no real scan available yet
- mocks/scans/telugu-sale-deed-noisy-scan.pdf (+ .txt ground truth): fictional Telugu sale deed rendered in Chromium (Noto Serif Telugu),
  tilted 1.3 deg, blurred, 2% speckle, JPEG q55, ~150 dpi. A milder "good scan" (0.6 deg, light noise) was scored too (scratch only).
- Old pipeline (RGB 300 dpi -> tesseract tel+eng psm 3, apt model): good scan ~11% char error, 10/14 key fields; noisy scan ~33%, 7/14.
  Failures were whole lines lost under speckle + tilt; Sy no. 287/3B read as 287/38.
- Now: greyscale -> median 5 despeckle -> deskew (+-3 deg row-profile search) -> psm 6 -> tessdata_best (Dockerfile ADDs it).
  good scan ~7%, 13/14; noisy scan ~17%, 10/14; 2.5-5 s/page; tesseract peak RAM 88 MB (apt model 71 MB) -> fits 512 MB.
  psm 6 WITHOUT despeckle is much worse (63-68%) - keep them together. Env knobs: OCR_DESPECKLE, TESSERACT_PSM, TESSDATA_DIR.
- Still missed on the noisy scan: Sy 287/3B (3B->38), area 180, "షెడ్యూలు" heading. Survey-number misreads can fake or hide a chain mismatch.
- NOT VERIFIED: a REAL scanned deed; the new Docker image on Render (needs redeploy of titleproof-ocr).
- NEXT: real phone/scanner Telugu deed; consider PaddleOCR (needs >512 MB) or an LLM vision check of survey numbers if misreads persist.

## 2026-12-27 V3 scenarios + rules ported into ChainValidator
- Source: InstaLego V3 (github vetukurishivavarma-eng/instalego-v3, branch codex/land-title-fixture-eval, backend/app/services/title_opinion.py
  + tests/fixtures/land_chain.py). V3 is a PUBLIC repo; keep real client files out of it.
- Map prompt + DocFacts now carry EC structure: ec_period_from/to and ec_transactions[{doc_no,date,nature,executant,claimant,extent,related_doc_no}].
  Old cached facts without these fields still load (EC cross-checks just skip).
- New codes: EXTENT_MISMATCH (C; sq yd/ft/m, acres, cents, guntas, Telugu units; bare numbers never compared), DEED_NOT_IN_EC (C),
  EC_DEED_CONFLICT (C: date/nature/parties vs the EC row), MORTGAGE_OUTSTANDING (C; replaces the model's ENCUMBRANCE line for that doc no),
  DOUBLE_SALE (C; chart edge kind "competing"), EC_MISSING, EC_NOT_CURRENT (>30 days old), EC_COVERAGE_GAP, EC_PERIOD_UNREADABLE,
  EC_ROWS_UNREADABLE, DUPLICATE_INSTRUMENT, CHAIN_ORDER_UNCERTAIN, DOCUMENT_UNREADABLE (W). A gap between deeds that EC rows explain is no
  longer CHAIN_BREAK: chart edge kind "registry" ("EC only") + MISSING_DOCUMENT naming the nature ("release of mortgage per the EC").
- Behaviour changes: MISSING_DOCUMENT / EC_MISSING / DOCUMENT_UNREADABLE / EC_NOT_CURRENT / EC_COVERAGE_GAP now force at least CONDITIONAL
  (one missing link deed used to read CLEAR). Sample bundle 70 -> 90 (outstanding SBI mortgage is CRITICAL). Single-deed cases gain EC_MISSING (+10).
  Reduce items that only restate a doc no. the rules already flagged are dropped from red flags / missing checklist.
- mocks/scenarios/land-chain.json (generate_land_chain.py): V3's 11 scenarios + no_ec; ChainValidatorScenarioTest demands the exact code set. 29 JUnit green.
- NOT PORTED: V3's CLAIMANT_NOT_LAST_TRANSFEREE (v4 has no buyer/claimant input yet). NOT VERIFIED: the new Map fields on a live model / real EC.

## 2026-12-27 Line-by-line reader (phase 1 of "read PDFs carefully")
- User wants InstaLego to read any PDF (property, bank/loan, court, other) line by line: explanation, faithful translation, key facts, Q&A.
- OCR service now also returns `lines` [{page,line,text}]: every non-blank line, boilerplate and repeats KEPT, PII masked (cleaned_text unchanged).
- Backend: CaseDocument.linesJson (stored at upload; cached in Redis ocr:lines:<sha>; files uploaded earlier get lines when re-uploaded)
  + readingJson. DocumentReaderService: chunks of 25 lines (+3 context) to pool "read" (groq -> gemini lite -> cerebras -> mistral),
  per line {kind, translation (te->en, en->te), explanation}. Shown text is always the OCR line. Missing ids are re-asked once, then marked
  "not_explained" (never dropped). Facts verified only if their number/identifier tokens appear whole in the cited lines (123/4B != 123/4A).
  Background virtual thread, per-chunk Redis cache read:read-v1:<sha>:<i> -> a paused reading resumes. 32 JUnit green.
  API: GET /api/cases/{id}/files | POST /{id}/files/{docId}/read | GET /{id}/files/{docId}/reading
- UI: "Read line by line" panel (LineReader.tsx): page/line, kind chip, original + translation, explanation, search, hide boilerplate,
  key-facts sidebar with verified tick and jump-to-line. Checked on a mock API at 1360px and 420px.
- NOT VERIFIED: live model quality/speed (expect ~1 min per 50-60 lines on Groq free 8k TPM), reader on real scans. Not paywalled yet.
- NEXT (phase 2): Q&A with cited lines; explanation language choice (Telugu explanations); feed verified line facts into the opinion.

## 2026-12-27 Named advocate's opinion (review link + approval)
- User: the site should do an advocate's work and give the opinion, under whichever advocate name they enter.
- Rule kept: the named advocate's name goes on the opinion ONLY after that advocate approves it via a private review link.
- PUT /api/cases/{id}/advocate {name, enrolment, address} (paid cases only) -> new unguessable review_token, any old approval withdrawn.
  GET /api/review/{token} -> full analysis + draft; POST /api/review/{token}/approve {opinion[], requisitions[], confirm:true}.
  Approval cleared when the advocate changes or a re-analysis changes the result. Case view and PDF then use the advocate's text.
- PDF: unapproved = "DRAFT - NOT REVIEWED BY AN ADVOCATE" watermark, no advocate name; approved = advocate letterhead,
  declaration, name + enrolment, approval date. UI: AdvocatePanel (case owner), #/review/<token> ReviewPage (advocate edits + approves).
- PipelineTest.anAdvocatesNameAppearsOnlyAfterTheyApprove covers the flow (33 JUnit green). Screens checked on a mock API.
- LIMITATION: anyone holding the link can approve; no advocate log-in / identity check yet (next: OTP to advocate's phone/email, enrolment lookup).

## 2026-12-27 PDF to Word tool (INSTALEGO mark)
- Separate page #/convert ("PDF to Word" in the header). POST /api/convert/word (multipart file, mask) -> OCR service POST /api/ocr/convert -> .docx.
- ocr-service/word.py (python-docx): typed PDFs from the text layer (bold/larger short lines = centred headings), scans via the same
  Tesseract path; printed lines rebuilt into paragraphs; one Word page per PDF page; Times New Roman + Nirmala UI for Telugu.
  Mark: diagonal VML "INSTALEGO" watermark in the header (repeats on every page), header "INSTALEGO | file", footer note + page no.
- Exact text by default (PII NOT masked, user's own file); optional "hide Aadhaar/PAN/phone". Nothing stored. Limit 40 pages, 25 MB.
- Checked: test_convert_to_word_with_mark, browser upload of the noisy Telugu scan, LibreOffice render shows watermark/header/footer.
- Not done: tables are flattened to text; scanned quality = OCR quality (see 2026-12-14).

## 2026-12-27 Android app (APK)
- android/: Trusted Web Activity (androidbrowserhelper 2.8.0, AGP 8.13.2, Gradle 8.14.3, compileSdk/targetSdk 36, minSdk 24).
  Opens https://titleproof-pouk.onrender.com full screen in Chrome (uploads + PDF/Word downloads work as in the browser).
  Package in.instalego.app, v1.0 (versionCode 1). Bump versionCode for every update.
- Signing key is NOT in git (repo is public): android/keystore.properties + .jks given to the owner to keep.
  Its SHA-256 is in frontend/public/.well-known/assetlinks.json; without that file live, Chrome shows a URL bar in the app.
- If the site URL changes, update siteUrl in android/app/build.gradle, rebuild, and serve assetlinks.json on the new host.
- Build: sdk.dir in android/local.properties, then `gradle assembleRelease` (needs dl.google.com for the SDK).

## 2026-12-28 Telugu OCR on a real phone (CamScanner) scan
- First real deed tested (3 pages, owner's document; NOT in the repo, the repo is public). Ground truth: 96 numbers, 58 key words.
  Before: 70/96 numbers right (survey 91 -> 01, plot 13 -> 18/19, 55 -> 66, 33 -> 388). After: 85/96, words 51 -> 53/58.
- Cause: bold deed digits at ~30 px; the Telugu model confuses 3/8, 5/6, 0/9. Image tuning (dpi, binarise, psm) only +-5.
- Changes (ocr-service): (1) despeckle only pages measured as speckled (speckle() > 0.2; clean scans 0.04-0.16, salt-and-pepper
  0.28), (2) two-pass: Tesseract TSV word boxes, every number-like word run re-read 2x enlarged by the eng model with a digit
  whitelist, accepted only with the same digit count and separators, (3) numfix.py: Telugu numerals -> ASCII, "244. 444" joined,
  "R8." -> "Rs.", and feet/metres + sq yd/sq m pairs on a line cross-checked: one confusable digit changed only if that makes
  the pair agree. Every change is returned in extract()["number_fixes"] with the reason.
- Still wrong on that deed: 98/4 read 08/1 on one page (right on another: rules engine flags), amounts like 6,17,500 -> 6,17,600
  (no pair to check). Next: show number_fixes in the line reader; amount cross-checks (stamp duty %, totals).

## Pending documents checklist (in the app)
- Every case shows a "Pending documents" section: 28 standard items for AP/Telangana title checks in 8 groups (title deed, 30-year link documents, EC and court searches, revenue records, layout/NALA/building approvals, bank mortgage, flats/taxes/dues, seller and site), each with why it is needed, where to get it and a priority.
- Uploads tick items automatically (by the tag chosen at upload, or the document type read from a non-deed file). The owner can mark any item Received, Not applicable or Pending, with a note (PUT /api/cases/{id}/checklist/{key}).
- Bank items appear only when a mortgage or bank charge is found; building/RERA/flat items are Critical only when an apartment is found.
- The analysis' own missing documents are added after payment (before payment only their number is shown). The PDF report lists every item with [x] / [n/a] / [ ].

## 30-year link check, WhatsApp request, SBI TIR format
- Every analysis now checks the 30 years banks require (ChainValidator.checkThirtyYears): title traced through uploaded deeds back to today minus 30 years, no break in the chain, and an EC searching from that date to date. Shown first on the case page with "Ask for next"; flags TITLE_UNDER_30_YEARS / EC_UNDER_30_YEARS keep the status at CONDITIONAL but add nothing to the risk score. The checklist's link-deed and EC items tick only when the 30 years are covered.
- "Send on WhatsApp" in Pending documents: a message listing the pending documents with a private upload link (#/send/<token>, POST/DELETE /api/cases/{id}/share). The link shows only the pending titles and accepts uploads into the case; never the report or findings.
- SBI Title Investigation Report (TirTemplate, TirService, TirController; OCR service tir.py lays out the Word file): Annexure-B, list of documents, flow of title, flow chart, Annexure C-1, schedule, Annexure to TIR. AI drafts the answers once per analysis (never the bank details, never certifies a non-CLEAR title); the owner fills branch/reference/borrower/loan; the advocate edits every answer on the review page and it is signed with the opinion. Unapproved Word files are DRAFT with no advocate name.
