#!/usr/bin/env python3
"""
Build Bolkey language packs (gzipped TSV) from open data.

Inputs (download first, see README.md next to this script):
  aksharantar/<lang>/*.json   AI4Bharat Aksharantar (CC BY 4.0): native word <-> Latin spelling pairs
  leipzig/<corpus>/*-words.txt Leipzig Corpora Collection word frequencies

Output, one file per pack:  #bolkey-pack 1<TAB>id<TAB>name<TAB>kind
then lines:  latin<TAB>native<TAB>weight(0-255)    (native is empty for Latin-only packs)
"""
import collections, glob, gzip, json, math, os, re, sys

LATIN = re.compile(r"^[a-z]+$")

def freqs(paths):
    f = collections.Counter()
    for p in paths:
        for line in open(p, encoding="utf-8"):
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 3 and parts[2].isdigit(): f[parts[1]] += int(parts[2])
    return f

def pairs(lang_dir):
    out = collections.defaultdict(set)
    for p in glob.glob(os.path.join(lang_dir, "*.json")):
        for line in open(p, encoding="utf-8"):
            d = json.loads(line)
            n, e = d["native word"].strip(), d["english word"].strip().lower()
            if n and LATIN.match(e): out[n].add(e)
    return out

# --- Devanagari to Latin, the way people type Hindi and Marathi in English letters ---
CONS = {"क":["k"],"ख":["kh"],"ग":["g"],"घ":["gh"],"ङ":["n"],"च":["ch","c"],"छ":["chh","ch"],"ज":["j"],"झ":["jh"],"ञ":["n"],
        "ट":["t"],"ठ":["th"],"ड":["d"],"ढ":["dh"],"ण":["n"],"त":["t"],"थ":["th"],"द":["d"],"ध":["dh"],"न":["n"],
        "प":["p"],"फ":["ph","f"],"ब":["b"],"भ":["bh"],"म":["m"],"य":["y"],"र":["r"],"ल":["l"],"व":["v","w"],"श":["sh"],
        "ष":["sh"],"स":["s"],"ह":["h"],"ळ":["l"],"क़":["q","k"],"ख़":["kh"],"ग़":["g"],"ज़":["z","j"],"फ़":["f"],"ड़":["d","r"],"ढ़":["rh"]}
VOW = {"अ":["a"],"आ":["aa","a"],"इ":["i"],"ई":["ee","i"],"उ":["u"],"ऊ":["oo","u"],"ए":["e"],"ऐ":["ai","e"],"ओ":["o"],"औ":["au","o"],"ऋ":["ri"],"ऑ":["o"]}
MATRA = {"ा":["aa","a"],"ि":["i"],"ी":["ee","i"],"ु":["u"],"ू":["oo","u"],"े":["e"],"ै":["ai","e"],"ो":["o"],"ौ":["au","o"],"ृ":["ri"],"ॉ":["o"]}
NASAL = {"ं":["n","m",""],"ँ":["n",""],"ः":["h"]}
NUKTA = "़"; VIRAMA = "्"
LABIAL = set("पफबभम")

def romanize(word, limit=8):
    """A few likely Latin spellings of a Devanagari word (first is the most standard)."""
    units = []  # each unit: list of options
    i = 0; chars = list(word)
    while i < len(chars):
        c = chars[i]
        if i + 1 < len(chars) and chars[i + 1] == NUKTA: c += NUKTA; i += 1
        if c in CONS:
            units.append(CONS[c])
            nxt = chars[i + 1] if i + 1 < len(chars) else ""
            if nxt == VIRAMA: i += 1
            elif nxt in MATRA: units.append(MATRA[nxt]); i += 1
            else:
                end = i + 1 >= len(chars) or not ("\u0900" <= chars[i + 1] <= "\u097f")
                first = len(units) == 1
                units.append([""] if end else ["a"] if first else ["a", ""])   # final "a" is silent; a middle one sometimes
        elif c in VOW: units.append(VOW[c])
        elif c in NASAL:
            # "m" for the nasal only before p, ph, b, bh, m (sambandh, but "hain" not "haim").
            nxt = chars[i + 1] if i + 1 < len(chars) else ""
            units.append(["m", "n", ""] if c == "ं" and nxt in LABIAL else [o for o in NASAL[c] if o != "m"])
        elif c in MATRA: units.append(MATRA[c])
        elif "\u0900" <= c <= "\u097f": pass
        else: return []
        i += 1
    out = [""]
    for opts in units:
        out = [o + p for o in out for p in opts][:64]
    seen = []
    for o in out:
        if o and o not in seen: seen.append(o)
    return seen[:limit]

