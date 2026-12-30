# Release notes

## 0.2.8 — Tomato UI rebuild and Linux brotli fix

### Fixed

- **Desktop (Linux) startup crash:** portable/AppImage launches could fail with
  `sing-box exited with code 127 before it was ready` and
  `undefined symbol: BrotliDecoderAttachDictionary` when an external CGO-enabled `sing-box`
  inherited the AppDir's older bundled `libbrotlidec.so.1` from `LD_LIBRARY_PATH`.
  `packaging/linux/AppRun` now exports `ZONEBLADE_SINGBOX_LD_LIBRARY_PATH` (stripping any
  inherited `$APP_DIR/usr/lib` even when launched indirectly through the `tomato` launcher,
  while keeping `$APP_DIR/usr/bin` for `libcronet.so`), `src/engine.cpp` applies
  that search path only to the Linux `sing-box` child process, and `bin/package-linux` removes
  stale bundled brotli libraries. Qt WebEngine still uses the bundled Qt runtime, and no
  connection, sing-box, account or settings logic was changed.
- **Android release script:** `android/build-release.sh` now verifies and copies both per-ABI
  split APKs (`arm64-v8a` and `x86_64`) instead of looking for a single universal APK.

### Android UI (complete Tomato rebuild)

The view layer in `android/app/src/main/java/io/zoneblade/android/MainActivity.kt` was rebuilt
from the fixed dark Tomato reference in Persian RTL, with 30 new vector icons
(`zb_ic_*.xml`), expanded EN/FA catalogs in `Localization.kt` and interface-only preferences in
`Session.kt`. Connection, libbox/sing-box, registration, account and settings behaviour are
unchanged.

- **Theme:** fixed dark Tomato palette (`#151519` background, `#1C1D21` cards, `#32343A`
  thin borders, `#EDEBED` text, `#E02F1F` accent only — no Arman blue), rounded cards, thin
  borders, no heavy shadows or gradients, minimal native look, an icon beside every text, and
  no onboarding/welcome screens.
- **Bottom navigation:** exactly two icon tabs, «خانه» and «تنظیمات», drawn above system bars
  and gesture insets (`targetSdk 35`) so they are never clipped.
- **Home (single non-scrolling screen):** narrow Tomato logo + «Tomato VPN» header; large flat
  circular power button over the dotted world map; status («قطع») and subtitle
  («برای اتصال ضربه بزنید»); 3-segment mode control with icons («تمام برنامه‌ها» /
  «برنامه‌های انتخابی» / «پروکسی»); one dynamic description line; location card (pin,
  «لوکیشن», «لوکیشن پیشنهادی», chevron) opening Servers; volume card (infinity, «حجم»,
  «نامحدود», chevron). Removed the country quick grid, separate public-IP card and giant
  connect card.
- **Connection states:** first tap shows «در حال اتصال»; second tap cancels immediately.
  «متصل» appears only after the public exit IP is verified. After 10 seconds without an IP,
  the UI shows «مشکل اتصال» with retry.
- **Servers page (scrolling, including header):** back arrow + «سرورها»; «خودکار» section with
  «پیشنهادی» and «سریع‌ترین» rows (icon, short description, ping pill, radio) and automatic
  best-ping selection; «لوکیشن‌ها» section with «در حال تست… ممکن است یک دقیقه طول بکشد»,
  «توقف» button, progress bar and country rows (flag, name, ping pill, radio). Premium
  countries are hidden unless enabled in Settings. No bottom nav.
- **Settings page:** «تنظیمات» title, search box with icon, scrolling content above the fixed
  bottom nav. Groups «عمومی» (عمومی، سرورها، حساب‌ها), «شبکه» (اتصال، مسیریابی، DNS),
  «اگر زون بلید مسدود است» (WARP، سرور رله، فرگمنت TLS، پروکسی بالادستی), «برنامه» (مصرف
  داده، لاگ‌ها، درباره), plus the red «تنظیم مجدد به حالت پیش‌فرض» row with no chevron and a
  confirmation dialog. No extra Tomato rows on the main Settings screen.
- **Settings subpages:** every row has its own back-arrow screen with card-like groups and
  icon + text + switch/chevron/value rows: عمومی (language, fixed dark Tomato theme, premium
  countries, captcha guide), سرورها (auto mode, ping on open, premium countries, retest),
  حساب‌ها (temporary device account/status/plan, recreate, link, sign out), اتصال (mode, app
  picker, auto-connect, auto-reconnect, kill switch, 10s timeout, protocol, transport, port,
  advanced options, notifications), مسیریابی, DNS, WARP, سرور رله, فرگمنت TLS,
  پروکسی بالادستی, مصرف داده, لاگ‌ها (search, timestamped entries, copy/share, red clear),
  درباره and تنظیم مجدد. No bottom nav on subpages.
- **Performance:** the app picker opens instantly with an async, cached launchable-app list
  and lazily cached icons; Settings opens with no heavy load.

### Android artifacts

Signed, non-debuggable APKs (signature verified with `apksigner`):

- `dist/TomatoVPN-0.2.8-android-arm64-v8a.apk` — SHA256
  `d7420499492a69cc310ac2026310dab7b3015a72c5a70140737bc2d76a454367`
- `dist/TomatoVPN-0.2.8-android-x86_64.apk` — SHA256
  `4c6b7d83371662d48fa3108e63268c26e68164247ac5ed2c296cb36270bb7d00`
