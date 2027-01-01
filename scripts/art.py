#!/usr/bin/env python3
"""Artwork and launcher icons for Leitstand, from one deterministic script.

    python3 scripts/art.py             # launcher vectors, SVGs, banner, hero
    python3 scripts/art.py --mobile    # German and English stories and feed images
    python3 scripts/art.py --marketing # hero, README banner, GitHub and Open Graph previews
    python3 scripts/art.py --check     # exit 1 if a generated SVG/XML differs from the committed one
    python3 scripts/art.py --screens   # docs/screenshots/*.webp + overview strips from ScreenshotTest PNGs
    python3 scripts/art.py --site      # website/assets: gallery cards (en, de), agent showcase, touch icon

Visual identity (matching Color.kt — "a control room at night"):
  - App logo / launcher icon / status-bar icon / website mark: the classic, clean terminal prompt
    mark `>_` (signal cyan `#7FD8E8` chevron + warm amber `#F2B45A` cursor) on deep slate `#0F1720`.
  - About card: a robot agent, a hand-drawn vector (res/drawable/about_agent.xml).
"""
import math
import pathlib
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
# Playwright's headless shell starts and quits in a fraction of the time; the installed Chrome is the fallback.
SHELLS = sorted(pathlib.Path.home().glob("Library/Caches/ms-playwright/chromium_headless_shell-*/*/chrome-headless-shell"))
CHROME = str(SHELLS[-1]) if SHELLS else "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
DRAWABLE = ROOT / "app/src/main/res/drawable"

# Control-room palette (from app/src/main/java/io/celox/leitstand/ui/theme/Color.kt)
NIGHT = "#0F1418"
NIGHT_DEEP = "#0A0E12"
ICON_BG = "#0F1720"
ICON_BG_LIGHT = "#172432"
SLATE_CARD = "#151D24"
SLATE_HEADER = "#1D2730"
SLATE_EDGE = "#2A3844"
CYAN = "#7FD8E8"
CYAN_DIM = "#2B6978"
AMBER = "#F2B45A"
AMBER_DIM = "#633F00"



# --------------------------------------------------------------------------- shape helpers

class El:
    """One vector element. [d] is SVG path data; [fill] is a hex colour, None, or ("grad", id, bbox)."""

    def __init__(self, d, fill=None, stroke=None, sw=3.6, opacity=1.0, rot=None, tag=""):
        self.d = d
        self.fill = fill
        self.stroke = stroke
        self.sw = sw
        self.opacity = opacity
        self.rot = rot
        self.tag = tag


def n(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s == "-0" else s


def circle_d(cx, cy, r):
    return ellipse_d(cx, cy, r, r)


def ellipse_d(cx, cy, rx, ry):
    return (f"M{n(cx - rx)},{n(cy)}a{n(rx)},{n(ry)} 0 1,0 {n(2 * rx)},0"
            f"a{n(rx)},{n(ry)} 0 1,0 {n(-2 * rx)},0z")


def rrect_d(x, y, w, h, r):
    return (f"M{n(x + r)},{n(y)}h{n(w - 2 * r)}a{n(r)},{n(r)} 0 0,1 {n(r)},{n(r)}v{n(h - 2 * r)}"
            f"a{n(r)},{n(r)} 0 0,1 {n(-r)},{n(r)}h{n(-(w - 2 * r))}a{n(r)},{n(r)} 0 0,1 {n(-r)},{n(-r)}"
            f"v{n(-(h - 2 * r))}a{n(r)},{n(r)} 0 0,1 {n(r)},{n(-r)}z")


def C(cx, cy, r, fill=None, stroke=None, **kw):
    return El(circle_d(cx, cy, r), fill, stroke, **kw)


def E(cx, cy, rx, ry, fill=None, stroke=None, **kw):
    return El(ellipse_d(cx, cy, rx, ry), fill, stroke, **kw)


def P(d, fill=None, stroke=None, **kw):
    return El(d, fill, stroke, **kw)


# --------------------------------------------------------------------------- classic `>_` app logo

# Prompt geometry in 108 x 108 adaptive-icon space (safe zone: circle centered at 54,54 with r <= 33).
# Farthest corner is (29, 41.2) -> hypot(-25, -12.8) = 28.09 dp, comfortably inside the 33 dp safe circle.
PROMPT_CHEVRON_108 = "M33.2,37 L51.5,51.5 L33.2,66 L29,60.7 L40.7,51.5 L29,42.3 Z"
PROMPT_CURSOR_108 = rrect_d(53.5, 59.5, 25.0, 6.5, 2.2)

# Status-bar geometry in 24 x 24 space (crisp white silhouette).
PROMPT_CHEVRON_24 = "M4.2,5.2 L12.4,11.8 L4.2,18.4 L2.1,15.8 L7.1,11.8 L2.1,7.8 Z"
PROMPT_CURSOR_24 = rrect_d(12.8, 15.6, 9.2, 3.0, 1.0)


def svg_icon(clip=None, flat=False, size=512):
    """The `>_` app logo as SVG: full bleed (clip None) or rounded squircle mark ("squircle")."""
    defs = "<defs>"
    if not flat:
        defs += (
            f'<radialGradient id="ibg" cx="54" cy="46" r="62" gradientUnits="userSpaceOnUse">'
            f'<stop offset="0" stop-color="{ICON_BG_LIGHT}"/>'
            f'<stop offset="1" stop-color="{ICON_BG}"/></radialGradient>'
        )
    if clip:
        defs += '<clipPath id="m"><rect x="18" y="18" width="72" height="72" rx="18"/></clipPath>'
    defs += "</defs>"
    bg_fill = ICON_BG if flat else "url(#ibg)"
    body = (
        f'<rect width="108" height="108" fill="{bg_fill}"/>'
        f'<path d="{PROMPT_CHEVRON_108}" fill="{CYAN}"/>'
        f'<path d="{PROMPT_CURSOR_108}" fill="{AMBER}"/>'
    )
    if clip:
        body = f'<g clip-path="url(#m)">{body}</g>'
    vb = "18 18 72 72" if clip else "0 0 108 108"
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vb}" width="{size}" height="{size}">'
            f"{defs}{body}</svg>\n")


