#!/usr/bin/env python3
"""Build keyboard/app/src/main/assets/emoji_en.tsv: one line per emoji in emoji.txt,
"emoji<TAB>name<TAB>keywords" (lowercase, space separated, name words first).

Source: Unicode CLDR English emoji annotations (annotations + annotationsDerived), Unicode License v3.
Get them with npm:  npm pack cldr-annotations-full cldr-annotations-derived-full  and untar both.

Usage: build_emoji_keywords.py <annotations/en/annotations.json> <annotationsDerived/en/annotations.json> <emoji.txt> <out.tsv>
"""
import json, re, sys

def load(path):
    d = json.load(open(path, encoding="utf-8"))
    return d.get("annotations", d.get("annotationsDerived"))["annotations"]

def key(e):
    return e.replace("️", "")

base, derived, emoji_txt, out = sys.argv[1:5]
notes = {}
for src in (load(base), load(derived)):
    for e, v in src.items():
        notes[key(e)] = v

lines = []
missing = 0
for line in open(emoji_txt, encoding="utf-8"):
    if not line.strip() or line.startswith("#"):
        continue
    for e in line.rstrip("\n").split("\t", 1)[1].split(" "):
        v = notes.get(key(e))
        if not v:
            missing += 1
            continue
        name = v.get("tts", [""])[0].lower()
        words = []
        for k in [name] + v.get("default", []):
            for w in re.split(r"[^\w']+", k.lower()):
                if w and w not in words:
                    words.append(w)
        lines.append(f"{e}\t{name}\t{' '.join(words)}")

with open(out, "w", encoding="utf-8") as f:
    f.write("# Emoji names and keywords from Unicode CLDR 49 (Unicode License v3). Made by tools/emoji/build_emoji_keywords.py.\n")
    f.write("\n".join(lines) + "\n")
print(f"{len(lines)} emoji, {missing} without keywords", file=sys.stderr)
