#!/usr/bin/env python3
"""Render all Tomato VPN mobile screens (1080x2400) with the desktop-matched palette.

Palette (2026-12-30, lighter / desktop-matched):
  bg #100709  card #1B0D11  panelAlt #261217  active #361A20  inner #150A0D
  border #3A2026 (~rgba(255,117,112,0.18))  text #FFF4F2  muted #C99BA0
  faint #8E6C70  accent #FF4B4B  accentDeep #D92B3A  soft #FF8C7D
  green #2DD4A0  danger #FF6B75  warn #FFC857  nav #14090C
"""
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import math, os

S = 1080 / 412
W, H = 1080, 2400
ROOT = os.path.expanduser("~/workspace/dev/tomato-vpn")
ICONS = f"{ROOT}/android/app/src/main/res/drawable-nodpi"
FONTS = f"{ROOT}/android/app/src/main/assets/fonts"
OUT = f"{ROOT}/docs/design-sample"

def C(h): return tuple(int(h[i:i+2], 16) for i in (1, 3, 5))
BG, CARD, PANEL, ACTIVE, INNER = C("#100709"), C("#1B0D11"), C("#261217"), C("#361A20"), C("#150A0D")
BORDER, TEXT, MUTED, FAINT = C("#3A2026"), C("#FFF4F2"), C("#C99BA0"), C("#8E6C70")
ACCENT, DEEP, SOFT = C("#FF4B4B"), C("#D92B3A"), C("#FF8C7D")
GREEN, DANGER, WARN, NAV = C("#2DD4A0"), C("#FF6B75"), C("#FFC857"), C("#14090C")