# --------------------------------------------------------------------------- SVG writer & scenes

def svg_el(e):
    fill = "none" if e.fill is None else (f"url(#{e.fill[1]})" if isinstance(e.fill, tuple) else e.fill)
    a = [f'd="{e.d}"', f'fill="{fill}"']
    if e.stroke:
        a.append(f'stroke="{e.stroke}" stroke-width="{n(e.sw)}" stroke-linejoin="round" stroke-linecap="round"')
    if e.opacity != 1.0:
        a.append(f'opacity="{n(e.opacity)}"')
    if e.rot:
        a.append(f'transform="rotate({n(e.rot[0])} {n(e.rot[1])} {n(e.rot[2])})"')
    return f"<path {' '.join(a)}/>"


def svg_group(els, tx=0, ty=0, s=1, rot=0, flip=False):
    t = f"translate({n(tx)},{n(ty)}) scale({n(s)})"
    if flip:
        t += " translate(400,0) scale(-1,1)"
    if rot:
        t += f" rotate({n(rot)} 200 300)"
    return f'<g transform="{t}">' + "".join(svg_el(e) for e in els) + "</g>"


DEFS = (
    "<defs>"
    '<pattern id="grid" width="40" height="40" patternUnits="userSpaceOnUse">'
    f'<path d="M40,0 H0 V40" fill="none" stroke="{CYAN}" stroke-width="1" opacity=".055"/></pattern>'
    '<radialGradient id="vig" cx="50%" cy="45%" r="72%">'
    '<stop offset="0" stop-color="#000" stop-opacity="0"/>'
    f'<stop offset="1" stop-color="{NIGHT_DEEP}" stop-opacity=".88"/></radialGradient>'
    '<radialGradient id="halo" cx="50%" cy="50%" r="50%">'
    f'<stop offset="0" stop-color="{CYAN}" stop-opacity=".26"/>'
    f'<stop offset=".55" stop-color="{CYAN_DIM}" stop-opacity=".10"/>'
    f'<stop offset="1" stop-color="{NIGHT}" stop-opacity="0"/></radialGradient>'
    '<radialGradient id="amberhalo" cx="50%" cy="50%" r="50%">'
    f'<stop offset="0" stop-color="{AMBER}" stop-opacity=".18"/>'
    f'<stop offset="1" stop-color="{NIGHT}" stop-opacity="0"/></radialGradient>'
    "</defs>"
)


def radar_arcs(cx, cy, radii):
    """Calm concentric control-room telemetry rings around (cx, cy)."""
    out = []
    for i, r in enumerate(radii):
        col = CYAN if i % 2 == 0 else AMBER
        op = 0.14 if i == 0 else (0.09 if i == 1 else 0.06)
        dash = ' stroke-dasharray="10 14"' if i % 2 == 1 else ""
        out.append(f'<circle cx="{n(cx)}" cy="{n(cy)}" r="{n(r)}" fill="none" stroke="{col}" '
                   f'stroke-width="2" opacity="{n(op)}"{dash}/>')
    return "".join(out)


