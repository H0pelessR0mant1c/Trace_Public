import math, random, os, sys
OUT = sys.argv[1]
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "gen2.py")).read()
exec(src.split("names = {")[0].replace("OUT = sys.argv[1]", "").replace(
    'exec(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "gen.py")).read().split("opts = {")[0].replace("OUT = sys.argv[1]", ""))',
    'exec(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "gen.py")).read().split("opts = {")[0].replace("OUT = sys.argv[1]", ""))'))

def shading(col, op, seed, density=1.0):
    """Graphite shading like a pencil laid on its side: a soft, grainy tone plus many fine,
    closely packed slanted strokes, in a wide tilted band, kept right of the margin line."""
    rnd = random.Random(seed)
    cid = f"shade{seed}"
    band = 'cx="58" cy="61" rx="47" ry="27" transform="rotate(-16 58 61)"'
    defs = (f'<clipPath id="{cid}"><ellipse {band}/></clipPath>'
            f'<clipPath id="{cid}m"><rect x="19" y="0" width="89" height="108"/></clipPath>'
            f'<radialGradient id="{cid}g" cx="0.5" cy="0.5" r="0.5"><stop offset="0" stop-color="{col}" stop-opacity="{op*0.55:.2f}"/>'
            f'<stop offset="0.7" stop-color="{col}" stop-opacity="{op*0.35:.2f}"/><stop offset="1" stop-color="{col}" stop-opacity="0"/></radialGradient>'
            f'<filter id="{cid}n" x="0" y="0" width="1" height="1"><feTurbulence type="fractalNoise" baseFrequency="1.6" numOctaves="2" seed="{seed}"/>'
            f'<feColorMatrix values="0 0 0 0 0  0 0 0 0 0  0 0 0 0 0  0 0 0 -1.3 1.05"/><feComposite in2="SourceGraphic" operator="in"/></filter>')
    tone = f'<ellipse {band} fill="url(#{cid}g)" filter="url(#{cid}n)"/>'
    strokes = ""
    n = int(1600 * density)
    for i in range(n):
        x = rnd.uniform(8, 108); y = rnd.uniform(26, 100)
        u, v = (x - 58), (y - 61)
        a = math.radians(16)
        ur, vr = u * math.cos(a) - v * math.sin(a), u * math.sin(a) + v * math.cos(a)
        dist = math.hypot(ur / 47, vr / 27)
        if dist > 1 or rnd.random() < dist ** 1.6: continue
        L = rnd.uniform(3.5, 7.5)
        ang = math.radians(rnd.uniform(28, 40))  # slant, lower-left to upper-right
        dx, dy = math.cos(ang) * L / 2, -math.sin(ang) * L / 2
        o = op * rnd.uniform(0.25, 0.75) * (1 - 0.5 * dist)
        strokes += (f'<line x1="{x-dx:.1f}" y1="{y-dy:.1f}" x2="{x+dx:.1f}" y2="{y+dy:.1f}" stroke="{col}" '
                    f'stroke-width="{rnd.uniform(0.25, 0.5):.2f}" stroke-linecap="round" opacity="{o:.2f}"/>')
    return f'<defs>{defs}</defs><g clip-path="url(#{cid}m)">{tone}<g clip-path="url(#{cid})">{strokes}</g></g>'