class Screen:
    def __init__(self):
        self.img = Image.new("RGB", (W, H), BG)
        self.d = ImageDraw.Draw(self.img, "RGBA")
    def font(self, name, size):
        return ImageFont.truetype(f"{FONTS}/Vazirmatn-{name}.ttf", int(size * S))
    def fa(self, text, x, y, f, fill, anchor="ra"):
        self.d.text((x*S, y*S), text, font=f, fill=fill, anchor=anchor, direction="rtl", language="fa")
    def en(self, text, x, y, f, fill, anchor="la"):
        self.d.text((x*S, y*S), text, font=f, fill=fill, anchor=anchor)
    def rr(self, box, rad, fill=None, outline=None, width=1):
        self.d.rounded_rectangle([b*S for b in box], rad*S, fill=fill, outline=outline,
                                 width=max(1, int(width*S)))
    def line(self, pts, fill, width=1.5):
        self.d.line([(x*S, y*S) for x, y in pts], fill=fill, width=max(1, int(width*S)), joint="curve")
    def circle(self, cx, cy, r, fill=None, outline=None, width=1):
        self.d.ellipse([(cx-r)*S, (cy-r)*S, (cx+r)*S, (cy+r)*S], fill=fill, outline=outline,
                       width=max(1, int(width*S)))
    def icon(self, name, cx, cy, size, tint):
        im = Image.open(f"{ICONS}/zb_ic_{name}.png").convert("RGBA")
        im = im.resize((int(size*S), int(size*S)), Image.LANCZOS)
        solid = Image.new("RGBA", im.size, tint + (255,))
        solid.putalpha(im.split()[3])
        self.img.paste(solid, (int((cx-size/2)*S), int((cy-size/2)*S)), solid)
        self.d = ImageDraw.Draw(self.img, "RGBA")
    def tw(self, text, f, rtl=True):
        return self.d.textlength(text, font=f, direction="rtl" if rtl else None,
                                 language="fa" if rtl else None) / S
    def save(self, name):
        p = f"{OUT}/{name}"
        self.img.save(p); print(p, self.img.size)

    # ---- chrome ----
    def status(self):
        self.en("12:57", 22, 15, self.font("Medium", 14), TEXT)
        self.en("4G", 322, 17, self.font("Medium", 12), MUTED)
        for i in range(4):
            self.rr((348+i*7, 29-(i+1)*3.4, 352+i*7, 29), 1, fill=TEXT if i < 3 else FAINT)
        self.rr((380, 16, 394, 30), 4, outline=FAINT)
        self.rr((382, 18, 390, 28), 2, fill=GREEN)
    def nav(self, selected="home"):
        d = self.d
        d.rectangle([0, 812*S, W, H], fill=NAV)
        d.line([0, 812*S, W, 812*S], fill=BORDER, width=max(1, int(S)))
        for key, cx, label in (("home", 309, "خانه"), ("settings", 103, "تنظیمات")):
            on = key == selected
            if on: self.rr((cx-38, 824, cx+38, 858), 17, fill=ACTIVE)
            col = TEXT if on else MUTED
            if key == "home":
                self.line([(cx-12, 843), (cx, 832), (cx+12, 843)], col, 2.2)
                self.line([(cx-8, 840), (cx-8, 850), (cx+8, 850), (cx+8, 840)], col, 2.2)
            else:
                self.icon("sliders", cx, 841, 20, SOFT if on else MUTED)
            self.fa(label, cx, 862, self.font("Bold" if on else "Medium", 13), col, anchor="ma")
    def back_header(self, title, subtitle=None, icon="globe"):
        self.status()
        self.rr((352, 48, 394, 90), 13, fill=CARD, outline=BORDER)
        self.line([(366, 59), (378, 69), (366, 79)], TEXT, 2.4)  # RTL back: points right
        self.fa(title, 340, 50, self.font("ExtraBold", 24), TEXT)
        if subtitle:
            self.icon(icon, 334, 92, 14, MUTED)
            self.fa(subtitle, 324, 84, self.font("Regular", 13), MUTED)
    def search(self, y, placeholder, query=None):
        self.rr((18, y, 394, y+52), 15, fill=CARD, outline=BORDER)
        self.icon("search", 368, y+26, 19, SOFT if query else MUTED)
        if query:
            self.fa(query, 350, y+14, self.font("Medium", 15), TEXT)
            self.circle(40, y+26, 11, fill=PANEL)
            self.icon("close", 40, y+26, 11, MUTED)
        else:
            self.fa(placeholder, 350, y+14, self.font("Regular", 15), FAINT)
    def section(self, y, label, icon, note=None):
        self.icon(icon, 386, y+9, 15, SOFT)
        self.fa(label, 374, y, self.font("Bold", 14), TEXT)
        if note:
            self.fa(note, 18, y+1, self.font("Regular", 12), FAINT, anchor="la")
    def switch(self, cx, cy, on):
        self.rr((cx-24, cy-14, cx+24, cy+14), 14, fill=ACCENT if on else PANEL,
                outline=None if on else BORDER)
        self.circle(cx+11 if on else cx-11, cy, 10, fill=TEXT if on else MUTED)
    def chevron(self, x, cy, col=FAINT):
        self.line([(x+5, cy-7), (x-3, cy), (x+5, cy+7)], col, 2.2)
    def button(self, y, label, icon, primary=True, x0=18, x1=394):
        self.rr((x0, y, x1, y+56), 16, fill=ACCENT if primary else CARD,
                outline=None if primary else BORDER)
        col = (255, 255, 255) if primary else TEXT
        f = self.font("Bold", 16)
        w = self.tw(label, f)
        cx = (x0+x1)/2
        self.icon(icon, cx + w/2 + 16, y+28, 18, col)
        self.fa(label, cx + w/2 - 2, y+16, f, col)
    def chip(self, x_right, cy, text, icon=None, fill=PANEL, col=MUTED, latin=False):
        f = self.font("Bold", 12)
        w = self.tw(text, f, rtl=not latin) + (34 if icon else 22)
        self.rr((x_right-w, cy-14, x_right, cy+14), 14, fill=fill, outline=BORDER)
        if icon: self.icon(icon, x_right-15, cy, 13, col)
        tx = x_right - (26 if icon else 11)
        (self.en if latin else self.fa)(text, tx, cy-9, f, col, anchor="ra")
        return w