TOOL_LOGOS = {
    "#FF8A4C": (
        "M4.709 15.955l4.72-2.647.08-.23-.08-.128H9.2l-.79-.048-2.698-.073-2.339-.097"
        "-2.266-.122-.571-.121L0 11.784l.055-.352.48-.321.686.06 1.52.103 2.278.158 1.652.097"
        " 2.449.255h.389l.055-.157-.134-.098-.103-.097-2.358-1.596-2.552-1.688-1.336-.972"
        "-.724-.491-.364-.462-.158-1.008.656-.722.881.06.225.061.893.686 1.908 1.476 2.491 1.833"
        ".365.304.145-.103.019-.073-.164-.274-1.355-2.446-1.446-2.49-.644-1.032-.17-.619"
        "a2.97 2.97 0 01-.104-.729L6.283.134 6.696 0l.996.134.42.364.62 1.414 1.002 2.229"
        " 1.555 3.03.456.898.243.832.091.255h.158V9.01l.128-1.706.237-2.095.23-2.695.08-.76"
        ".376-.91.747-.492.584.28.48.685-.067.444-.286 1.851-.559 2.903-.364 1.942h.212"
        "l.243-.242.985-1.306 1.652-2.064.73-.82.85-.904.547-.431h1.033l.76 1.129-.34 1.166"
        "-1.064 1.347-.881 1.142-1.264 1.7-.79 1.36.073.11.188-.02 2.856-.606 1.543-.28"
        " 1.841-.315.833.388.091.395-.328.807-1.969.486-2.309.462-3.439.813-.042.03.049.061"
        " 1.549.146.662.036h1.622l3.02.225.79.522.474.638-.079.485-1.215.62-1.64-.389-3.829-.91"
        "-1.312-.329h-.182v.11l1.093 1.068 2.006 1.81 2.509 2.33.127.578-.322.455-.34-.049"
        "-2.205-1.657-.851-.747-1.926-1.62h-.128v.17l.444.649 2.345 3.521.122 1.08-.17.353"
        "-.608.213-.668-.122-1.374-1.925-1.415-2.167-1.143-1.943-.14.08-.674 7.254-.316.37"
        "-.729.28-.607-.461-.322-.747.322-1.476.389-1.924.315-1.53.286-1.9.17-.632-.012-.042"
        "-.14.018-1.434 1.967-2.18 2.945-1.726 1.845-.414.164-.717-.37.067-.662.401-.589"
        " 2.388-3.036 1.44-1.882.93-1.086-.006-.158h-.055L4.132 18.56l-1.13.146-.487-.456"
        ".061-.746.231-.243 1.908-1.312-.006.006z"
    ),
    "#5BE38C": (
        "M8.086.457a6.105 6.105 0 013.046-.415c1.333.153 2.521.72 3.564 1.7a.117.117"
        " 0 00.107.029c1.408-.346 2.762-.224 4.061.366l.063.03.154.076c1.357.703 2.33 1.77"
        " 2.918 3.198.278.679.418 1.388.421 2.126a5.655 5.655 0 01-.18 1.631.167.167 0 00.04.155"
        " 5.982 5.982 0 011.578 2.891c.385 1.901-.01 3.615-1.183 5.14l-.182.22a6.063 6.063"
        " 0 01-2.934 1.851.162.162 0 00-.108.102c-.255.736-.511 1.364-.987 1.992-1.199 1.582"
        "-2.962 2.462-4.948 2.451-1.583-.008-2.986-.587-4.21-1.736a.145.145 0 00-.14-.032"
        "c-.518.167-1.04.191-1.604.185a5.924 5.924 0 01-2.595-.622 6.058 6.058 0 01-2.146-1.781"
        "c-.203-.269-.404-.522-.551-.821a7.74 7.74 0 01-.495-1.283 6.11 6.11 0 01-.017-3.064"
        ".166.166 0 00.008-.074.115.115 0 00-.037-.064 5.958 5.958 0 01-1.38-2.202 5.196 5.196"
        " 0 01-.333-1.589 6.915 6.915 0 01.188-2.132c.45-1.484 1.309-2.648 2.577-3.493"
        ".282-.188.55-.334.802-.438.286-.12.573-.22.861-.304a.129.129 0 00.087-.087A6.016 6.016"
        " 0 015.635 2.31C6.315 1.464 7.132.846 8.086.457zm-.804 7.85a.848.848 0 00-1.473.842"
        "l1.694 2.965-1.688 2.848a.849.849 0 001.46.864l1.94-3.272a.849.849 0 00.007-.854"
        "l-1.94-3.393zm5.446 6.24a.849.849 0 000 1.695h4.848a.849.849 0 000-1.696h-4.848z"
    ),
    "#6EA8FF": (
        "M21.751 22.607c1.34 1.005 3.35.335 1.508-1.508C17.73 15.74 18.904 1 12.037 1"
        " 5.17 1 6.342 15.74.815 21.1c-2.01 2.009.167 2.511 1.507 1.506 5.192-3.517 4.857-9.714"
        " 9.715-9.714 4.857 0 4.522 6.197 9.714 9.715z"
    ),
}


