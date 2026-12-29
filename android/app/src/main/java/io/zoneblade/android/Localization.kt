package io.zoneblade.android

import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import java.util.Locale

enum class AppLanguage(val code: String, val nativeName: String) {
    FA("fa", "فارسی"),
    EN("en", "English"),
}

/** Small, dependency-free localization layer shared by every app component. */
object Loc {
    const val BRAND = "Tomato VPN"

    fun brand(): String = BRAND

    @Volatile
    private var current: String = "fa"

    val language: String
        get() = current

    fun init(context: Context) {
        current = SessionStore(context.applicationContext).language
    }

    fun setLanguage(code: String) {
        current = if (code == "en") "en" else "fa"
    }

    fun isRtl(): Boolean = current == "fa"

    fun t(key: String, vararg args: Any): String {
        val table = if (current == "en") EN else FA
        val format = table[key] ?: EN[key] ?: key
        if (args.isEmpty()) return format
        return try {
            String.format(Locale.US, format, *args)
        } catch (t: Throwable) {
            format
        }
    }

    /** Translates common backend messages while passing unknown details through. */
    fun serverMessage(message: String?, fallbackKey: String): String {
        val raw = message?.trim().orEmpty()
        if (raw.isEmpty()) return t(fallbackKey)
        return when {
            raw.startsWith("Too many new installs", ignoreCase = true) -> t("server_too_many_installs")
            raw.contains("suspended", ignoreCase = true) -> t("err_suspended")
            else -> raw
        }
    }

    fun direction(): Int = if (isRtl()) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

