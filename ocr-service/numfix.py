"""Repairs to numbers in OCR text, each one justified and reported.

Deeds state every measurement twice: feet with metres, square yards with square metres. When the pair on a line disagrees,
the digits Tesseract confuses in bold deed fonts (3/8, 5/6, 0/9 ...) are tried in each number, and a change is kept only if
it makes the pair agree. A number that cannot be justified that way is left exactly as read.
"""
import itertools
import re

TEL_DIGITS = str.maketrans("౦౧౨౩౪౫౬౭౮౯", "0123456789")
CONFUSABLE = {"3": "8", "8": "360", "5": "6", "6": "580", "0": "986", "9": "0", "1": "74", "7": "1", "4": "1"}
FT_TO_M, SQYD_TO_SQM = 0.3048, 0.83612736

NUM = r"(\d[\d,]*(?:\.\d+)?)"
FEET = r"(?:అడుగులు|అడుగుల|feet|ft\.?)"
METRES = r"(?:మీటర్లు|మీటర్ల|mts\.?|metres|meters|m\b)"
SQYD = r"(?:చదరపు\s*గజ\S*|Sq\.?\s*Y(?:ar)?ds\.?|sq\.?\s*yds?\.?)"
SQM = r"(?:చ\S{0,2}మీ\S*|Sq\.?\s*M(?:e?t(?:r|e)?s?)?\.?|sq\.?\s*m\.?)"
PAIRS = [  # (pattern, factor, tolerance as a fraction of the larger unit): value_2 = value_1 * factor
    (re.compile(NUM + r"\s*" + FEET + r"\s*\(\s*" + NUM + r"\s*" + METRES, re.I), FT_TO_M, 0.0006),
    (re.compile(NUM + r"\s*" + SQYD + r"\s*(?:or\s*)?\(?\s*" + NUM + r"\s*" + SQM, re.I), SQYD_TO_SQM, 0.0005),
]
UNIT_WORD = re.compile(FEET + "|" + METRES + "|" + SQYD + "|" + SQM + r"|Rs\.?|రూ", re.I)
RUPEES = re.compile(r"\bR[8S5][.,](?=\s?\d)")  # "R8.5,000" -> "Rs.5,000": the s of Rs. read as a digit
SPLIT_DECIMAL = re.compile(r"(?<![\d.])(\d{1,5})\.{1,2} (\d{2,3})(?![\d.])")


def normalise(line: str) -> str:
    """Telugu numerals -> ASCII (same number), and "244. 444" -> "244.444" on lines that carry a unit."""
    line = RUPEES.sub("Rs.", line.translate(TEL_DIGITS))
    if UNIT_WORD.search(line):
        line = SPLIT_DECIMAL.sub(r"\1.\2", line)
    return line


def _value(s: str) -> float:
    return float(s.replace(",", ""))


def _variants(s: str, max_changes: int = 2):
    """s with up to max_changes confusable digits swapped; yields (variant, number of changes)."""
    spots = [i for i, ch in enumerate(s) if ch in CONFUSABLE]
    for k in range(1, max_changes + 1):
        for idx in itertools.combinations(spots, k):
            for repl in itertools.product(*(CONFUSABLE[s[i]] for i in idx)):
                chars = list(s)
                for i, r in zip(idx, repl):
                    chars[i] = r
                yield "".join(chars), k


def _agree(a: float, b: float, factor: float, tol: float) -> bool:
    return abs(a * factor - b) <= tol * max(b, a * factor)


def check_pairs(line: str) -> tuple[str, list[dict]]:
    """Fix one number of a disagreeing unit pair when a confusable-digit change makes the pair agree."""
    fixes = []
    for pattern, factor, tol in PAIRS:
        for m in list(pattern.finditer(line)):
            a, b = m.group(1), m.group(2)
            try:
                if _agree(_value(a), _value(b), factor, tol):
                    continue
            except ValueError:
                continue
            best = None  # (changes, side, old, new)
            for side, s, other in ((1, a, b), (2, b, a)):
                for v, k in _variants(s):
                    try:
                        ok = _agree(_value(v), _value(other), factor, tol) if side == 1 else _agree(_value(other), _value(v), factor, tol)
                    except ValueError:
                        continue
                    if ok and (best is None or k < best[0]):
                        best = (k, side, s, v)
            if best:
                _, side, old, new = best
                start, end = m.span(side)
                line = line[:start] + new + line[end:]
                fixes.append({"from": old, "to": new,
                              "why": f"{a} and {b} disagree; {new} makes the {'feet/metres' if factor == FT_TO_M else 'sq yd/sq m'} pair agree"})
    return line, fixes


UNREAD_FEET = re.compile(r"(?<!\S)([^\s\d():;,.]{1,3})(\s*" + FEET + r"\s*\(\s*)" + NUM + r"(\s*" + METRES + ")", re.I)


def fill_unread_feet(line: str) -> tuple[str, list[dict]]:
    """'Bb అడుగులు (16.764 మీటర్లు)': the feet figure was not read as a number, but the metres figure is a whole number of feet."""
    fixes = []

    def sub(m):
        feet = _value(m.group(3)) / FT_TO_M
        if abs(feet - round(feet)) > 0.002 or round(feet) == 0:
            return m.group(0)
        fixes.append({"from": m.group(1), "to": str(round(feet)), "why": f"feet figure unreadable; {m.group(3)} metres = {round(feet)} feet"})
        return str(round(feet)) + m.group(2) + m.group(3) + m.group(4)

    return UNREAD_FEET.sub(sub, line), fixes


def repair(text: str) -> tuple[str, list[dict]]:
    out, fixes = [], []
    for line in text.splitlines():
        line, f1 = fill_unread_feet(normalise(line))
        line, f2 = check_pairs(line)
        out.append(line)
        fixes += f1 + f2
    return "\n".join(out), fixes