def terminal(x, y, w, h, accent, status=None, lines=5, seed=0):
    """A calm dark-slate terminal window: header bar, official tool logo, coloured code bars."""
    border = AMBER if status else SLATE_EDGE
    bw = 3.5 if status else 2.5
    logo_d = TOOL_LOGOS.get(accent)
    if logo_d:
        rule = ' fill-rule="evenodd"' if accent == "#5BE38C" else ""
        glyph = f'<g transform="translate({n(x + 15)},{n(y + 11)}) scale(0.75)"><path d="{logo_d}" fill="{accent}"{rule}/></g>'
    else:
        glyph = f'<path d="{circle_d(x + 24, y + 20, 6.5)}" fill="{accent}"/>'
    out = [
        f'<path d="{rrect_d(x, y, w, h, 16)}" fill="{SLATE_CARD}" stroke="{border}" stroke-width="{bw}"/>',
        f'<path d="{rrect_d(x + 2, y + 2, w - 4, 36, 14)}" fill="{SLATE_HEADER}"/>',
        glyph,
    ]
    room = w - 64 - (108 if status else 24)
    out.append(f'<path d="{rrect_d(x + 44, y + 14, min(150, room), 12, 6)}" fill="{accent}" opacity=".82"/>')
    if status:
        out.append(f'<path d="{rrect_d(x + w - 96, y + 10, 78, 20, 10)}" fill="{status}"/>')
    rnd = (seed * 9301 + 49297) % 233280
    ly = y + 58
    for i in range(lines):
        rnd = (rnd * 9301 + 49297) % 233280
        lw = (0.32 + 0.55 * rnd / 233280) * (w - 56)
        col = [accent, "#7F919D", "#7F919D", CYAN, "#7F919D"][i % 5]
        out.append(f'<path d="{rrect_d(x + 24, ly, lw, 10, 5)}" fill="{col}" opacity="{".85" if i % 5 == 0 else ".45"}"/>')
        ly += 24
        if ly > y + h - 26:
            break
    return "".join(out)


def svg_doc(w, h, body, defs=DEFS):
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}">{defs}{body}</svg>'


def backdrop(w, h, cx, cy, halo_r):
    return (
        f'<rect width="{w}" height="{h}" fill="{NIGHT}"/>'
        f'<rect width="{w}" height="{h}" fill="url(#grid)"/>'
        f'<circle cx="{n(cx)}" cy="{n(cy)}" r="{n(halo_r)}" fill="url(#halo)"/>'
        f'<circle cx="{n(cx + halo_r * 0.45)}" cy="{n(cy + halo_r * 0.25)}" r="{n(halo_r * 0.7)}" fill="url(#amberhalo)"/>'
        + radar_arcs(cx, cy, [halo_r * 0.48, halo_r * 0.76, halo_r * 1.05])
        + f'<rect width="{w}" height="{h}" fill="url(#vig)"/>'
    )


def mobile_terminal(cx, cy, scale):
    panels = "".join(
        terminal(x, y, 390, 212, color, None, 4, i)
        for i, (x, y, color) in enumerate([
            (-535, -240, CYAN), (145, -188, AMBER),
            (-535, 0, "#88D9AE"), (145, 52, "#91ABF5")])
    )
    return f"""<g transform="translate({cx} {cy}) scale({scale})">
      {panels}
      <linearGradient id="rim" x2="1" y2="1">
        <stop stop-color="{CYAN}"/><stop offset=".46" stop-color="#395361"/>
        <stop offset=".8" stop-color="#536675"/><stop offset="1" stop-color="{AMBER}"/>
      </linearGradient>
      <linearGradient id="glass" x2=".35" y2="1">
        <stop stop-color="#193747"/><stop offset=".65" stop-color="{ICON_BG}"/>
        <stop offset="1" stop-color="#202328"/>
      </linearGradient>
      <g transform="rotate(-9)">
        <rect x="-212" y="-384" width="424" height="800" rx="76" fill="#060B10" opacity=".65"/>
        <rect x="-204" y="-400" width="408" height="800" rx="68" fill="#070C10" stroke="url(#rim)" stroke-width="9"/>
        <rect x="-187" y="-383" width="374" height="766" rx="53" fill="url(#glass)"/>
        <circle cy="-350" r="13" fill="#070C10"/>
        <g transform="scale(5.5) translate(-54 -52)">
          <path d="{PROMPT_CHEVRON_108}" fill="{CYAN}"/>
          <path d="{PROMPT_CURSOR_108}" fill="{AMBER}"/>
        </g>
        <rect x="-67" y="346" width="134" height="9" rx="4.5" fill="#9DB4BF"/>
      </g>
    </g>"""


