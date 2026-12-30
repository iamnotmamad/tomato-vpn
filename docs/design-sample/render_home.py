#!/usr/bin/env python3
"""Render Tomato VPN home sample (Arman layout, Tomato theme) at 1080x2400."""
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import math, os

S = 1080 / 412  # dp -> px
W, H = 1080, 2400
ROOT = os.path.expanduser("~/workspace/dev/tomato-vpn")
ICONS = f"{ROOT}/android/app/src/main/res/drawable-nodpi"
FONTS = f"{ROOT}/android/app/src/main/assets/fonts"

BG = (11, 5, 6); CARD = (22, 12, 15); BORDER = (42, 21, 27)
TEXT = (255, 244, 242); MUTED = (205, 169, 171); FAINT = (142, 108, 112)
ACCENT = (255, 75, 75); SOFT = (255, 182, 166); ACTIVE = (54, 24, 30)

img = Image.new("RGB", (W, H), BG)
d = ImageDraw.Draw(img, "RGBA")

def font(name, size):
    return ImageFont.truetype(f"{FONTS}/Vazirmatn-{name}.ttf", int(size * S))

def fa(text, x, y, f, fill, anchor="ra"):
    d.text((x * S, y * S), text, font=f, fill=fill, anchor=anchor,
           direction="rtl", language="fa")

def en(text, x, y, f, fill, anchor="la"):
    d.text((x * S, y * S), text, font=f, fill=fill, anchor=anchor)

def rr(box, rad, fill=None, outline=None, width=1):
    d.rounded_rectangle([b * S for b in box], rad * S, fill=fill,
                        outline=outline, width=max(1, int(width * S)))

def icon(name, cx, cy, size, tint):
    im = Image.open(f"{ICONS}/zb_ic_{name}.png").convert("RGBA")
    im = im.resize((int(size * S), int(size * S)), Image.LANCZOS)
    solid = Image.new("RGBA", im.size, tint + (255,))
    solid.putalpha(im.split()[3])
    img.paste(solid, (int((cx - size / 2) * S), int((cy - size / 2) * S)), solid)

# status bar
en("12:57", 22, 16, font("Medium", 14), TEXT)
en("4G", 330, 18, font("Medium", 12), TEXT)
rr((362, 15, 392, 32), 8, fill=TEXT)
en("70", 368, 17, font("Bold", 11), BG)

# header (RTL: logo at right)
rr((352, 48, 392, 88), 11, fill=CARD, outline=(51, 22, 29))
icon("power", 372, 68, 25, ACCENT)
en("Tomato VPN", 342, 57, font("ExtraBold", 19), TEXT, anchor="ra")

# world map behind power
mp = Image.open(f"{ICONS}/zb_world_map.png").convert("RGBA")
mp = mp.resize((int(500 * S), int(243 * S)), Image.LANCZOS)
tint = Image.new("RGBA", mp.size, (255, 110, 110, 255))
tint.putalpha(mp.split()[3].point(lambda a: int(a * 0.13)))
img.paste(tint, (int(-44 * S), int(148 * S)), tint)
d = ImageDraw.Draw(img, "RGBA")

# concentric rings + power
cx, cy = 206, 292
for r in (118, 154, 190, 228):
    d.ellipse([(cx - r) * S, (cy - r) * S, (cx + r) * S, (cy + r) * S],
              outline=(255, 75, 75, 34), width=max(1, int(S)))
shadow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
sd = ImageDraw.Draw(shadow)
sd.ellipse([(cx - 88) * S, (cy - 84) * S, (cx + 88) * S, (cy + 92) * S], fill=(0, 0, 0, 140))
img.paste(Image.alpha_composite(img.convert("RGBA"), shadow.filter(ImageFilter.GaussianBlur(18))).convert("RGB"), (0, 0))
d = ImageDraw.Draw(img, "RGBA")
d.ellipse([(cx - 86) * S, (cy - 86) * S, (cx + 86) * S, (cy + 86) * S],
          fill=(26, 11, 15), outline=(58, 23, 31), width=max(1, int(S)))
