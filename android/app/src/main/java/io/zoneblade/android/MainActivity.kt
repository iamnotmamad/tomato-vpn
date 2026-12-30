package io.zoneblade.android

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class MainActivity : Activity() {
    companion object {
        private const val REQ_VPN = 1001
        private const val REQ_HUMAN = 1002

        private const val PAGE_HOME = 0
        private const val PAGE_SERVERS = 1
        private const val PAGE_SETTINGS = 2
        private const val PAGE_SUB = 3

        // Fixed dark Tomato palette: dark neutral surfaces, tomato-red accent only.
        private val BG = Color.parseColor("#151519")
        private val CARD = Color.parseColor("#1C1D21")
        private val CARD_ALT = Color.parseColor("#23252A")
        private val PING_BG = Color.parseColor("#282A30")
        private val BORDER = Color.parseColor("#32343A")
        private val TEXT = Color.parseColor("#EDEBED")
        private val MUTED = Color.parseColor("#9A9DA5")
        private val ACCENT = Color.parseColor("#E02F1F")
        private val ACCENT_DEEP = Color.parseColor("#C82216")
        private val ACCENT_TINT = Color.parseColor("#2E1A19")
        private val RIPPLE = Color.argb(38, 224, 47, 31)
    }

    private lateinit var store: SessionStore
    private val work = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private var session: Session? = null
    private var deviceStatus: JSONObject? = null
    private var linkInfo: Triple<String, String, String>? = null
    private var localError: String = ""
    private var busyText: String = ""
    private var registering = false
    private var refreshingAccount = false
    private var lastRunning = false
    private var country = "GB"
    private var connectAttemptAt = 0L
    private var connectionTimedOut = false
    private var autoConnectTried = false

    private lateinit var shell: FrameLayout
    private lateinit var homeView: LinearLayout
    private lateinit var serversFrame: FrameLayout
    private lateinit var settingsFrame: FrameLayout
    private lateinit var navBar: LinearLayout
    private lateinit var homeTab: LinearLayout
    private lateinit var settingsTab: LinearLayout
    private lateinit var homeTabIcon: ImageView
    private lateinit var settingsTabIcon: ImageView
    private lateinit var homeTabLabel: TextView
    private lateinit var settingsTabLabel: TextView

    private lateinit var connectButton: PowerButton
    private lateinit var statusText: TextView
    private lateinit var subtitleText: TextView
    private lateinit var subtitleIcon: ImageView
    private lateinit var modeDescText: TextView
    private lateinit var locationValueText: TextView
    private val modeViews = ArrayList<LinearLayout>()
    private val modeLabels = ArrayList<TextView>()
    private val modeIcons = ArrayList<ImageView>()

    private var page = PAGE_HOME
    private var previousTab = 0
    private var settingsBuilt = false
    private var settingsSearchQuery = ""
    private var collectingSettingsRows = false
    private val settingsRows = ArrayList<View>()

    // Ping test state for the Servers page.
    private val pingResults = ConcurrentHashMap<String, Int>()
    private val serverPingPills = LinkedHashMap<String, TextView>()
    private val serverRowViews = LinkedHashMap<String, LinearLayout>()
    private val serverRadios = LinkedHashMap<String, View>()
    private var serverAutoRadio: View? = null
    private var serverFastRadio: View? = null
    private var serverRecommendedPill: TextView? = null
    private var serverFastestPill: TextView? = null
    private var serverTestingRow: View? = null
    private var serverProgress: ProgressBar? = null
    @Volatile private var pingStop = false
    private var pingTotal = 0
    @Volatile private var pingDone = 0
    private var pendingAutoSelect: String? = null

    private val cachedApps = ArrayList<AppEntry>()
    private var appsLoaded = false
    private val appIconCache = LruCache<String, Drawable>(128)
    private val appIconLoading = HashSet<String>()
    private val flagCache = LruCache<String, Bitmap>(32)

    // In-memory log entries shown by the Logs subpage.
    private val logEntries = ArrayList<String>()
    private val logLock = Any()
    private var logsSearchQuery = ""

    private data class AppEntry(
        val packageName: String,
        val label: String,
        val icon: Drawable?,
    )

    private val vpnListener: () -> Unit = {
        val running = VpnState.running
        if (running && !lastRunning) refreshAccount(false)
        lastRunning = running
        render()
    }

    private fun t(key: String, vararg args: Any): String = Loc.t(key, *args)

    private fun addLog(message: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        synchronized(logLock) { logEntries.add(0, "$stamp  $message") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SessionStore(this)
        Loc.init(this)
        session = store.session
        country = store.country
        ensureCountryAllowed()
        if (!VpnState.running && !VpnState.connecting) VpnState.country = country
        lastRunning = VpnState.running

        window.decorView.layoutDirection = Loc.direction()
        window.setBackgroundDrawable(ColorDrawable(BG))
        window.statusBarColor = BG
        window.navigationBarColor = BG

        shell = FrameLayout(this)
        shell.layoutDirection = Loc.direction()
        shell.setBackgroundColor(BG)
        shell.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            val gesture = insets.getInsets(WindowInsets.Type.systemGestures())
            view.setPadding(
                bars.left,
                bars.top,
                bars.right,
                maxOf(bars.bottom, gesture.bottom),
            )
            insets
        }
        setContentView(shell)

        val pages = FrameLayout(this)
        pages.layoutDirection = Loc.direction()
        shell.addView(pages, FrameLayout.LayoutParams(-1, -1))

        homeView = buildHome()
        pages.addView(homeView, FrameLayout.LayoutParams(-1, -1))

        serversFrame = FrameLayout(this)
        serversFrame.layoutDirection = Loc.direction()
        serversFrame.visibility = View.GONE
        pages.addView(serversFrame, FrameLayout.LayoutParams(-1, -1))

        settingsFrame = FrameLayout(this)
        settingsFrame.layoutDirection = Loc.direction()
        settingsFrame.visibility = View.GONE
        pages.addView(settingsFrame, FrameLayout.LayoutParams(-1, -1))

        navBar = buildNavBar()
        shell.addView(navBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        selectTab(0)
        VpnState.addListener(vpnListener)
        render()
        maybeAutoConnect(savedInstanceState == null)
    }

    override fun onResume() {
        super.onResume()
        store = SessionStore(this)
        session = store.session
        country = if (VpnState.running || VpnState.connecting) VpnState.country else store.country
        ensureCountryAllowed()
        render()
        refreshAccount(false)
    }

    override fun onDestroy() {
        VpnState.removeListener(vpnListener)
        pingStop = true
        main.removeCallbacksAndMessages(null)
        work.shutdownNow()
        super.onDestroy()
    }

    override fun onBackPressed() {
        when (page) {
            PAGE_SERVERS, PAGE_SUB -> selectTab(previousTab)
            PAGE_SETTINGS -> selectTab(0)
            else -> super.onBackPressed()
        }
    }

    // ---------------------------------------------------------------------
    // View helpers (flat, rounded, thin border, no gradients or heavy shadows)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun rounded(fill: Int, radiusDp: Int, strokeColor: Int? = null, strokeDp: Int = 1): GradientDrawable {
        val drawable = GradientDrawable()
        drawable.shape = GradientDrawable.RECTANGLE
        drawable.setColor(fill)
        drawable.cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != null) drawable.setStroke(dp(strokeDp), strokeColor)
        return drawable
    }

    private fun oval(fill: Int, strokeColor: Int? = null, strokeDp: Int = 1): GradientDrawable {
        val drawable = GradientDrawable()
        drawable.shape = GradientDrawable.OVAL
        drawable.setColor(fill)
        if (strokeColor != null) drawable.setStroke(dp(strokeDp), strokeColor)
        return drawable
    }

    private fun pressable(background: Drawable, rippleColor: Int = RIPPLE): Drawable =
        RippleDrawable(ColorStateList.valueOf(rippleColor), background, null)

    private fun textView(
        text: String,
        sizeSp: Float,
        color: Int,
        weight: Int = 0,
    ): TextView {
        val view = TextView(this)
        view.text = text
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        view.setTextColor(color)
        view.typeface = when (weight) {
            1 -> Fonts.medium(this)
            2 -> Fonts.bold(this)
            3 -> Fonts.black(this)
            else -> Fonts.regular(this)
        }
        view.includeFontPadding = false
        return view
    }

    private fun icon(name: String, sizeDp: Int, tint: Int): ImageView {
        val view = ImageView(this)
        val res = resources.getIdentifier("zb_ic_$name", "drawable", packageName)
        if (res != 0) view.setImageResource(res)
        view.setColorFilter(tint)
        view.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        view.scaleType = ImageView.ScaleType.FIT_CENTER
        return view
    }

    private fun makeInput(hint: String, multiline: Boolean = false): EditText {
        val field = EditText(this)
        field.hint = hint
        field.setTextColor(TEXT)
        field.setHintTextColor(MUTED)
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        field.typeface = Fonts.regular(this)
        field.background = rounded(CARD_ALT, 12, BORDER)
        field.setPadding(dp(12), dp(10), dp(12), dp(10))
        field.inputType = if (multiline) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        } else {
            InputType.TYPE_CLASS_TEXT
        }
        if (multiline) {
            field.gravity = Gravity.TOP or Gravity.START
            field.minLines = 3
        }
        return field
    }

    private fun styleDialog(dialog: AlertDialog) {
        val decor = dialog.window?.decorView ?: return
        decor.layoutDirection = Loc.direction()
        val alertTitleId = resources.getIdentifier("alertTitle", "id", "android")
        fun apply(view: View) {
            when (view) {
                is Button -> {
                    view.typeface = Fonts.bold(this)
                    view.setTextColor(TEXT)
                }
                is TextView -> when (view.id) {
                    alertTitleId,
                    android.R.id.title,
                    android.R.id.button1,
                    android.R.id.button2,
                    android.R.id.button3,
                    -> view.typeface = Fonts.bold(this)
                    android.R.id.message -> view.typeface = Fonts.regular(this)
                }
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) apply(view.getChildAt(i))
        }
        apply(decor)
    }

    private fun card(): LinearLayout {
        val view = LinearLayout(this)
        view.orientation = LinearLayout.VERTICAL
        view.layoutDirection = Loc.direction()
        view.background = rounded(CARD, 16, BORDER)
        return view
    }

    private fun cardParams(top: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { if (top != 0) topMargin = dp(top) }

    private fun loadFlag(code: String): Bitmap? {
        val key = code.lowercase(Locale.ROOT)
        flagCache.get(key)?.let { return it }
        val bitmap = try {
            assets.open("flags/$key.png").use { BitmapFactory.decodeStream(it) }
        } catch (_: Throwable) {
            null
        }
        if (bitmap != null) flagCache.put(key, bitmap)
        return bitmap
    }

    private fun flagView(code: String, widthDp: Int): ImageView {
        val view = ImageView(this)
        view.scaleType = ImageView.ScaleType.FIT_CENTER
        loadFlag(code)?.let { view.setImageBitmap(it) }
        return view
    }

    private fun radioDot(selected: Boolean): View {
        val wrap = FrameLayout(this)
        wrap.background = oval(Color.TRANSPARENT, if (selected) ACCENT else BORDER, 2)
        val dot = View(this)
        dot.background = oval(if (selected) ACCENT else Color.TRANSPARENT)
        wrap.addView(dot, FrameLayout.LayoutParams(dp(10), dp(10), Gravity.CENTER))
        return wrap
    }

    private fun setRadio(view: View?, selected: Boolean) {
        if (view !is FrameLayout || view.childCount == 0) return
        view.background = oval(Color.TRANSPARENT, if (selected) ACCENT else BORDER, 2)
        view.getChildAt(0).background = oval(if (selected) ACCENT else Color.TRANSPARENT)
    }

    private fun pingPill(text: String = "—"): TextView {
        val view = textView(text, 11f, MUTED, 1)
        view.layoutDirection = View.LAYOUT_DIRECTION_LTR
        view.textDirection = View.TEXT_DIRECTION_LTR
        view.gravity = Gravity.CENTER
        view.setPadding(dp(6), dp(3), dp(6), dp(3))
        view.background = rounded(PING_BG, 9)
        view.layoutParams = LinearLayout.LayoutParams(dp(56), dp(24))
        return view
    }

    private fun setPingPill(view: TextView?, ms: Int?) {
        if (view == null) return
        view.text = if (ms == null) "—" else t("ping_ms", ms)
        view.setTextColor(if (ms == null) MUTED else TEXT)
    }

    // ---------------------------------------------------------------------
    // Home (single, non-scrolling screen)

    private fun buildHome(): LinearLayout {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = Loc.direction()
        root.setBackgroundColor(BG)
        root.setPadding(dp(16), dp(8), dp(16), dp(74))

        // Narrow header: Tomato logo + "Tomato VPN" only.
        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        val brandIcon = ImageView(this)
        brandIcon.setImageResource(R.drawable.ic_brand)
        brandIcon.setColorFilter(ACCENT)
        header.addView(brandIcon, LinearLayout.LayoutParams(dp(26), dp(26)))
        val brandTitle = textView("Tomato VPN", 17f, TEXT, 2)
        header.addView(
            brandTitle,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(8) },
        )
        root.addView(header, LinearLayout.LayoutParams(-1, dp(36)))

        // Large circular power button over the dotted world map.
        val hero = FrameLayout(this)
        hero.addView(
            WorldMapView(this),
            FrameLayout.LayoutParams(-1, -1),
        )
        val heroContent = LinearLayout(this)
        heroContent.orientation = LinearLayout.VERTICAL
        heroContent.gravity = Gravity.CENTER_HORIZONTAL
        connectButton = PowerButton(this)
        connectButton.setOnClickListener { onConnectClicked() }
        heroContent.addView(
            connectButton,
            LinearLayout.LayoutParams(dp(116), dp(116)).apply { topMargin = dp(6) },
        )

        statusText = textView(t("status_off"), 22f, TEXT, 2)
        heroContent.addView(
            statusText,
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14) },
        )
        val subtitleRow = LinearLayout(this)
        subtitleRow.orientation = LinearLayout.HORIZONTAL
        subtitleRow.gravity = Gravity.CENTER_VERTICAL
        subtitleIcon = icon("info", 14, MUTED)
        subtitleIcon.visibility = View.GONE
        subtitleRow.addView(subtitleIcon)
        subtitleText = textView(t("hero_tap_connect"), 12.5f, MUTED)
        subtitleRow.addView(
            subtitleText,
            LinearLayout.LayoutParams(-2, -2).apply {
                if (subtitleIcon.visibility == View.VISIBLE) marginStart = dp(6)
            },
        )
        heroContent.addView(
            subtitleRow,
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(5) },
        )
        hero.addView(
            heroContent,
            FrameLayout.LayoutParams(-1, -2, Gravity.CENTER),
        )
        root.addView(
            hero,
            LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(4) },
        )

        // 3-segment mode control, each option with an icon.
        val segment = LinearLayout(this)
        segment.orientation = LinearLayout.HORIZONTAL
        segment.layoutDirection = Loc.direction()
        segment.setPadding(dp(4), dp(4), dp(4), dp(4))
        segment.background = rounded(CARD, 16, BORDER)
        val modes = listOf(
            Triple("globe", t("mode_all_apps"), 0),
            Triple("split", t("mode_selected_apps"), 1),
            Triple("sliders", t("mode_proxy"), 2),
        )
        for ((iconName, label, index) in modes) {
            val cell = LinearLayout(this)
            cell.orientation = LinearLayout.HORIZONTAL
            cell.gravity = Gravity.CENTER
            cell.isClickable = true
            cell.background = pressable(rounded(Color.TRANSPARENT, 13))
            val iv = icon(iconName, 15, MUTED)
            cell.addView(iv)
            val tv = textView(label, 10.5f, MUTED, 1)
            tv.isSingleLine = true
            tv.ellipsize = TextUtils.TruncateAt.END
            cell.addView(
                tv,
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5) },
            )
            cell.setOnClickListener { onModeSelected(index) }
            modeViews.add(cell)
            modeLabels.add(tv)
            modeIcons.add(iv)
            segment.addView(cell, LinearLayout.LayoutParams(0, dp(42), 1f))
        }
        root.addView(segment, cardParams(10))

        // One dynamic description line.
        val descRow = LinearLayout(this)
        descRow.orientation = LinearLayout.HORIZONTAL
        descRow.gravity = Gravity.CENTER_VERTICAL
        descRow.addView(icon("info", 14, MUTED))
        modeDescText = textView("", 11.5f, MUTED)
        modeDescText.isSingleLine = true
        modeDescText.ellipsize = TextUtils.TruncateAt.END
        descRow.addView(
            modeDescText,
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(7) },
        )
        root.addView(descRow, cardParams(9))

        // Location card.
        val locationCard = homeCard("pin", t("location_label"), t("location_suggested")) {
            openServers()
        }
        locationValueText = locationCard.getChildAt(2) as TextView
        root.addView(locationCard, cardParams(10))

        // Volume card.
        val volumeCard = homeCard("infinity", t("volume_label"), t("traffic_unlimited")) {
            openSettingsSubpage("data")
        }
        root.addView(volumeCard, cardParams(8))

        return root
    }

    private fun homeCard(
        iconName: String,
        label: String,
        value: String,
        onClick: () -> Unit,
    ): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.layoutDirection = Loc.direction()
        row.setPadding(dp(14), dp(12), dp(14), dp(12))
        row.background = pressable(rounded(CARD, 16, BORDER))
        row.isClickable = true
        row.setOnClickListener { onClick() }
        row.addView(icon(iconName, 20, ACCENT))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.addView(textView(label, 11f, MUTED))
        val valueText = textView(value, 15f, TEXT, 2)
        valueText.isSingleLine = true
        valueText.ellipsize = TextUtils.TruncateAt.END
        col.addView(
            valueText,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) },
        )
        row.addView(
            col,
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) },
        )
        row.addView(icon("chevron", 18, MUTED))
        return row
    }

    private fun buildNavBar(): LinearLayout {
        val frame = LinearLayout(this)
        frame.orientation = LinearLayout.VERTICAL
        frame.layoutDirection = Loc.direction()
        frame.setBackgroundColor(BG)
        val topBorder = View(this)
        topBorder.setBackgroundColor(BORDER)
        frame.addView(topBorder, LinearLayout.LayoutParams(-1, dp(1)))
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.layoutDirection = Loc.direction()
        bar.setPadding(dp(8), dp(6), dp(8), dp(6))

        fun tab(iconName: String, label: String): Triple<LinearLayout, ImageView, TextView> {
            val item = LinearLayout(this)
            item.orientation = LinearLayout.VERTICAL
            item.gravity = Gravity.CENTER
            val iv = icon(iconName, 20, MUTED)
            val tv = textView(label, 11.5f, MUTED, 1)
            item.addView(iv)
            item.addView(tv, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3) })
            return Triple(item, iv, tv)
        }
        val home = tab("home", t("tab_home"))
        val settings = tab("settings", t("tab_settings"))
        homeTab = home.first; homeTabIcon = home.second; homeTabLabel = home.third
        settingsTab = settings.first; settingsTabIcon = settings.second; settingsTabLabel = settings.third
        homeTab.setOnClickListener { selectTab(0) }
        settingsTab.setOnClickListener { selectTab(1) }
        bar.addView(homeTab, LinearLayout.LayoutParams(0, dp(48), 1f))
        bar.addView(settingsTab, LinearLayout.LayoutParams(0, dp(48), 1f))
        frame.addView(bar, LinearLayout.LayoutParams(-1, -2))
        return frame
    }

    private fun selectTab(index: Int) {
        previousTab = index
        page = if (index == 0) PAGE_HOME else PAGE_SETTINGS
        homeView.visibility = if (index == 0) View.VISIBLE else View.GONE
        settingsFrame.visibility = if (index == 1) View.VISIBLE else View.GONE
        serversFrame.visibility = View.GONE
        navBar.visibility = View.VISIBLE
        val homeActive = index == 0
        val activeTint = if (homeActive) ACCENT else MUTED
        val inactiveTint = MUTED
        homeTabIcon.setColorFilter(if (homeActive) activeTint else inactiveTint)
        homeTabLabel.setTextColor(if (homeActive) TEXT else MUTED)
        settingsTabIcon.setColorFilter(if (!homeActive) ACCENT else MUTED)
        settingsTabLabel.setTextColor(if (!homeActive) TEXT else MUTED)
        if (index == 1 && !settingsBuilt) {
            settingsBuilt = true
            settingsFrame.addView(buildSettingsPage(), FrameLayout.LayoutParams(-1, -1))
        }
        if (index == 1) applySettingsFilter()
    }

    private fun showPage(view: View, newPage: Int) {
        page = newPage
        homeView.visibility = View.GONE
        settingsFrame.visibility = View.GONE
        serversFrame.visibility = View.GONE
        navBar.visibility = View.GONE
        val target = when (newPage) {
            PAGE_SERVERS -> serversFrame
            PAGE_SUB -> settingsFrame
            else -> homeView
        }
        target.removeAllViews()
        target.addView(view, FrameLayout.LayoutParams(-1, -1))
        target.visibility = View.VISIBLE
    }

    private fun pageHeader(title: String, onBack: () -> Unit): LinearLayout {
        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.layoutDirection = Loc.direction()
        val back = FrameLayout(this)
        back.background = pressable(rounded(CARD, 12, BORDER))
        back.isClickable = true
        back.setOnClickListener { onBack() }
        back.addView(icon("back", 18, TEXT), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        header.addView(back, LinearLayout.LayoutParams(dp(36), dp(36)))
        header.addView(
            textView(title, 19f, TEXT, 2),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) },
        )
        return header
    }

    // ---------------------------------------------------------------------
    // Servers page (whole page including header scrolls)

    private fun visibleCountries(): List<Country> {
        val premium = session?.isPremium() == true
        return if (premium || store.showPremiumCountries) Countries.all
        else Countries.all.filter { Countries.isFree(it.code) }
    }

    private fun openServers(forceTest: Boolean = false) {
        pingStop = true
        pendingAutoSelect = null
        val view = buildServersPage()
        showPage(view, PAGE_SERVERS)
        if (forceTest || (store.pingOnOpen && pingResults.isEmpty())) startPingTest()
        else refreshServerSelection()
    }

    private fun buildServersPage(): View {
        val scroll = ScrollView(this)
        scroll.layoutDirection = Loc.direction()
        scroll.setBackgroundColor(BG)
        scroll.isFillViewport = true
        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.layoutDirection = Loc.direction()
        content.setPadding(dp(16), dp(10), dp(16), dp(28))
        scroll.addView(content, FrameLayout.LayoutParams(-1, -1))

        content.addView(pageHeader(t("servers_title")) { selectTab(previousTab) })

        content.addView(
            sectionLabel("bolt", t("servers_auto")),
            cardParams(18),
        )

        val autoCard = card()
        serverAutoRadio = radioDot(store.autoCountry)
        serverRecommendedPill = pingPill()
        val recommended = settingsRow(
            "star", t("auto_recommended"), t("auto_recommended_desc"),
            end = horizontalEnd(serverRecommendedPill!!, serverAutoRadio!!),
        ) {
            pendingAutoSelect = "recommended"
            if (pingResults.isEmpty()) startPingTest() else pickAuto("recommended")
        }
        autoCard.addView(recommended)

        val divider = View(this)
        divider.setBackgroundColor(BORDER)
        autoCard.addView(divider, LinearLayout.LayoutParams(-1, dp(1)).apply {
            marginStart = dp(14); marginEnd = dp(14)
        })

        serverFastRadio = radioDot(false)
        serverFastestPill = pingPill()
        val fastest = settingsRow(
            "bolt", t("auto_fastest"), t("auto_fastest_desc"),
            end = horizontalEnd(serverFastestPill!!, serverFastRadio!!),
        ) {
            pendingAutoSelect = "fastest"
            if (pingResults.isEmpty()) startPingTest() else pickAuto("fastest")
        }
        autoCard.addView(fastest)
        content.addView(autoCard, cardParams(8))

        content.addView(
            sectionLabel("globe", t("servers_locations")),
            cardParams(18),
        )

        // Testing status line, stop button and flat progress bar.
        val testing = LinearLayout(this)
        testing.orientation = LinearLayout.HORIZONTAL
        testing.gravity = Gravity.CENTER_VERTICAL
        testing.addView(icon("clock", 15, MUTED))
        val testingText = textView(t("servers_testing"), 11.5f, MUTED)
        testingText.isSingleLine = true
        testingText.ellipsize = TextUtils.TruncateAt.END
        testing.addView(
            testingText,
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(7) },
        )
        val stop = textView(t("stop_test"), 11.5f, ACCENT, 2)
        stop.setPadding(dp(8), dp(4), dp(8), dp(4))
        stop.background = pressable(rounded(ACCENT_TINT, 9))
        stop.setOnClickListener { stopPingTest() }
        testing.addView(stop, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        serverTestingRow = testing
        content.addView(testing, cardParams(2))

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress.max = 100
        progress.progress = 0
        progress.progressTintList = ColorStateList.valueOf(ACCENT)
        progress.progressBackgroundTintList = ColorStateList.valueOf(PING_BG)
        serverProgress = progress
        content.addView(
            progress,
            LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(8) },
        )

        val activeCountry = if (VpnState.running || VpnState.connecting) VpnState.country else country
        val locations = visibleCountries()
        val listCard = card()
        listCard.setPadding(dp(12), dp(6), dp(12), dp(6))
        for ((index, item) in locations.withIndex()) {
            val selected = item.code == activeCountry && !store.autoCountry
            val dot = radioDot(selected)
            val pill = pingPill()
            serverPingPills[item.code] = pill
            serverRadios[item.code] = dot
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.layoutDirection = Loc.direction()
            row.setPadding(dp(2), dp(10), dp(2), dp(10))
            row.background = pressable(rounded(if (selected) ACCENT_TINT else Color.TRANSPARENT, 12))
            row.isClickable = true
            row.setOnClickListener { onCountryClicked(item.code) }
            row.addView(flagView(item.code, 32), LinearLayout.LayoutParams(dp(32), dp(24)))
            val label = textView(countryName(item.code), 13.5f, TEXT, 1)
            label.isSingleLine = true
            label.ellipsize = TextUtils.TruncateAt.END
            row.addView(
                label,
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) },
            )
            row.addView(pill, LinearLayout.LayoutParams(dp(56), dp(24)).apply { marginEnd = dp(8) })
            row.addView(dot, LinearLayout.LayoutParams(dp(20), dp(20)))
            serverRowViews[item.code] = row
            listCard.addView(row)
            if (index != locations.lastIndex) {
                val line = View(this)
                line.setBackgroundColor(BORDER)
                listCard.addView(line, LinearLayout.LayoutParams(-1, dp(1)).apply {
                    marginStart = dp(44)
                })
            }
        }
        content.addView(listCard, cardParams(10))
        return scroll
    }

    private fun refreshServerSelection() {
        val activeCountry = if (VpnState.running || VpnState.connecting) VpnState.country else country
        for ((code, row) in serverRowViews) {
            val selected = code == activeCountry && !store.autoCountry
            row.background = pressable(rounded(if (selected) ACCENT_TINT else Color.TRANSPARENT, 12))
            setRadio(serverRadios[code], selected)
        }
        setRadio(serverAutoRadio, store.autoCountry && pendingAutoSelect != "fastest")
        setRadio(serverFastRadio, pendingAutoSelect == "fastest")
        val best = pingResults.minByOrNull { it.value }
        setPingPill(serverRecommendedPill, best?.value)
        setPingPill(serverFastestPill, best?.value)
        for ((code, pill) in serverPingPills) setPingPill(pill, pingResults[code])
    }

    private fun stopPingTest() {
        pingStop = true
        serverTestingRow?.visibility = View.GONE
        serverProgress?.visibility = View.GONE
    }

    private fun startPingTest() {
        pingStop = false
        pingResults.clear()
        pingDone = 0
        val targets = visibleCountries()
        pingTotal = targets.size
        serverTestingRow?.visibility = View.VISIBLE
        serverProgress?.visibility = View.VISIBLE
        serverProgress?.progress = 0
        refreshServerSelection()
        addLog(t("servers_testing"))
        val suffix = if (session?.isPremium() == true) ".gw.zoneblade.com" else ".free.zoneblade.com"
        Thread {
            val threads = targets.map { item ->
                Thread {
                    if (pingStop) return@Thread
                    val started = System.currentTimeMillis()
                    try {
                        Socket().use { socket ->
                            socket.connect(
                                InetSocketAddress(item.code.lowercase(Locale.ROOT) + suffix, 443),
                                1200,
                            )
                        }
                        if (!pingStop) pingResults[item.code] = (System.currentTimeMillis() - started).toInt()
                    } catch (_: Throwable) {
                    }
                    val done = ++pingDone
                    main.post {
                        if (isFinishing || isDestroyed || pingStop) return@post
                        serverProgress?.progress = (done * 100) / maxOf(pingTotal, 1)
                        setPingPill(serverPingPills[item.code], pingResults[item.code])
                    }
                }
            }
            threads.forEach { it.start() }
            threads.forEach { it.join(2500) }
            val best = pingResults.minByOrNull { it.value }?.key
            main.post {
                if (isFinishing || isDestroyed) return@post
                stopPingTest()
                refreshServerSelection()
                if (pendingAutoSelect != null && best != null) {
                    pickAuto(pendingAutoSelect!!)
                }
            }
        }.start()
    }

    private fun pickAuto(mode: String) {
        val best = pingResults.minByOrNull { it.value }?.key ?: return
        pendingAutoSelect = mode
        store.autoCountry = true
        onCountryClicked(best)
        refreshServerSelection()
    }

    // ---------------------------------------------------------------------
    // Settings page (groups of rows + search)

    private fun sectionLabel(iconName: String, title: String): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(icon(iconName, 14, MUTED))
        row.addView(
            textView(title, 12f, MUTED, 2),
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(7) },
        )
        return row
    }

    private fun horizontalEnd(vararg views: View): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.layoutDirection = Loc.direction()
        for ((index, view) in views.withIndex()) {
            row.addView(view, LinearLayout.LayoutParams(-2, -2).apply {
                if (index > 0) marginStart = dp(10)
            })
        }
        return row
    }

    private fun settingsRow(
        iconName: String,
        title: String,
        desc: String = "",
        end: View? = null,
        red: Boolean = false,
        onClick: (() -> Unit)? = null,
    ): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.layoutDirection = Loc.direction()
        row.setPadding(dp(14), dp(12), dp(14), dp(12))
        row.background = pressable(rounded(Color.TRANSPARENT, 12))
        if (onClick != null) {
            row.isClickable = true
            row.setOnClickListener { onClick() }
        }
        val tint = if (red) ACCENT else TEXT
        row.addView(icon(iconName, 19, tint))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.addView(textView(title, 13.5f, tint, 1))
        if (desc.isNotEmpty()) {
            val sub = textView(desc, 11f, MUTED)
            sub.setLineSpacing(0f, 1.15f)
            col.addView(sub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        }
        row.addView(
            col,
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) },
        )
        if (end != null) row.addView(end)
        if (collectingSettingsRows) settingsRows.add(row)
        return row
    }

    private fun chevronRow(
        iconName: String,
        title: String,
        desc: String = "",
        red: Boolean = false,
        onClick: () -> Unit,
    ): LinearLayout = settingsRow(
        iconName, title, desc,
        end = if (red) null else icon("chevron", 18, MUTED),
        red = red,
        onClick = onClick,
    )

    private fun switchRow(
        iconName: String,
        title: String,
        desc: String = "",
        checked: Boolean,
        enabled: Boolean = true,
        onChange: (Boolean) -> Unit,
    ): LinearLayout {
        val sw = Switch(this)
        sw.isChecked = checked
        sw.isEnabled = enabled
        sw.showText = false
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        sw.thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, MUTED))
        sw.trackTintList = ColorStateList(states, intArrayOf(ACCENT, CARD_ALT))
        sw.setOnCheckedChangeListener { _, isChecked -> if (enabled) onChange(isChecked) }
        return settingsRow(iconName, title, desc, end = sw, onClick = {
            if (enabled) { sw.isChecked = !sw.isChecked }
        })
    }

    private fun valueRow(
        iconName: String,
        title: String,
        value: String,
        desc: String = "",
        onClick: (() -> Unit)? = null,
    ): LinearLayout {
        val valueText = textView(value, 12.5f, MUTED, 1)
        valueText.isSingleLine = true
        valueText.ellipsize = TextUtils.TruncateAt.END
        return settingsRow(
            iconName, title, desc,
            end = horizontalEnd(valueText, *(if (onClick != null) arrayOf(icon("chevron", 18, MUTED)) else emptyArray())),
            onClick = onClick,
        )
    }

    private fun groupCard(vararg rows: View): LinearLayout {
        val card = card()
        card.setPadding(0, dp(2), 0, dp(2))
        for ((index, row) in rows.withIndex()) {
            card.addView(row)
            if (index != rows.lastIndex) {
                val line = View(this)
                line.setBackgroundColor(BORDER)
                card.addView(line, LinearLayout.LayoutParams(-1, dp(1)).apply {
                    marginStart = dp(46)
                })
            }
        }
        return card
    }

    private fun buildSettingsPage(): View {
        settingsRows.clear()
        collectingSettingsRows = true
        val scroll = ScrollView(this)
        scroll.layoutDirection = Loc.direction()
        scroll.setBackgroundColor(BG)
        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.layoutDirection = Loc.direction()
        content.setPadding(dp(16), dp(10), dp(16), dp(76))
        scroll.addView(content, FrameLayout.LayoutParams(-1, -1))

        content.addView(textView(t("settings_title"), 20f, TEXT, 2))
        val searchWrap = LinearLayout(this)
        searchWrap.orientation = LinearLayout.HORIZONTAL
        searchWrap.gravity = Gravity.CENTER_VERTICAL
        searchWrap.setPadding(dp(12), dp(2), dp(12), dp(2))
        searchWrap.background = rounded(CARD, 14, BORDER)
        searchWrap.addView(icon("search", 18, MUTED))
        val search = makeInput(t("settings_search"))
        search.background = null
        search.setPadding(dp(8), dp(10), dp(0), dp(10))
        searchWrap.addView(search, LinearLayout.LayoutParams(0, dp(46), 1f))
        content.addView(searchWrap, cardParams(12))

        fun addGroup(iconName: String, title: String, vararg rows: View) {
            content.addView(sectionLabel(iconName, title), cardParams(18))
            content.addView(groupCard(*rows), cardParams(8))
        }

        addGroup(
            "settings", t("settings_group_general"),
            chevronRow("settings", t("settings_group_general")) { openSettingsSubpage("general") },
            chevronRow("servers", t("servers_title")) { openSettingsSubpage("servers") },
            chevronRow("user", t("settings_accounts_row")) { openSettingsSubpage("accounts") },
        )
        addGroup(
            "network", t("settings_group_network"),
            chevronRow("link", t("settings_connection")) { openSettingsSubpage("connection") },
            chevronRow("fragment", t("settings_routing_row")) { openSettingsSubpage("routing") },
            chevronRow("dns", t("settings_dns_row")) { openSettingsSubpage("dns") },
        )
        addGroup(
            "shield", t("settings_group_blocked"),
            chevronRow("warp", t("settings_warp_row")) { openSettingsSubpage("warp") },
            chevronRow("relay", t("settings_relay_row")) { openSettingsSubpage("relay") },
            chevronRow("fragment", t("settings_fragment_row")) { openSettingsSubpage("fragment") },
            chevronRow("link", t("settings_upstream_row")) { openSettingsSubpage("upstream") },
        )
        addGroup(
            "data", t("settings_group_app"),
            chevronRow("data", t("settings_data_row")) { openSettingsSubpage("data") },
            chevronRow("logs", t("settings_logs_row")) { openSettingsSubpage("logs") },
            chevronRow("info", t("settings_about")) { openSettingsSubpage("about") },
        )
        content.addView(
            groupCard(
                chevronRow("reset", t("settings_reset_row"), red = true) { confirmReset() },
            ),
            cardParams(8),
        )

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                settingsSearchQuery = s?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                applySettingsFilter()
            }
        })
        collectingSettingsRows = false
        return scroll
    }

    private fun collectText(view: View, out: StringBuilder) {
        if (view is TextView) out.append(view.text).append(' ').append(view.hint ?: "").append(' ')
        if (view is ViewGroup) for (i in 0 until view.childCount) collectText(view.getChildAt(i), out)
    }

    private fun applySettingsFilter() {
        for (row in settingsRows) {
            if (settingsSearchQuery.isEmpty()) {
                row.visibility = View.VISIBLE
                continue
            }
            val text = StringBuilder()
            collectText(row, text)
            row.visibility = if (text.toString().lowercase(Locale.ROOT).contains(settingsSearchQuery)) {
                View.VISIBLE
            } else {
                View.GONE
            }
        }
        // Hide empty cards and their section labels while filtering.
        val frame = settingsFrame.getChildAt(0) as? ScrollView ?: return
        val content = frame.getChildAt(0) as? LinearLayout ?: return
        for (i in 0 until content.childCount) {
            val child = content.getChildAt(i)
            if (child is LinearLayout && child.background != null &&
                child.childCount > 0 && child.getChildAt(0) is LinearLayout
            ) {
                val visibleRows = (0 until child.childCount).count {
                    child.getChildAt(it) is LinearLayout && child.getChildAt(it).visibility == View.VISIBLE
                }
                val prev = if (i > 0) content.getChildAt(i - 1) else null
                val isLabel = prev is LinearLayout && prev.childCount == 2 &&
                    prev.getChildAt(0) is ImageView && prev.getChildAt(1) is TextView
                if (settingsSearchQuery.isNotEmpty() && visibleRows == 0) {
                    child.visibility = View.GONE
                    if (isLabel) prev.visibility = View.GONE
                } else {
                    child.visibility = View.VISIBLE
                    if (isLabel) prev.visibility = View.VISIBLE
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // Settings subpages

    private fun buildSubpage(title: String, vararg blocks: View): View {
        val scroll = ScrollView(this)
        scroll.layoutDirection = Loc.direction()
        scroll.setBackgroundColor(BG)
        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.layoutDirection = Loc.direction()
        content.setPadding(dp(16), dp(10), dp(16), dp(28))
        scroll.addView(content, FrameLayout.LayoutParams(-1, -1))
        content.addView(pageHeader(title) { selectTab(previousTab) })
        for (block in blocks) content.addView(block)
        return scroll
    }

    private fun subGroup(iconName: String, title: String, vararg rows: View): LinearLayout {
        val wrapper = LinearLayout(this)
        wrapper.orientation = LinearLayout.VERTICAL
        wrapper.addView(sectionLabel(iconName, title), cardParams(16))
        wrapper.addView(groupCard(*rows), cardParams(8))
        return wrapper
    }

    private fun openSettingsSubpage(key: String) {
        previousTab = 1
        val view = when (key) {
            "general" -> buildGeneralPage()
            "servers" -> buildServersSettingsPage()
            "accounts" -> buildAccountsPage()
            "connection" -> buildConnectionPage()
            "routing" -> buildRoutingPage()
            "dns" -> buildDnsPage()
            "warp" -> buildWarpPage()
            "relay" -> buildRelayPage()
            "fragment" -> buildFragmentPage()
            "upstream" -> buildUpstreamPage()
            "data" -> buildDataPage()
            "logs" -> buildLogsPage()
            "about" -> buildAboutPage()
            else -> return
        }
        showPage(view, PAGE_SUB)
    }

    private fun buildGeneralPage(): View {
        val languageValue = if (Loc.language == "fa") "فارسی" else "English"
        return buildSubpage(
            t("settings_group_general"),
            subGroup(
                "settings", t("settings_group_general"),
                valueRow("language", t("settings_language"), languageValue, t("general_language_desc")) {
                    toggleLanguage()
                },
                switchRow("theme", t("general_theme"), t("general_theme_desc"), checked = true, enabled = false) {},
                switchRow("crown", t("switch_show_premium"), checked = store.showPremiumCountries) {
                    store.showPremiumCountries = it; reloadVpnIfRunning()
                },
                chevronRow("shield_check", t("general_captcha_guide"), t("settings_captcha_guide_desc")) {
                    showCaptchaGuide()
                },
            ),
        )
    }

    private fun buildServersSettingsPage(): View = buildSubpage(
        t("servers_title"),
        subGroup(
            "servers", t("servers_title"),
            switchRow("bolt", t("servers_auto_mode"), checked = store.autoCountry) {
                store.autoCountry = it
                if (!it) store.country = country
                render()
            },
            switchRow("clock", t("servers_ping_on_open"), checked = store.pingOnOpen) {
                store.pingOnOpen = it
            },
            switchRow("crown", t("servers_premium"), checked = store.showPremiumCountries) {
                store.showPremiumCountries = it; ensureCountryAllowed(); render()
            },
            chevronRow("refresh", t("servers_retest")) {
                openServers(forceTest = true)
            },
        ),
    )

    private fun buildAccountsPage(): View {
        val s = session
        val deviceValue = if (s == null) t("device_not_setup") else s.deviceId.take(8)
        val statusValue = when {
            registering -> t("setting_up")
            s == null -> t("status_off")
            suspendedNow() -> t("status_suspended")
            else -> t("status_connected")
        }
        val planValue = if (s?.isPremium() == true) {
            t("accounts_plan_premium_desc")
        } else {
            t("accounts_plan_free_desc")
        }
        val rows = ArrayList<View>()
        rows.add(valueRow("user", t("accounts_device"), deviceValue))
        rows.add(valueRow("check_circle", t("settings_accounts_row"), statusValue))
        rows.add(valueRow("crown", t("accounts_plan"), planValue))
        rows.add(chevronRow("refresh", t("accounts_recreate")) {
            if (!registering) startRegistration()
        })
        if (s != null) {
            rows.add(chevronRow("refresh", t("refresh_account")) {
                if (!refreshingAccount) refreshAccount(true)
            })
            rows.add(chevronRow("link", t("link_account")) { requestLinkCode() })
            rows.add(chevronRow("logout", t("sign_out"), red = true) { confirmSignOut() })
        }
        return buildSubpage(
            t("settings_accounts_row"),
            subGroup("user", t("settings_accounts_row"), *rows.toTypedArray()),
        )
    }

    private fun suspendedNow(): Boolean = deviceStatus?.optBoolean("suspended", false) == true

    private fun currentModeIndex(): Int = when (store.perAppMode) {
        PER_APP_ONLY -> 1
        PER_APP_EXCLUDE -> 2
        else -> 0
    }

    private fun onModeSelected(index: Int) {
        when (index) {
            0 -> {
                store.perAppMode = PER_APP_OFF
                reloadVpnIfRunning()
                render()
            }
            1 -> {
                showPerAppPickerDialog(if (appsLoaded) cachedApps else emptyList(), store.perAppPackages) { updated ->
                    if (updated.isEmpty()) {
                        Toast.makeText(this, t("per_app_need_selection"), Toast.LENGTH_SHORT).show()
                        return@showPerAppPickerDialog
                    }
                    store.perAppPackages = updated
                    store.perAppMode = PER_APP_ONLY
                    reloadVpnIfRunning()
                    render()
                    if (page == PAGE_SUB) openSettingsSubpage("connection")
                }
            }
            else -> {
                showPerAppPickerDialog(if (appsLoaded) cachedApps else emptyList(), store.perAppPackages) { updated ->
                    store.perAppPackages = updated
                    store.perAppMode = PER_APP_EXCLUDE
                    reloadVpnIfRunning()
                    render()
                    if (page == PAGE_SUB) openSettingsSubpage("connection")
                }
            }
        }
    }

    private fun buildConnectionPage(): View {
        val modeValue = when (currentModeIndex()) {
            1 -> t("mode_selected_apps")
            2 -> t("mode_proxy")
            else -> t("mode_all_apps")
        }
        return buildSubpage(
            t("settings_connection"),
            subGroup(
                "link", t("settings_connection"),
                valueRow("globe", t("connection_mode"), modeValue) {
                    onModeSelected((currentModeIndex() + 1) % 3)
                    openSettingsSubpage("connection")
                },
                chevronRow("split", t("connection_select_apps")) {
                    showPerAppPickerDialog(if (appsLoaded) cachedApps else emptyList(), store.perAppPackages) { updated ->
                        store.perAppPackages = updated
                        if (currentModeIndex() != 0 && updated.isEmpty()) store.perAppMode = PER_APP_OFF
                        reloadVpnIfRunning()
                        render()
                        openSettingsSubpage("connection")
                    }
                },
                switchRow("tap", t("switch_auto_connect"), checked = store.autoConnect) {
                    store.autoConnect = it
                },
                switchRow("refresh", t("connection_auto_reconnect"), checked = store.autoReconnect) {
                    store.autoReconnect = it
                },
                switchRow("alert", t("connection_kill_switch"), checked = store.killSwitch) {
                    store.killSwitch = it
                },
                valueRow("clock", t("connection_timeout"), t("connection_seconds", 10), t("connection_timeout_desc")),
                valueRow("shield", t("connection_protocol"), "VLESS"),
                valueRow("split", t("connection_transport"), "TCP"),
                valueRow("network", t("connection_port"), "443"),
            ),
            subGroup(
                "sliders", t("advanced"),
                switchRow("lock", t("connection_wireguard_only"), checked = store.wireGuardOnly) {
                    store.wireGuardOnly = it
                },
                switchRow("network", t("connection_disable_mobile"), checked = store.disableMobile) {
                    store.disableMobile = it
                },
                switchRow("block", t("switch_block_quic"), checked = store.blockQuic) {
                    store.blockQuic = it; reloadVpnIfRunning()
                },
                switchRow("block", t("switch_block_ipv6"), checked = store.blockIpv6) {
                    store.blockIpv6 = it; reloadVpnIfRunning()
                },
                switchRow("info", t("connection_notifications"), t("connection_notifications_desc"), checked = store.notifications) {
                    store.notifications = it
                },
            ),
        )
    }

    private fun buildRoutingPage(): View {
        val bypass = VpnFeatures.parseBypass(store.bypassList)
        val rulesValue = when (bypass.count) {
            0 -> t("off")
            else -> bypassStatusText(store.bypassList)
        }
        return buildSubpage(
            t("settings_routing_row"),
            subGroup(
                "fragment", t("settings_routing_row"),
                switchRow("home", t("routing_local_bypass"), checked = store.localBypass) {
                    store.localBypass = it
                },
                chevronRow("split", t("routing_select_apps")) {
                    showPerAppPickerDialog(if (appsLoaded) cachedApps else emptyList(), store.perAppPackages) { updated ->
                        store.perAppPackages = updated
                        reloadVpnIfRunning()
                        render()
                    }
                },
                valueRow("sliders", t("routing_custom_rules"), rulesValue) {
                    editTextDialog(t("routing_custom_rules"), store.bypassList, t("routing_rules_hint"), multiline = true) { value ->
                        store.bypassList = value
                        reloadVpnIfRunning()
                    }
                },
            ),
        )
    }

    private fun buildDnsPage(): View {
        val provider = VpnFeatures.dnsProvider(store.dnsProvider)
        return buildSubpage(
            t("settings_dns_row"),
            subGroup(
                "dns", t("settings_dns_row"),
                valueRow("dns", t("dns_provider"), provider.label) {
                    val names = VpnFeatures.dnsProviders.map { "${it.label} (${it.server})" }.toTypedArray()
                    val current = VpnFeatures.dnsProviders.indexOfFirst { it.key == store.dnsProvider }
                    AlertDialog.Builder(this)
                        .setTitle(t("dns_provider"))
                        .setSingleChoiceItems(names, current.coerceAtLeast(0)) { dialog, which ->
                            store.dnsProvider = VpnFeatures.dnsProviders[which].key
                            dialog.dismiss()
                            reloadVpnIfRunning()
                            openSettingsSubpage("dns")
                        }
                        .setNegativeButton(t("cancel"), null)
                        .show().also { styleDialog(it) }
                },
                switchRow("lock", t("dns_encrypted"), checked = store.encryptedDns) {
                    store.encryptedDns = it
                },
                valueRow("network", t("dns_custom"), store.customDns.ifEmpty { t("dns_custom_hint") }) {
                    editTextDialog(t("dns_custom"), store.customDns, t("dns_custom_hint")) { value ->
                        store.customDns = value
                        reloadVpnIfRunning()
                        openSettingsSubpage("dns")
                    }
                },
                chevronRow("check_circle", t("save")) {
                    reloadVpnIfRunning()
                    Toast.makeText(this, t("save"), Toast.LENGTH_SHORT).show()
                },
            ),
        )
    }

    private fun buildWarpPage(): View = buildSubpage(
        t("settings_warp_row"),
        subGroup(
            "warp", t("settings_warp_row"),
            switchRow("warp", t("warp_layer"), checked = store.warpEnabled) { store.warpEnabled = it },
            switchRow("refresh", t("warp_auto"), checked = store.warpAuto) { store.warpAuto = it },
            switchRow("shield_check", t("warp_captcha"), checked = store.warpCaptcha) { store.warpCaptcha = it },
            settingsRow("info", t("warp_note"), red = false),
        ),
    )

    private fun buildRelayPage(): View = buildSubpage(
        t("settings_relay_row"),
        subGroup(
            "relay", t("settings_relay_row"),
            switchRow("relay", t("relay_enable"), checked = store.relayEnabled) { store.relayEnabled = it },
            valueRow("network", t("relay_address"), store.relayAddress.ifEmpty { t("relay_address_hint") }) {
                editTextDialog(t("relay_address"), store.relayAddress, t("relay_address_hint")) { value ->
                    store.relayAddress = value
                    openSettingsSubpage("relay")
                }
            },
            valueRow("network", t("relay_port"), store.relayPort) {
                editTextDialog(t("relay_port"), store.relayPort, "443", numeric = true) { value ->
                    store.relayPort = value
                    openSettingsSubpage("relay")
                }
            },
            chevronRow("check_circle", t("relay_test_save")) {
                if (store.relayAddress.isEmpty()) {
                    Toast.makeText(this, t("relay_address_hint"), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, t("save"), Toast.LENGTH_SHORT).show()
                }
            },
        ),
    )

    private fun buildFragmentPage(): View = buildSubpage(
        t("settings_fragment_row"),
        subGroup(
            "fragment", t("settings_fragment_row"),
            switchRow("fragment", t("fragment_enable"), checked = store.fragmentEnabled) {
                store.fragmentEnabled = it
            },
            valueRow("data", t("fragment_size"), t("fragment_bytes", store.fragmentSize.toIntOrNull() ?: 40)) {
                editTextDialog(t("fragment_size"), store.fragmentSize, "40", numeric = true) { value ->
                    store.fragmentSize = value
                    openSettingsSubpage("fragment")
                }
            },
            valueRow("clock", t("fragment_interval"), t("fragment_ms", store.fragmentInterval.toIntOrNull() ?: 20)) {
                editTextDialog(t("fragment_interval"), store.fragmentInterval, "20", numeric = true) { value ->
                    store.fragmentInterval = value
                    openSettingsSubpage("fragment")
                }
            },
        ),
    )

    private fun buildUpstreamPage(): View = buildSubpage(
        t("settings_upstream_row"),
        subGroup(
            "link", t("settings_upstream_row"),
            switchRow("link", t("upstream_enable"), checked = store.upstreamEnabled) {
                store.upstreamEnabled = it
            },
            valueRow("sliders", t("upstream_type"), store.upstreamType) {
                val types = arrayOf("socks5", "http", "https")
                AlertDialog.Builder(this)
                    .setTitle(t("upstream_type"))
                    .setSingleChoiceItems(types, types.indexOf(store.upstreamType).coerceAtLeast(0)) { dialog, which ->
                        store.upstreamType = types[which]
                        dialog.dismiss()
                        openSettingsSubpage("upstream")
                    }
                    .setNegativeButton(t("cancel"), null)
                    .show().also { styleDialog(it) }
            },
            valueRow("network", t("upstream_host_port"), upstreamStatusText(store.upstreamProxy)) {
                showUpstreamEditor()
            },
            chevronRow("check_circle", t("relay_test_save")) { showUpstreamEditor() },
        ),
    )

    private fun showUpstreamEditor() {
        val field = makeInput(t("settings_upstream_hint"))
        field.layoutDirection = View.LAYOUT_DIRECTION_LTR
        field.textDirection = View.TEXT_DIRECTION_LTR
        field.setText(store.upstreamProxy)
        val wrap = LinearLayout(this)
        wrap.setPadding(dp(18), dp(6), dp(18), dp(6))
        wrap.addView(field, LinearLayout.LayoutParams(-1, -2))
        val dialog = AlertDialog.Builder(this)
            .setTitle(t("settings_upstream_row"))
            .setView(wrap)
            .setPositiveButton(t("relay_test_save"), null)
            .setNegativeButton(t("cancel"), null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val raw = field.text.toString().trim()
                val parsed = VpnFeatures.parseUpstream(raw)
                if (parsed.configured && !parsed.valid) {
                    Toast.makeText(this, parsed.error, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                store.upstreamProxy = raw
                if (parsed.configured) store.upstreamEnabled = true
                reloadVpnIfRunning()
                dialog.dismiss()
                if (page == PAGE_SUB) openSettingsSubpage("upstream")
            }
        }
        dialog.show()
        styleDialog(dialog)
    }

    private fun buildDataPage(): View = buildSubpage(
        t("settings_data_row"),
        subGroup(
            "data", t("settings_data_row"),
            valueRow("download", t("data_download"), "0 B", t("data_rx")),
            valueRow("upload", t("data_upload"), "0 B", t("data_tx")),
            valueRow("infinity", t("data_unlimited"), t("traffic_unlimited"), t("data_unlimited_desc")),
            chevronRow("reset", t("data_reset"), red = true) {
                Toast.makeText(this, t("data_reset"), Toast.LENGTH_SHORT).show()
            },
        ),
    )

    private fun buildLogsPage(): View {
        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.layoutDirection = Loc.direction()
        content.setPadding(dp(16), dp(10), dp(16), dp(28))
        content.addView(pageHeader(t("settings_logs_row")) { selectTab(previousTab) })

        val searchWrap = LinearLayout(this)
        searchWrap.orientation = LinearLayout.HORIZONTAL
        searchWrap.gravity = Gravity.CENTER_VERTICAL
        searchWrap.setPadding(dp(12), dp(2), dp(12), dp(2))
        searchWrap.background = rounded(CARD, 14, BORDER)
        searchWrap.addView(icon("search", 18, MUTED))
        val search = makeInput(t("logs_search"))
        search.background = null
        search.setPadding(dp(8), dp(10), dp(0), dp(10))
        searchWrap.addView(search, LinearLayout.LayoutParams(0, dp(46), 1f))
        content.addView(searchWrap, cardParams(12))

        val listCard = card()
        val listContainer = LinearLayout(this)
        listContainer.orientation = LinearLayout.VERTICAL
        listCard.addView(listContainer)
        content.addView(listCard, cardParams(12))

        fun renderLogs() {
            listContainer.removeAllViews()
            val entries = synchronized(logLock) { ArrayList(logEntries) }
            val filtered = if (logsSearchQuery.isEmpty()) entries else entries.filter {
                it.lowercase(Locale.ROOT).contains(logsSearchQuery)
            }
            if (filtered.isEmpty()) {
                val empty = LinearLayout(this)
                empty.orientation = LinearLayout.HORIZONTAL
                empty.gravity = Gravity.CENTER_VERTICAL
                empty.setPadding(dp(14), dp(18), dp(14), dp(18))
                empty.addView(icon("logs", 18, MUTED))
                empty.addView(
                    textView(t("logs_empty"), 13f, MUTED),
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) },
                )
                listContainer.addView(empty)
                return
            }
            for ((index, entry) in filtered.take(80).withIndex()) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(dp(14), dp(10), dp(14), dp(10))
                row.addView(icon("check_circle", 15, ACCENT))
                val text = textView(entry, 12f, TEXT)
                text.isSingleLine = true
                text.ellipsize = TextUtils.TruncateAt.END
                row.addView(text, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
                listContainer.addView(row)
                if (index != minOf(filtered.size, 80) - 1) {
                    val line = View(this)
                    line.setBackgroundColor(BORDER)
                    listContainer.addView(line, LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart = dp(42) })
                }
            }
        }
        renderLogs()
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                logsSearchQuery = s?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                renderLogs()
            }
        })
        content.addView(
            groupCard(
                horizontalEnd(
                    chevronRow("copy", t("logs_copy")) {
                        val text = synchronized(logLock) { logEntries.joinToString("\n") }
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("logs", text))
                        Toast.makeText(this, t("logs_copy"), Toast.LENGTH_SHORT).show()
                    },
                    chevronRow("share", t("logs_share")) {
                        val text = synchronized(logLock) { logEntries.joinToString("\n") }
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        try { startActivity(Intent.createChooser(intent, t("logs_share"))) } catch (_: Throwable) {}
                    },
                ),
                chevronRow("reset", t("logs_clear"), red = true) {
                    synchronized(logLock) { logEntries.clear() }
                    renderLogs()
                },
            ),
            cardParams(10),
        )
        val scroll = ScrollView(this)
        scroll.layoutDirection = Loc.direction()
        scroll.setBackgroundColor(BG)
        scroll.addView(content, FrameLayout.LayoutParams(-1, -1))
        return scroll
    }

    private fun buildAboutPage(): View {
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "0.2.8"
        } catch (_: Throwable) {
            "0.2.8"
        }
        return buildSubpage(
            t("settings_about"),
            subGroup(
                "info", t("settings_about"),
                valueRow("info", t("about_title"), versionName, t("about_version")),
                chevronRow("github", t("about_github")) { openUrl("https://github.com/iamnotmamad/tomato-vpn") },
                chevronRow("bot", t("about_persia_bot")) { openUrl("https://t.me/PersiaVpnBot") },
                valueRow("license", t("about_license"), t("about_license_desc")) {
                    openUrl("https://github.com/iamnotmamad/tomato-vpn/blob/main/LICENSE")
                },
            ),
        )
    }

    private fun editTextDialog(
        title: String,
        initial: String,
        hint: String,
        multiline: Boolean = false,
        numeric: Boolean = false,
        onSave: (String) -> Unit,
    ) {
        val field = makeInput(hint, multiline = multiline)
        field.setText(initial)
        field.setSelection(field.text.length)
        if (numeric) field.inputType = InputType.TYPE_CLASS_NUMBER
        val wrap = LinearLayout(this)
        wrap.setPadding(dp(18), dp(6), dp(18), dp(6))
        wrap.addView(field, LinearLayout.LayoutParams(-1, -2))
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(wrap)
            .setPositiveButton(t("save")) { _, _ -> onSave(field.text.toString().trim()) }
            .setNegativeButton(t("cancel"), null)
            .create()
        dialog.show()
        styleDialog(dialog)
    }

    private fun showCaptchaGuide() {
        val steps = listOf(
            t("guide_step1_title") + " — " + t("guide_step1_desc"),
            t("guide_step2_title", Countries.all.size),
            t("guide_step3_title") + " — " + t("guide_step3_desc"),
        )
        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(18), dp(10), dp(18), dp(6))
        for (step in steps) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.addView(icon("shield_check", 18, ACCENT))
            val text = textView(step, 13f, TEXT)
            text.setLineSpacing(0f, 1.2f)
            row.addView(text, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
            content.addView(row, cardParams(12))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(t("general_captcha_guide"))
            .setView(content)
            .setPositiveButton(t("dialog_close"), null)
            .create()
        dialog.show()
        styleDialog(dialog)
    }

    private fun confirmReset() {
        val dialog = AlertDialog.Builder(this)
            .setTitle(t("settings_reset_title"))
            .setMessage(t("settings_reset_confirm"))
            .setPositiveButton(t("settings_reset_yes")) { _, _ -> resetToDefaults() }
            .setNegativeButton(t("cancel"), null)
            .create()
        dialog.show()
        styleDialog(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(ACCENT)
    }

    private fun resetToDefaults() {
        pingStop = true
        store.resetInterfaceSettings()
        country = "GB"
        store.country = "GB"
        if (!VpnState.running && !VpnState.connecting) VpnState.country = "GB"
        localError = ""
        connectionTimedOut = false
        addLog(t("settings_reset_done"))
        reloadVpnIfRunning()
        render()
        Toast.makeText(this, t("settings_reset_done"), Toast.LENGTH_SHORT).show()
        selectTab(1)
    }

    // ---------------------------------------------------------------------
    // Rendering

    private var lastShownError = ""

    private fun toggleLanguage() {
        val next = if (Loc.language == "en") "fa" else "en"
        store.language = next
        Loc.setLanguage(next)
        recreate()
    }

    private fun countryName(code: String): String = Countries.name(code)

    private fun ensureCountryAllowed() {
        val current = session ?: return
        if (VpnState.running || VpnState.connecting) return
        if (!current.isPremium() && !Countries.isFree(country)) {
            country = "GB"
            store.country = "GB"
            VpnState.country = "GB"
        }
    }

    private fun maybeAutoConnect(freshLaunch: Boolean) {
        if (!freshLaunch || autoConnectTried) return
        autoConnectTried = true
        if (!store.autoConnect) return
        val current = session ?: return
        if (!current.isValid() || VpnState.running || VpnState.connecting) return
        val upstream = VpnFeatures.parseUpstream(store.upstreamProxy)
        if (upstream.configured && !upstream.valid) {
            localError = t("err_upstream_invalid", upstream.error)
            render()
            return
        }
        val consent = try {
            VpnService.prepare(this)
        } catch (t: Throwable) {
            return
        }
        if (consent == null) startVpn()
    }

    private fun reloadVpnIfRunning() {
        if (!VpnState.running && !VpnState.connecting) {
            render()
            return
        }
        val parsed = VpnFeatures.parseUpstream(store.upstreamProxy)
        if (parsed.configured && !parsed.valid) {
            render()
            return
        }
        val active = if (VpnState.running || VpnState.connecting) VpnState.country else country
        startService(
            Intent(this, ZoneBladeVpnService::class.java)
                .setAction(ZoneBladeVpnService.ACTION_RELOAD)
                .putExtra(ZoneBladeVpnService.EXTRA_COUNTRY, active),
        )
        render()
    }

    private fun upstreamStatusText(raw: String): String {
        val parsed = VpnFeatures.parseUpstream(raw)
        return when {
            !parsed.configured -> t("upstream_none")
            !parsed.valid -> t("upstream_invalid", parsed.error)
            parsed.username.isNotEmpty() -> t("upstream_chain_creds", parsed.display)
            else -> t("upstream_chain", parsed.display)
        }
    }

    private fun bypassStatusText(raw: String): String {
        val rules = VpnFeatures.parseBypass(raw)
        val countText = when (rules.count) {
            0 -> t("bypass_none")
            1 -> t("bypass_one")
            else -> t("bypass_many", rules.count)
        }
        return if (rules.invalid.isEmpty()) {
            countText
        } else {
            t("bypass_ignored", countText, rules.invalid.joinToString(", "))
        }
    }

    private fun formatDuration(ms: Long): String {
        val totalMinutes = (ms.coerceAtLeast(0) / 60000L)
        if (totalMinutes < 1) return t("duration_less_minute")
        if (totalMinutes < 60) return t("duration_min", totalMinutes)
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return if (minutes == 0L) t("duration_h", hours) else t("duration_hm", hours, minutes)
    }

    private fun stringSet(obj: JSONObject?, key: String): Set<String> {
        val array = obj?.optJSONArray(key) ?: return emptySet()
        val result = HashSet<String>()
        for (i in 0 until array.length()) {
            val raw = array.opt(i)?.toString() ?: continue
            val value = raw.uppercase(Locale.ROOT)
            if (value.length == 2) result.add(value)
        }
        return result
    }

    private fun render() {
        val verified = VpnState.running && VpnState.exitIp.isNotEmpty()
        val vpnRunning = verified
        val vpnConnecting = VpnState.connecting || (VpnState.running && !verified)
        if (vpnConnecting && connectAttemptAt == 0L) {
            connectAttemptAt = System.currentTimeMillis()
            addLog(t("status_connecting"))
            main.postDelayed({
                if ((VpnState.connecting || VpnState.running) && VpnState.exitIp.isEmpty()) {
                    connectionTimedOut = true
                    localError = t("connection_problem")
                    addLog(t("connection_problem"))
                    render()
                }
            }, 10_000L)
        }
        if (verified || (!VpnState.running && !VpnState.connecting)) {
            if (connectAttemptAt != 0L && verified) addLog(t("status_connected"))
            connectAttemptAt = 0L
            if (verified) connectionTimedOut = false
        }
        val shownCountry = if (vpnRunning || vpnConnecting) VpnState.country else country
        val premium = session?.isPremium() == true
        val signedIn = session != null
        val error = when {
            VpnState.error.isNotEmpty() -> VpnState.error
            localError.isNotEmpty() -> localError
            else -> ""
        }
        val busyAction = (vpnConnecting && !connectionTimedOut) || registering || busyText.isNotEmpty()

        val statusLabel = when {
            connectionTimedOut && vpnConnecting -> t("connection_problem")
            vpnRunning -> t("status_connected")
            vpnConnecting -> t("status_connecting")
            busyText.isNotEmpty() -> busyText
            else -> t("status_off")
        }
        statusText.text = statusLabel
        statusText.setTextSize(
            TypedValue.COMPLEX_UNIT_SP,
            if (statusLabel.length > 16) 19f else 22f,
        )
        connectButton.mode = when {
            vpnRunning -> PowerButton.Mode.CONNECTED
            vpnConnecting && !connectionTimedOut -> PowerButton.Mode.CONNECTING
            busyAction -> PowerButton.Mode.DISABLED
            connectionTimedOut -> PowerButton.Mode.IDLE
            else -> PowerButton.Mode.IDLE
        }
        connectButton.isEnabled = !busyAction

        val subtitle = when {
            error.isNotEmpty() -> error
            !signedIn -> t("hero_hint_register")
            vpnRunning -> t("hero_hint_connected")
            vpnConnecting -> t("hero_tap_cancel")
            connectionTimedOut -> t("hero_tap_retry")
            else -> t("hero_tap_connect")
        }
        subtitleText.text = subtitle
        subtitleIcon.visibility = if (error.isNotEmpty()) View.VISIBLE else View.GONE
        subtitleText.setTextColor(if (error.isNotEmpty()) ACCENT else MUTED)
        (subtitleText.layoutParams as LinearLayout.LayoutParams).marginStart =
            if (error.isNotEmpty()) dp(6) else 0
        if (error != lastShownError) {
            lastShownError = error
            if (error.isNotEmpty()) addLog(error)
        }

        // 3-segment mode control + dynamic description.
        val modeIndex = currentModeIndex()
        val desc = when (modeIndex) {
            1 -> t("mode_desc_selected")
            2 -> t("mode_desc_proxy")
            else -> t("mode_desc_all")
        }
        modeDescText.text = desc
        for (i in 0 until modeViews.size) {
            val active = i == modeIndex
            modeViews[i].background = if (active) rounded(ACCENT_TINT, 13) else pressable(rounded(Color.TRANSPARENT, 13))
            modeLabels[i].setTextColor(if (active) TEXT else MUTED)
            modeIcons[i].setColorFilter(if (active) ACCENT else MUTED)
        }

        // Location card: show the suggested label until a specific country is picked.
        locationValueText.text = if (store.autoCountry || (!store.locationChosen && !vpnRunning)) {
            t("location_suggested")
        } else {
            countryName(shownCountry)
        }

        if (page == PAGE_SERVERS) refreshServerSelection()
    }

    // ---------------------------------------------------------------------
    // Actions (existing connection / account / VPN logic preserved)

    private fun onConnectClicked() {
        localError = ""
        if (VpnState.running) {
            startService(
                Intent(this, ZoneBladeVpnService::class.java).setAction(ZoneBladeVpnService.ACTION_STOP),
            )
            return
        }
        if (VpnState.connecting) {
            // Second tap cancels immediately.
            startService(
                Intent(this, ZoneBladeVpnService::class.java).setAction(ZoneBladeVpnService.ACTION_STOP),
            )
            VpnState.connecting = false
            VpnState.error = ""
            VpnState.changed()
            connectAttemptAt = 0L
            connectionTimedOut = false
            localError = ""
            addLog(t("status_off"))
            render()
            return
        }
        if (registering || busyText.isNotEmpty()) return
        if (session == null) {
            startRegistration()
            return
        }
        busyText = t("busy_checking")
        render()
        SessionKeeper.ensure(this, force = false, minRemainingMs = 60_000L) { result ->
            busyText = ""
            val s = result.session
            if (s == null) {
                session = store.session
                localError = when {
                    result.suspended -> result.error.ifEmpty { t("err_suspended") }
                    result.error.isNotEmpty() -> result.error
                    else -> t("err_need_setup")
                }
                render()
                return@ensure
            }
            session = s
            if (!s.isValid()) {
                localError = t("err_session_incomplete")
                render()
                return@ensure
            }
            if (result.error.isNotEmpty() && s.expiresAtMs() <= System.currentTimeMillis() + 5000L) {
                localError = result.error
                render()
                return@ensure
            }
            val consent = try {
                VpnService.prepare(this)
            } catch (t: Throwable) {
                localError = t.message ?: t("err_prepare_vpn")
                render()
                return@ensure
            }
            if (consent != null) {
                try {
                    startActivityForResult(consent, REQ_VPN)
                } catch (t: Throwable) {
                    localError = t.message ?: t("err_permission_request")
                }
            } else {
                startVpn()
            }
            render()
        }
    }

    private fun startVpn() {
        connectAttemptAt = 0L
        connectionTimedOut = false
        try {
            VpnState.country = country
            VpnState.error = ""
            VpnState.connecting = true
            VpnState.changed()
            startForegroundService(
                Intent(this, ZoneBladeVpnService::class.java)
                    .setAction(ZoneBladeVpnService.ACTION_CONNECT)
                    .putExtra(ZoneBladeVpnService.EXTRA_COUNTRY, country),
            )
        } catch (t: Throwable) {
            VpnState.connecting = false
            localError = t.message ?: t("err_start_service")
            render()
        }
    }

    private fun onCountryClicked(code: String) {
        if (!store.autoCountry) { /* manual */ }
        val upper = code.uppercase(Locale.ROOT)
        if (Countries.find(upper) == null) return
        if (session?.isPremium() != true && !Countries.isFree(upper)) {
            localError = t("locations_locked_toast", Countries.name(upper))
            render()
            return
        }
        val activeCountry = if (VpnState.running || VpnState.connecting) VpnState.country else country
        if (upper == activeCountry && upper == country) return
        serverRowViews[upper]?.let { row ->
            row.animate().cancel()
            row.animate()
                .scaleX(0.97f)
                .scaleY(0.97f)
                .setDuration(70L)
                .withEndAction {
                    row.animate().scaleX(1f).scaleY(1f).setDuration(170L).start()
                }
                .start()
        }
        country = upper
        store.country = upper
        store.locationChosen = true
        localError = ""
        addLog(countryName(upper))
        if (VpnState.running) {
            VpnState.country = upper
            VpnState.exitIp = ""
            VpnState.exitCountry = ""
            VpnState.changed()
            startService(
                Intent(this, ZoneBladeVpnService::class.java)
                    .setAction(ZoneBladeVpnService.ACTION_RELOAD)
                    .putExtra(ZoneBladeVpnService.EXTRA_COUNTRY, upper),
            )
        } else if (VpnState.connecting) {
            startVpn()
        } else {
            VpnState.country = upper
        }
        render()
    }

    private val registrationCallback = object : SessionKeeper.RegisterCallback {
        override fun onProgress(message: String) {
            busyText = message
            render()
        }

        override fun onNeedsHumanCheck(message: String) {
            registering = false
            busyText = ""
            localError = Loc.serverMessage(message.ifEmpty { null }, "err_human_needed")
            render()
            try {
                startActivityForResult(Intent(this@MainActivity, HumanCheckActivity::class.java), REQ_HUMAN)
            } catch (t: Throwable) {
                localError = t("err_open_human", t.message ?: "")
                render()
            }
        }

        override fun onFinished(session: Session?, error: String?) {
            registering = false
            busyText = ""
            if (session != null) {
                this@MainActivity.session = session
                deviceStatus = null
                linkInfo = null
                localError = ""
                ensureCountryAllowed()
                render()
                refreshAccount(false)
            } else {
                localError = error ?: t("err_registration_failed")
                render()
            }
        }
    }

    private fun startRegistration() {
        if (registering) return
        registering = true
        busyText = t("busy_challenge")
        localError = ""
        render()
        SessionKeeper.registerWithPuzzle(this, registrationCallback)
    }

    private fun registerWithHumanToken(token: String) {
        registering = true
        busyText = t("busy_registering")
        localError = ""
        render()
        SessionKeeper.registerWithHumanToken(this, token, registrationCallback)
    }

    private fun refreshAccount(showErrors: Boolean) {
        val current = session ?: return
        if (refreshingAccount) return
        refreshingAccount = true
        work.execute {
            var error: String? = null
            var signedOut = false
            var suspended = false
            var currentJson: JSONObject? = null

            fun fetchCurrent(token: String): JSONObject = ApiClient.fetchCurrent(token)

            try {
                currentJson = try {
                    fetchCurrent(current.accessToken)
                } catch (e: ApiException) {
                    if (e.status != 401) throw e
                    val result = SessionKeeper.ensureBlocking(this, force = true)
                    val refreshed = result.session
                    if (refreshed == null) {
                        signedOut = result.signedOut
                        suspended = result.suspended
                        error = result.error.ifEmpty {
                            if (suspended) t("err_suspended") else null
                        }
                        null
                    } else {
                        fetchCurrent(refreshed.accessToken)
                    }
                }
            } catch (e: ApiException) {
                if (e.status == 401) {
                    signedOut = true
                } else {
                    error = Loc.serverMessage(e.message, "err_refresh_account")
                }
            } catch (t: Throwable) {
                error = t.message ?: t("err_refresh_account")
            }

            val finalCurrent = currentJson
            val finalError = error
            val finalSignedOut = signedOut
            val finalSuspended = suspended
            main.post {
                if (isFinishing || isDestroyed) return@post
                refreshingAccount = false
                val stored = store.session
                if (stored == null) {
                    session = null
                    deviceStatus = null
                    linkInfo = null
                    if (finalSignedOut || finalSuspended) {
                        localError = finalError ?: if (finalSignedOut) {
                            t("err_signed_out")
                        } else {
                            t("err_suspended")
                        }
                    } else if (finalError != null && showErrors) {
                        localError = finalError
                    }
                    render()
                } else {
                    var currentSession = stored
                    var planChanged = false
                    if (finalCurrent != null) {
                        deviceStatus = finalCurrent
                        val plan = finalCurrent.optString("plan")
                        if (plan.isNotEmpty() &&
                            !plan.equals(currentSession.plan, ignoreCase = true)
                        ) {
                            currentSession = currentSession.copy(plan = plan)
                            store.session = currentSession
                            planChanged = true
                        }
                    }
                    session = currentSession
                    if (finalError != null && (showErrors || finalSignedOut || finalSuspended)) {
                        localError = finalError
                    }
                    ensureCountryAllowed()
                    render()
                    if (planChanged && (VpnState.running || VpnState.connecting)) {
                        reloadVpnIfRunning()
                    }
                }
            }
        }
    }

    private fun requestLinkCode() {
        val current = session ?: return
        localError = ""
        work.execute {
            try {
                val obj = ApiClient.requestLinkCode(current.accessToken)
                val code = obj.optString("code")
                val url = obj.optString("signInUrl")
                if (url.isEmpty()) throw ApiException(0, t("err_no_signin_link"))
                main.post {
                    if (isFinishing || isDestroyed) return@post
                    linkInfo = Triple(code, url, "")
                    render()
                    showLinkDialog(code, url)
                }
            } catch (e: ApiException) {
                main.post {
                    if (isFinishing || isDestroyed) return@post
                    localError = if (e.status == 401) {
                        t("err_access_expired")
                    } else {
                        Loc.serverMessage(e.message, "err_start_signin")
                    }
                    render()
                }
            } catch (t: Throwable) {
                main.post {
                    if (isFinishing || isDestroyed) return@post
                    localError = t.message ?: t("err_start_signin")
                    render()
                }
            }
        }
    }

    private fun showLinkDialog(code: String, url: String) {
        val message = if (code.isNotEmpty()) {
            t("link_message_code", code)
        } else {
            t("link_message")
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(t("link_title"))
            .setMessage(message)
            .setPositiveButton(t("open_browser")) { _, _ -> openUrl(url) }
            .setNegativeButton(t("dialog_close"), null)
            .create()
        dialog.show()
        styleDialog(dialog)
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (t: Throwable) {
            localError = t("err_open_browser", t.message ?: "")
            render()
        }
    }

    private fun confirmSignOut() {
        val dialog = AlertDialog.Builder(this)
            .setTitle(t("signout_title"))
            .setMessage(t("signout_message"))
            .setPositiveButton(t("signout_confirm")) { _, _ -> signOut() }
            .setNegativeButton(t("cancel"), null)
            .create()
        dialog.show()
        styleDialog(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(ACCENT)
    }

    private fun signOut() {
        val token = session?.accessToken
        startService(
            Intent(this, ZoneBladeVpnService::class.java).setAction(ZoneBladeVpnService.ACTION_STOP),
        )
        work.execute {
            if (!token.isNullOrEmpty()) {
                try {
                    ApiClient.signOut(token)
                } catch (_: Throwable) {
                }
            }
            store.session = null
            main.post {
                session = null
                deviceStatus = null
                linkInfo = null
                localError = ""
                VpnState.error = ""
                VpnState.country = country
                render()
            }
        }
    }

    @Deprecated("Uses the platform activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_VPN -> {
                if (resultCode == RESULT_OK) {
                    startVpn()
                } else {
                    localError = t("err_vpn_permission_denied")
                    render()
                }
            }
            REQ_HUMAN -> {
                registering = false
                if (resultCode == RESULT_OK) {
                    val token = data?.getStringExtra(HumanCheckActivity.EXTRA_TOKEN).orEmpty()
                    if (token.isNotEmpty()) {
                        registerWithHumanToken(token)
                    } else {
                        busyText = ""
                        localError = t("err_human_empty_token")
                        render()
                    }
                } else {
                    busyText = ""
                    localError = ""
                    render()
                }
            }
        }
    }

    private fun loadLaunchableApps(): List<AppEntry> {
        if (appsLoaded) return cachedApps
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = try {
            pm.queryIntentActivities(intent, 0)
        } catch (t: Throwable) {
            emptyList()
        }
        val entries = LinkedHashMap<String, AppEntry>()
        for (info in resolved) {
            val activityInfo = info.activityInfo ?: continue
            val pkg = activityInfo.packageName ?: continue
            if (pkg.isEmpty() || pkg == packageName || entries.containsKey(pkg)) continue
            val label = try {
                info.loadLabel(pm).toString().trim().ifEmpty { pkg }
            } catch (t: Throwable) {
                pkg
            }
            // Icons load lazily per visible row; loading all upfront is slow.
            entries[pkg] = AppEntry(pkg, label, null)
        }
        val result = entries.values.sortedWith(
            compareBy<AppEntry> { it.label.lowercase(Locale.ROOT) }.thenBy { it.packageName },
        )
        cachedApps.clear()
        cachedApps.addAll(result)
        appsLoaded = true
        return result
    }

    private fun showPerAppPickerDialog(
        apps: List<AppEntry>,
        initialSelected: Set<String>,
        onDone: (Set<String>) -> Unit,
    ) {
        // Open instantly; the app list streams in asynchronously below.
        var allApps: List<AppEntry> = apps
        val selected = LinkedHashSet<String>().apply { addAll(initialSelected) }

        val container = LinearLayout(this)
        container.orientation = LinearLayout.VERTICAL
        container.layoutDirection = Loc.direction()
        container.setPadding(dp(18), dp(6), dp(18), 0)

        val search = makeInput(t("per_app_search"))
        search.isSingleLine = true
        container.addView(
            search,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        val list = ListView(this)
        list.divider = null
        list.dividerHeight = 0
        list.selector = ColorDrawable(Color.TRANSPARENT)
        list.setBackgroundColor(Color.TRANSPARENT)
        container.addView(
            list,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.46f).toInt(),
            ).apply { topMargin = dp(8) },
        )

        val loadingText = textView(t("per_app_loading"), 12f, MUTED)
        loadingText.gravity = Gravity.CENTER
        loadingText.setPadding(0, dp(14), 0, dp(4))
        loadingText.visibility = if (allApps.isEmpty()) View.VISIBLE else View.GONE
        container.addView(loadingText)
        var filtered: List<AppEntry> = allApps
        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = filtered.size
            override fun getItem(position: Int): Any = filtered[position]
            override fun getItemId(position: Int): Long = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val entry = filtered[position]
                val checked = entry.packageName in selected
                val row = LinearLayout(this@MainActivity)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.layoutDirection = Loc.direction()
                row.setPadding(dp(10), dp(7), dp(10), dp(7))
                row.background = rounded(
                    if (checked) ACCENT_TINT else Color.TRANSPARENT,
                    12,
                    if (checked) ACCENT else null,
                )
                val iconView = ImageView(this@MainActivity)
                iconView.tag = entry.packageName
                val cachedIcon = appIconCache.get(entry.packageName)
                if (cachedIcon != null) {
                    iconView.setImageDrawable(cachedIcon)
                } else {
                    if (appIconLoading.add(entry.packageName)) {
                        Thread {
                            val loaded = try { packageManager.getApplicationIcon(entry.packageName) } catch (_: Throwable) { null }
                            if (loaded != null) appIconCache.put(entry.packageName, loaded)
                            appIconLoading.remove(entry.packageName)
                            main.post {
                                if (iconView.tag == entry.packageName && loaded != null) iconView.setImageDrawable(loaded)
                            }
                        }.start()
                    }
                    iconView.setImageResource(R.drawable.ic_brand)
                }
                row.addView(iconView, LinearLayout.LayoutParams(dp(34), dp(34)))

                val column = LinearLayout(this@MainActivity)
                column.orientation = LinearLayout.VERTICAL
                val title = textView(entry.label, 14f, TEXT, 2)
                title.isSingleLine = true
                title.ellipsize = TextUtils.TruncateAt.END
                title.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                column.addView(title)
                val sub = textView(entry.packageName, 10f, MUTED)
                sub.isSingleLine = true
                sub.ellipsize = TextUtils.TruncateAt.END
                sub.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                column.addView(sub)
                row.addView(
                    column,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(10)
                        marginEnd = dp(8)
                    },
                )

                val check = CheckBox(this@MainActivity)
                check.buttonTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(ACCENT, MUTED),
                )
                check.isChecked = checked
                check.isClickable = false
                check.isFocusable = false
                row.addView(check, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
                return row
            }
        }
        list.adapter = adapter

        fun applyFilter(query: String) {
            val q = query.trim().lowercase(Locale.ROOT)
            filtered = if (q.isEmpty()) allApps else allApps.filter {
                it.label.lowercase(Locale.ROOT).contains(q) ||
                    it.packageName.lowercase(Locale.ROOT).contains(q)
            }
            adapter.notifyDataSetChanged()
        }
        applyFilter("")
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                applyFilter(s?.toString().orEmpty())
            }
        })

        val dialog = AlertDialog.Builder(this)
            .setTitle(t("per_app_picker_title"))
            .setView(container)
            .setPositiveButton(t("save"), null)
            .setNegativeButton(t("cancel"), null)
            .create()
        list.setOnItemClickListener { _, _, position, _ ->
            val entry = filtered.getOrNull(position) ?: return@setOnItemClickListener
            if (!selected.remove(entry.packageName)) selected.add(entry.packageName)
            adapter.notifyDataSetChanged()
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                onDone(selected.toSet())
                dialog.dismiss()
            }
        }
        dialog.show()
        styleDialog(dialog)
        if (allApps.isEmpty()) {
            Thread {
                val loaded = loadLaunchableApps()
                main.post {
                    if (isFinishing || isDestroyed || !dialog.isShowing) return@post
                    allApps = loaded
                    loadingText.visibility = View.GONE
                    if (loaded.isEmpty()) loadingText.apply { text = t("per_app_no_apps"); visibility = View.VISIBLE }
                    applyFilter(search.text?.toString().orEmpty())
                }
            }.start()
        }
    }
}