def banner():
    return svg_doc(1600, 520, backdrop(1600, 520, 380, 260, 440)
                   + mobile_terminal(380, 260, .55) + wordmark(775, 275, 1.22))


def wordmark(x, y, scale):
    return f"""<g transform="translate({x} {y}) scale({scale})" font-family="Helvetica Neue,Arial,sans-serif">
      <text fill="{CYAN}" y="-122" font-size="21" font-weight="600" letter-spacing="4">SSH FOR ANDROID</text>
      <text fill="#F2F7FA" font-weight="700" font-size="126" letter-spacing="-6">Leitstand</text>
      <text fill="#C5D6DE" y="70" font-size="34">Your coding agents, in your pocket.</text>
    </g>"""


def mobile_marketing():
    """Story, portrait feed and a second story showing the actual Android terminal."""
    import base64

    out = ROOT / "docs/marketing"
    out.mkdir(exist_ok=True)
    for lang, claim, demo in [
        ("de", "Deine Coding-Agenten in der Tasche.", "Direkt im Terminal antworten."),
        ("en", "Your coding agents, in your pocket.", "Reply right in the terminal."),
    ]:
        shot = ROOT / f"docs/screenshots/{lang}-mirror.webp"
        data = base64.b64encode(shot.read_bytes()).decode()
        for name, height, title_y, center, scale in [
            ("story", 1920, 495, 1030, .90),
            ("feed", 1350, 272, 745, .79),
            ("story-terminal", 1920, 359, 1015, .86),
        ]:
            live = name == "story-terminal"
            body = backdrop(1080, height, 540, center, 720)
            if live:
                body += f"""
                  <g transform="translate(540 {center}) scale({scale})">
                    <rect x="-290" y="-605" width="580" height="1210" rx="66"
                          fill="#05090C" stroke="#688592" stroke-width="5"/>
                    <clipPath id="screen"><rect x="-270" y="-585" width="540" height="1171" rx="48"/></clipPath>
                    <image x="-270" y="-585" width="540" height="1171" clip-path="url(#screen)"
                           href="data:image/webp;base64,{data}"/>
                  </g>"""
            else:
                body += mobile_terminal(540, center, scale)
            footer = height - (265 if height == 1920 else 115)
            body += f"""
              <g text-anchor="middle" font-family="Helvetica Neue,Arial,sans-serif">
                <text x="540" y="{title_y - 151}" fill="{CYAN}" font-size="31"
                      font-weight="600" letter-spacing="6">SSH FOR ANDROID</text>
                <text x="540" y="{title_y}" fill="#F2F7FA" font-weight="700"
                      font-size="155" letter-spacing="-7">Leitstand</text>
                <text x="540" y="{title_y + 72}" fill="#D6E4EA" font-size="47">{demo if live else claim}</text>
                <text x="540" y="{footer}" fill="{AMBER}" font-family="Menlo,monospace"
                      font-size="41" font-weight="bold">leitstand.celox.io</text>
              </g>"""
            render(svg_doc(1080, height, body), 1080, height, out / f"{name}-{lang}.png")


def marketing():
    webp(banner(), 1600, 520, ROOT / "docs/banner.webp", 90)
    render(hero(), 2912, 1440, ROOT / "docs/hero.png")
    assets = ROOT / "website/assets"
    for width in (1400, 2400):
        subprocess.run(["cwebp", "-quiet", "-q", "82", "-m", "6", "-resize", str(width), "0",
                        str(ROOT / "docs/hero.png"), "-o", str(assets / f"hero-{width}.webp")], check=True)
    subprocess.run(["magick", str(ROOT / "docs/hero.png"), "-resize", "1600x", "-quality", "84",
                    str(assets / "hero.jpg")], check=True)
    card = svg_doc(1280, 640, backdrop(1280, 640, 320, 320, 420)
                   + mobile_terminal(320, 320, .54) + wordmark(660, 336, 1))
    png = ROOT / "docs/social-preview.png"
    render(card, 1280, 640, png)
    subprocess.run(["magick", str(png), "-resize", "1200x630^", "-gravity", "center",
                    "-extent", "1200x630", "-quality", "90", str(ROOT / "website/assets/og.jpg")], check=True)