def fountain(x, y, theme, mono=False):
    """Fountain pen with full body: nib, black grip section, gold ring, barrel running off the edge."""
    if mono:
        g = f'<g transform="translate({x},{y}) rotate(38)">'
        g += '<path d="M0,0 L-5.2,-12 C-6.6,-15.5 -6.6,-19 -5.4,-22 L5.4,-22 C6.6,-19 6.6,-15.5 5.2,-12 Z" fill="#000"/>'
        g += '<path d="M-5.6,-22 L5.6,-22 L6.4,-34 L-6.4,-34 Z" fill="#000"/>'
        g += '<rect x="-6.9" y="-120" width="13.8" height="84" rx="2.4" fill="#000"/></g>'
        return g
    dark = theme == "dark"
    nibc = "#9D8CFF" if dark else "#C9A447"
    nibhi = "#151518" if dark else "#7A5F1C"
    body = "#34343C" if dark else "#1B1B20"
    rim = "#5A5A66" if dark else "#000"
    g = (f'<defs><linearGradient id="fgold{int(dark)}" x1="0" x2="1"><stop offset="0" stop-color="#8A6A22"/>'
         f'<stop offset="0.45" stop-color="#F6D98A"/><stop offset="1" stop-color="#9C7A2C"/></linearGradient>'
         f'<linearGradient id="fnib{int(dark)}" x1="0" x2="1"><stop offset="0" stop-color="{nibc}" stop-opacity="0.85"/>'
         f'<stop offset="0.5" stop-color="{nibc}"/><stop offset="1" stop-color="{nibc}" stop-opacity="0.8"/></linearGradient></defs>')
    g += f'<g transform="translate({x},{y}) rotate(38)">'
    g += f'<path d="M0,0 L-5.2,-12 C-6.6,-15.5 -6.6,-19 -5.4,-22 L5.4,-22 C6.6,-19 6.6,-15.5 5.2,-12 Z" fill="url(#fnib{int(dark)})"/>'
    g += f'<line x1="0" y1="-1.5" x2="0" y2="-10.5" stroke="{nibhi}" stroke-width="0.9" stroke-linecap="round"/><circle cx="0" cy="-12.3" r="1.4" fill="{nibhi}"/>'
    g += f'<path d="M-5.6,-22 L5.6,-22 L6.4,-34 L-6.4,-34 Z" fill="{body}" stroke="{rim}" stroke-width="0.4"/>'
    g += f'<rect x="-6.9" y="-37.2" width="13.8" height="3.4" rx="0.8" fill="url(#fgold{int(dark)})"/>'
    g += f'<rect x="-6.9" y="-120" width="13.8" height="83" rx="2.4" fill="{body}" stroke="{rim}" stroke-width="0.4"/>'
    g += f'<rect x="-4.4" y="-119" width="2" height="80" rx="1" fill="#FFFFFF" opacity="{0.28 if dark else 0.16}"/>'
    g += f'<rect x="4.2" y="-90" width="1.6" height="40" rx="0.8" fill="url(#fgold{int(dark)})"/>'  # clip
    return g + '</g>'

def rollerball(x, y, theme_dark, mono=False):
    """Black barrel, gold cone, steel tip; tip at (x, y), body leaning up-right."""
    if mono:
        return (f'<g transform="translate({x},{y}) rotate(32)">'
                f'<path d="M-0.9,-1 L0.9,-1 L1.8,-5 L-1.8,-5 Z" fill="#000"/>'
                f'<path d="M-2.2,-5 L2.2,-5 L4.6,-14 L-4.6,-14 Z" fill="#000"/>'
                f'<rect x="-5.2" y="-120" width="10.4" height="106.5" rx="2" fill="#000"/></g>')
    barrel = "#202024" if not theme_dark else "#34343C"
    rim = "#5A5A66" if theme_dark else "#000"
    return (f'<defs><linearGradient id="gold{int(theme_dark)}" x1="0" x2="1">'
            f'<stop offset="0" stop-color="#8A6A22"/><stop offset="0.45" stop-color="#F6D98A"/><stop offset="1" stop-color="#9C7A2C"/></linearGradient>'
            f'<linearGradient id="steel{int(theme_dark)}" x1="0" x2="1"><stop offset="0" stop-color="#6E7076"/><stop offset="0.5" stop-color="#E4E6EA"/><stop offset="1" stop-color="#7A7C82"/></linearGradient></defs>'
            f'<g transform="translate({x},{y}) rotate(32)">'
            f'<path d="M-0.8,-0.6 L0.8,-0.6 L1.7,-5 L-1.7,-5 Z" fill="url(#steel{int(theme_dark)})"/>'
            f'<path d="M-2.1,-5 L2.1,-5 L4.6,-14 L-4.6,-14 Z" fill="url(#gold{int(theme_dark)})"/>'
            f'<rect x="-5.1" y="-15.6" width="10.2" height="2.2" rx="0.8" fill="url(#gold{int(theme_dark)})"/>'
            f'<rect x="-5.2" y="-120" width="10.4" height="104.6" rx="2" fill="{barrel}" stroke="{rim}" stroke-width="0.4"/>'
            f'<rect x="-3.2" y="-119" width="1.6" height="102" rx="0.8" fill="#FFFFFF" opacity="{0.3 if theme_dark else 0.18}"/></g>')

