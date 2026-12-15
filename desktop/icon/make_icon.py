"""Draws the XMB Launcher app icon: XMB-style light waves on a blue tile.
Run: python make_icon.py  -> xmb.ico (exe) and ../src/main/resources/app_icon.png (window)."""
import math, os
from PIL import Image, ImageDraw, ImageFilter, ImageChops

S = 1024
here = os.path.dirname(os.path.abspath(__file__))

def lerp(a, b, t): return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))

def tile(size):
    # Background: a vertical PSP-blue gradient, lighter at the top.
    top, bottom = (70, 150, 235), (10, 45, 130)
    bg = Image.new("RGB", (size, size))
    d = ImageDraw.Draw(bg)
    for y in range(size):
        d.line([(0, y), (size, y)], fill=lerp(top, bottom, y / size))
    # A soft glow behind the waves.
    glow = Image.new("L", (size, size), 0)
    ImageDraw.Draw(glow).ellipse([-size * .2, size * .35, size * 1.2, size * .95], fill=90)
    bg = Image.composite(Image.new("RGB", (size, size), (190, 225, 255)), bg, glow.filter(ImageFilter.GaussianBlur(size * .12)))
    return bg

def waves(size, thick):
    """White wave ribbons; [thick] scales line width so small sizes stay readable."""
    layer = Image.new("L", (size, size), 0)
    specs = [  # (centre y, amplitude, wavelength, phase, width, brightness)
        (.56, .10, 1.10, 0.0, .022, 255),
        (.60, .08, 0.95, 1.3, .014, 200),
        (.64, .12, 1.30, 2.4, .010, 160),
        (.52, .07, 0.85, 3.6, .008, 130),
    ]
    for cy, amp, wl, ph, w, a in specs:
        pts = [(x, size * (cy + amp * math.sin(2 * math.pi * x / (size * wl) + ph))) for x in range(-10, size + 11, 4)]
        lw = max(1, int(size * w * thick))
        one = Image.new("L", (size, size), 0)
        ImageDraw.Draw(one).line(pts, fill=a, width=lw, joint="curve")
        halo = one.filter(ImageFilter.GaussianBlur(lw * 1.6 + 1))
        layer = ImageChops.lighter(layer, ImageChops.lighter(one, halo))
    return layer

def icon(size_out):
    thick = 1.0 if size_out >= 96 else 1.8 if size_out >= 40 else 2.6
    bg = tile(S)
    w = waves(S, thick)
    img = Image.composite(Image.new("RGB", (S, S), (255, 255, 255)), bg, w).convert("RGBA")
    # Rounded tile with a thin highlight edge.
    mask = Image.new("L", (S, S), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * .2), fill=255)
    img.putalpha(mask)
    edge = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(edge).rounded_rectangle([6, 6, S - 7, S - 7], radius=int(S * .2) - 6, outline=(255, 255, 255, 70), width=12)
    img = Image.alpha_composite(img, edge)
    return img.resize((size_out, size_out), Image.LANCZOS)

sizes = [16, 24, 32, 48, 64, 128, 256]
imgs = [icon(s) for s in sizes]
imgs[-1].save(os.path.join(here, "xmb.ico"), sizes=[(s, s) for s in sizes], append_images=imgs[:-1])
res = os.path.join(here, "..", "src", "main", "resources")
icon(256).save(os.path.join(res, "app_icon.png"))
preview = Image.new("RGBA", (sum(sizes) + 10 * len(sizes), 256), (40, 40, 40, 255))
x = 0
for s, im in zip(sizes, imgs):
    preview.paste(im, (x, 256 - s), im); x += s + 10
preview.save(os.path.join(here, "preview.png"))