def hero():
    """Keep the right side clear for the live page copy."""
    W, H = 2912, 1440
    cx, cy = 725, 590
    tabs = "".join(
        terminal(140 + i * 300, 1170, 270, 200, c, st, 3, i)
        for i, (c, st) in enumerate([("#FF8A4C", None), ("#5BE38C", AMBER), ("#6EA8FF", None), ("#B1CBD1", None)])
    )
    body = (
        f'<rect width="{W}" height="{H}" fill="{NIGHT}"/>'
        f'<rect width="{W}" height="{H}" fill="url(#grid)"/>'
        f'<circle cx="{n(cx)}" cy="{n(cy)}" r="760" fill="url(#halo)"/>'
        f'<circle cx="{n(cx + 260)}" cy="{n(cy + 240)}" r="520" fill="url(#amberhalo)"/>'
        + radar_arcs(cx, cy, [340, 540, 760])
        + f'<linearGradient id="fade" x1="0" y1="0" x2="1" y2="0">'
          f'<stop offset=".28" stop-color="{NIGHT}" stop-opacity="0"/>'
          f'<stop offset=".50" stop-color="{NIGHT}" stop-opacity="1"/></linearGradient>'
        + f'<rect width="{W}" height="{H}" fill="url(#fade)"/>'
        + f'<rect width="{W}" height="{H}" fill="url(#vig)" opacity=".65"/>'
        + mobile_terminal(cx, cy, 1.08)
        + tabs
    )
    return svg_doc(W, H, body)


# --------------------------------------------------------------------------- Android vector drawables

XML_HEAD = '<?xml version="1.0" encoding="utf-8"?>\n'


def vd_colour(c, alpha=1.0):
    return f"#{round(alpha * 255):02X}{c[1:].upper()}"


def vd_doc(body, size=108, aapt=False, comment=""):
    ns = '\n    xmlns:aapt="http://schemas.android.com/aapt"' if aapt else ""
    return (XML_HEAD + f"<!-- Generated by scripts/art.py{comment}. Do not edit by hand. -->\n"
            f'<vector xmlns:android="http://schemas.android.com/apk/res/android"{ns}\n'
            f'    android:width="{size}dp" android:height="{size}dp"\n'
            f'    android:viewportWidth="{size}" android:viewportHeight="{size}">\n{body}</vector>\n')


def launcher_background():
    body = (
        f'    <path android:pathData="M0,0h108v108h-108z" android:fillColor="{vd_colour(ICON_BG)}" />\n'
        '    <path android:pathData="M0,0h108v108h-108z">\n'
        '        <aapt:attr name="android:fillColor">\n'
        '            <gradient android:type="radial" android:centerX="54" android:centerY="46" android:gradientRadius="62">\n'
        f'                <item android:offset="0" android:color="{vd_colour(ICON_BG_LIGHT)}" />\n'
        f'                <item android:offset="1" android:color="{vd_colour(ICON_BG)}" />\n'
        '            </gradient>\n'
        '        </aapt:attr>\n'
        '    </path>\n'
    )
    return vd_doc(body, aapt=True, comment=" (classic dark-slate launcher ground)")


def launcher_foreground():
    body = (
        f'    <path android:fillColor="{vd_colour(CYAN)}" android:pathData="{PROMPT_CHEVRON_108}" />\n'
        f'    <path android:fillColor="{vd_colour(AMBER)}" android:pathData="{PROMPT_CURSOR_108}" />\n'
    )
    return vd_doc(body, comment=" (classic shell prompt mark)")


def launcher_monochrome():
    body = (
        f'    <path android:fillColor="#FFFFFFFF" android:pathData="{PROMPT_CHEVRON_108}" />\n'
        f'    <path android:fillColor="#FFFFFFFF" android:pathData="{PROMPT_CURSOR_108}" />\n'
    )
    return vd_doc(body, comment=" (themed icon: one colour)")


def stat_icon():
    body = (
        f'    <path android:fillColor="#FFFFFFFF" android:pathData="{PROMPT_CHEVRON_24}" />\n'
        f'    <path android:fillColor="#FFFFFFFF" android:pathData="{PROMPT_CURSOR_24}" />\n'
    )
    return vd_doc(body, size=24, comment=" (status bar: white shell prompt)")