    private val EN: Map<String, String> = mapOf(
        "slogan" to "Geography is not a crime (:",
        "power_connect" to "Connect",
        "power_connecting" to "Connecting…",
        "power_disconnect" to "Disconnect",
        "status_connected" to "Connected",
        "status_connecting" to "Connecting…",
        "status_not_connected" to "Not connected",
        "selected" to "Selected",
        "connected_to" to "CONNECTED TO",
        "selected_location" to "SELECTED LOCATION",
        "public_ip" to "Public IP",
        "all_locations" to "All locations",
        "details_title" to "Connection details",
        "plan_free" to "Free plan",
        "plan_premium" to "Premium",
        "register_device" to "Set up this device",
        "setting_up" to "Setting up…",
        "busy_checking" to "Checking session…",
        "busy_challenge" to "Getting a challenge…",
        "busy_solving" to "Solving the challenge…",
        "busy_registering" to "Registering this device…",
        "hero_hint_register" to "Register this device to begin.",
        "hero_hint_connected" to "All device traffic goes through the encrypted VPN tunnel.",
        "hero_hint_connecting" to "Opening the VPN tunnel…",
        "hero_hint_ready" to "Ready to connect. Pick a location below.",
        "status_suspended" to "This device is suspended by Tomato VPN.",
        "status_busy" to "Selected location is busy right now.",
        "status_slow" to "Selected location may be slow right now.",
        "status_no_session" to "No device session yet. Set up this device to connect.",
        "quick_title" to "Quick connect",
        "quick_subtitle" to "Free plan includes %d countries. Premium unlocks all %d.",
        "tag_busy" to "Busy",
        "tag_slow" to "Slow",
        "tag_free" to "Free plan",
        "guide_title" to "Quick guide",
        "guide_subtitle" to "Three steps to a private connection",
        "guide_step1_title" to "Set up this device",
        "guide_step1_desc" to "Tap Set up this device once. If the human check cannot load on your network, first connect another VPN (for example Arman VPN), complete setup to create the temporary device account, then disconnect it and use Tomato VPN on its own.",
        "guide_step2_title" to "Pick a location",
        "guide_step2_desc" to "Choose a free country or browse all %d locations.",
        "guide_step3_title" to "Connect",
        "guide_step3_desc" to "Tap the power button and allow the VPN permission. You're protected.",
        "guide_open" to "Open full guide",
        "guide_close" to "Got it",
        "guide_tips_title" to "Good to know",
        "guide_tip_1" to "Free plan includes %s. Premium unlocks all %d locations.",
        "guide_tip_2" to "No browser or account is required. You can optionally link an account from the device card.",
        "guide_tip_3" to "Advanced options like DNS, upstream VPN (Tor), split tunneling and blocking are in Settings.",
        "guide_welcome_title" to "Welcome to Tomato VPN",
        "guide_start" to "Let's go",
        "features_title" to "VPN features",
        "features_subtitle" to "Chaining, DNS, blocking and split tunneling",
        "features_configure" to "Configure VPN features",
        "features_upstream" to "Upstream VPN",
        "features_dns" to "VPN DNS",
        "features_block_quic" to "Block QUIC",
        "features_block_ipv6" to "Block IPv6",
        "features_split" to "Split tunneling",
        "features_auto" to "Auto-connect",
        "on" to "On",
        "off" to "Off",
        "blocked" to "Blocked",
        "direct_rules" to "%d direct rules",
        "direct_rules_invalid" to "%d direct rules (%d invalid)",
        "device_title" to "This device",
        "device_subtitle" to "Device session and account",
        "device_not_setup" to "Not set up yet",
        "device_not_setup_desc" to "Tomato VPN gives each installation its own device session. Tap Set up this device to register. If new installs are limited, a quick human check is shown.",
        "device_plan_line" to "%s plan · device %s…",
        "account_email" to "Account: %s",
        "account_not_linked" to "Not linked to an account",
        "access_valid_for" to "Access valid for %s",
        "access_needs_refresh" to "Access needs a token refresh",
        "device_suspended_line" to "This device is suspended.",
        "link_code_line" to "Link code: %s · tap to open the sign-in page",
        "refresh_account" to "Refresh account",
        "refreshing" to "Refreshing…",
        "link_account" to "Link account",
        "sign_out" to "Sign out",
        "footer_note" to "Traffic is routed through Tomato VPN's encrypted tunnel. Free plan includes %s; Premium unlocks all %d locations. No browser, Chrome profile or linked account is needed.",
        "dialog_close" to "Close",
        "save" to "Save",
        "cancel" to "Cancel",
        "ok" to "OK",
        "locations_title" to "All locations",
        "locations_search" to "Search %d locations",
        "locations_free_line" to "%s · Free plan",
        "locations_premium_line" to "%s · Premium",
        "locations_locked_toast" to "%s needs Tomato VPN Premium. Choose a free country or link a Premium account.",
        "settings_title" to "Settings",
        "tab_home" to "Home",
        "tab_settings" to "Settings",
        "mode_all_apps" to "All apps",
        "mode_selected_apps" to "Selected apps",
        "mode_proxy" to "Proxy",
        "traffic_label" to "Traffic",
        "traffic_unlimited" to "Unlimited",
        "settings_search" to "Search settings",
        "settings_group_general" to "General",
        "settings_group_network" to "Network",
        "settings_group_app" to "App",
        "settings_language" to "LANGUAGE",
        "settings_language_desc" to "Choose the app language. Layout direction changes automatically.",
        "settings_connection" to "CONNECTION",
        "settings_upstream_label" to "UPSTREAM VPN (CHAIN)",
        "settings_upstream_hint" to "socks5://host:port, http://host:port or https://host:port",
        "tor_button" to "Tor (9050)",
        "clear" to "Clear",
        "settings_protection" to "PROTECTION",
        "switch_block_quic" to "Block QUIC (UDP 443)",
        "switch_block_ipv6" to "Block IPv6",
        "switch_auto_connect" to "Auto-connect on launch",
        "settings_dns" to "VPN DNS",
        "settings_split" to "SPLIT TUNNELING BYPASS LIST",
        "settings_split_hint" to "example.com, 192.168.0.0/16, *.local",
        "clear_bypass" to "Clear bypass list",
        "settings_per_app" to "PER-APP VPN (SPLIT TUNNELING)",
        "settings_per_app_desc" to "Choose which apps use the VPN. Changing this reconnects the VPN to apply immediately.",
        "per_app_mode_off" to "All apps use VPN",
        "per_app_mode_only" to "Only selected apps use VPN",
        "per_app_mode_exclude" to "Selected apps bypass VPN",
        "per_app_choose" to "Choose apps",
        "per_app_picker_title" to "Choose apps",
        "per_app_search" to "Search apps",
        "per_app_loading" to "Loading apps…",
        "per_app_none_selected" to "No apps selected",
        "per_app_selected_one" to "1 app selected",
        "per_app_selected_count" to "%d apps selected",
        "per_app_need_selection" to "Select at least one app for \"Only selected apps\" mode.",
        "per_app_no_apps" to "No apps found.",
        "per_app_only_short" to "%d apps via VPN",
        "per_app_exclude_short" to "%d apps bypass VPN",
        "settings_about" to "ABOUT",
        "settings_about_line" to "Tomato VPN · version %s",
        "settings_open_guide" to "Open quick guide",
        "upstream_none" to "No upstream VPN. Traffic goes directly to Tomato VPN.",
        "upstream_invalid" to "Invalid upstream URL (%s). Fix it before connecting.",
        "upstream_chain_creds" to "Chained through %s with credentials",
        "upstream_chain" to "Chained through %s",
        "bypass_none" to "No bypass rules",
        "bypass_one" to "1 bypass rule",
        "bypass_many" to "%d bypass rules",
        "bypass_ignored" to "%s · ignored: %s",
        "upstream_invalid_error" to "The upstream VPN setting is not valid (%s). Fix it in Settings first.",
        "duration_less_minute" to "less than a minute",
        "duration_min" to "%d min",
        "duration_h" to "%d h",
        "duration_hm" to "%d h %d min",
        "signout_title" to "Sign out this device?",
        "signout_message" to "This removes the device session from this app and revokes it with Tomato VPN.",
        "signout_confirm" to "Sign out",
        "link_title" to "Link this device to an account",
        "link_message_code" to "Open the sign-in page in your browser and enter this code:\n\n%s\n\nWhen you are done, tap Refresh account.",
        "link_message" to "Open the sign-in page in your browser, finish signing in, then tap Refresh account.",
        "open_browser" to "Open browser",
        "err_upstream_invalid" to "The upstream VPN setting is not valid (%s). Fix it in Settings first.",
        "err_suspended" to "This device was suspended.",
        "err_need_setup" to "Set up this device to connect.",
        "err_session_incomplete" to "This device session is incomplete. Sign out and set it up again.",
        "err_prepare_vpn" to "Could not prepare the VPN service.",
        "err_permission_request" to "Could not ask for VPN permission.",
        "err_start_service" to "Could not start the VPN service.",
        "err_human_needed" to "Tomato VPN needs a quick human check first.",
        "err_open_human" to "Could not open the human check: %s",
        "err_registration_failed" to "Registration failed.",
        "err_human_empty_token" to "The human check did not return a token.",
        "err_refresh_account" to "Could not refresh account.",
        "err_signed_out" to "This device is signed out. Set it up again to reconnect.",
        "err_access_expired" to "Access expired. Tap Refresh account and try again.",
        "err_start_signin" to "Could not start sign-in.",
        "err_no_signin_link" to "Tomato VPN did not return a sign-in link.",
        "err_open_browser" to "Could not open a browser: %s",
        "err_vpn_permission_denied" to "VPN permission was not granted.",
        "err_generic" to "Something went wrong. Please try again.",
        "err_request_failed" to "Could not complete the request.",
        "server_too_many_installs" to "Too many new installs right now. Try again in a little while.",
        "session_invalid_challenge" to "Tomato VPN sent an invalid challenge.",
        "session_incomplete" to "Tomato VPN returned an incomplete session.",
        "session_suspended" to "This device was suspended.",
        "session_refresh_failed" to "Could not refresh the session.",
        "session_human_token_empty" to "The human check returned an empty token.",
        "upstream_invalid_url" to "invalid URL",
        "upstream_unsupported_scheme" to "unsupported scheme",
        "upstream_missing_host" to "missing host",
        "upstream_invalid_port" to "missing or invalid port",
        "upstream_unexpected_path" to "unexpected path",
        "upstream_unexpected_query" to "unexpected query or fragment",
        "summary_off" to "Off",
        "summary_attention" to "Needs attention",
        "vpn_unsupported_arch" to "This device's CPU architecture is not supported by the Tomato VPN engine.",
        "vpn_need_setup" to "Set up this device first.",
        "vpn_unresolved_host" to "Could not resolve %s %s: %s",
        "vpn_dns_error" to "DNS error",
        "vpn_dns_unroutable" to "Could not resolve %s %s: DNS returned an unroutable address",
        "vpn_gateway_label" to "Tomato VPN gateway",
        "vpn_upstream_label" to "upstream proxy",
        "vpn_upstream_invalid" to "The upstream VPN setting is not valid (%s). Fix it in Settings first.",
        "vpn_session_incomplete" to "This device session is incomplete. Set up this device again.",
        "vpn_signed_out" to "This device is signed out. Set it up again to reconnect.",
        "notif_channel_name" to "VPN connection",
        "notif_channel_desc" to "Shows whether Tomato VPN is connected",
        "notif_disconnect" to "Disconnect",
        "notif_connecting" to "Connecting through %s…",
        "notif_updating" to "Updating exit country…",
        "notif_connected" to "Connected through %s",
        "human_title" to "Human check",
        "human_loading" to "Loading the human check…",
        "human_checking" to "Checking your browser…",
        "human_interactive" to "Complete the check below to continue.",
        "human_error_default" to "The human check could not be verified.",
        "human_page_not_loaded" to "The page could not be loaded: %s",
        "human_network_error" to "network error",
        "human_retry" to "Tap to reload",
        "human_turnstile_failed" to "Cloudflare Turnstile could not verify this browser.",
        "human_turnstile_load_failed" to "Could not load Cloudflare Turnstile.",
        "human_timeout" to "The human check did not load in time.",
    )