# ================= HOME =================
def home(state):
    s = Screen(); s.status()
    s.rr((352, 48, 392, 88), 11, fill=CARD, outline=BORDER)
    s.icon("power", 372, 68, 25, ACCENT)
    s.en("Tomato VPN", 342, 57, s.font("ExtraBold", 19), TEXT, anchor="ra")

    mp = Image.open(f"{ICONS}/zb_world_map.png").convert("RGBA")
    mp = mp.resize((int(500*S), int(243*S)), Image.LANCZOS)
    tint = Image.new("RGBA", mp.size, (255, 120, 115, 255))
    tint.putalpha(mp.split()[3].point(lambda a: int(a*0.16)))
    s.img.paste(tint, (int(-44*S), int(140*S)), tint)
    s.d = ImageDraw.Draw(s.img, "RGBA")

    cx, cy = 206, 292
    for r in (118, 154, 190, 228):
        s.circle(cx, cy, r, outline=(255, 75, 75, 36), width=1)
    shadow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).ellipse([(cx-88)*S, (cy-82)*S, (cx+88)*S, (cy+94)*S], fill=(0, 0, 0, 150))
    s.img.paste(Image.alpha_composite(s.img.convert("RGBA"),
                shadow.filter(ImageFilter.GaussianBlur(18))).convert("RGB"), (0, 0))
    s.d = ImageDraw.Draw(s.img, "RGBA")
    ring = {"connected": GREEN, "problem": DANGER, "connecting": ACCENT}.get(state, BORDER)
    s.circle(cx, cy, 86, fill=PANEL, outline=ring if state != "disconnected" else BORDER, width=1.6)
    if state == "connecting":
        s.d.arc([(cx-98)*S, (cy-98)*S, (cx+98)*S, (cy+98)*S], start=-95, end=75,
                fill=ACCENT, width=int(5*S))
        s.d.arc([(cx-98)*S, (cy-98)*S, (cx+98)*S, (cy+98)*S], start=85, end=255,
                fill=(255, 75, 75, 55), width=int(5*S))
    glyph = {"connected": GREEN, "problem": DANGER, "connecting": ACCENT}.get(state, SOFT)
    pr = 30
    s.d.arc([(cx-pr)*S, (cy-pr+4)*S, (cx+pr)*S, (cy+pr+4)*S], start=-58, end=238,
            fill=glyph, width=int(5.5*S))
    s.line([(cx, cy-36), (cx, cy-8)], glyph, 5.5)

    titles = {"disconnected": "قطع", "connecting": "در حال اتصال",
              "connected": "متصل", "problem": "مشکل اتصال"}
    dot = {"connected": GREEN, "problem": DANGER, "connecting": WARN}.get(state, FAINT)
    title = titles[state]
    f = s.font("ExtraBold", 34)
    tw = s.tw(title, f)
    s.fa(title, 206+tw/2-8, 404, f, DANGER if state == "problem" else TEXT)
    s.circle(206+tw/2+8, 426, 5, fill=dot)

    if state == "disconnected":
        sub, ic, col = "برای اتصال ضربه بزنید", "shield_check", MUTED
        s.fa(sub, 206, 456, s.font("Regular", 14.5), col, anchor="ma")
        s.icon(ic, 206+s.tw(sub, s.font("Regular", 14.5))/2+22, 466, 15, col)
    elif state == "connecting":
        sub = "برای لغو ضربه بزنید"
        s.fa(sub, 206, 456, s.font("Regular", 14.5), SOFT, anchor="ma")
        s.icon("close", 206+s.tw(sub, s.font("Regular", 14.5))/2+22, 466, 14, SOFT)
    elif state == "connected":
        # subtitle: country (fa) + public IP (LTR island), centered as one line
        fa_t, ip = "آلمان · آی‌پی عمومی", "185.213.48.17"
        f1, f2 = s.font("Medium", 14.5), s.font("Bold", 14.5)
        w1, w2 = s.tw(fa_t, f1), s.tw(ip, f2, rtl=False)
        total = w1 + 10 + w2
        right = 206 + total/2
        s.fa(fa_t, right, 456, f1, MUTED)
        s.en(ip, right-w1-10, 456, f2, GREEN, anchor="ra")
        s.icon("shield_check", right+18, 466, 15, GREEN)
    else:
        sub = "برای تلاش دوباره ضربه بزنید"
        s.fa(sub, 206, 452, s.font("Regular", 14.5), MUTED, anchor="ma")
        s.icon("refresh", 206+s.tw(sub, s.font("Regular", 14.5))/2+22, 462, 14, SOFT)
        err = "سرور پاسخ نداد؛ اتصال اینترنت را بررسی کنید"
        s.fa(err, 206, 478, s.font("Regular", 12.5), DANGER, anchor="ma")
        s.icon("block", 206+s.tw(err, s.font("Regular", 12.5))/2+22, 487, 13, DANGER)

    # segmented
    s.rr((18, 512, 394, 566), 27, fill=CARD, outline=BORDER)
    s.rr((268, 517, 389, 561), 22, fill=ACTIVE, outline=BORDER)
    for ic, label, xr, on in (("globe", "تمام برنامه‌ها", 356, True),
                              ("split", "برنامه‌های انتخابی", 236, False),
                              ("tunnel", "پروکسی", 98, False)):
        s.icon(ic, xr+10, 539, 17, SOFT if on else MUTED)
        s.fa(label, xr, 528, s.font("Bold" if on else "Medium", 13.5), TEXT if on else MUTED)
    cap = "کل ترافیک گوشی از VPN عبور می‌کند."
    s.icon("shield_check", 206+s.tw(cap, s.font("Regular", 13.5))/2+16, 592, 15, MUTED)
    s.fa(cap, 206, 582, s.font("Regular", 13.5), MUTED, anchor="ma")

    # location card
    s.rr((18, 606, 394, 694), 24, fill=CARD, outline=BORDER)
    s.rr((324, 624, 376, 676), 14, fill=ACTIVE)
    if state == "connected":
        s.en("DE", 350, 638, s.font("ExtraBold", 17), SOFT, anchor="ma")
        label, value = "لوکیشن فعلی", "آلمان"
        s.chip(132, 650, "42 ms", icon="bolt", col=GREEN, latin=True)
    elif state == "connecting":
        s.icon("bolt", 350, 650, 26, ACCENT)
        label, value = "لوکیشن", "در حال انتخاب بهترین سرور"
    elif state == "problem":
        s.icon("bolt", 350, 650, 26, WARN)
        label, value = "لوکیشن", "آلمان"
        s.chip(132, 650, "بدون پاسخ", icon="block", col=DANGER)
    else:
        s.icon("bolt", 350, 650, 26, SOFT)
        label, value = "لوکیشن", "لوکیشن پیشنهادی"
    s.fa(label, 310, 626, s.font("Regular", 12.5), MUTED)
    s.fa(value, 310, 646, s.font("Bold", 18), TEXT)
    if state in ("disconnected", "connecting"):
        s.chevron(34, 650)
    # traffic card
    s.rr((18, 706, 394, 794), 24, fill=CARD, outline=BORDER)
    s.circle(347, 750, 29, outline=SOFT, width=4)
    s.en("∞", 347, 732, s.font("Regular", 27), SOFT, anchor="ma")
    s.fa("حجم", 304, 728, s.font("Regular", 12.5), MUTED)
    s.fa("نامحدود", 304, 748, s.font("Bold", 18), TEXT)
    s.chevron(34, 750)
    s.nav("home")
    s.save(f"home-{state}.png")

