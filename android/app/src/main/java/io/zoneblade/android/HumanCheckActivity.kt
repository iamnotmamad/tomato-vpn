package io.zoneblade.android

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.SslErrorHandler
import android.net.http.SslError
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONObject
import java.io.ByteArrayInputStream

class HumanCheckActivity : Activity() {
    companion object {
        const val EXTRA_TOKEN = "token"
        private const val TAG = "TomatoVPN"
        private const val CHECK_URL = "https://zoneblade.com/human-check?theme=dark"
        private const val SITE_KEY = "0x4AAAAAAFaX3dUK3SJwjAPF"
    }

    private lateinit var webView: WebView
    private lateinit var status: TextView
    private lateinit var retry: TextView
    private lateinit var nextRoute: TextView
    private lateinit var progress: ProgressBar
    private lateinit var progressWrap: FrameLayout
    private lateinit var errorCard: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private var finishedWithToken = false
    // Captcha route chain for unstable networks, evidence order. WARP/MASQUE
    // are not in the chain: both failed on Taha's network and the bootstrap
    // relay is not deployed, so claiming them would only waste his time.
    private val routeNames = listOf(
        "مستقیم",
        "مستقیم با کش تازه",
        "SNI حروف‌قاطی",
        "اسکریپت کپچا با کش تازه",
    )
    private var routeIndex = 0
    private val triedRoutes = mutableListOf<String>()
    /** Bumped on retry/error so a stale page state cannot overwrite the UI. */
    private var loadGeneration = 0
    private val deadline: Runnable = object : Runnable {
        override fun run() {
            if (finishedWithToken) return
            CaptchaRoutes.logResult(routeNames[routeIndex], "تایم‌اوت")
            failRoute(Loc.t("human_timeout"))
        }
    }
    private fun armDeadline() {
        handler.removeCallbacks(deadline)
        // Per route: long enough for an interactive challenge, short enough
        // that a wedged load walks to the next route instead of spinning.
        handler.postDelayed(deadline, 45_000L)
    }

    private fun routeUrl(): String = when (routeIndex) {
        1 -> CHECK_URL + "&fresh=" + System.currentTimeMillis()
        2 -> "https://ZoneBlade.Com/human-check?theme=dark"
        else -> CHECK_URL
    }

    private fun scriptUrl(): String = when (routeIndex) {
        2 -> "https://Challenges.Cloudflare.Com/turnstile/v0/api.js?render=explicit"
        3 -> "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit&fresh=" +
            System.currentTimeMillis()
        else -> "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit"
    }

    private fun startRoute(index: Int) {
        routeIndex = index.coerceIn(0, routeNames.lastIndex)
        val route = routeNames[routeIndex]
        if (!triedRoutes.contains(route)) triedRoutes.add(route)
        CaptchaRoutes.logAttempt(route)
        retry.visibility = View.GONE
        nextRoute.visibility = View.GONE
        errorCard.visibility = View.GONE
        progressWrap.visibility = View.VISIBLE
        progress.visibility = View.VISIBLE
        setStatus(Loc.t("human_route_trying", route), false)
        loadGeneration++
        handler.removeCallbacks(poll)
        armDeadline()
        if (routeIndex == 1) {
            webView.clearCache(true)
            CookieManager.getInstance().removeAllCookies(null)
        }
        webView.loadUrl(routeUrl())
    }

    /** Current route failed: walk to the next one, or show the final error. */
    private fun failRoute(message: String) {
        if (finishedWithToken) return
        loadGeneration++
        handler.removeCallbacks(poll)
        handler.removeCallbacks(deadline)
        if (routeIndex < routeNames.lastIndex) {
            startRoute(routeIndex + 1)
        } else {
            setStatus(
                message + "\n" + Loc.t("human_routes_tried", triedRoutes.joinToString("، ")),
                true,
            )
        }
    }