    private val FA: Map<String, String> = mapOf(
        "slogan" to "جغرافیا جرم نیست (:",
        "power_connect" to "اتصال",
        "power_connecting" to "در حال اتصال…",
        "power_disconnect" to "قطع اتصال",
        "status_connected" to "متصل",
        "status_connecting" to "در حال اتصال…",
        "status_not_connected" to "متصل نیستید",
        "selected" to "انتخاب‌شده",
        "connected_to" to "متصل به",
        "selected_location" to "موقعیت انتخابی",
        "public_ip" to "آی‌پی عمومی",
        "all_locations" to "همه موقعیت‌ها",
        "details_title" to "جزئیات اتصال",
        "plan_free" to "پلن رایگان",
        "plan_premium" to "پلن ویژه",
        "register_device" to "راه‌اندازی این دستگاه",
        "setting_up" to "در حال راه‌اندازی…",
        "busy_checking" to "بررسی نشست…",
        "busy_challenge" to "دریافت چالش…",
        "busy_solving" to "حل چالش…",
        "busy_registering" to "ثبت این دستگاه…",
        "hero_hint_register" to "برای شروع، این دستگاه را ثبت کنید.",
        "hero_hint_connected" to "تمام ترافیک دستگاه از تونل رمزنگاری‌شده VPN عبور می‌کند.",
        "hero_hint_connecting" to "در حال باز کردن تونل VPN…",
        "hero_hint_ready" to "آماده اتصال است. یک موقعیت انتخاب کنید.",
        "status_suspended" to "این دستگاه توسط Tomato VPN تعلیق شده است.",
        "status_busy" to "موقعیت انتخاب‌شده در حال حاضر شلوغ است.",
        "status_slow" to "ممکن است موقعیت انتخاب‌شده در حال حاضر کند باشد.",
        "status_no_session" to "هنوز نشست دستگاه فعال نیست. برای اتصال، دستگاه را راه‌اندازی کنید.",
        "quick_title" to "اتصال سریع",
        "quick_subtitle" to "پلن رایگان شامل %d کشور است. پلن ویژه همه %d موقعیت را باز می‌کند.",
        "tag_busy" to "شلوغ",
        "tag_slow" to "کند",
        "tag_free" to "رایگان",
        "guide_title" to "راهنمای سریع",
        "guide_subtitle" to "سه قدم تا یک اتصال خصوصی",
        "guide_step1_title" to "این دستگاه را راه‌اندازی کنید",
        "guide_step1_desc" to "یک‌بار «راه‌اندازی این دستگاه» را بزنید. اگر بررسی انسانی روی شبکه شما بارگذاری نشد، اول یک VPN دیگر (مثل Arman VPN) را وصل کنید، راه‌اندازی را کامل کنید تا حساب موقت دستگاه ساخته شود، بعد آن را قطع کنید و Tomato VPN را به‌تنهایی استفاده کنید.",
        "guide_step2_title" to "موقعیت را انتخاب کنید",
        "guide_step2_desc" to "یک کشور رایگان انتخاب کنید یا همه %d موقعیت را ببینید.",
        "guide_step3_title" to "وصل شوید",
        "guide_step3_desc" to "دکمه پاور را بزنید و مجوز VPN را تأیید کنید. حالا محافظت می‌شوید.",
        "guide_open" to "مشاهده راهنمای کامل",
        "guide_close" to "فهمیدم",
        "guide_tips_title" to "نکات مفید",
        "guide_tip_1" to "پلن رایگان شامل %s است. پلن ویژه همه %d موقعیت را باز می‌کند.",
        "guide_tip_2" to "نیازی به مرورگر یا حساب کاربری نیست. در صورت تمایل می‌توانید از کارت دستگاه، حساب خود را متصل کنید.",
        "guide_tip_3" to "تنظیمات پیشرفته مانند DNS، VPN بالادستی (Tor)، عبور مستقیم بعضی سایت‌ها و مسدودسازی در بخش تنظیمات است.",
        "guide_welcome_title" to "به Tomato VPN خوش آمدید",
        "guide_start" to "شروع کنیم",
        "features_title" to "ویژگی‌های VPN",
        "features_subtitle" to "زنجیره‌سازی، DNS، مسدودسازی و عبور مستقیم ترافیک",
        "features_configure" to "تنظیم ویژگی‌های VPN",
        "features_upstream" to "VPN بالادستی",
        "features_dns" to "DNS وی‌پی‌ان",
        "features_block_quic" to "مسدودسازی QUIC",
        "features_block_ipv6" to "مسدودسازی IPv6",
        "features_split" to "عبور مستقیم ترافیک",
        "features_auto" to "اتصال خودکار",
        "on" to "روشن",
        "off" to "خاموش",
        "blocked" to "مسدود",
        "direct_rules" to "%d قانون عبور مستقیم",
        "direct_rules_invalid" to "%d قانون عبور مستقیم (%d نامعتبر)",
        "device_title" to "این دستگاه",
        "device_subtitle" to "نشست دستگاه و حساب کاربری",
        "device_not_setup" to "هنوز راه‌اندازی نشده",
        "device_not_setup_desc" to "Tomato VPN به هر نصب، یک نشست دستگاه جداگانه می‌دهد. برای ثبت، «راه‌اندازی این دستگاه» را بزنید. اگر نصب‌های جدید محدود شده باشند، یک بررسی سریع انسانی نمایش داده می‌شود.",
        "device_plan_line" to "پلن %s · دستگاه %s…",
        "account_email" to "حساب: %s",
        "account_not_linked" to "به حساب کاربری متصل نیست",
        "access_valid_for" to "اعتبار دسترسی: %s",
        "access_needs_refresh" to "برای ادامه، حساب را به‌روزرسانی کنید",
        "device_suspended_line" to "این دستگاه تعلیق شده است.",
        "link_code_line" to "کد اتصال: %s · برای باز کردن صفحه ورود بزنید",
        "refresh_account" to "به‌روزرسانی حساب",
        "refreshing" to "در حال به‌روزرسانی…",
        "link_account" to "اتصال حساب",
        "sign_out" to "خروج",
        "footer_note" to "ترافیک از تونل رمزنگاری‌شده Tomato VPN عبور می‌کند. پلن رایگان شامل %s است و پلن ویژه همه %d موقعیت را باز می‌کند. نیازی به مرورگر، پروفایل کروم یا حساب متصل نیست.",
        "dialog_close" to "بستن",
        "save" to "ذخیره",
        "cancel" to "انصراف",
        "ok" to "باشه",
        "locations_title" to "همه موقعیت‌ها",
        "locations_search" to "جستجوی %d موقعیت",
        "locations_free_line" to "%s · پلن رایگان",
        "locations_premium_line" to "%s · پلن ویژه",
        "locations_locked_toast" to "%s نیاز به پلن ویژه Tomato VPN دارد. یک کشور رایگان انتخاب کنید یا حساب ویژه را متصل کنید.",
        "settings_title" to "تنظیمات",
        "tab_home" to "خانه",
        "tab_settings" to "تنظیمات",
        "mode_all_apps" to "تمام برنامه‌ها",
        "mode_selected_apps" to "برنامه‌های انتخابی",
        "mode_proxy" to "پروکسی",
        "traffic_label" to "حجم",
        "traffic_unlimited" to "نامحدود",
        "settings_search" to "جستجو در تنظیمات",
        "settings_group_general" to "عمومی",
        "settings_group_network" to "شبکه",
        "settings_group_app" to "برنامه",
        "settings_language" to "زبان",
        "settings_language_desc" to "زبان برنامه را انتخاب کنید. جهت چیدمان به‌طور خودکار تغییر می‌کند.",
        "settings_connection" to "اتصال",
        "settings_upstream_label" to "VPN بالادستی (زنجیره)",
        "settings_upstream_hint" to "socks5://host:port، http://host:port یا https://host:port",
        "tor_button" to "Tor (9050)",
        "clear" to "پاک کردن",
        "settings_protection" to "محافظت",
        "switch_block_quic" to "مسدودسازی QUIC (UDP 443)",
        "switch_block_ipv6" to "مسدودسازی IPv6",
        "switch_auto_connect" to "اتصال خودکار هنگام باز شدن برنامه",
        "settings_dns" to "DNS وی‌پی‌ان",
        "settings_split" to "عبور مستقیم ترافیک (اسپلیت تانلینگ)",
        "settings_split_hint" to "example.com، 192.168.0.0/16، *.local",
        "clear_bypass" to "پاک کردن لیست عبور مستقیم",
        "settings_per_app" to "VPN به‌ازای هر برنامه (اسپلیت تانلینگ)",
        "settings_per_app_desc" to "انتخاب کنید کدام برنامه‌ها از VPN استفاده کنند. با تغییر این تنظیم، اتصال VPN برای اعمال فوری دوباره برقرار می‌شود.",
        "per_app_mode_off" to "همه برنامه‌ها از VPN استفاده کنند",
        "per_app_mode_only" to "فقط برنامه‌های انتخاب‌شده از VPN استفاده کنند",
        "per_app_mode_exclude" to "برنامه‌های انتخاب‌شده از VPN عبور نکنند (مستقیم)",
        "per_app_choose" to "انتخاب برنامه‌ها",
        "per_app_picker_title" to "انتخاب برنامه‌ها",
        "per_app_search" to "جستجوی برنامه‌ها",
        "per_app_loading" to "در حال بارگذاری برنامه‌ها…",
        "per_app_none_selected" to "هیچ برنامه‌ای انتخاب نشده",
        "per_app_selected_one" to "یک برنامه انتخاب شده",
        "per_app_selected_count" to "%d برنامه انتخاب شده",
        "per_app_need_selection" to "برای حالت «فقط برنامه‌های انتخاب‌شده»، حداقل یک برنامه انتخاب کنید.",
        "per_app_no_apps" to "برنامه‌ای پیدا نشد.",
        "per_app_only_short" to "%d برنامه از VPN",
        "per_app_exclude_short" to "%d برنامه عبور مستقیم",
        "settings_about" to "درباره",
        "settings_about_line" to "Tomato VPN · نسخه %s",
        "settings_open_guide" to "باز کردن راهنمای سریع",
        "upstream_none" to "بدون VPN بالادستی. ترافیک مستقیماً به Tomato VPN می‌رود.",
        "upstream_invalid" to "آدرس VPN بالادستی نامعتبر است (%s). قبل از اتصال آن را اصلاح کنید.",
        "upstream_chain_creds" to "زنجیره‌شده از طریق %s همراه با اطلاعات ورود",
        "upstream_chain" to "زنجیره‌شده از طریق %s",
        "bypass_none" to "بدون قانون عبور مستقیم",
        "bypass_one" to "یک قانون عبور مستقیم",
        "bypass_many" to "%d قانون عبور مستقیم",
        "bypass_ignored" to "%s · نادیده‌گرفته‌شده: %s",
        "upstream_invalid_error" to "تنظیم VPN بالادستی نامعتبر است (%s). ابتدا آن را در تنظیمات اصلاح کنید.",
        "duration_less_minute" to "کمتر از یک دقیقه",
        "duration_min" to "%d دقیقه",
        "duration_h" to "%d ساعت",
        "duration_hm" to "%d ساعت و %d دقیقه",
        "signout_title" to "از این دستگاه خارج می‌شوید؟",
        "signout_message" to "این کار نشست دستگاه را از برنامه حذف کرده و آن را در Tomato VPN باطل می‌کند.",
        "signout_confirm" to "خروج",
        "link_title" to "اتصال این دستگاه به حساب کاربری",
        "link_message_code" to "صفحه ورود را در مرورگر باز کنید و این کد را وارد کنید:\n\n%s\n\nپس از پایان، «به‌روزرسانی حساب» را بزنید.",
        "link_message" to "صفحه ورود را در مرورگر باز کنید، ورود را کامل کنید و سپس «به‌روزرسانی حساب» را بزنید.",
        "open_browser" to "باز کردن مرورگر",
        "err_upstream_invalid" to "تنظیم VPN بالادستی نامعتبر است (%s). ابتدا آن را در تنظیمات اصلاح کنید.",
        "err_suspended" to "این دستگاه تعلیق شده است.",
        "err_need_setup" to "برای اتصال، این دستگاه را راه‌اندازی کنید.",
        "err_session_incomplete" to "نشست این دستگاه ناقص است. خارج شوید و دوباره راه‌اندازی کنید.",
        "err_prepare_vpn" to "امکان آماده‌سازی سرویس VPN نبود.",
        "err_permission_request" to "درخواست مجوز VPN ممکن نشد.",
        "err_start_service" to "امکان شروع سرویس VPN نبود.",
        "err_human_needed" to "Tomato VPN ابتدا به یک بررسی سریع انسانی نیاز دارد.",
        "err_open_human" to "باز کردن بررسی انسانی ممکن نشد: %s",
        "err_registration_failed" to "ثبت دستگاه ناموفق بود.",
        "err_human_empty_token" to "بررسی انسانی توکنی برنگرداند.",
        "err_refresh_account" to "به‌روزرسانی حساب ممکن نشد.",
        "err_signed_out" to "این دستگاه خارج شده است. برای اتصال دوباره آن را راه‌اندازی کنید.",
        "err_access_expired" to "اعتبار دسترسی تمام شد. «به‌روزرسانی حساب» را بزنید و دوباره تلاش کنید.",
        "err_start_signin" to "شروع ورود ممکن نشد.",
        "err_no_signin_link" to "Tomato VPN لینک ورود را برنگرداند.",
        "err_open_browser" to "باز کردن مرورگر ممکن نشد: %s",
        "err_vpn_permission_denied" to "مجوز VPN داده نشد.",
        "err_generic" to "مشکلی پیش آمد. دوباره تلاش کنید.",
        "err_request_failed" to "تکمیل درخواست ممکن نشد.",
        "server_too_many_installs" to "در حال حاضر نصب‌های جدید بیش از حد مجاز است. کمی بعد دوباره تلاش کنید.",
        "session_invalid_challenge" to "Tomato VPN چالش نامعتبری فرستاد.",
        "session_incomplete" to "Tomato VPN نشست ناقصی برگرداند.",
        "session_suspended" to "این دستگاه تعلیق شده است.",
        "session_refresh_failed" to "تازه‌سازی نشست ممکن نشد.",
        "session_human_token_empty" to "بررسی انسانی توکن خالی برگرداند.",
        "upstream_invalid_url" to "آدرس نامعتبر",
        "upstream_unsupported_scheme" to "پروتکل پشتیبانی‌نشده",
        "upstream_missing_host" to "میزبان ناموجود",
        "upstream_invalid_port" to "پورت ناموجود یا نامعتبر",
        "upstream_unexpected_path" to "مسیر غیرمنتظره",
        "upstream_unexpected_query" to "پرس‌وجو یا بخش غیرمنتظره",
        "summary_off" to "خاموش",
        "summary_attention" to "نیاز به بررسی",
        "vpn_unsupported_arch" to "معماری پردازنده این دستگاه توسط موتور Tomato VPN پشتیبانی نمی‌شود.",
        "vpn_need_setup" to "ابتدا این دستگاه را راه‌اندازی کنید.",
        "vpn_unresolved_host" to "حل نام میزبان %s %s ممکن نشد: %s",
        "vpn_dns_error" to "خطای DNS",
        "vpn_dns_unroutable" to "حل نام میزبان %s %s ممکن نشد: DNS آدرس غیرقابل مسیریابی برگرداند.",
        "vpn_gateway_label" to "درگاه Tomato VPN",
        "vpn_upstream_label" to "پروکسی بالادستی",
        "vpn_upstream_invalid" to "تنظیم VPN بالادستی نامعتبر است (%s). ابتدا آن را در تنظیمات اصلاح کنید.",
        "vpn_session_incomplete" to "نشست این دستگاه ناقص است. دوباره آن را راه‌اندازی کنید.",
        "vpn_signed_out" to "این دستگاه خارج شده است. برای اتصال دوباره آن را راه‌اندازی کنید.",
        "notif_channel_name" to "اتصال VPN",
        "notif_channel_desc" to "نشان می‌دهد Tomato VPN متصل است یا خیر",
        "notif_disconnect" to "قطع اتصال",
        "notif_connecting" to "در حال اتصال از طریق %s…",
        "notif_updating" to "در حال تغییر کشور خروجی…",
        "notif_connected" to "متصل از طریق %s",
        "human_title" to "بررسی انسانی",
        "human_loading" to "در حال بارگذاری بررسی انسانی…",
        "human_checking" to "در حال بررسی مرورگر…",
        "human_interactive" to "برای ادامه، بررسی زیر را کامل کنید.",
        "human_error_default" to "بررسی انسانی تأیید نشد.",
        "human_page_not_loaded" to "صفحه بارگذاری نشد: %s",
        "human_network_error" to "خطای شبکه",
        "human_retry" to "برای بارگذاری مجدد بزنید",
        "human_turnstile_failed" to "Cloudflare Turnstile نتوانست این مرورگر را تأیید کند.",
        "human_turnstile_load_failed" to "بارگذاری Cloudflare Turnstile ممکن نشد.",
        "human_timeout" to "بررسی انسانی به‌موقع بارگذاری نشد.",
    )
}