SOFT = set("aeiouhyw")

def near(a, b):
    """One small spelling change: a vowel, h, y or w added, dropped or swapped for another vowel, or a letter doubled.
    Other changes ("mazaa" for "manaa") are noise in the data, not how people spell."""
    if a == b: return True
    if abs(len(a) - len(b)) > 1: return False
    if len(a) > len(b): a, b = b, a
    i = 0
    while i < len(a) and a[i] == b[i]: i += 1
    if len(a) == len(b):
        return a[i + 1:] == b[i + 1:] and a[i] in "aeiou" and b[i] in "aeiou"
    if a[i:] != b[i + 1:]: return False
    extra = b[i]
    return extra in SOFT or (i > 0 and b[i - 1] == extra) or (i + 1 < len(b) and b[i + 1] == extra)

DEVA = re.compile(r"^[\u0900-\u0963\u0971-\u097f]+$")   # no danda or digits
INDEP = set("अआइईउऊएऐओऔऋऑ"); SIGNS = set(MATRA) | set(NASAL) | {VIRAMA, NUKTA}
CONS_CHARS = {c for c in CONS if len(c) == 1} | set("क़ख़ग़ज़ड़ढ़फ़य़")
NUKTA_OK = set("कखगजडढफय")

def valid(w):
    """Devanagari only, no vowel sign at the start or right after an independent vowel (bad text like अाहे)."""
    if not DEVA.match(w) or w[0] in SIGNS or w[-1] == VIRAMA: return False
    for a, b in zip(w, w[1:]):
        if a in INDEP and b in MATRA: return False
        if a == b and a in SIGNS: return False                      # हैंं: a sign twice
        if a == VIRAMA and b not in CONS_CHARS: return False        # हू्ं: virama not before a consonant
        if a in NASAL and (b in MATRA or b == VIRAMA or b == NUKTA): return False
        if b == NUKTA and a not in NUKTA_OK: return False           # नाही़: stray dot
    return True

def weights(freq, keep):
    top = [w for w, c in freq.most_common() if c >= 3 and valid(w)][:keep]
    if not top: return {}
    mx = math.log(1 + freq[top[0]])
    return {w: max(1, int(255 * math.log(1 + freq[w]) / mx)) for w in top}

def write(path, header, rows):
    with gzip.open(path, "wt", encoding="utf-8", compresslevel=9) as g:
        g.write(header + "\n")
        for r in rows: g.write("\t".join(map(str, r)) + "\n")
    print(path, len(rows), os.path.getsize(path))

def phonetic(lang, name, akdir, freq_paths, out, keep=150000, spellings=5):
    p = pairs(akdir)
    w = weights(freqs(freq_paths), keep)
    rows = []; gen_rows = []
    for n, wt in w.items():
        gen = romanize(n)
        if not gen: continue
        # Spellings people actually used (Aksharantar), kept only when close to a likely spelling: the data has noise.
        real = [e for e in p.get(n, ()) if any(near(e, g) for g in gen)]
        for e in gen[:spellings]: gen_rows.append((e, n, wt))
        for e in list(dict.fromkeys(gen + sorted(real, key=len)))[:spellings + 3]: rows.append((e, n, wt))
    rows.sort()
    write(out, f"#bolkey-pack 1\t{lang}-phonetic\t{name}\tphonetic", rows)
    return gen_rows   # Hinglish uses only the clean, generated spellings

def hinglish(rows, out, keep=100000):
    best = {}
    for e, n, wt in rows: best[e] = max(best.get(e, 0), wt)
    top = sorted(best.items(), key=lambda kv: -kv[1])[:keep]
    write(out, "#bolkey-pack 1\thinglish\tHinglish\tlatin", sorted((e, "", int(wt * 0.85)) for e, wt in top))