# power glyph
pr = 30
d.arc([(cx - pr) * S, (cy - pr + 4) * S, (cx + pr) * S, (cy + pr + 4) * S],
      start=-58, end=238, fill=SOFT, width=int(5.5 * S))
d.line([cx * S, (cy - 36) * S, cx * S, (cy - 8) * S], fill=SOFT, width=int(5.5 * S))

# state
fa("قطع", 222, 404, font("ExtraBold", 34), TEXT, anchor="ma")
d.ellipse([254 * S, 422 * S, 263 * S, 431 * S], fill=FAINT)
fa("برای اتصال ضربه بزنید", 216, 456, font("Regular", 14.5), MUTED, anchor="ma")
icon("shield_check", 300, 466, 15, MUTED)

# segmented mode selector (RTL order: all / selected / proxy)
rr((18, 494, 394, 548), 27, fill=CARD, outline=BORDER)
rr((268, 499, 389, 543), 22, fill=ACTIVE, outline=(74, 30, 39))
icon("globe", 366, 521, 17, SOFT)
fa("تمام برنامه‌ها", 356, 510, font("Bold", 13.5), TEXT)
icon("split", 246, 521, 17, MUTED)
fa("برنامه‌های انتخابی", 236, 510, font("Medium", 13.5), MUTED)
icon("tunnel", 108, 521, 17, MUTED)
fa("پروکسی", 98, 510, font("Medium", 13.5), MUTED)

# caption
icon("shield_check", 318, 574, 15, MUTED)
fa("کل ترافیک گوشی از VPN عبور می‌کند.", 308, 564, font("Regular", 13.5), MUTED)

# location card
rr((18, 598, 394, 686), 24, fill=CARD, outline=BORDER)
rr((324, 616, 376, 668), 14, fill=ACTIVE)
icon("bolt", 350, 642, 26, SOFT)
fa("لوکیشن", 310, 618, font("Regular", 12.5), MUTED)
fa("لوکیشن پیشنهادی", 310, 638, font("Bold", 18), TEXT)
en("‹", 34, 628, font("Regular", 24), FAINT)

# traffic card
rr((18, 698, 394, 786), 24, fill=CARD, outline=BORDER)
d.ellipse([318 * S, 713 * S, 376 * S, 771 * S], outline=SOFT, width=int(4 * S))
en("∞", 347, 724, font("Regular", 27), SOFT, anchor="ma")
fa("حجم", 304, 720, font("Regular", 12.5), MUTED)
fa("نامحدود", 304, 740, font("Bold", 18), TEXT)
en("‹", 34, 730, font("Regular", 24), FAINT)

# bottom nav
d.rectangle([0, 812 * S, W, H], fill=(16, 7, 9))
d.line([0, 812 * S, W, 812 * S], fill=(34, 16, 20), width=max(1, int(S)))
rr((271, 824, 347, 858), 17, fill=ACTIVE)
d.line([(297)*S,843*S,309*S,832*S,321*S,843*S],fill=TEXT,width=int(2.2*S),joint="curve")
d.line([301*S,840*S,301*S,850*S,317*S,850*S,317*S,840*S],fill=TEXT,width=int(2.2*S),joint="curve")
fa("خانه", 309, 862, font("Bold", 13), TEXT, anchor="ma")
for _a in range(0,360,45):
    import math as _m
    d.line([(103+7*_m.cos(_m.radians(_a)))*S,(841+7*_m.sin(_m.radians(_a)))*S,(103+10*_m.cos(_m.radians(_a)))*S,(841+10*_m.sin(_m.radians(_a)))*S],fill=MUTED,width=int(2.4*S))
d.ellipse([96*S,834*S,110*S,848*S],outline=MUTED,width=int(2.2*S))
fa("تنظیمات", 103, 862, font("Medium", 13), MUTED, anchor="ma")

out = f"{ROOT}/docs/design-sample/home-sample.png"
img.save(out)
print(out, img.size)