/** Vazirmatn typefaces bundled in assets/fonts. */
object Fonts {
    private var cache: Map<Int, Typeface> = emptyMap()

    fun regular(context: Context): Typeface = get(context, 0)
    fun medium(context: Context): Typeface = get(context, 1)
    fun bold(context: Context): Typeface = get(context, 2)
    fun black(context: Context): Typeface = get(context, 3)

    private fun get(context: Context, weight: Int): Typeface {
        val appContext = context.applicationContext
        cache[weight]?.let { return it }
        val file = when (weight) {
            1 -> "fonts/Vazirmatn-Medium.ttf"
            2 -> "fonts/Vazirmatn-Bold.ttf"
            3 -> "fonts/Vazirmatn-ExtraBold.ttf"
            else -> "fonts/Vazirmatn-Regular.ttf"
        }
        val typeface = try {
            Typeface.createFromAsset(appContext.assets, file)
        } catch (t: Throwable) {
            Typeface.create("sans-serif", if (weight >= 2) Typeface.BOLD else Typeface.NORMAL)
        }
        cache = cache + (weight to typeface)
        return typeface
    }

    fun apply(view: TextView, context: Context, weight: Int) {
        view.typeface = get(context, weight)
    }

    fun applyAll(root: View, context: Context) {
        when (root) {
            is TextView -> apply(root, context, if (root is Button || root.typeface?.isBold == true) 2 else 0)
            is EditText -> apply(root, context, 0)
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) applyAll(root.getChildAt(i), context)
        }
    }
}