# --------------------------------------------------------------------------- rendering

PNG_END = b"IEND\xaeB`\x82"


def render(svg, w, h, out_png, transparent=False):
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as d:
        page = pathlib.Path(d) / "a.html"
        bg = "transparent" if transparent else NIGHT
        page.write_text(f'<html><body style="margin:0;background:{bg};overflow:hidden">{svg}</body></html>')
        cmd = [CHROME, "--headless", "--disable-gpu", "--hide-scrollbars", "--force-device-scale-factor=1",
               f"--window-size={w},{h}", f"--screenshot={out_png}",
               f"--user-data-dir={d}/profile"]  # never the profile of a running browser
        if transparent:
            cmd.append("--default-background-color=00000000")
        done = subprocess.run(cmd + [f"file://{page}"], capture_output=True)
        # On a busy Mac Chrome writes the picture and is then killed by its own watchdog while quitting
        # (exit code 2). What counts is a complete picture of the right size.
        out = pathlib.Path(out_png)
        if done.returncode and not (out.exists() and out.read_bytes().endswith(PNG_END) and png_size(out) == (w, h)):
            sys.exit(f"Chrome failed ({done.returncode}): " + done.stderr.decode(errors="replace")[-800:])


def webp(svg, w, h, out, quality=82, scale_to=None):
    with tempfile.TemporaryDirectory() as d:
        png = pathlib.Path(d) / "a.png"
        render(svg, w, h, png)
        args = ["cwebp", "-quiet", "-q", str(quality)]
        if scale_to:
            args += ["-resize", str(scale_to[0]), str(scale_to[1])]
        subprocess.run(args + [str(png), "-o", str(out)], check=True)


def text_files():
    return {
        ROOT / "docs/icon.svg": svg_icon(),
        ROOT / "docs/mark.svg": svg_icon(clip="squircle", flat=True),
        DRAWABLE / "ic_launcher_background.xml": launcher_background(),
        DRAWABLE / "ic_launcher_foreground.xml": launcher_foreground(),
        DRAWABLE / "ic_launcher_monochrome.xml": launcher_monochrome(),
        DRAWABLE / "ic_stat_leitstand.xml": stat_icon(),
    }


def check():
    stale = [str(p.relative_to(ROOT)) for p, text in text_files().items()
             if not p.exists() or p.read_text(encoding="utf-8") != text]
    if stale:
        print("stale (run python3 scripts/art.py): " + ", ".join(stale))
        sys.exit(1)
    print("artwork up to date")


# --------------------------------------------------------------------------- screenshots & website

SCREEN_SRC = ROOT / "app/build/screenshots"
SCREEN_DIR = ROOT / "docs/screenshots"
SCREENS = ["hosts", "usage", "mirror", "history", "launch", "changes", "files", "markdown", "recap", "refs", "pictures", "code", "recall", "ledger"]
OVERVIEW = ["hosts", "mirror", "launch"]


def png_size(path):
    head = path.read_bytes()[:24]
    return int.from_bytes(head[16:20], "big"), int.from_bytes(head[20:24], "big")


def screens():
    if not SCREEN_SRC.exists():
        sys.exit("no screenshots: run LEITSTAND_SCREENSHOTS=1 ./gradlew :app:testDebugUnitTest --tests '*Screenshot*Test'")
    SCREEN_DIR.mkdir(parents=True, exist_ok=True)
    for lang in ("en", "de"):
        for name in SCREENS:
            png = SCREEN_SRC / f"{lang}-{name}.png"
            subprocess.run(["cwebp", "-quiet", "-q", "80", "-resize", "540", "0", str(png), "-o",
                            str(SCREEN_DIR / f"{lang}-{name}.webp")], check=True)
        w, h = png_size(SCREEN_SRC / f"{lang}-{OVERVIEW[0]}.png")
        pw = 480
        ph = round(pw * h / w)
        W, H = 1680, ph + 200
        phones = ""
        for i, name in enumerate(OVERVIEW):
            x = 90 + i * (pw + 60)
            y = 70 if i == 1 else 130
            src = (SCREEN_SRC / f"{lang}-{name}.png").resolve().as_uri()
            phones += (f'<path d="{rrect_d(x - 14, y - 14, pw + 28, ph + 28, 46)}" fill="{NIGHT_DEEP}" stroke="{SLATE_EDGE}" stroke-width="4"/>'
                       f'<clipPath id="c{i}"><path d="{rrect_d(x, y, pw, ph, 34)}"/></clipPath>'
                       f'<image href="{src}" x="{x}" y="{y}" width="{pw}" height="{ph}" clip-path="url(#c{i})" '
                       'preserveAspectRatio="xMidYMin slice"/>')
        body = backdrop(W, H, W / 2, H / 2, 620) + phones
        webp(svg_doc(W, H, body), W, H, SCREEN_DIR / f"{lang}-overview.webp", 80, (1200, 0))
    print("docs/screenshots: " + ", ".join(sorted(p.name for p in SCREEN_DIR.glob("*.webp"))))


