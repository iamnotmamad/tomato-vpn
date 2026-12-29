#pragma once

#if defined(Q_OS_WIN)

#ifndef NOMINMAX
#define NOMINMAX
#endif

#include <windows.h>
#include <dwmapi.h>

namespace zb {

inline void applyTomatoWindowTheme(HWND hwnd) {
    if (!hwnd)
        return;
    static HMODULE dwm = LoadLibraryW(L"dwmapi.dll");
    if (!dwm)
        return;
    using SetAttribute = HRESULT(WINAPI *)(HWND, DWORD, LPCVOID, DWORD);
    static auto setAttribute =
        reinterpret_cast<SetAttribute>(GetProcAddress(dwm, "DwmSetWindowAttribute"));
    if (!setAttribute)
        return;

    // Force the dark title bar even when Windows uses the light app theme.
    const BOOL dark = TRUE;
    if (FAILED(setAttribute(hwnd, 20 /* DWMWA_USE_IMMERSIVE_DARK_MODE */, &dark, sizeof(dark))))
        setAttribute(hwnd, 19 /* pre-20H1 attribute */, &dark, sizeof(dark));

    // Windows 11 caption colours matching Tomato VPN's red/dark palette:
    // caption #1B0D11, text #FFF4F2, border #FF4B4B.
    const COLORREF caption = RGB(0x1B, 0x0D, 0x11);
    const COLORREF text = RGB(0xFF, 0xF4, 0xF2);
    const COLORREF border = RGB(0xFF, 0x4B, 0x4B);
    setAttribute(hwnd, 35 /* DWMWA_CAPTION_COLOR */, &caption, sizeof(caption));
    setAttribute(hwnd, 36 /* DWMWA_TEXT_COLOR */, &text, sizeof(text));
    setAttribute(hwnd, 34 /* DWMWA_BORDER_COLOR */, &border, sizeof(border));
}

} // namespace zb

#endif
