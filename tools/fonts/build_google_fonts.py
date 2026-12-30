#!/usr/bin/env python3
"""Writes the list of Google Fonts the app ships with (app/src/main/assets/google_fonts.txt).

One font per line, the most popular first, with tabs between: name, kind (H handwriting, S serif,
N sans, M mono, D display) and its regular, bold, italic and bold italic styles ("400", "700i";
empty if there is none). Open-source fonts only. Run it before a release for new fonts:

    python3 tools/fonts/build_google_fonts.py
"""
import json
import pathlib
import urllib.parse
import urllib.request

KINDS = {"Handwriting": "H", "Serif": "S", "Sans Serif": "N", "Monospace": "M", "Display": "D"}
OUT = pathlib.Path(__file__).resolve().parents[2] / "app/src/main/assets/google_fonts.txt"


def get(url):
    request = urllib.request.Request(url, headers={"User-Agent": "Openink"})
    return urllib.request.urlopen(request, timeout=60).read().decode()


def styles(fonts):
    upright = sorted(int(f) for f in fonts if not f.endswith("i"))
    italic = sorted(int(f[:-1]) for f in fonts if f.endswith("i"))
    if not upright:  # only slanted letters: they are its regular ones
        return [f"{min(italic, key=lambda w: abs(w - 400))}i", "", "", ""]
    regular = min(upright, key=lambda w: abs(w - 400))
    heavier = [w for w in upright if w >= 600 and w > regular]
    bold = min(heavier, key=lambda w: abs(w - 700)) if heavier else None
    return [str(regular), str(bold or ""), f"{regular}i" if regular in italic else "", f"{bold}i" if bold in italic else ""]


def query(name, kinds):
    kinds = [k for k in kinds if k]
    if any(k.endswith("i") for k in kinds):
        pairs = sorted((int(k.endswith("i")), int(k.rstrip("i"))) for k in kinds)
        axes = "ital,wght@" + ";".join(f"{i},{w}" for i, w in pairs)
    else:
        axes = "wght@" + ";".join(sorted(kinds, key=int))
    return "family=" + urllib.parse.quote_plus(name) + ":" + axes


def check(lines):
    """Asks for all of them, 25 at a time; returns those Google doesn't serve this way."""
    try:
        css = get("https://fonts.googleapis.com/css2?" + "&".join(query(n, s) for n, _, s in lines))
        wanted = sum(len([k for k in s if k]) for _, _, s in lines)
        ok = css.count("@font-face") == wanted == css.count("format('truetype')") + css.count("format('opentype')")
    except urllib.error.HTTPError:
        ok = False
    if ok:
        return []
    if len(lines) == 1:
        return lines
    half = len(lines) // 2
    return check(lines[:half]) + check(lines[half:])


text = get("https://fonts.google.com/metadata/fonts")
families = json.loads(text[text.index("{"):])["familyMetadataList"]
families = sorted((f for f in families if f["isOpenSource"]), key=lambda f: (f["popularity"], f["family"]))
lines = [(f["family"], KINDS[f["category"]], styles(f["fonts"])) for f in families]
bad = [b for i in range(0, len(lines), 25) for b in check(lines[i:i + 25])]
for b in bad:
    print("left out:", b)
kept = [l for l in lines if l not in bad]
OUT.write_text("".join("\t".join([n, k, *s]).rstrip() + "\n" for n, k, s in kept))
print(len(kept), "fonts,", OUT.stat().st_size, "bytes")
