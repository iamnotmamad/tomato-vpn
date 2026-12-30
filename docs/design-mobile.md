# Tomato VPN — Mobile Design System

Reference: Arman VPN layout (home + settings screenshots, 2026-12-30),
Tomato red/dark theme. Sample: `docs/design-sample/home-sample.png`
(1080×2400, rendered with the app's own Vazirmatn + icon assets,
visually checked against the reference).

## Rules from Taha (2026-12-30)

- Home = exactly Arman's elements, nothing extra, fits one screen, no scroll.
- World map behind the power button; every text has an icon.
- Power button is cancellable while connecting.
- "متصل" only when the public IP is actually shown; after 10 s without
  confirmation the state is "مشکل اتصال", never a fake success.
- No onboarding/tutorial page.
- Settings = separate tab, search + groups.
- Country list like Arman; premium hidden by default (settings toggle);
  auto/fastest picks by ping.
- App picker opens instantly (async list, lazy/cached icons).

## Tokens

Palette updated 2026-12-30 to the lighter, desktop-matched set (before →
after): bg `#0B0506` → `#100709`, card `#160C0F` → `#1B0D11`,
border `#2A151B` → `#3A2026`, active `#36181E` → `#361A20`,
muted `#CDA9AB` → `#C99BA0`, soft `#FFB6A6` → `#FF8C7D`,
green `#34D399` → `#2DD4A0`, danger `#FF8F86` → `#FF6B75`;
panelAlt/inner/nav added. All screens rendered in
`docs/design-sample/` by `render_screens.py` (1080×2400):
home-disconnected / home-connecting / home-connected / home-problem,
servers, settings, settings-subpage, app-picker, human-check,
empty, error.

| Token | Value | Use |
|---|---|---|
| bg | `#100709` | screen background |
| card | `#1B0D11` | cards, segmented track, search field |
| panelAlt | `#261217` | power disc, icon tiles, chips |
| active | `#361A20` | selected segment/row, icon tile, nav pill |
| inner | `#150A0D` | inputs, note strips, unchecked boxes |
| border | `#3A2026` | 1dp card/field stroke (~rgba(255,117,112,0.18)) |
| text | `#FFF4F2` | primary |
| muted | `#C99BA0` | secondary, captions, group labels |
| faint | `#8E6C70` | chevrons, disconnected dot |
| accent | `#FF4B4B` | logo mark, connected ring, primary action |
| accent-deep | `#D92B3A` | pressed/gradient end only |
| soft | `#FF8C7D` | power glyph, ∞ ring, selected icon |
| green | `#2DD4A0` | connected dot/IP only |
| danger | `#FF6B75` | problem state, destructive row |
| warn | `#FFC857` | warnings |
| nav | `#14090C` | bottom nav bar |

No gradients as decoration (existing hero gradient goes away), no glass,
no emoji icons. One accent family; neutrals carry the UI.

## Type (Vazirmatn, letterSpacing 0)

- Brand 19sp ExtraBold (Latin, LTR)
- State title 34sp ExtraBold — قطع / در حال اتصال / متصل / مشکل اتصال
- Card value 18sp Bold; card label 12.5sp Regular muted
- Segment 13.5sp Medium, selected Bold
- Caption 13.5sp muted; nav label 13sp
- Settings title 26sp ExtraBold; group label 13sp muted; row 16sp Medium
- IP / numbers: Latin digits, LTR island inside RTL row

## Spacing & shape

- Screen margin 18dp; card padding 18dp; card gap 12dp
- Card radius 24dp; icon tile 52dp radius 14dp; search radius 14dp
- Segmented: pill track, 5dp inset, selected pill inset stroke
- Power button 172dp circle; rings at 236/308/380/456dp, accent 13% alpha
- World map behind power, ~13% opacity, cropped by screen edges
- Bottom nav: full-width bar `#14090C`, top hairline, selected pill 76×34dp
- Touch targets ≥48dp; rows 60dp

## Screens

### Home (sample approved direction)
Header (logo tile + Tomato VPN) → map+rings+power → state title+dot →
subtitle with icon → segmented [تمام برنامه‌ها | برنامه‌های انتخابی | پروکسی]
→ caption → location card (bolt tile, لوکیشن / لوکیشن پیشنهادی, chevron)
→ traffic card (∞ ring, حجم / نامحدود, chevron) → bottom nav [خانه | تنظیمات].
Nothing else. Quick-connect grid, details inset, guide and account cards
leave home (settings / location sheet).

States:
- قطع: soft glyph, faint dot, «برای اتصال ضربه بزنید»
- در حال اتصال: ring sweep animation, accent glyph, subtitle
  «برای لغو ضربه بزنید», button stays tappable (cancel)
- متصل: green dot, subtitle shows public IP + country (only after exit
  check passes), location card shows chosen country + flag
- مشکل اتصال: danger dot/glyph tint, subtitle «دوباره ضربه بزنید»,
  error line under subtitle, max 2 lines
- ثبت دستگاه لازم است: subtitle + register action replaces caption row

### Servers (location sheet/page)
Search field, [پیشنهادی | سریع‌ترین] actions with ping, country rows:
flag, name, code chip, ping ms (or —), premium tag only when shown,
selected check. Premium hidden unless settings toggle or premium account.
Empty search state with icon; pinging state per row.

### Settings tab
Title تنظیمات, search, groups (عمومی / شبکه / برنامه) of grouped cards,
rows: icon right, label, value/chevron left, hairline dividers.
Rows keep current features: عمومی، سرورها، حساب‌ها، اتصال، مسیریابی،
DNS، نمایش کشورهای پریمیوم، لایه میانی WARP، پروکسی بالادستی،
مصرف داده، لاگ‌ها، درباره، تنظیم مجدد به حالت پیش‌فرض (danger).
Search filters rows across groups; no-result state.

### Subpages
Same grouped-card pattern; switches accent when on; inputs card-bg with
border; destructive actions danger text; back chevron + title header.

### App picker
Opens instantly: cached list first, icons lazy; search on top;
checkbox rows with app icon + name; selected count in header;
empty/loading states without blocking the sheet.

### Human check
Full-screen WebView, title + close, loading indicator until Turnstile
renders, error state with retry. No extra chrome.

## Differences from Arman (deliberate)

- Tomato red/dark tokens instead of Arman blue/purple; soft rose glyphs.
- World map behind power (Taha's rule) — Arman has rings only.
- Status dot + icon on subtitle/caption (every text has an icon).
- Bolt tile for suggested location instead of sparkle tile.
- Connected subtitle carries verified public IP; Arman shows timer-style
  state. Truthful-state rule wins over copying.

## Implementation plan (after sample approval)

1. Rebuild home in `MainActivity.kt` to this spec (remove scroll,
   hero card, quick grid, details inset from home).
2. Settings tab restyle to grouped cards + search (features unchanged).
3. Servers sheet + app picker restyle, keep instant-open behavior.
4. States + animations (connecting sweep, cancel), small-screen check
   (360×640) and screenshot each screen before reporting.
