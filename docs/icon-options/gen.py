import math, random, os, sys
OUT = sys.argv[1]

def wave_pts(x0, x1, cy, amp, cycles, env, seed, n=220, jitter=0.35):
    rnd = random.Random(seed)
    pts = []
    for i in range(n + 1):
        t = i / n
        x = x0 + (x1 - x0) * t
        e = env(t)
        y = cy - amp * e * math.sin(2 * math.pi * cycles * t + 0.4 * math.sin(7 * t))
        pts.append((x + rnd.uniform(-jitter, jitter) * 0.3, y + rnd.uniform(-jitter, jitter)))
    # smooth the jitter a little
    sm = [pts[0]]
    for i in range(1, len(pts) - 1):
        sm.append(((pts[i-1][0]+2*pts[i][0]+pts[i+1][0])/4, (pts[i-1][1]+2*pts[i][1]+pts[i+1][1])/4))
    sm.append(pts[-1])
    return sm

def ribbon(pts, wfun, seed):
    """Filled polygon around a polyline with varying width (ink pressure)."""
    rnd = random.Random(seed)
    left, right = [], []
    n = len(pts)
    for i, (x, y) in enumerate(pts):
        a = pts[max(i-1, 0)]; b = pts[min(i+1, n-1)]
        dx, dy = b[0]-a[0], b[1]-a[1]; L = math.hypot(dx, dy) or 1
        nx, ny = -dy/L, dx/L
        w = wfun(i/(n-1)) * (1 + rnd.uniform(-0.06, 0.06))
        left.append((x + nx*w/2, y + ny*w/2)); right.append((x - nx*w/2, y - ny*w/2))
    poly = left + right[::-1]
    return "M" + " L".join(f"{x:.2f},{y:.2f}" for x, y in poly) + " Z"

def polyline(pts):
    return "M" + " L".join(f"{x:.2f},{y:.2f}" for x, y in pts)

speech_env = lambda t: (math.sin(math.pi * t) ** 1.3) * (0.55 + 0.45 * math.sin(math.pi * 3 * t) ** 2)

# ---------------- Option A: Ink trace with pen nib ----------------
def option_a(theme):
    pal = {
        "light": dict(bg="#F6F1E6", rule="#E2D9C6", margin="#E9A99A", ink="#1C2240", nib="#1C2240", nibhi="#F6F1E6"),
        "dark":  dict(bg="#151518", rule="#26262C", margin="#4A3A66", ink="#F1EEE8", nib="#9D8CFF", nibhi="#151518"),
    }
    if theme == "mono":
        pts = wave_pts(22, 72, 58, 15, 3.6, speech_env, 7)
        d = ribbon(pts, lambda t: 2.4 + 1.8 * math.sin(math.pi * t) ** 0.6, 11)
        return f'<path d="{d}" fill="#000"/>' + nib(72.5, 58, "#000", None).replace('stroke="#fff"', 'stroke="#000" opacity="0"')
    p = pal[theme]
    rules = "".join(f'<line x1="0" y1="{y}" x2="108" y2="{y}" stroke="{p["rule"]}" stroke-width="0.7"/>' for y in range(30, 100, 9))
    margin = f'<line x1="22" y1="0" x2="22" y2="108" stroke="{p["margin"]}" stroke-width="0.8" opacity="0.8"/>'
    pts = wave_pts(22, 72, 58, 15, 3.6, speech_env, 7)
    d = ribbon(pts, lambda t: 1.6 + 1.6 * math.sin(math.pi * t) ** 0.6, 11)
    return (f'<rect width="108" height="108" fill="{p["bg"]}"/>{rules}{margin}'
            f'<path d="{d}" fill="{p["ink"]}"/>' + nib(72.5, 58, p["nib"], p["nibhi"]))

def nib(x, y, col, hi):
    # Fountain-pen nib: tip at (x, y), body leaning up-right; slit + breather hole.
    g = f'<g transform="translate({x},{y}) rotate(38)">'
    g += f'<path d="M0,0 L-5.2,-12 C-6.6,-15.5 -6.6,-19 -5.4,-22 L5.4,-22 C6.6,-19 6.6,-15.5 5.2,-12 Z" fill="{col}"/>'
    g += f'<rect x="-6.4" y="-27" width="12.8" height="5.4" rx="1.2" fill="{col}"/>'
    if hi:
        g += f'<line x1="0" y1="-1.5" x2="0" y2="-10.5" stroke="{hi}" stroke-width="0.9" stroke-linecap="round"/>'
        g += f'<circle cx="0" cy="-12.3" r="1.4" fill="{hi}"/>'
    else:
        g += '<line x1="0" y1="-1.5" x2="0" y2="-10.5" stroke="#fff" stroke-width="0.9"/>'
    return g + '</g>'