SITE_DIR = ROOT / "website/assets"
GALLERY = [("hosts", "top"), ("usage", "top"), ("mirror", "bottom"), ("history", "bottom"), ("launch", "bottom"), ("changes", "top"), ("files", "top"), ("code", "top"), ("markdown", "top"), ("refs", "bottom"), ("recap", "top"), ("recall", "top"), ("ledger", "top")]


def webp_jpg(svg, w, h, base, quality=82):
    base.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as d:
        png = pathlib.Path(d) / "a.png"
        render(svg, w, h, png)
        subprocess.run(["cwebp", "-quiet", "-q", str(quality), str(png), "-o", str(base.with_suffix(".webp"))], check=True)
        subprocess.run(["magick", str(png), "-quality", str(quality + 2), str(base.with_suffix(".jpg"))], check=True)


def phone(x, y, w, h, src, clip_id):
    return (f'<path d="{rrect_d(x - 14, y - 14, w + 28, h + 28, 52)}" fill="{NIGHT_DEEP}" stroke="{SLATE_EDGE}" stroke-width="4"/>'
            f'<clipPath id="{clip_id}"><path d="{rrect_d(x, y, w, h, 38)}"/></clipPath>'
            f'<image href="{src}" x="{x}" y="{y}" width="{w}" height="{h}" clip-path="url(#{clip_id})" '
            'preserveAspectRatio="xMidYMin slice"/>')


def gallery_card(lang, name, anchor):
    W, H = 1120, 800
    src = (SCREEN_DIR / f"{lang}-{name}.webp").resolve()
    sw, sh = 540, 1171
    pw = 470
    ph = round(pw * sh / sw)
    x = (W - pw) / 2
    y = 60 if anchor == "top" else H - 60 - ph
    body = backdrop(W, H, W / 2, H / 2, 420) + phone(x, y, pw, ph, src.as_uri(), "scr")
    return svg_doc(W, H, body)


def gallery_overview(lang):
    W, H = 1120, 800
    pw = 300
    ph = round(pw * 1171 / 540)
    out = ""
    for i, name in enumerate(OVERVIEW):
        x = 70 + i * (pw + 40)
        y = 70 if i == 1 else 130
        src = (SCREEN_DIR / f"{lang}-{name}.webp").resolve().as_uri()
        out += phone(x, y, pw, ph, src, f"c{i}")
    return svg_doc(W, H, backdrop(W, H, W / 2, H / 2, 420) + out)


def agent_showcase(lang):
    body = backdrop(1200, 900, 600, 450, 610)
    for name, x, y in (("launch", 138, 108), ("mirror", 632, -150)):
        src = (SCREEN_DIR / f"{lang}-{name}.webp").resolve().as_uri()
        body += phone(x, y, 430, 932, src, name)
    return svg_doc(1200, 900, body)


def site():
    for lang in ("en", "de"):
        folder = SITE_DIR / "gallery" / ("" if lang == "en" else "de")
        webp_jpg(agent_showcase(lang), 1200, 900, SITE_DIR / "showcase" / ("de" if lang == "de" else "") / "how")
        webp_jpg(gallery_overview(lang), 1120, 800, folder / "overview")
        for name, anchor in GALLERY:
            webp_jpg(gallery_card(lang, name, anchor), 1120, 800, folder / name)
    (SITE_DIR / "apple-touch-icon.png").write_bytes((ROOT / "docs/apple-touch-icon.png").read_bytes())
    print("website/assets: gallery (en, de), showcase/how, apple-touch-icon.png")


def main():
    if "--mobile" in sys.argv:
        mobile_marketing()
        return
    if "--marketing" in sys.argv:
        marketing()
        return
    if "--check" in sys.argv:
        check()
        return
    if "--screens" in sys.argv:
        screens()
        return
    if "--site" in sys.argv:
        site()
        return
    for path, text in text_files().items():
        path.write_text(text, encoding="utf-8")
    marketing()
    render(svg_icon(flat=True, size=180), 180, 180, ROOT / "docs/apple-touch-icon.png")
    print("artwork written")


if __name__ == "__main__":
    main()