# ================= SERVERS =================
def servers():
    s = Screen()
    s.back_header("سرورها", "کشور مقصد را انتخاب کنید", "globe")
    s.search(116, "جست‌وجوی کشور یا شهر")
    # suggested / fastest actions
    for x0, x1, ic, label, sub, ping in (
            (210, 394, "bolt", "پیشنهادی", "آلمان · فرانکفورت", "42 ms"),
            (18, 202, "clock", "سریع‌ترین", "هلند · آمستردام", "38 ms")):
        s.rr((x0, 182, x1, 266), 20, fill=CARD, outline=BORDER)
        s.rr((x1-56, 196, x1-14, 238), 12, fill=ACTIVE)
        s.icon(ic, x1-35, 217, 22, SOFT)
        s.fa(label, x1-66, 194, s.font("Bold", 16), TEXT)
        s.fa(sub, x1-66, 218, s.font("Regular", 12), MUTED)
        s.chip(x0+74, 248, ping, icon="bolt", col=GREEN, latin=True)
    s.section(282, "همه کشورها", "globe", note="۷ کشور رایگان")
    rows = [("آلمان", "فرانکفورت", "DE", 42, True), ("هلند", "آمستردام", "NL", 58, False),
            ("فرانسه", "پاریس", "FR", 64, False), ("انگلستان", "لندن", "GB", 71, False),
            ("سوئد", "استکهلم", "SE", 79, False), ("ترکیه", "استانبول", "TR", 83, False),
            ("امارات", "دبی", "AE", 96, False)]
    y = 312
    s.rr((18, y, 394, y+len(rows)*58), 22, fill=CARD, outline=BORDER)
    for i, (name, city, code, ping, sel) in enumerate(rows):
        cy = y + i*58 + 29
        if sel: s.rr((24, cy-26, 388, cy+26), 16, fill=ACTIVE)
        if i: s.line([(86, cy-29), (376, cy-29)], BORDER, 1)
        s.rr((330, cy-19, 378, cy+19), 11, fill=PANEL, outline=BORDER)
        s.en(code, 354, cy-11, s.font("ExtraBold", 14), SOFT, anchor="ma")
        s.fa(name, 318, cy-19, s.font("Bold", 16), TEXT)
        s.icon("globe", 312, cy+13, 12, FAINT)
        s.fa(city, 302, cy+4, s.font("Regular", 12), MUTED)
        col = GREEN if ping < 60 else (SOFT if ping < 85 else WARN)
        s.en(f"{ping}", 68, cy-13, s.font("Bold", 16), col, anchor="la")
        s.en("ms", 94, cy-8, s.font("Regular", 11), MUTED, anchor="la")
        for b in range(4):
            on = b < (4 if ping < 60 else 3 if ping < 85 else 2)
            s.rr((34+b*7, cy+12-(b+1)*3.2, 38+b*7, cy+12), 1, fill=col if on else PANEL)
        if sel:
            s.circle(138, cy, 12, fill=ACCENT)
            s.line([(132, cy), (136, cy+4), (144, cy-5)], (255, 255, 255), 2.2)
    ny = y + len(rows)*58 + 12
    s.rr((18, ny, 394, ny+46), 15, fill=INNER, outline=BORDER)
    s.icon("crown", 368, ny+23, 18, WARN)
    s.fa("کشورهای پریمیوم پنهان‌اند", 350, ny+13, s.font("Medium", 13.5), MUTED)
    s.fa("نمایش در تنظیمات", 30, ny+14, s.font("Regular", 12), FAINT, anchor="la")
    s.nav("home"); s.save("servers.png")