# --- Other languages typed on the same QWERTY keys (Spanish, French, ...) ---
# Pack rows: folded spelling (no accents, lower case) <TAB> how it is written (empty when the same) <TAB> weight.
# The app folds what you type the same way (Suggest.fold), so "esta" finds "está".
FOLD = {"ß": "ss", "ı": "i", "ø": "o", "æ": "ae", "œ": "oe", "ł": "l", "đ": "d"}
import unicodedata

def fold(w):
    w = "".join(ch for ch in unicodedata.normalize("NFD", w.lower()) if unicodedata.category(ch) != "Mn")
    return "".join(FOLD.get(ch, ch) for ch in w)

WORD = re.compile(r"^[^\W\d_]+$")

LATIN_LANGS = [  # id, name on the list, Leipzig corpus
    ("es", "Español (Spanish)", "spa_news_2023_300K"), ("fr", "Français (French)", "fra_news_2023_300K"),
    ("de", "Deutsch (German)", "deu_news_2023_300K"), ("pt", "Português (Portuguese)", "por_news_2023_300K"),
    ("it", "Italiano (Italian)", "ita_news_2023_300K"), ("id", "Bahasa Indonesia", "ind_news_2023_300K"),
    ("nl", "Nederlands (Dutch)", "nld_news_2023_300K"), ("tr", "Türkçe (Turkish)", "tur_news_2023_300K"),
    ("pl", "Polski (Polish)", "pol_news_2023_300K"),
]

def latin_lang(lang, name, words_file, out, keep=60000):
    forms = collections.Counter()
    for line in open(words_file, encoding="utf-8"):
        parts = line.rstrip("\n").split("\t")
        if len(parts) >= 3 and parts[2].isdigit() and WORD.match(parts[1]) and 2 <= len(parts[1]) <= 24:
            forms[parts[1]] += int(parts[2])
    # One row per folded spelling: the most common way it is written, with the counts of all its forms.
    total = collections.Counter(); best = {}
    for w, c in forms.items():
        k = fold(w)
        if not re.match(r"^[a-z]+$", k): continue
        total[k] += c
        # Prefer lower case unless capitals are clearly the norm (German nouns, names).
        cand = w if w == w.lower() else (w if forms.get(w.lower(), 0) * 2 < c else w.lower())
        if k not in best or forms.get(cand, c) > forms.get(best[k], 0): best[k] = cand
    # Leave out acronyms (AAA, NATO): they are not words you want suggested in lower case.
    top = [k for k, c in total.most_common() if c >= 3 and not (best[k].isupper() and len(best[k]) > 1)][:keep]
    mx = math.log(1 + total[top[0]])
    rows = sorted((k, best[k] if best[k] != k else "", max(1, int(255 * math.log(1 + total[k]) / mx))) for k in top)
    write(out, f"#bolkey-pack 1\t{lang}\t{name}\tlatin", rows)

if __name__ == "__main__" and len(sys.argv) > 3 and sys.argv[1] == "latin":
    # python3 build_packs.py latin <leipzig dir> <out dir>: the QWERTY language packs only
    for lang, name, corpus in LATIN_LANGS:
        f = glob.glob(f"{sys.argv[2]}/{corpus}/*-words.txt")
        if f: latin_lang(lang, name, f[0], f"{sys.argv[3]}/{lang}.tsv.gz")
    sys.exit(0)

if __name__ == "__main__":
    src, dst = sys.argv[1], sys.argv[2]
    os.makedirs(dst, exist_ok=True)
    hi = phonetic("hi", "हिन्दी (Hindi, phonetic)", f"{src}/aksharantar/hin", glob.glob(f"{src}/leipzig/hin*/*-words.txt"), f"{dst}/hi-phonetic-2.tsv.gz")
    phonetic("mr", "मराठी (Marathi, phonetic)", f"{src}/aksharantar/mar", glob.glob(f"{src}/leipzig/mar*/*-words.txt"), f"{dst}/mr-phonetic-2.tsv.gz")
    hinglish(hi, f"{dst}/hinglish-2.tsv.gz")