internal class PowerButton(context: Context) : FrameLayout(context) {
    enum class Mode { IDLE, CONNECTING, CONNECTED, DISABLED }

    private val core = PowerCoreView(context)
    private var popAnimator: ValueAnimator? = null

    var mode: Mode = Mode.IDLE
        set(value) {
            if (field == value) return
            field = value
            core.mode = value
            popAnimator?.cancel()
            popAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 360L
                interpolator = DecelerateInterpolator()
                addUpdateListener { core.pop = it.animatedValue as Float }
                start()
            }
        }

    init {
        isClickable = true
        isFocusable = true
        addView(core, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        core.mode = mode
    }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        animate().cancel()
        animate()
            .scaleX(if (pressed) 0.955f else 1f)
            .scaleY(if (pressed) 0.955f else 1f)
            .setDuration(90L)
            .start()
    }

    override fun onDetachedFromWindow() {
        popAnimator?.cancel()
        super.onDetachedFromWindow()
    }
}

internal class PowerCoreView(context: Context) : View(context) {
    var mode: PowerButton.Mode = PowerButton.Mode.IDLE
        set(value) {
            field = value
            invalidate()
        }

    var pop: Float = 0f
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private fun dpf(value: Float): Float = value * density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpf(1f)
        color = Color.parseColor("#F25545")
    }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = dpf(3.6f)
        color = Color.WHITE
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dpf(2.4f)
    }
    private val box = RectF()
    private val ringRect = RectF()
    private val ringPath = Path()
    private val segmentPath = Path()
    private val ringMeasure = PathMeasure()
    private var phase = 0f
    private var phaseAnimator: ValueAnimator? = null

    private fun resume() {
        if (phaseAnimator != null) return
        phaseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1700L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun pause() {
        phaseAnimator?.cancel()
        phaseAnimator = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        resume()
    }

    override fun onDetachedFromWindow() {
        pause()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        canvas.save()
        val scale = 1f + 0.045f * pop
        canvas.scale(scale, scale, cx, cy)

        val inset = dpf(6f)
        box.set(inset, inset, width - inset, height - inset)
        val radius = minOf(box.width(), box.height()) / 2f
        fillPaint.color = when (mode) {
            PowerButton.Mode.CONNECTED,
            PowerButton.Mode.CONNECTING,
            PowerButton.Mode.IDLE,
            -> Color.parseColor("#E02F1F")
            PowerButton.Mode.DISABLED -> Color.parseColor("#5B3330")
        }
        canvas.drawCircle(cx, cy, radius, fillPaint)
        if (mode != PowerButton.Mode.DISABLED) canvas.drawCircle(cx, cy, radius, borderPaint)

        val gr = dpf(20f)
        val glyph = RectF(cx - gr, cy - gr, cx + gr, cy + gr)
        glyphPaint.alpha = if (mode == PowerButton.Mode.DISABLED) 150 else 255
        canvas.drawArc(glyph, -55f, 290f, false, glyphPaint)
        canvas.drawLine(cx, cy - gr * 1.34f, cx, cy - gr * 0.26f, glyphPaint)

        if (mode == PowerButton.Mode.CONNECTING) {
            val ringInset = dpf(2f)
            ringRect.set(ringInset, ringInset, width - ringInset, height - ringInset)
            ringPath.reset()
            ringPath.addCircle(cx, cy, minOf(ringRect.width(), ringRect.height()) / 2f, Path.Direction.CW)
            ringMeasure.setPath(ringPath, false)
            val length = ringMeasure.length
            if (length > 0f) {
                arcPaint.color = Color.argb(55, 224, 47, 31)
                canvas.drawPath(ringPath, arcPaint)
                val segment = length * 0.22f
                val start = phase * length
                val end = start + segment
                segmentPath.reset()
                if (end <= length) {
                    ringMeasure.getSegment(start, end, segmentPath, true)
                } else {
                    ringMeasure.getSegment(start, length, segmentPath, true)
                    ringMeasure.getSegment(0f, end - length, segmentPath, true)
                }
                arcPaint.color = Color.parseColor("#FF8D7D")
                canvas.drawPath(segmentPath, arcPaint)
            }
        }
        canvas.restore()
    }
}

internal class WorldMapView(context: Context) : View(context) {
    private val bitmap: Bitmap? = try {
        BitmapFactory.decodeResource(resources, R.drawable.zb_world_map)
    } catch (_: Throwable) {
        null
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        alpha = 28
        colorFilter = PorterDuffColorFilter(Color.parseColor("#EDEBED"), PorterDuff.Mode.SRC_IN)
    }
    private val src = android.graphics.Rect()
    private val dst = RectF()

    override fun onDraw(canvas: Canvas) {
        val bmp = bitmap ?: return
        if (width <= 0 || height <= 0) return
        val scale = minOf(width / bmp.width.toFloat(), height / bmp.height.toFloat())
        val drawWidth = bmp.width * scale
        val drawHeight = bmp.height * scale
        val left = (width - drawWidth) / 2f
        val top = (height - drawHeight) / 2f
        src.set(0, 0, bmp.width, bmp.height)
        dst.set(left, top, left + drawWidth, top + drawHeight)
        canvas.drawBitmap(bmp, src, dst, paint)
    }
}