# ================= SETTINGS =================
def settings():
    s = Screen(); s.status()
    s.rr((344, 48, 394, 98), 14, fill=CARD, outline=BORDER)
    s.icon("sliders", 369, 73, 26, SOFT)
    s.fa("تنظیمات", 332, 52, s.font("ExtraBold", 26), TEXT)
    s.icon("sliders", 326, 92, 13, MUTED)
    s.fa("مدیریت اتصال، شبکه و برنامه", 314, 84, s.font("Regular", 12.5), MUTED)
    s.search(112, "جست‌وجو در تنظیمات")
    groups = [
        ("عمومی", "sliders", [("sliders", "عمومی", "فارسی · تیره"), ("user", "حساب‌ها", "۱ حساب"),
                              ("globe", "سرورها", "آلمان")]),
        ("شبکه", "network", [("shield_check", "اتصال", "قطع"), ("split", "مسیریابی", "همه ترافیک"),
                             ("network", "DNS", "1.1.1.1"), ("crown", "نمایش کشورهای پریمیوم", None)]),
        ("برنامه", "badge_check", [("clock", "مصرف داده", "نامحدود"), ("link", "لاگ‌ها", None),
                                   ("badge_check", "درباره", "نسخه ۰٫۲٫۳۹"),
                                   ("refresh", "تنظیم مجدد به حالت پیش‌فرض", "danger")]),
    ]
    y = 178
    for gname, gicon, rows in groups:
        s.icon(gicon, 386, y+8, 14, SOFT)
        s.fa(gname, 374, y, s.font("Bold", 13.5), MUTED)
        y += 26
        s.rr((18, y, 394, y+len(rows)*47), 20, fill=CARD, outline=BORDER)
        for i, (ic, label, value) in enumerate(rows):
            cy = y + i*47 + 23.5
            if i: s.line([(84, cy-23.5), (376, cy-23.5)], BORDER, 1)
            danger = value == "danger"
            s.rr((340, cy-17, 374, cy+17), 10, fill=PANEL)
            s.icon(ic, 357, cy, 18, DANGER if danger else SOFT)
            s.fa(label, 328, cy-11, s.font("Medium", 15), DANGER if danger else TEXT)
            if label == "نمایش کشورهای پریمیوم":
                s.switch(48, cy, False)
            elif value and not danger:
                latin = value[0].isdigit()
                (s.en if latin else s.fa)(value, 54, cy-10, s.font("Regular", 13), MUTED, anchor="la")
                s.chevron(36, cy)
            else:
                s.chevron(36, cy, DANGER if danger else FAINT)
        y += len(rows)*47 + 14
    s.nav("settings"); s.save("settings.png")