def compose(pen, theme):
    base = base_pts()
    end = int(INK_END * len(base))
    tx, ty = base[end - 1]
    if theme == "mono":
        body = shading("#000", 0.45, 21, 0.7) + pencil_sketch("#000", 0.55, 5, start=0.55)
        seg = base[:end]
        body += f'<path d="{ribbon(seg, lambda t: 1.9 + 1.6 * math.sin(math.pi * min(1, t * 1.1)) ** 0.6, 11)}" fill="#000"/>'
        body += fountain(tx, ty, "mono", True) if pen == "nib" else rollerball(tx, ty, False, True)
        return body
    p = PAL[theme]
    ink_col = "#1C2240" if theme == "light" else "#C9D2FF"
    body = paper(p) + shading(p["graphite"], 0.75 if theme == "light" else 0.65, 21)
    body += pencil_sketch(p["graphite"], 0.8, 5)
    seg = base[:end]
    body += f'<path d="{ribbon(seg, lambda t: 1.5 + 1.4 * math.sin(math.pi * min(1, t * 1.1)) ** 0.6, 11)}" fill="{ink_col}"/>'
    body += fountain(tx, ty, theme) if pen == "nib" else rollerball(tx, ty, theme == "dark")
    return body

names = {"A4": ("nib", "Fountain pen, full body"), "A5": ("roller", "Rollerball, full body (like your sketch)")}
svgs = {}
for k, (pen, _) in names.items():
    for th in ("light", "dark", "mono"):
        svg = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108">{compose(pen, th)}</svg>'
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
for k, (_, name) in names.items():
    yt = "".join(tile(f'<rect width="108" height="108" fill="{bg}"/>' + body(svgs[(k, "mono")]).replace("#000", fg), "circle", 72) for bg, fg in you)
    rows += (f'<div class="row"><div class="name"><b>{k}</b><span>{name}</span></div>'
             f'<div class="cell light"><div class="lbl">Light</div>{tile(body(svgs[(k,"light")]),"squircle",200)}{tile(body(svgs[(k,"light")]),"circle",56)}</div>'
             f'<div class="cell dark"><div class="lbl">Dark</div>{tile(body(svgs[(k,"dark")]),"squircle",200)}{tile(body(svgs[(k,"dark")]),"circle",56)}</div>'
             f'<div class="cell you"><div class="lbl">Material You (3 example wallpapers)</div><div class="yrow">{yt}</div></div></div>')
html = f'''<!doctype html><html><head><meta charset="utf-8"><style>
body{{margin:0;background:#0d0d10;font-family:system-ui,sans-serif;color:#eee;padding:28px;width:1060px}}
h1{{font-size:22px;margin:0 0 20px}} .row{{display:flex;gap:16px;margin-bottom:18px}}
.name{{width:190px;flex-shrink:0;display:flex;flex-direction:column;justify-content:center}} .name b{{font-size:40px;color:#9D8CFF}} .name span{{font-size:15px;color:#bbb}}
.cell{{border-radius:18px;padding:14px 18px;display:flex;flex-direction:column;align-items:center;gap:10px;min-width:230px}}
.light{{background:#f3f3f6;color:#333}} .dark{{background:#000}} .you{{background:#202024;min-width:290px}}
.lbl{{font-size:12px;opacity:.75}} .yrow{{display:flex;gap:14px;align-items:center;height:100%}}
</style></head><body><h1>Trace icon — pen body runs off the edge</h1>{rows}</body></html>'''
open(os.path.join(OUT, "preview-A45.html"), "w").write(html)
print("ok")