    private val poll: Runnable = object : Runnable {
        override fun run() {
            if (finishedWithToken) return
            val generation = loadGeneration
            webView.evaluateJavascript(
                // Fallbacks: Turnstile's hidden response input and
                // getResponse(), in case the callback state was missed.
                "(function(){try{var t=window.__zbHumanToken||'';" +
                    "if(!t){var i=document.querySelector('[name=\"cf-turnstile-response\"]');if(i&&i.value)t=i.value;}" +
                    "if(!t&&window.turnstile&&window.__zbTurnstileWidgetId!==null&&window.__zbTurnstileWidgetId!==undefined){try{t=window.turnstile.getResponse(window.__zbTurnstileWidgetId)||'';}catch(e){}}" +
                    "return JSON.stringify({s:t?'token':(window.__zbHumanState||''),t:t,e:window.__zbHumanError||'',c:window.__zbHumanCode||''});}catch(err){return '';}})()",
            ) { raw ->
                if (finishedWithToken || generation != loadGeneration) return@evaluateJavascript
                val text = decodeJsString(raw)
                if (text.isNotEmpty()) {
                    try {
                        val obj = JSONObject(text)
                        val state = obj.optString("s")
                        val token = obj.optString("t")
                        val error = obj.optString("e")
                        val code = obj.optString("c")
                        when (state) {
                            "checking" -> setStatus(Loc.t("human_checking"), false)
                            "interactive" -> setStatus(Loc.t("human_interactive"), false)
                            "token" -> if (token.isNotEmpty()) {
                                finishWithToken(token)
                                return@evaluateJavascript
                            }
                            "error" -> {
                                val message = when (error) {
                                    "turnstile" -> Loc.t("human_turnstile_failed") + errorSuffix(code)
                                    "script" -> Loc.t("human_turnstile_load_failed")
                                    "timeout" -> Loc.t("human_timeout")
                                    else -> error.ifEmpty { Loc.t("human_error_default") }
                                }
                                CaptchaRoutes.logResult(routeNames[routeIndex], "خطا: $error $code")
                                failRoute(message)
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            if (generation == loadGeneration) handler.postDelayed(this, 400L)
        }
    }

    private fun errorSuffix(code: String): String {
        if (code.isEmpty()) return ""
        return " (" + code + ")"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Loc.init(this)
        // Design v2 human-check screen.
        val bg = Color.parseColor("#0E0608")
        val card = Color.parseColor("#1D0E12")
        val panel = Color.parseColor("#2A151B")
        val inner = Color.parseColor("#150A0D")
        val border = Color.parseColor("#40242B")
        val text = Color.parseColor("#FFF4F2")
        val muted = Color.parseColor("#C99BA0")
        val faint = Color.parseColor("#96747A")
        val accent = Color.parseColor("#FF4B4B")
        val soft = Color.parseColor("#FF8C7D")
        val danger = Color.parseColor("#FF6B75")
        fun rounded(fill: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable {
            val drawable = GradientDrawable()
            drawable.shape = GradientDrawable.RECTANGLE
            drawable.setColor(fill)
            drawable.cornerRadius = dp(radiusDp).toFloat()
            if (stroke != null) drawable.setStroke(dp(1), stroke)
            return drawable
        }
        fun icon(name: String, sizeDp: Int, tint: Int): ImageView {
            val view = ImageView(this)
            val res = resources.getIdentifier("zb_ic_$name", "drawable", packageName)
            if (res != 0) view.setImageResource(res)
            view.setColorFilter(tint)
            view.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            return view
        }
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.layoutDirection = Loc.direction()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = Loc.direction()
        root.fitsSystemWindows = true
        root.setBackgroundColor(bg)
        root.setPadding(dp(16), dp(10), dp(16), dp(16))

        // Header: shield tile + title/subtitle, close circle at the end.
        val titleRow = LinearLayout(this)
        titleRow.orientation = LinearLayout.HORIZONTAL
        titleRow.gravity = Gravity.CENTER_VERTICAL
        titleRow.layoutDirection = Loc.direction()
        val tile = FrameLayout(this)
        tile.background = rounded(card, 13, border)
        tile.addView(
            icon("shield_check", 22, soft),
            FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER),
        )
        titleRow.addView(tile, LinearLayout.LayoutParams(dp(42), dp(42)))
        val titleCol = LinearLayout(this)
        titleCol.orientation = LinearLayout.VERTICAL
        val title = TextView(this)
        title.text = Loc.t("human_title_v2")
        title.setTextColor(text)
        title.setTextSize(23f)
        title.typeface = Fonts.black(this)
        title.includeFontPadding = false
        titleCol.addView(title)
        val subtitleRow = LinearLayout(this)
        subtitleRow.orientation = LinearLayout.HORIZONTAL
        subtitleRow.gravity = Gravity.CENTER_VERTICAL
        subtitleRow.addView(icon("user", 13, muted))
        val subtitle = TextView(this)
        subtitle.text = Loc.t("human_subtitle")
        subtitle.setTextColor(muted)
        subtitle.setTextSize(13f)
        subtitle.typeface = Fonts.regular(this)
        subtitle.includeFontPadding = false
        subtitleRow.addView(
            subtitle,
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) },
        )
        titleCol.addView(
            subtitleRow,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) },
        )
        titleRow.addView(
            titleCol,
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) },
        )
        val close = FrameLayout(this)
        close.background = rounded(card, 20, border)
        close.isClickable = true
        close.isFocusable = true
        close.setOnClickListener { finish() }
        close.addView(
            icon("close", 15, muted),
            FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER),
        )
        titleRow.addView(close, LinearLayout.LayoutParams(dp(40), dp(40)))
        root.addView(titleRow)

        // Loading ring with a shield in the middle.
        progressWrap = FrameLayout(this)
        progress = ProgressBar(this)
        progress.isIndeterminate = true
        progress.indeterminateTintList =
            android.content.res.ColorStateList.valueOf(accent)
        progressWrap.addView(progress, FrameLayout.LayoutParams(dp(68), dp(68), Gravity.CENTER))
        progressWrap.addView(
            icon("shield", 26, soft),
            FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER),
        )
        root.addView(
            progressWrap,
            LinearLayout.LayoutParams(dp(76), dp(76)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(44)
            },
        )

        status = TextView(this)
        status.text = Loc.t("human_loading_v2")
        status.setTextColor(muted)
        status.setTextSize(15f)
        status.typeface = Fonts.medium(this)
        status.gravity = Gravity.CENTER
        status.includeFontPadding = false
        root.addView(
            status,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) },
        )

        webView = WebView(this)
        webView.setBackgroundColor(bg)
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            javaScriptCanOpenWindowsAutomatically = false
            loadWithOverviewMode = true
            useWideViewPort = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // Keep the WebView's real, consistent user agent. Cloudflare
            // Turnstile rejects challenges when a WebView's UA is overridden.
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                Log.d(TAG, "human-check: ${message.message()} (${message.sourceId()}:${message.lineNumber()})")
                return true
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?,
            ): WebResourceResponse? {
                val uri = request?.url ?: return null
                if (request.method.equals("GET", ignoreCase = true) &&
                    uri.scheme == "https" &&
                    uri.host.equals("zoneblade.com", ignoreCase = true) &&
                    uri.path == "/human-check"
                ) {
                    val html = humanCheckHtml()
                    val headers = mapOf(
                        "Cache-Control" to "no-store",
                        "Content-Type" to "text/html; charset=utf-8",
                    )
                    return WebResourceResponse(
                        "text/html",
                        "utf-8",
                        200,
                        "OK",
                        headers,
                        ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)),
                    )
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (finishedWithToken) return
                progressWrap.visibility = View.GONE
                CaptchaRoutes.logResult(routeNames[routeIndex], "صفحه بارگذاری شد")
                setStatus(Loc.t("human_checking"), false)
                view?.evaluateJavascript(injectFallbackCode(), null)
                handler.removeCallbacks(poll)
                handler.postDelayed(poll, 500L)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val host = request?.url?.host ?: return true
                // Keep the challenge in this WebView; navigating away loses
                // the token. Only our origin + Turnstile may load.
                val allowed = host.equals("zoneblade.com", ignoreCase = true) ||
                    host.lowercase().endsWith(".zoneblade.com") ||
                    host.equals("challenges.cloudflare.com", ignoreCase = true)
                if (!allowed) Log.w(TAG, "human-check blocked navigation to $host")
                return !allowed
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?,
            ) {
                if (request?.isForMainFrame == true && !finishedWithToken) {
                    CaptchaRoutes.logResult(
                        routeNames[routeIndex],
                        "خطای HTTP " + (errorResponse?.statusCode ?: 0),
                    )
                    failRoute(
                        Loc.t("human_page_not_loaded", "HTTP " + (errorResponse?.statusCode ?: 0)),
                    )
                }
            }

            override fun onReceivedSslError(
                view: WebView?,
                handlerSsl: SslErrorHandler?,
                error: SslError?,
            ) {
                // Never proceed past a TLS error for a captcha origin.
                handlerSsl?.cancel()
                if (!finishedWithToken) {
                    CaptchaRoutes.logResult(routeNames[routeIndex], "خطای TLS")
                    failRoute(Loc.t("human_page_not_loaded", Loc.t("human_network_error")))
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (request?.isForMainFrame == true && !finishedWithToken) {
                    CaptchaRoutes.logResult(
                        routeNames[routeIndex],
                        "خطای شبکه: " + (error?.description ?: ""),
                    )
                    failRoute(
                        Loc.t("human_page_not_loaded", error?.description ?: Loc.t("human_network_error")),
                    )
                }
            }
        }
        val webCard = FrameLayout(this)
        webCard.background = rounded(card, 16, border)
        webCard.clipToOutline = true
        webCard.setPadding(dp(8), dp(8), dp(8), dp(8))
        webCard.addView(webView, FrameLayout.LayoutParams(-1, -1))
        root.addView(
            webCard,
            LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(24) },
        )

        // Error card + primary retry (shown by setStatus on failure).
        errorCard = LinearLayout(this)
        errorCard.orientation = LinearLayout.HORIZONTAL
        errorCard.gravity = Gravity.CENTER_VERTICAL
        errorCard.layoutDirection = Loc.direction()
        errorCard.setPadding(dp(16), dp(14), dp(16), dp(14))
        errorCard.background = rounded(inner, 18, border)
        errorCard.visibility = View.GONE
        val errorTile = FrameLayout(this)
        errorTile.background = rounded(panel, 12)
        errorTile.addView(
            icon("block", 20, danger),
            FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER),
        )
        errorCard.addView(errorTile, LinearLayout.LayoutParams(dp(42), dp(42)))
        val errorCol = LinearLayout(this)
        errorCol.orientation = LinearLayout.VERTICAL
        val errorTitle = TextView(this)
        errorTitle.text = Loc.t("human_error_title")
        errorTitle.setTextColor(text)
        errorTitle.setTextSize(15f)
        errorTitle.typeface = Fonts.bold(this)
        errorTitle.includeFontPadding = false
        errorCol.addView(errorTitle)
        val errorSub = TextView(this)
        errorSub.text = Loc.t("human_error_sub")
        errorSub.setTextColor(muted)
        errorSub.setTextSize(12.5f)
        errorSub.typeface = Fonts.regular(this)
        errorSub.includeFontPadding = false
        errorCol.addView(
            errorSub,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) },
        )
        errorCard.addView(
            errorCol,
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) },
        )
        root.addView(
            errorCard,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) },
        )

        retry = TextView(this)
        retry.text = Loc.t("human_retry_v2")
        retry.setTextColor(Color.WHITE)
        retry.setTextSize(16f)
        retry.typeface = Fonts.bold(this)
        retry.gravity = Gravity.CENTER
        retry.includeFontPadding = false
        retry.background = rounded(accent, 16)
        retry.isClickable = true
        retry.isFocusable = true
        retry.visibility = View.GONE
        retry.setOnClickListener {
            triedRoutes.clear()
            startRoute(0)
        }
        root.addView(
            retry,
            LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(16) },
        )

        nextRoute = TextView(this)
        nextRoute.text = Loc.t("human_next_route")
        nextRoute.setTextColor(text)
        nextRoute.setTextSize(15f)
        nextRoute.typeface = Fonts.bold(this)
        nextRoute.gravity = Gravity.CENTER
        nextRoute.includeFontPadding = false
        nextRoute.background = rounded(panel, 16, border)
        nextRoute.isClickable = true
        nextRoute.isFocusable = true
        nextRoute.visibility = View.GONE
        nextRoute.setOnClickListener {
            if (routeIndex < routeNames.lastIndex) startRoute(routeIndex + 1)
            else {
                triedRoutes.clear()
                startRoute(0)
            }
        }
        root.addView(
            nextRoute,
            LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(10) },
        )

        val noteRow = LinearLayout(this)
        noteRow.orientation = LinearLayout.HORIZONTAL
        noteRow.gravity = Gravity.CENTER
        noteRow.addView(icon("shield_check", 14, faint))
        val note = TextView(this)
        note.text = Loc.t("human_note")
        note.setTextColor(faint)
        note.setTextSize(12f)
        note.typeface = Fonts.regular(this)
        note.includeFontPadding = false
        noteRow.addView(
            note,
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) },
        )
        root.addView(
            noteRow,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) },
        )
        setContentView(root)
        // Real WebView UA kept (Turnstile rejects spoofed/inconsistent UAs);
        // logged so a 600xxx error can be correlated with the WebView build.
        Log.i(TAG, "human-check loading ua=" + webView.settings.userAgentString)
        startRoute(0)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun setStatus(message: String, showRetry: Boolean) {
        if (finishedWithToken) return
        status.text = message
        retry.visibility = if (showRetry) View.VISIBLE else View.GONE
        if (::nextRoute.isInitialized) {
            nextRoute.visibility = if (showRetry) View.VISIBLE else View.GONE
        }
        if (::errorCard.isInitialized) {
            errorCard.visibility = if (showRetry) View.VISIBLE else View.GONE
        }
        if (showRetry && ::progressWrap.isInitialized) progressWrap.visibility = View.GONE
    }

    private fun finishWithToken(token: String) {
        val clean = token.trim()
        if (finishedWithToken || clean.isEmpty()) return
        finishedWithToken = true
        Log.i(TAG, "human-check token received len=${clean.length}")
        CaptchaRoutes.logResult(routeNames[routeIndex], "موفق، توکن گرفته شد")
        handler.removeCallbacks(poll)
        handler.removeCallbacks(deadline)
        setResult(RESULT_OK, Intent().putExtra(EXTRA_TOKEN, clean))
        finish()
    }

    private fun decodeJsString(raw: String?): String {
        if (raw == null || raw.isEmpty() || raw == "null") return ""
        return try {
            JSONObject("{\"v\":" + raw + "}").optString("v")
        } catch (t: Throwable) {
            ""
        }
    }

    /**
     * Served for https://zoneblade.com/human-check inside the WebView. Keeping
     * the page on the zoneblade.com origin satisfies the Turnstile sitekey's
     * hostname check, while avoiding the extension-only page's CSP, React
     * bundle, and injection timing races. All other requests (Turnstile's
     * script and challenge frames) go to the network as usual.
     */
    private fun humanCheckHtml(): String = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <style>
          html, body { margin: 0; padding: 0; width: 100%; height: 100%; background: #0E0608; overflow: hidden; }
          body { display: flex; align-items: center; justify-content: center; }
          #zb-turnstile { min-height: 65px; max-width: 100%; display: flex; align-items: center; justify-content: center; }
        </style>
        </head>
        <body>
        <div id="zb-turnstile"></div>
        <script>
        (function() {
          window.__zbInjected = true;
          window.__zbHumanState = "checking";
          window.__zbHumanToken = "";
          window.__zbHumanError = "";
          window.__zbHumanCode = "";
          window.__zbTurnstileWidgetId = null;
          var retries = 0;
          var renderWaits = 0;

          function setError(kind, code) {
            window.__zbHumanState = "error";
            window.__zbHumanError = kind;
            window.__zbHumanCode = code ? String(code) : "";
          }

          function isRetryable(code) {
            var s = String(code || "");
            return s === "110600" || s === "110620" || s === "200500" ||
              s.indexOf("300") === 0 || s.indexOf("600") === 0;
          }

          function render() {
            if (!window.turnstile || typeof window.turnstile.render !== "function") {
              renderWaits += 1;
              if (renderWaits > 150) { setError("script", ""); return; }
              setTimeout(render, 120);
              return;
            }
            try {
              if (window.__zbTurnstileWidgetId !== null) {
                try { window.turnstile.remove(window.__zbTurnstileWidgetId); } catch (e) {}
                window.__zbTurnstileWidgetId = null;
              }
              var box = document.getElementById("zb-turnstile");
              box.innerHTML = "";
              window.__zbHumanState = "checking";
              window.__zbHumanToken = "";
              window.__zbHumanError = "";
              window.__zbHumanCode = "";
              window.__zbTurnstileWidgetId = window.turnstile.render(box, {
                sitekey: "$SITE_KEY",
                action: "register",
                appearance: "interaction-only",
                theme: "dark",
                retry: "never",
                callback: function(token) {
                  if (token) {
                    window.__zbHumanState = "token";
                    window.__zbHumanToken = token;
                    window.__zbHumanError = "";
                    window.__zbHumanCode = "";
                  }
                },
                "error-callback": function(code) {
                  if (isRetryable(code) && retries < 3) {
                    retries += 1;
                    window.__zbHumanState = "checking";
                    window.__zbHumanError = "";
                    window.__zbHumanCode = "";
                    setTimeout(function() {
                      try {
                        if (window.__zbTurnstileWidgetId !== null) {
                          window.turnstile.reset(window.__zbTurnstileWidgetId);
                        } else {
                          render();
                        }
                      } catch (e) {
                        render();
                      }
                    }, 800 * retries);
                    return true;
                  }
                  setError("turnstile", code);
                  return true;
                },
                "expired-callback": function() {
                  window.__zbHumanState = "checking";
                  window.__zbHumanToken = "";
                  try { if (window.__zbTurnstileWidgetId !== null) window.turnstile.reset(window.__zbTurnstileWidgetId); } catch (e) {}
                },
                "timeout-callback": function() {
                  window.__zbHumanState = "checking";
                },
                "before-interactive-callback": function() {
                  window.__zbHumanState = "interactive";
                },
                "after-interactive-callback": function() {
                  window.__zbHumanState = "checking";
                }
              });
            } catch (e) {
              setError("turnstile", e && e.message ? e.message : e);
            }
          }

          var script = document.createElement("script");
          script.src = "${scriptUrl()}";
          script.async = true;
          script.onload = function() { render(); };
          script.onerror = function() { setError("script", ""); };
          document.head.appendChild(script);
          setTimeout(function() {
            if (!window.turnstile && window.__zbHumanState !== "error") {
              setError("timeout", "");
            }
          }, 20000);
        })();
        </script>
        </body>
        </html>
    """.trimIndent()

    /**
     * Fallback for the hosted page in case a WebView does not route its main
     * frame through shouldInterceptRequest. The local page marks itself with
     * __zbInjected, in which case this returns immediately.
     */
    private fun injectFallbackCode(): String = """
        (function() {
            if (window.__zbInjected) return;
            window.__zbInjected = true;
            window.__zbHumanState = "checking";
            window.__zbHumanToken = "";
            window.__zbHumanError = "";
            window.__zbHumanCode = "";
            try {
                var main = document.querySelector("main");
                if (main) main.style.display = "none";
            } catch (e) {}
            var overlay = document.createElement("div");
            overlay.id = "__zbOverlay";
            overlay.style.cssText = "position:fixed;top:0;left:0;right:0;bottom:0;display:flex;align-items:center;justify-content:center;background:#0E0608;z-index:2147483647;";
            var box = document.createElement("div");
            box.id = "__zbTurnstile";
            overlay.appendChild(box);
            document.body.appendChild(overlay);
            var widgetId = null;
            window.__zbTurnstileWidgetId = null;
            var retries = 0;
            var renderWaits = 0;
          var renderWaits = 0;
            function setError(kind, code) {
                window.__zbHumanState = "error";
                window.__zbHumanError = kind;
                window.__zbHumanCode = code ? String(code) : "";
            }
            function isRetryable(code) {
                var s = String(code || "");
                return s === "110600" || s === "110620" || s === "200500" ||
                    s.indexOf("300") === 0 || s.indexOf("600") === 0;
            }
            function render() {
                if (!window.turnstile || typeof window.turnstile.render !== "function") {
                    renderWaits += 1;
                    if (renderWaits > 150) { setError("script", ""); return; }
                    setTimeout(render, 120);
                    return;
                }
                try {
                    widgetId = window.turnstile.render(box, {
                        sitekey: "$SITE_KEY",
                        action: "register",
                        appearance: "interaction-only",
                        theme: "dark",
                        retry: "never",
                        callback: function(token) {
                            if (token) {
                                window.__zbHumanState = "token";
                                window.__zbHumanToken = token;
                                window.__zbHumanError = "";
                                window.__zbHumanCode = "";
                            }
                        },
                        "error-callback": function(code) {
                            if (isRetryable(code) && retries < 3) {
                                retries += 1;
                                window.__zbHumanState = "checking";
                                setTimeout(function() {
                                    try { if (widgetId !== null) window.turnstile.reset(widgetId); else render(); }
                                    catch (e) { render(); }
                                }, 800 * retries);
                                return true;
                            }
                            setError("turnstile", code);
                            return true;
                        },
                        "expired-callback": function() {
                            window.__zbHumanState = "checking";
                            window.__zbHumanToken = "";
                            try { if (widgetId !== null) window.turnstile.reset(widgetId); } catch (e) {}
                        },
                        "timeout-callback": function() {
                            window.__zbHumanState = "checking";
                        },
                        "before-interactive-callback": function() {
                            window.__zbHumanState = "interactive";
                        },
                        "after-interactive-callback": function() {
                            window.__zbHumanState = "checking";
                        }
                    });
                } catch (e) {
                    setError("turnstile", e && e.message ? e.message : e);
                }
            }
            var s = document.createElement("script");
            s.src = "${scriptUrl()}";
            s.async = true;
            s.onload = function() { render(); };
            s.onerror = function() {
                setError("script", "");
            };
            var nonceEl = document.querySelector("script[nonce]");
            if (nonceEl && nonceEl.nonce) s.nonce = nonceEl.nonce;
            document.head.appendChild(s);
            setTimeout(function() {
                if (!window.turnstile && window.__zbHumanState !== "error") {
                    setError("timeout", "");
                }
            }, 20000);
        })();
    """.trimIndent()

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try {
            if (::webView.isInitialized) {
                webView.loadUrl("about:blank")
                webView.destroy()
            }
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }
}