# ================= SUBPAGE =================
def subpage():
    s = Screen()
    s.back_header("مسیریابی و DNS", "نحوه عبور ترافیک از VPN", "split")
    s.section(128, "حالت مسیریابی", "split")
    modes = [("globe", "همه ترافیک", "تمام برنامه‌ها از VPN عبور می‌کنند", True),
             ("split", "فقط برنامه‌های انتخابی", "۳ برنامه انتخاب شده است", False)]
    y = 156
    s.rr((18, y, 394, y+124), 20, fill=CARD, outline=BORDER)
    for i, (ic, label, sub, sel) in enumerate(modes):
        cy = y + i*58 + 29
        if sel: s.rr((24, cy-26, 388, cy+26), 16, fill=ACTIVE)
        if i: s.line([(86, cy-29), (376, cy-29)], BORDER, 1)
        s.rr((330, cy-19, 368, cy+19), 11, fill=PANEL)
        s.icon(ic, 349, cy, 20, SOFT)
        s.fa(label, 318, cy-19, s.font("Bold", 15.5), TEXT)
        s.fa(sub, 318, cy+3, s.font("Regular", 12), MUTED)
        s.circle(48, cy, 11, outline=ACCENT if sel else FAINT, width=2)
        if sel: s.circle(48, cy, 5.5, fill=ACCENT)
    s.section(298, "گزینه‌های شبکه", "network")
    opts = [("shield", "دور زدن شبکه محلی", "دسترسی به چاپگر و فایل‌های خانه", True),
            ("block", "مسدودسازی IPv6", "جلوگیری از نشت آدرس", False),
            ("tunnel", "لایه میانی WARP", "برای وقتی سرور وصل نمی‌شود", True)]
    y = 326
    s.rr((18, y, 394, y+len(opts)*62), 20, fill=CARD, outline=BORDER)
    for i, (ic, label, sub, on) in enumerate(opts):
        cy = y + i*62 + 31
        if i: s.line([(86, cy-31), (376, cy-31)], BORDER, 1)
        s.rr((330, cy-19, 368, cy+19), 11, fill=PANEL)
        s.icon(ic, 349, cy, 20, SOFT)
        s.fa(label, 318, cy-19, s.font("Bold", 15.5), TEXT)
        s.fa(sub, 318, cy+3, s.font("Regular", 12), MUTED)
        s.switch(52, cy, on)
    s.section(530, "DNS سفارشی", "network", note="اعمال پس از اتصال بعدی")
    for j, (label, val) in enumerate((("DNS اصلی", "1.1.1.1"), ("DNS پشتیبان", "1.0.0.1"))):
        fy = 558 + j*86
        s.icon("network", 386, fy+8, 13, MUTED)
        s.fa(label, 374, fy, s.font("Medium", 13), MUTED)
        s.rr((18, fy+24, 394, fy+76), 14, fill=INNER, outline=BORDER)
        s.en(val, 376, fy+38, s.font("Bold", 16), TEXT, anchor="ra")
        s.icon("check", 42, fy+50, 16, GREEN)
    s.rr((18, 736, 394, 782), 14, fill=INNER, outline=BORDER)
    s.icon("shield_check", 368, 759, 17, WARN)
    s.fa("DNS نامعتبر، اتصال را قطع می‌کند", 350, 749, s.font("Regular", 12.5), MUTED)
    s.nav("settings"); s.save("settings-subpage.png")

