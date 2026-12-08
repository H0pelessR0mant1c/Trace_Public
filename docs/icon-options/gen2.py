import math, random, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
OUT = sys.argv[1]
exec(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "gen.py")).read().split("opts = {")[0].replace("OUT = sys.argv[1]", ""))

WAVE = dict(x0=16, x1=92, cy=58, amp=15, cyc=5.0)
INK_END = 0.62  # fraction of the sketch already traced in ink

def base_pts(seed=7, jitter=0.35):
    return wave_pts(WAVE["x0"], WAVE["x1"], WAVE["cy"], WAVE["amp"], WAVE["cyc"], speech_env, seed, jitter=jitter)

def pencil_sketch(col, op, seed, passes=3, start=0.0):
    """Loose graphite underdrawing following the same wave, a couple of light passes."""
    out = ""
    base = base_pts()
    n = len(base)
    for k in range(passes):
        rnd = random.Random(seed + k)
        dx, dy = rnd.uniform(-0.8, 0.8), rnd.uniform(-1.2, 1.2)
        seg = [(x + dx + rnd.uniform(-0.3, 0.3), y + dy + rnd.uniform(-0.5, 0.5)) for x, y in base[int(start * n):]]
        d = ribbon(seg, lambda t: 0.75 + 0.3 * math.sin(math.pi * t * 7) ** 2, 70 + k)
        out += f'<path d="{d}" fill="{col}" opacity="{op}"/>'
    return out

def hatching(col, op, seed):
    """Soft graphite shading: short, tidy diagonal strokes in a band under the sketched wave."""
    rnd = random.Random(seed)
    base = base_pts()
    lines = ""
    for i in range(0, len(base), 4):
        x, y = base[i]
        t = i / (len(base) - 1)
        h = 7 + 9 * math.sin(math.pi * t)
        lines += (f'<line x1="{x - 2.6:.1f}" y1="{WAVE["cy"] + h / 2 + 6:.1f}" x2="{x + 2.6:.1f}" y2="{WAVE["cy"] - h / 2 + 6:.1f}" '
                  f'stroke="{col}" stroke-width="{rnd.uniform(0.5, 0.75):.2f}" stroke-linecap="round" opacity="{op * rnd.uniform(0.55, 1):.2f}"/>')
    return f'<g>{lines}</g>'

PAL = {
    "light": dict(bg="#F6F1E6", rule="#E2D9C6", margin="#E9A99A", ink="#1C2240", nib="#1C2240", nibhi="#F6F1E6", graphite="#6B6B70"),
    "dark":  dict(bg="#151518", rule="#26262C", margin="#4A3A66", ink="#F1EEE8", nib="#9D8CFF", nibhi="#151518", graphite="#9A9AA6"),
}

def paper(p):
    rules = "".join(f'<line x1="0" y1="{y}" x2="108" y2="{y}" stroke="{p["rule"]}" stroke-width="0.7"/>' for y in range(30, 100, 9))
    return f'<rect width="108" height="108" fill="{p["bg"]}"/>{rules}<line x1="18" y1="0" x2="18" y2="108" stroke="{p["margin"]}" stroke-width="0.8" opacity="0.8"/>'

def ink(col, nibcol, hi, full=False):
    base = base_pts()
    end = len(base) if full else int(INK_END * len(base))
    seg = base[:end]
    d = ribbon(seg, lambda t: 1.7 + 1.7 * math.sin(math.pi * min(1, t * 1.1)) ** 0.6, 11)
    tx, ty = seg[-1]
    return f'<path d="{d}" fill="{col}"/>' + nib(tx, ty, nibcol, hi)

def variant(kind, theme):
    if theme == "mono":
        body = ""
        if kind == "A3": body += hatching("#000", 0.3, 9)
        body += pencil_sketch("#000", 0.5, 5, start=0.0 if kind == "A" else 0.55)
        return body + ink("#000", "#000", None).replace('stroke="#fff"', 'stroke="#000" opacity="0"')
    p = PAL[theme]
    body = paper(p)
    if kind == "A3": body += hatching(p["graphite"], 0.45 if theme == "light" else 0.4, 9)
    body += pencil_sketch(p["graphite"], 0.7, 5, start=0.0)
    return body + ink(p["ink"], p["nib"], p["nibhi"])

names = {"A2": "Pencil sketch, inked up to the nib", "A3": "Same + soft pencil shading"}
svgs = {}
for k in names:
    for th in ("light", "dark", "mono"):
        svg = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108">{variant(k, th)}</svg>'
        svgs[(k, th)] = svg
        open(os.path.join(OUT, f"option-{k}-{th}.svg"), "w").write(svg)

you = [("#DCE7C8", "#2E4A1E"), ("#D8E2FF", "#1B3570"), ("#3A2E28", "#F3D2C1")]
def tile(b, mask, size):
    cid = f"m{abs(hash(b + mask + str(size))) % 10**9}"
    clip = ('<circle cx="54" cy="54" r="54"/>' if mask == "circle" else
            '<path d="M54,0 C96,0 108,12 108,54 C108,96 96,108 54,108 C12,108 0,96 0,54 C0,12 12,0 54,0 Z"/>')
    return (f'<svg width="{size}" height="{size}" viewBox="0 0 108 108"><defs><clipPath id="{cid}">{clip}</clipPath></defs>'
            f'<g clip-path="url(#{cid})"><g transform="translate(54 54) scale(1.12) translate(-54 -54)">{b}</g></g></svg>')
def body(svg): return svg.split(">", 1)[1].rsplit("</svg>", 1)[0]
rows = ""
for k, name in names.items():
    yt = "".join(tile(f'<rect width="108" height="108" fill="{bg}"/>' + body(svgs[(k, "mono")]).replace("#000", fg), "circle", 72) for bg, fg in you)
    rows += (f'<div class="row"><div class="name"><b>{k}</b><span>{name}</span></div>'
             f'<div class="cell light"><div class="lbl">Light</div>{tile(body(svgs[(k,"light")]),"squircle",170)}{tile(body(svgs[(k,"light")]),"circle",56)}</div>'
             f'<div class="cell dark"><div class="lbl">Dark</div>{tile(body(svgs[(k,"dark")]),"squircle",170)}{tile(body(svgs[(k,"dark")]),"circle",56)}</div>'
             f'<div class="cell you"><div class="lbl">Material You (3 example wallpapers)</div><div class="yrow">{yt}</div></div></div>')
html = f'''<!doctype html><html><head><meta charset="utf-8"><style>
body{{margin:0;background:#0d0d10;font-family:system-ui,sans-serif;color:#eee;padding:28px}}
h1{{font-size:22px;margin:0 0 20px}} .row{{display:flex;gap:16px;margin-bottom:18px}}
.name{{width:170px;flex-shrink:0;display:flex;flex-direction:column;justify-content:center}} .name b{{font-size:40px;color:#9D8CFF}} .name span{{font-size:15px;color:#bbb}}
.cell{{border-radius:18px;padding:14px 18px;display:flex;flex-direction:column;align-items:center;gap:10px;min-width:210px}}
.light{{background:#f3f3f6;color:#333}} .dark{{background:#000}} .you{{background:#202024;min-width:300px}}
.lbl{{font-size:12px;opacity:.75}} .yrow{{display:flex;gap:14px;align-items:center;height:100%}}
</style></head><body><h1>Trace icon — option A, refined — the ink traces over a pencil sketch that continues ahead of the nib</h1>{rows}</body></html>'''
open(os.path.join(OUT, "preview-A.html"), "w").write(html)
print("ok")