def _old_nib(x, y, col, hi):
    # fountain-pen nib pointing down-left, tip at the end of the line (76,56)
    g = (f'<g transform="translate({x},{y}) rotate(40)">'
         f'<path d="M0,-2 C4,-2 6,4 6,10 L6,20 L-6,20 L-6,10 C-6,4 -4,-2 0,-2 Z" transform="rotate(180) translate(0,-24)" fill="{col}"/>')
    if hi:
        g += (f'<line x1="0" y1="2" x2="0" y2="11" stroke="{hi}" stroke-width="0.9"/>'
              f'<circle cx="0" cy="12.5" r="1.3" fill="{hi}"/>')
    return g + '</g>'

# ---------------- Option B: Tracing paper over a waveform ----------------
def option_b(theme):
    bars_x = [32 + i * 4.4 for i in range(11)]
    hs = [6, 12, 20, 28, 18, 34, 24, 14, 22, 10, 6]
    def bars(col, op):
        return "".join(f'<rect x="{x-1.4:.1f}" y="{54-h/2:.1f}" width="2.8" height="{h}" rx="1.4" fill="{col}" opacity="{op}"/>' for x, h in zip(bars_x, hs))
    # traced outline following the bar tops, drawn by hand
    rnd = random.Random(3)
    top = [(30, 54)] + [(x + rnd.uniform(-0.6, 0.6), 54 - h/2 - 1.6 + rnd.uniform(-0.8, 0.8)) for x, h in zip(bars_x, hs)] + [(78, 54)]
    # smooth via catmull-rom
    def cr(points, steps=10):
        out = []
        P = [points[0]] + points + [points[-1]]
        for i in range(1, len(P) - 2):
            p0, p1, p2, p3 = P[i-1], P[i], P[i+1], P[i+2]
            for s in range(steps):
                t = s / steps
                t2, t3 = t*t, t*t*t
                out.append(tuple(0.5 * ((2*p1[k]) + (-p0[k]+p2[k])*t + (2*p0[k]-5*p1[k]+4*p2[k]-p3[k])*t2 + (-p0[k]+3*p1[k]-3*p2[k]+p3[k])*t3) for k in (0, 1)))
        out.append(points[-1]); return out
    curve = cr(top)
    mirrored = [(x, 108 - y) for x, y in curve]
    line_top = ribbon(curve, lambda t: 1.6 + 0.9 * math.sin(math.pi * t), 5)
    line_bot = ribbon(mirrored, lambda t: 1.6 + 0.9 * math.sin(math.pi * t), 6)
    if theme == "mono":
        return bars("#000", 0.45) + f'<path d="{line_top}" fill="#000"/><path d="{line_bot}" fill="#000"/>'
    pal = {"light": dict(bg="#EEF0F5", bar="#7F8AA3", sheet="#FFFFFF", fold="#D8DCE6", ink="#5B45D6"),
           "dark": dict(bg="#121216", bar="#5C6378", sheet="#2A2A33", fold="#3A3A46", ink="#A898FF")}[theme]
    sheet = (f'<g transform="rotate(-6 54 54)"><path d="M26,26 L74,26 L84,36 L84,82 L26,82 Z" fill="{pal["sheet"]}" opacity="0.55"/>'
             f'<path d="M74,26 L84,36 L74,36 Z" fill="{pal["fold"]}"/></g>')
    return (f'<rect width="108" height="108" fill="{pal["bg"]}"/>' + bars(pal["bar"], 1) + sheet +
            f'<path d="{line_top}" fill="{pal["ink"]}"/><path d="{line_bot}" fill="{pal["ink"]}"/>')

# ---------------- Option C: Pencil "T" waveform monogram ----------------
def option_c(theme):
    # waveform with a tall central spike that becomes the stem of a T; crossbar on top
    rnd = random.Random(9)
    xs = [i / 160 for i in range(161)]
    pts = []
    for t in xs:
        x = 24 + 60 * t
        local = math.exp(-((t - 0.5) / 0.035) ** 2)
        y = 64 - (9 * math.sin(math.pi * t) ** 0.8 * math.sin(2 * math.pi * 4.5 * t)) * (1 - local)
        pts.append((x, y + rnd.uniform(-0.25, 0.25)))
    k_ = 1.35 if theme == "mono" else 1.0
    wave = ribbon(pts, lambda t: k_ * (2.4 + 0.9 * math.sin(math.pi * t)), 2)
    stem = ribbon([(54 + rnd.uniform(-0.2, 0.2), 64 - 32 * k / 40) for k in range(41)], lambda t: k_ * (3.4 - 0.4 * t), 4)
    bar = ribbon([(37 + 34 * k / 40, 32.5 + 0.7 * math.sin(k / 6) + rnd.uniform(-0.15, 0.15)) for k in range(41)], lambda t: k_ * (3.6 + 0.3 * math.sin(math.pi * t)), 8)
    tip = '<path d="M84,62 l6,-2.2 l-0.2,4.4 Z" />'
    if theme == "mono":
        return f'<g fill="#000"><path d="{wave}"/><path d="{stem}"/><path d="{bar}"/></g>'
    pal = {"light": dict(bg="#FBFAF7", grain="#ECE8E0", g1="#3A3A3F", acc="#6E56CF", wood="#E8C38A", lead="#3A3A3F"),
           "dark": dict(bg="#1A1A1F", grain="#222229", g1="#E9E7E2", acc="#9D8CFF", wood="#C79A5A", lead="#E9E7E2")}[theme]
    grain = "".join(f'<circle cx="{random.Random(i).uniform(0,108):.1f}" cy="{random.Random(i+99).uniform(0,108):.1f}" r="0.35" fill="{pal["grain"]}"/>' for i in range(120))
    pencil = (f'<g transform="translate(84,64) rotate(-28)">'
              f'<path d="M0,0 L8,-2.6 L8,2.6 Z" fill="{pal["wood"]}"/><path d="M0,0 L2.6,-0.85 L2.6,0.85 Z" fill="{pal["lead"]}"/>'
              f'<rect x="8" y="-2.6" width="16" height="5.2" fill="{pal["acc"]}"/></g>')
    return (f'<rect width="108" height="108" fill="{pal["bg"]}"/>{grain}'
            f'<g fill="{pal["g1"]}"><path d="{wave}"/><path d="{stem}"/></g><path d="{bar}" fill="{pal["acc"]}"/>' + pencil)