# ================= APP PICKER =================
def app_picker():
    s = Screen()
    s.back_header("برنامه‌های انتخابی", "فقط این برنامه‌ها از VPN عبور می‌کنند", "split")
    s.chip(394, 128, "۳ برنامه انتخاب شده", icon="check", col=SOFT)
    s.chip(196, 128, "فهرست آماده است", icon="bolt", col=GREEN)
    s.search(152, "جست‌وجوی برنامه")
    s.section(222, "برنامه‌های نصب‌شده", "globe", note="۱۲۸ برنامه")
    apps = [("تلگرام", "org.telegram.messenger", "T", (64, 150, 220), True),
            ("اینستاگرام", "com.instagram.android", "I", (214, 84, 130), True),
            ("واتس‌اپ", "com.whatsapp", "W", (52, 190, 120), False),
            ("گوگل کروم", "com.android.chrome", "C", (240, 180, 60), True),
            ("یوتیوب", "com.google.android.youtube", "Y", (230, 60, 60), False),
            ("اسپاتیفای", "com.spotify.music", "S", (60, 200, 110), False),
            ("بانک ملت", "ir.bankmellat.mobile", "M", (90, 120, 220), False),
            ("دیوار", "ir.divar", "D", (200, 70, 70), False)]
    y = 250
    s.rr((18, y, 394, y+len(apps)*60), 22, fill=CARD, outline=BORDER)
    for i, (name, pkg, letter, col, sel) in enumerate(apps):
        cy = y + i*60 + 30
        if sel: s.rr((24, cy-27, 388, cy+27), 15, fill=ACTIVE)
        if i: s.line([(120, cy-30), (376, cy-30)], BORDER, 1)
        # checkbox (right, RTL start)
        s.rr((352, cy-13, 378, cy+13), 8, fill=ACCENT if sel else INNER,
             outline=None if sel else BORDER)
        if sel: s.line([(358, cy), (363, cy+5), (372, cy-6)], (255, 255, 255), 2.4)
        s.rr((298, cy-21, 340, cy+21), 12, fill=col)
        s.en(letter, 319, cy-13, s.font("ExtraBold", 19), (255, 255, 255), anchor="ma")
        s.fa(name, 286, cy-20, s.font("Bold", 15.5), TEXT)
        s.en(pkg, 286, cy+4, s.font("Regular", 11), FAINT, anchor="ra")
    s.button(744, "تأیید انتخاب", "check")
    s.nav("home"); s.save("app-picker.png")

# ================= HUMAN CHECK =================
def human_check():
    s = Screen(); s.status()
    s.rr((352, 48, 394, 90), 13, fill=CARD, outline=BORDER)
    s.icon("shield_check", 373, 69, 22, SOFT)
    s.fa("بررسی امنیتی", 340, 52, s.font("ExtraBold", 23), TEXT)
    s.icon("user", 334, 92, 13, MUTED)
    s.fa("برای ادامه، بررسی را کامل کنید", 324, 84, s.font("Regular", 13), MUTED)
    s.circle(40, 69, 20, fill=CARD, outline=BORDER)
    s.icon("close", 40, 69, 15, MUTED)
    # loading
    cx, cy = 206, 250
    s.circle(cx, cy, 34, outline=PANEL, width=5)
    s.d.arc([(cx-34)*S, (cy-34)*S, (cx+34)*S, (cy+34)*S], start=-90, end=120,
            fill=ACCENT, width=int(5*S))
    s.icon("shield", cx, cy, 26, SOFT)
    s.fa("در حال بارگذاری بررسی…", 206, 304, s.font("Medium", 15), MUTED, anchor="ma")
    # Turnstile-like card
    s.rr((48, 356, 364, 452), 16, fill=CARD, outline=BORDER)
    s.rr((306, 386, 340, 420), 7, fill=INNER, outline=FAINT, width=1.4)
    s.fa("من ربات نیستم", 292, 390, s.font("Medium", 16), TEXT)
    s.icon("shield_check", 282, 430, 13, FAINT)
    s.fa("بررسی خودکار و امن", 270, 422, s.font("Regular", 11.5), FAINT)
    s.icon("shield", 86, 396, 28, SOFT)
    s.en("Tomato", 86, 414, s.font("Bold", 11), MUTED, anchor="ma")
    s.en("Privacy · Terms", 86, 430, s.font("Regular", 9), FAINT, anchor="ma")
    # error / retry
    s.rr((18, 486, 394, 566), 18, fill=INNER, outline=BORDER)
    s.rr((334, 502, 376, 544), 12, fill=PANEL)
    s.icon("block", 355, 523, 20, DANGER)
    s.fa("بارگذاری بررسی طول کشید", 322, 500, s.font("Bold", 15), TEXT)
    s.fa("اینترنت را بررسی و دوباره تلاش کنید", 322, 524, s.font("Regular", 12.5), MUTED)
    s.button(586, "تلاش دوباره", "refresh")
    s.icon("shield_check", 206+s.tw("این بررسی فقط برای جلوگیری از سوءاستفاده است",
           s.font("Regular", 12))/2+16, 672, 14, FAINT)
    s.fa("این بررسی فقط برای جلوگیری از سوءاستفاده است", 206, 662,
         s.font("Regular", 12), FAINT, anchor="ma")
    s.rr((156, 884, 256, 889), 3, fill=FAINT)
    s.save("human-check.png")

