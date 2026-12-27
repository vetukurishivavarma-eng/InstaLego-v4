"""Writes land-chain.json: the 11 fictional title scenarios from InstaLego V3 (backend/tests/fixtures/land_chain.py),
expressed as the Map-phase facts v4's rule engine reads. Run: python mocks/scenarios/generate_land_chain.py

Every name, number and bank is fictional. `expected` = the exact set of rule codes ChainValidatorScenarioTest demands.
"""
import json
import pathlib
from dataclasses import dataclass, replace

OWNER, SURVEY, PERIOD, AS_OF = "Kiran Varma", "142/2B", ("1996-01-01", "2026-12-23"), "2026-12-24"


@dataclass(frozen=True)
class T:
    number: str
    date: str
    nature: str
    seller: str
    buyer: str
    prior: str = ""
    survey: str = SURVEY
    extent: str = "240"
    amount: str = ""


H = (
    T("101/1996", "1996-02-12", "Sale", "Anand Rao", "Ramesh Rao", amount="1,20,000"),
    T("875/2004", "2004-09-08", "Gift", "Ramesh Rao", "Lakshmi Rao", "101/1996"),
    T("2184/2014", "2014-06-12", "Sale", "Lakshmi Rao", "Madhav Reddy", "875/2004", amount="12,00,000"),
    T("451/2018", "2018-03-10", "Mortgage", "Madhav Reddy", "Example Bank", "2184/2014", amount="9,00,000"),
    T("190/2022", "2022-02-15", "Release", "Example Bank", "Madhav Reddy", "451/2018"),
    T("6842/2026", "2026-08-21", "Sale", "Madhav Reddy", OWNER, "2184/2014", amount="48,50,000"),
)
COMPETING = T("6990/2026", "2026-08-25", "Sale", "Madhav Reddy", "Arun Das", "2184/2014", amount="49,00,000")
DOC_TYPE = {"Sale": "Sale Deed", "Gift": "Gift Deed", "Mortgage": "Mortgage Deed", "Release": "Release of Mortgage"}
no_release = tuple(t for t in H if t.nature != "Release")

# key: (deeds uploaded, EC rows, unreadable deed no, expected codes)
SCENARIOS = {
    "consistent": (H, H, "", []),
    "missing_gift": (tuple(t for t in H if t.nature != "Gift"), H, "", ["MISSING_DOCUMENT"]),
    "missing_release": (no_release, H, "", ["MISSING_DOCUMENT"]),
    "survey_mismatch": ((*H[:-1], replace(H[-1], survey="142/2D")), H, "", ["PROPERTY_ID_MISMATCH"]),
    "seller_mismatch": ((*H[:-1], replace(H[-1], seller="Dev Kumar")), H, "", ["CHAIN_BREAK", "EC_DEED_CONFLICT"]),
    "extent_mismatch": ((*H[:-1], replace(H[-1], extent="204")), H, "", ["EXTENT_MISMATCH"]),
    "ec_missing_transaction": (H, H[:-1], "", ["DEED_NOT_IN_EC"]),
    "competing_deeds": ((*H, COMPETING), (*H, COMPETING), "", ["DOUBLE_SALE"]),
    "unreadable_link": (H, H, "875/2004", ["DOCUMENT_UNREADABLE", "MISSING_DOCUMENT"]),
    "combined": (tuple(t for t in H[:-1] if t.nature != "Release") + (replace(H[-1], survey="142/2D", extent="204"),), H[:-1], "",
                 ["MISSING_DOCUMENT", "PROPERTY_ID_MISMATCH", "EXTENT_MISMATCH", "DEED_NOT_IN_EC"]),
    "outstanding_mortgage": (no_release, no_release, "", ["MORTGAGE_OUTSTANDING"]),
    # v4-only: no EC at all
    "no_ec": (H, None, "", ["EC_MISSING"]),
}


def prop(survey):
    return f"Survey No. {survey}, Plot No. 27, Ward 6, Kalpana Nagar Village"


def deed(t, last, unreadable):
    if unreadable:
        facts = {"doc_type": None, "doc_no": None, "date": None, "executants": [], "claimants": [], "property_id": None, "extent": None,
                 "consideration_amt": None, "encumbrances": [], "missing_or_red_flags": [], "referenced_prior_docs": []}
    else:
        facts = {"doc_type": DOC_TYPE[t.nature], "doc_no": t.number, "date": t.date, "executants": [t.seller], "claimants": [t.buyer],
                 "property_id": prop(t.survey), "extent": f"{t.extent} Sq. Yards", "consideration_amt": f"Rs. {t.amount}" if t.amount else None,
                 "encumbrances": [], "missing_or_red_flags": [], "referenced_prior_docs": [t.prior] if t.prior else []}
    tag = "SALE_DEED" if last else ("LINK_DEED" if t.nature in ("Sale", "Gift") else "OTHER")
    return {"file": f"{t.nature.lower()}-{t.number.replace('/', '-')}.pdf", "tag": tag, "facts": facts}


def ec(rows):
    released = {r.prior for r in rows if r.nature == "Release"}
    return {"file": "encumbrance-certificate.pdf", "tag": "EC", "facts": {
        "doc_type": "Encumbrance Certificate (EC)", "doc_no": "EC/KPN/2026/00412", "date": PERIOD[1], "executants": [], "claimants": [],
        "property_id": prop(SURVEY), "extent": "240 Sq. Yards", "consideration_amt": None,
        "encumbrances": [f"Mortgage, {r.number}, in favour of {r.buyer}, Rs. {r.amount}" for r in rows
                         if r.nature == "Mortgage" and r.number not in released],
        "missing_or_red_flags": [], "referenced_prior_docs": [r.number for r in rows],
        "ec_period_from": PERIOD[0], "ec_period_to": PERIOD[1],
        "ec_transactions": [{"doc_no": r.number, "date": r.date, "nature": r.nature, "executant": r.seller, "claimant": r.buyer,
                             "extent": f"{r.extent} square yards", "related_doc_no": r.prior if r.nature == "Release" else None} for r in rows]}}


def main():
    cases = {}
    for key, (deeds, ledger, unreadable, expected) in SCENARIOS.items():
        last = max((t for t in deeds if t.nature == "Sale"), key=lambda t: t.date)
        docs = [deed(t, t is last, t.number == unreadable) for t in deeds]
        if ledger is not None:
            docs.insert(0, ec(ledger))  # uploaded first on purpose: the engine must sort
        cases[key] = {"expected": sorted(expected), "documents": docs}
    out = {"source": "Fictional scenarios ported from InstaLego V3 land_chain fixtures", "as_of": AS_OF, "cases": cases}
    path = pathlib.Path(__file__).with_name("land-chain.json")
    path.write_text(json.dumps(out, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"wrote {path} ({len(cases)} scenarios)")


if __name__ == "__main__":
    main()