opts = {"A": ("Ink trace", option_a), "B": ("Tracing paper", option_b), "C": ("Pencil T-wave", option_c)}
svgs = {}
for k, (name, f) in opts.items():
    for theme in ("light", "dark", "mono"):
        body = f(theme)
        svg = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108">{body}</svg>'
        svgs[(k, theme)] = svg
        open(os.path.join(OUT, f"option-{k}-{theme}.svg"), "w").write(svg)

# Preview sheet: adaptive icons are masked; show circle and squircle masks, plus Material You tints.
you = [("#DCE7C8", "#2E4A1E"), ("#D8E2FF", "#1B3570"), ("#3A2E28", "#F3D2C1")]  # light green, light blue, dark warm
def tile(svg_inner_body, mask, size):
    clip = ('<circle cx="54" cy="54" r="54"/>' if mask == "circle" else
            '<path d="M54,0 C96,0 108,12 108,54 C108,96 96,108 54,108 C12,108 0,96 0,54 C0,12 12,0 54,0 Z"/>')
    return (f'<svg width="{size}" height="{size}" viewBox="0 0 108 108"><defs><clipPath id="m{abs(hash(svg_inner_body+mask))%10**8}">{clip}</clipPath></defs>'
            f'<g clip-path="url(#m{abs(hash(svg_inner_body+mask))%10**8})"><g transform="translate(54 54) scale(1.12) translate(-54 -54)">{svg_inner_body}</g></g></svg>')
def body(svg): return svg.split(">", 1)[1].rsplit("</svg>", 1)[0]
def mono_tinted(svg, bg, fg):
    return f'<rect width="108" height="108" fill="{bg}"/>' + body(svg).replace("#000", fg)

rows = ""
for k, (name, _) in opts.items():
    cells = ""
    cells += f'<div class="cell light"><div class="lbl">Light</div>{tile(body(svgs[(k,"light")]),"squircle",150)}{tile(body(svgs[(k,"light")]),"circle",56)}</div>'
    cells += f'<div class="cell dark"><div class="lbl">Dark</div>{tile(body(svgs[(k,"dark")]),"squircle",150)}{tile(body(svgs[(k,"dark")]),"circle",56)}</div>'
    yt = "".join(tile(mono_tinted(svgs[(k,"mono")], bg, fg), "circle", 72) for bg, fg in you)
    cells += f'<div class="cell you"><div class="lbl">Material You (themed icons, 3 example wallpapers)</div><div class="yrow">{yt}</div></div>'
    rows += f'<div class="row"><div class="name"><b>{k}</b><span>{name}</span></div>{cells}</div>'
html = f'''<!doctype html><html><head><meta charset="utf-8"><style>
body{{margin:0;background:#0d0d10;font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;color:#eee;padding:28px}}
h1{{font-size:22px;margin:0 0 20px}} .row{{display:flex;gap:16px;align-items:stretch;margin-bottom:18px}}
.name{{width:120px;display:flex;flex-direction:column;justify-content:center}} .name b{{font-size:40px;color:#9D8CFF}} .name span{{font-size:15px;color:#bbb}}
.cell{{border-radius:18px;padding:14px 18px;display:flex;flex-direction:column;align-items:center;gap:10px;min-width:190px}}
.cell svg{{display:block}} .light{{background:#f3f3f6;color:#333}} .dark{{background:#000}} .you{{background:#202024;min-width:300px}}
.lbl{{font-size:12px;opacity:.75}} .yrow{{display:flex;gap:14px;align-items:center;height:100%}}
</style></head><body><h1>Trace — icon options (adaptive icon, shown with squircle + circle masks; small = home-screen size)</h1>{rows}</body></html>'''
open(os.path.join(OUT, "preview.html"), "w").write(html)
print("ok")