# ================= EMPTY / ERROR =================
def empty():
    s = Screen()
    s.back_header("سرورها", "کشور مقصد را انتخاب کنید", "globe")
    s.search(116, "", query="ژاپنن")
    s.circle(206, 330, 52, fill=CARD, outline=BORDER)
    s.icon("search", 206, 330, 44, SOFT)
    s.fa("کشوری پیدا نشد", 206, 408, s.font("ExtraBold", 24), TEXT, anchor="ma")
    s.icon("globe", 206+s.tw("برای «ژاپنن» نتیجه‌ای نیست؛ املا را بررسی کنید",
           s.font("Regular", 14))/2+16, 458, 14, MUTED)
    s.fa("برای «ژاپنن» نتیجه‌ای نیست؛ املا را بررسی کنید", 206, 448,
         s.font("Regular", 14), MUTED, anchor="ma")
    s.button(496, "پاک کردن جست‌وجو", "close")
    s.section(584, "پیشنهادها", "bolt")
    for i, (name, code) in enumerate((("آلمان", "DE"), ("هلند", "NL"), ("فرانسه", "FR"))):
        x1 = 394 - i*128; x0 = x1 - 116
        s.rr((x0, 614, x1, 666), 15, fill=CARD, outline=BORDER)
        s.en(code, x1-24, 630, s.font("ExtraBold", 13), SOFT, anchor="ma")
        s.fa(name, x1-44, 628, s.font("Bold", 15), TEXT)
    s.nav("home"); s.save("empty.png")

def error():
    s = Screen()
    s.back_header("وضعیت اتصال", "آخرین تلاش برای اتصال", "shield")
    s.circle(206, 300, 52, fill=CARD, outline=DANGER, width=1.6)
    s.icon("block", 206, 300, 44, DANGER)
    s.fa("اتصال برقرار نشد", 206, 378, s.font("ExtraBold", 26), TEXT, anchor="ma")
    s.icon("refresh", 206+s.tw("سرور آلمان پس از ۱۰ ثانیه پاسخ نداد",
           s.font("Regular", 14))/2+16, 428, 14, MUTED)
    s.fa("سرور آلمان پس از ۱۰ ثانیه پاسخ نداد", 206, 418,
         s.font("Regular", 14), MUTED, anchor="ma")
    s.rr((18, 464, 394, 556), 18, fill=CARD, outline=BORDER)
    for i, (ic, k, v, latin) in enumerate((("globe", "سرور", "آلمان · DE", False),
                                           ("clock", "زمان تلاش", "10 s", True))):
        cy = 487 + i*46
        if i: s.line([(60, cy-23), (376, cy-23)], BORDER, 1)
        s.icon(ic, 368, cy, 17, SOFT)
        s.fa(k, 350, cy-11, s.font("Medium", 14), MUTED)
        (s.en if latin else s.fa)(v, 36, cy-11, s.font("Bold", 14), TEXT, anchor="la")
    s.button(584, "تلاش دوباره", "refresh")
    s.button(652, "تغییر سرور", "globe", primary=False)
    s.icon("shield_check", 206+s.tw("تا وقتی آی‌پی عمومی دیده نشود، «متصل» نشان داده نمی‌شود",
           s.font("Regular", 12))/2+16, 740, 14, FAINT)
    s.fa("تا وقتی آی‌پی عمومی دیده نشود، «متصل» نشان داده نمی‌شود", 206, 730,
         s.font("Regular", 12), FAINT, anchor="ma")
    s.nav("home"); s.save("error.png")

if __name__ == "__main__":
    for st in ("disconnected", "connecting", "connected", "problem"):
        home(st)
    servers(); settings(); subpage(); app_picker(); human_check(); empty(); error()
