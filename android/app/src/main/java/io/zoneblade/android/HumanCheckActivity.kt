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
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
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
    private val handler = Handler(Looper.getMainLooper())
    private var finishedWithToken = false

    private val poll = object : Runnable {
        override fun run() {
            if (finishedWithToken) return
            webView.evaluateJavascript(
                "(function(){try{return JSON.stringify({s:window.__zbHumanState||'',t:window.__zbHumanToken||'',e:window.__zbHumanError||'',c:window.__zbHumanCode||''});}catch(err){return '';}})()",
            ) { raw ->
                if (finishedWithToken) return@evaluateJavascript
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
                                setStatus(message, true)
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            handler.postDelayed(this, 400L)
        }
    }

    private fun errorSuffix(code: String): String {
        if (code.isEmpty()) return ""
        return " (" + code + ")"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Loc.init(this)
        val bg = Color.parseColor("#0E0708")
        val text = Color.parseColor("#FFF4F2")
        val muted = Color.parseColor("#C7A4A6")
        val accent = Color.parseColor("#FF6B5E")
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.layoutDirection = Loc.direction()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = Loc.direction()
        root.fitsSystemWindows = true
        root.setBackgroundColor(bg)

        val title = TextView(this)
        title.text = Loc.t("human_title")
        title.setTextColor(text)
        title.setTextSize(18f)
        title.typeface = Fonts.bold(this)
        title.setPadding(dp(18), dp(16), dp(18), dp(4))
        root.addView(title)

        status = TextView(this)
        status.text = Loc.t("human_loading")
        status.setTextColor(muted)
        status.setTextSize(13f)
        status.typeface = Fonts.regular(this)
        status.setPadding(dp(18), 0, dp(18), dp(10))
        root.addView(status)

        retry = TextView(this)
        retry.text = Loc.t("human_retry")
        retry.setTextColor(accent)
        retry.setTextSize(14f)
        retry.typeface = Fonts.bold(this)
        retry.setPadding(dp(18), 0, dp(18), dp(10))
        retry.visibility = View.GONE
        retry.setOnClickListener {
            retry.visibility = View.GONE
            setStatus(Loc.t("human_loading"), false)
            webView.loadUrl(CHECK_URL)
        }
        root.addView(retry)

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
                    uri.host == "zoneblade.com" &&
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
                setStatus(Loc.t("human_checking"), false)
                view?.evaluateJavascript(injectFallbackCode(), null)
                handler.removeCallbacks(poll)
                handler.postDelayed(poll, 500L)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (request?.isForMainFrame == true && !finishedWithToken) {
                    setStatus(
                        Loc.t("human_page_not_loaded", error?.description ?: Loc.t("human_network_error")),
                        true,
                    )
                }
            }
        }
        root.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        webView.loadUrl(CHECK_URL)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun setStatus(message: String, showRetry: Boolean) {
        if (finishedWithToken) return
        status.text = message
        retry.visibility = if (showRetry) View.VISIBLE else View.GONE
    }

    private fun finishWithToken(token: String) {
        if (finishedWithToken) return
        finishedWithToken = true
        handler.removeCallbacks(poll)
        setResult(RESULT_OK, Intent().putExtra(EXTRA_TOKEN, token))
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
          html, body { margin: 0; padding: 0; width: 100%; height: 100%; background: #0e0708; overflow: hidden; }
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
          script.src = "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit";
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
            overlay.style.cssText = "position:fixed;top:0;left:0;right:0;bottom:0;display:flex;align-items:center;justify-content:center;background:#0e0708;z-index:2147483647;";
            var box = document.createElement("div");
            box.id = "__zbTurnstile";
            overlay.appendChild(box);
            document.body.appendChild(overlay);
            var widgetId = null;
            var retries = 0;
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
            s.src = "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit";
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
            webView.loadUrl("about:blank")
            webView.destroy()
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }
}
