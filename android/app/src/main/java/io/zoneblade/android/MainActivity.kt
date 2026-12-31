package io.zoneblade.android

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.widget.CheckBox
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
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.AlphaAnimation
import android.view.animation.LayoutAnimationController
import android.view.animation.TranslateAnimation
import android.view.animation.AnimationSet
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    companion object {
        private const val REQ_VPN = 1001
        private const val REQ_HUMAN = 1002

        // Design v3 palette (render_v3.py).
        private val BG = Color.parseColor("#0E0608")
        private val BG_TOP = Color.parseColor("#1D0E12")
        private val BG_DEEP = Color.parseColor("#080405")
        private val CARD = Color.parseColor("#1D0E12")
        private val PANEL = CARD
        private val PANEL_ALT = Color.parseColor("#2A151B")
        private val PANEL_HOVER = Color.parseColor("#3A1B21")
        private val INNER = Color.parseColor("#150A0D")
        private val CARD_ACTIVE = Color.parseColor("#3A1B21")
        private val NAV_BG = Color.parseColor("#1A0D10")
        private val TEXT = Color.parseColor("#FFF4F2")
        private val MUTED = Color.parseColor("#C99BA0")
        private val FAINT = Color.parseColor("#96747A")
        private val ACCENT = Color.parseColor("#FF4B4B")
        private val ACCENT_DEEP = Color.parseColor("#D92B3A")
        private val ACCENT_HOT = Color.parseColor("#FF8C7D")
        private val ACCENT_SOFT = Color.parseColor("#FF8C7D")
        private val GREEN = Color.parseColor("#2DD4A0")
        private val DANGER = Color.parseColor("#FF6B75")
        private val WARN = Color.parseColor("#FFC857")
        private val BORDER = Color.parseColor("#40242B")
        private val BORDER_STRONG = Color.argb(133, 255, 107, 100)
        private val ACCENT_TINT = Color.argb(46, 255, 75, 75)
        private val GREEN_TINT = Color.argb(41, 45, 212, 160)
        private val YELLOW_TINT = Color.argb(38, 255, 200, 87)
        private val DIALOG_BG = Color.parseColor("#1B0D11")
    }

    private lateinit var store: SessionStore
    private val work = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private var session: Session? = null
    private var deviceStatus: JSONObject? = null
    private var localError: String = ""
    private var busyText: String = ""
    private var registering = false
    private var refreshingDevice = false
    /** Power was tapped with no usable session: silent device registration
     *  (puzzle, then human check only if the server asks) runs first and the
     *  connection continues automatically once it finishes. No sign-up UI. */
    private var pendingConnectAfterRegister = false
    private var autoRegisterTriedThisTap = false
    private var lastStatusLabel = ""
    private var lastModeIndex = -1
    private var lastRunning = false
    private var country = "GB"
    private var lastFlagCountry = ""
    private var statusPulse: ObjectAnimator? = null

    private lateinit var statusText: TextView
    private lateinit var statusDot: View
    private lateinit var connectButton: PowerButton
    private lateinit var errorText: TextView
    private lateinit var heroHint: TextView
    private lateinit var subtitleIcon: ImageView
    private lateinit var captionRow: LinearLayout
    private lateinit var captionIcon: ImageView
    private lateinit var captionText: TextView
    private var modeChipViews: List<Triple<FrameLayout, ImageView, TextView>> = emptyList()
    private lateinit var locTileIcon: ImageView
    private lateinit var modeIndicator: View
    private lateinit var modeChipsRow: LinearLayout
    private lateinit var locLabel: TextView
    private lateinit var selectedLocationText: TextView
    private lateinit var selectedFlag: ImageView
    private lateinit var featuresList: LinearLayout
    private lateinit var homeContainer: FrameLayout
    private lateinit var settingsContainer: FrameLayout
    private lateinit var homeTab: LinearLayout
    private lateinit var settingsTab: LinearLayout
    private lateinit var homePill: FrameLayout
    private lateinit var settingsPill: FrameLayout
    private lateinit var homeTabIcon: ImageView
    private lateinit var settingsTabIcon: ImageView
    private lateinit var homeTabLabel: TextView
    private lateinit var settingsTabLabel: TextView
    private lateinit var settingsExtra: LinearLayout
    private var settingsBuilt = false
    private var settingsContent: LinearLayout? = null
    private var settingsExtraTarget: LinearLayout? = null
    private var closeSettingsPage: (() -> Boolean)? = null
    private var closeOverlayPage: (() -> Boolean)? = null
    private lateinit var shell: FrameLayout
    private lateinit var homeRoot: LinearLayout
    private lateinit var tabBarView: LinearLayout
    private var navHeightPx = 0
    // System-bar / cutout insets (px), fed by the shell listener in onCreate.
    private var insetTopPx = 0
    private var insetBottomPx = 0
    private var insetLeftPx = 0
    private var insetRightPx = 0

    private data class InsetSpec(
        val view: View,
        val sideDp: Int,
        val topExtraDp: Int,
        val bottomExtraDp: Int,
        val aboveNav: Boolean,
    )

    private val insetSpecs = ArrayList<InsetSpec>()
    @Volatile private var serversStopped = false
    @Volatile private var serversPingFinished = false
    @Volatile private var serversPendingAutoPick = false
    private var lastFeaturesSignature = ""
    private var cachedApps: List<AppEntry>? = null
    private val appIconCache = LruCache<String, Drawable>(128)
    private val appIconLoading = HashSet<String>()
    private var connectAttemptAt = 0L
    private var connectionTimedOut = false
    private var autoConnectTried = false
    private val flagCache = LruCache<String, Bitmap>(32)
    private var connectGeneration = 0

    private data class AppEntry(
        val packageName: String,
        val label: String,
        val icon: Drawable?,
    )

    private val vpnListener: () -> Unit = {
        val running = VpnState.running
        if (running && !lastRunning) refreshDeviceStatus()
        lastRunning = running
        render()
    }

    private fun t(key: String, vararg args: Any): String = Loc.t(key, *args)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SessionStore(this)
        Loc.init(this)
        session = store.session
        country = store.country
        VpnState.reconcileStale()
        ensureCountryAllowed()
        if (!VpnState.running && !VpnState.connecting) VpnState.country = country
        lastRunning = VpnState.running

        window.decorView.layoutDirection = Loc.direction()
        window.setBackgroundDrawable(ColorDrawable(BG))
        // Edge-to-edge (forced on newer Android): bars stay transparent and
        // every surface below pads itself from real WindowInsets, so the
        // header never hides under the status bar and the bottom nav never
        // sits under the phone's navigation bar / gesture area.
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        // Home: exactly the Arman elements, one screen, no scroll.
        val root = LinearLayout(this)
        homeRoot = root
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = Loc.direction()
        root.setBackgroundColor(BG)
        root.setPadding(dp(18), dp(12), dp(18), dp(96))
        homeContainer = FrameLayout(this)
        homeContainer.layoutDirection = Loc.direction()
        homeContainer.addView(root, FrameLayout.LayoutParams(-1, -1))

        shell = FrameLayout(this)
        shell.layoutDirection = Loc.direction()
        shell.setBackgroundColor(BG)
        shell.addView(homeContainer, FrameLayout.LayoutParams(-1, -1))
        settingsContainer = FrameLayout(this)
        settingsContainer.layoutDirection = Loc.direction()
        settingsContainer.setBackgroundColor(BG)
        settingsContainer.visibility = View.GONE
        shell.addView(settingsContainer, FrameLayout.LayoutParams(-1, -1))

        // Bottom nav: full-width bar, hairline on top, selected pill. Its
        // background extends into the system navigation area while the tabs
        // themselves are padded above it by applyInsets().
        val tabBar = LinearLayout(this)
        tabBarView = tabBar
        tabBar.orientation = LinearLayout.VERTICAL
        tabBar.layoutDirection = Loc.direction()
        tabBar.setBackgroundColor(NAV_BG)
        val navHairline = View(this)
        navHairline.setBackgroundColor(BORDER)
        tabBar.addView(navHairline, LinearLayout.LayoutParams(-1, dp(1)))
        val navRow = LinearLayout(this)
        navRow.orientation = LinearLayout.HORIZONTAL
        navRow.layoutDirection = Loc.direction()
        navRow.setPadding(dp(30), dp(8), dp(30), dp(8))
        fun navTab(iconName: String, label: String, index: Int): Triple<LinearLayout, FrameLayout, Pair<ImageView, TextView>> {
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            col.gravity = Gravity.CENTER_HORIZONTAL
            col.isClickable = true
            col.isFocusable = true
            col.setOnClickListener { selectTab(index) }
            val pill = FrameLayout(this)
            val tabIcon = icon(iconName, 22, MUTED)
            pill.addView(tabIcon, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            col.addView(pill, LinearLayout.LayoutParams(dp(76), dp(34)))
            val tabLabel = textView(label, 12.5f, MUTED, weight = 1)
            tabLabel.gravity = Gravity.CENTER
            col.addView(
                tabLabel,
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) },
            )
            navRow.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            return Triple(col, pill, tabIcon to tabLabel)
        }
        val homeNav = navTab("home", t("tab_home"), 0)
        homeTab = homeNav.first; homePill = homeNav.second
        homeTabIcon = homeNav.third.first; homeTabLabel = homeNav.third.second
        val settingsNav = navTab("gear", t("tab_settings"), 1)
        settingsTab = settingsNav.first; settingsPill = settingsNav.second
        settingsTabIcon = settingsNav.third.first; settingsTabLabel = settingsNav.third.second
        tabBar.addView(navRow, LinearLayout.LayoutParams(-1, -2))
        shell.addView(tabBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        tabBar.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val navHeight = bottom - top
            if (navHeight > 0 && navHeight != navHeightPx) {
                navHeightPx = navHeight
                applyInsets()
            }
        }
        // Single source of truth for system-bar padding on every surface.
        shell.setOnApplyWindowInsetsListener { _, insets ->
            val cutout = insets.displayCutout
            insetTopPx = maxOf(insets.stableInsetTop, cutout?.safeInsetTop ?: 0)
            insetBottomPx = maxOf(insets.stableInsetBottom, cutout?.safeInsetBottom ?: 0)
            insetLeftPx = maxOf(insets.stableInsetLeft, cutout?.safeInsetLeft ?: 0)
            insetRightPx = maxOf(insets.stableInsetRight, cutout?.safeInsetRight ?: 0)
            applyInsets()
            insets
        }
        setContentView(shell)
        shell.requestApplyInsets()

        // Header: logo + brand only.
        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        val brand = FrameLayout(this)
        brand.background = rounded(CARD, 11, BORDER)
        val brandIcon = ImageView(this)
        brandIcon.setImageResource(R.drawable.ic_brand)
        brand.addView(brandIcon, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        header.addView(brand, LinearLayout.LayoutParams(dp(40), dp(40)))
        val brandTitle = textView(Loc.brand(), 19f, TEXT, weight = 3)
        brandTitle.layoutDirection = View.LAYOUT_DIRECTION_LTR
        header.addView(
            brandTitle,
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) },
        )
        root.addView(header, LinearLayout.LayoutParams(-1, -2))

        // Hero: world map + rings behind the 172dp power button.
        val hero = FrameLayout(this)
        hero.addView(WorldMapView(this), FrameLayout.LayoutParams(-1, -1))
        hero.addView(RingsView(this), FrameLayout.LayoutParams(-1, -1))
        connectButton = PowerButton(this)
        connectButton.setOnClickListener { onConnectClicked() }
        hero.addView(
            connectButton,
            FrameLayout.LayoutParams(dp(160), dp(160), Gravity.CENTER),
        )
        // Shrink the power button on short screens so home never scrolls.
        hero.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val available = bottom - top
            if (available > 0) {
                val size = minOf(dp(160), maxOf(dp(104), available - dp(6)))
                val lp = connectButton.layoutParams as FrameLayout.LayoutParams
                if (lp.width != size) {
                    lp.width = size; lp.height = size
                    connectButton.layoutParams = lp
                }
            }
        }
        root.addView(hero, LinearLayout.LayoutParams(-1, 0, 1f))

        // State title + dot, subtitle with icon, error line.
        val statusRow = LinearLayout(this)
        statusRow.orientation = LinearLayout.HORIZONTAL
        statusRow.gravity = Gravity.CENTER
        statusDot = View(this)
        statusDot.background = oval(FAINT)
        statusRow.addView(
            statusDot,
            LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(9) },
        )
        statusText = textView(t("state_off"), 30f, TEXT, weight = 3)
        statusText.maxLines = 2
        statusText.gravity = Gravity.CENTER
        statusRow.addView(statusText)
        root.addView(statusRow, LinearLayout.LayoutParams(-1, -2))

        val subtitleRow = LinearLayout(this)
        subtitleRow.orientation = LinearLayout.HORIZONTAL
        subtitleRow.gravity = Gravity.CENTER
        subtitleIcon = icon("power", 17, MUTED)
        subtitleRow.addView(subtitleIcon)
        heroHint = textView("", 13.5f, MUTED, weight = 1)
        heroHint.maxLines = 2
        heroHint.gravity = Gravity.CENTER
        heroHint.setLineSpacing(0f, 1.15f)
        subtitleRow.addView(
            heroHint,
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(7) },
        )
        root.addView(
            subtitleRow,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) },
        )

        errorText = textView("", 13f, DANGER)
        errorText.gravity = Gravity.CENTER
        errorText.maxLines = 2
        errorText.ellipsize = TextUtils.TruncateAt.END
        errorText.setLineSpacing(0f, 1.15f)
        errorText.visibility = View.GONE
        root.addView(
            errorText,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) },
        )

        // Segmented mode selector with a sliding indicator.
        val modeRow = FrameLayout(this)
        modeRow.layoutDirection = Loc.direction()
        modeRow.background = rounded(CARD, 28, BORDER)
        modeIndicator = View(this)
        modeIndicator.alpha = 0f // shown once positioned under the active chip
        modeIndicator.background = rounded(CARD_ACTIVE, 23, BORDER)
        modeRow.addView(
            modeIndicator,
            FrameLayout.LayoutParams(dp(80), dp(46), Gravity.LEFT or Gravity.CENTER_VERTICAL)
                .apply { leftMargin = dp(5) },
        )
        val modeChips = LinearLayout(this)
        modeChipsRow = modeChips
        modeChips.orientation = LinearLayout.HORIZONTAL
        modeChips.layoutDirection = Loc.direction()
        modeChips.setPadding(dp(5), dp(5), dp(5), dp(5))
        modeRow.addView(modeChips, FrameLayout.LayoutParams(-1, -2))
        val chips = ArrayList<Triple<FrameLayout, ImageView, TextView>>()
        fun modeChip(iconName: String, label: String, weight: Float = 1f, action: () -> Unit) {
            val chip = FrameLayout(this)
            chip.isClickable = true
            chip.isFocusable = true
            chip.setOnClickListener { action() }
            val inner = LinearLayout(this)
            inner.orientation = LinearLayout.HORIZONTAL
            inner.gravity = Gravity.CENTER
            inner.setPadding(dp(6), dp(2), dp(6), dp(2))
            val chipIcon = icon(iconName, 17, MUTED)
            inner.addView(chipIcon)
            val chipLabel = textView(label, 12.5f, MUTED, weight = 1)
            chipLabel.maxLines = 2
            chipLabel.gravity = Gravity.CENTER
            chipLabel.setLineSpacing(0f, 1.1f)
            inner.addView(
                chipLabel,
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) },
            )
            chip.addView(inner, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            chips.add(Triple(chip, chipIcon, chipLabel))
            modeChips.addView(chip, LinearLayout.LayoutParams(0, dp(46), weight))
        }
        modeChip("globe", t("mode_all_apps")) {
            store.proxyServerMode = false
            if (store.perAppMode != PER_APP_OFF) {
                store.perAppMode = PER_APP_OFF; reloadVpnIfRunning()
            } else render()
        }
        modeChip("split", t("mode_selected_apps"), 1.3f) {
            showPerAppPickerDialog(cachedApps ?: emptyList(), store.perAppPackages) { updated ->
                if (updated.isNotEmpty()) {
                    store.proxyServerMode = false
                    store.perAppPackages = updated
                    store.perAppMode = PER_APP_ONLY
                    reloadVpnIfRunning()
                }
                render()
            }
        }
        modeChip("tunnel", t("mode_proxy"), 0.85f) { showProxyServerDialog() }
        modeChipViews = chips
        root.addView(
            modeRow,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) },
        )

        // Caption row under the segmented control. No sign-up / register
        // action anywhere: tapping power prepares the device silently.
        captionRow = LinearLayout(this)
        captionRow.orientation = LinearLayout.HORIZONTAL
        captionRow.gravity = Gravity.CENTER
        captionIcon = icon("shield_check", 17, MUTED)
        captionRow.addView(captionIcon)
        captionText = textView("", 13f, MUTED)
        captionText.maxLines = 2
        captionText.gravity = Gravity.CENTER
        captionText.setLineSpacing(0f, 1.15f)
        captionRow.addView(
            captionText,
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) },
        )
        root.addView(
            captionRow,
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(10)
                bottomMargin = dp(10)
            },
        )

        // Location card.
        val locationCard = LinearLayout(this)
        locationCard.orientation = LinearLayout.HORIZONTAL
        locationCard.gravity = Gravity.CENTER_VERTICAL
        locationCard.setPadding(dp(16), dp(14), dp(16), dp(14))
        locationCard.background = pressable(rounded(CARD, 24, BORDER))
        locationCard.isClickable = true
        locationCard.setOnClickListener { showLocationPicker() }
        pressScale(locationCard)
        val locTile = FrameLayout(this)
        locTile.background = rounded(CARD_ACTIVE, 14, BORDER)
        locTileIcon = icon("bolt", 28, ACCENT_SOFT)
        locTile.addView(locTileIcon, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        selectedFlag = ImageView(this)
        selectedFlag.scaleType = ImageView.ScaleType.FIT_CENTER
        selectedFlag.visibility = View.GONE
        locTile.addView(selectedFlag, FrameLayout.LayoutParams(dp(38), dp(29), Gravity.CENTER))
        locationCard.addView(locTile, LinearLayout.LayoutParams(dp(50), dp(50)))
        val locCol = LinearLayout(this)
        locCol.orientation = LinearLayout.VERTICAL
        locLabel = textView(t("location_label"), 12.5f, MUTED)
        locCol.addView(locLabel)
        selectedLocationText = textView("", 17f, TEXT, weight = 2)
        selectedLocationText.maxLines = 2
        selectedLocationText.setLineSpacing(0f, 1.12f)
        locCol.addView(
            selectedLocationText,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) },
        )
        locationCard.addView(
            locCol,
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) },
        )
        locationCard.addView(chevron())
        root.addView(locationCard, LinearLayout.LayoutParams(-1, -2))

        // Traffic card.
        val trafficCard = LinearLayout(this)
        trafficCard.orientation = LinearLayout.HORIZONTAL
        trafficCard.gravity = Gravity.CENTER_VERTICAL
        trafficCard.setPadding(dp(16), dp(14), dp(16), dp(14))
        trafficCard.background = pressable(rounded(CARD, 24, BORDER))
        trafficCard.isClickable = true
        trafficCard.setOnClickListener { selectTab(1) }
        pressScale(trafficCard)
        val infinity = textView("∞", 20f, ACCENT_SOFT, weight = 2)
        infinity.gravity = Gravity.CENTER
        infinity.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
            setStroke(dp(4), ACCENT_SOFT)
        }
        trafficCard.addView(infinity, LinearLayout.LayoutParams(dp(50), dp(50)))
        val trafficCol = LinearLayout(this)
        trafficCol.orientation = LinearLayout.VERTICAL
        trafficCol.addView(textView(t("traffic_label"), 12.5f, MUTED))
        trafficCol.addView(
            textView(t("traffic_unlimited"), 17f, TEXT, weight = 2),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) },
        )
        trafficCard.addView(
            trafficCol,
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) },
        )
        trafficCard.addView(chevron())
        root.addView(
            trafficCard,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) },
        )

        // Guide / features cards live in Settings, not on home.
        settingsExtra = LinearLayout(this)
        settingsExtra.orientation = LinearLayout.VERTICAL
        settingsExtra.layoutDirection = Loc.direction()

        // -----------------------------------------------------------------
        // Quick guide card
        val guideCard = card()
        guideCard.addView(sectionHeader("shield_check", t("guide_title"), t("guide_subtitle")))
        val steps = listOf(
            Triple(t("guide_step1_title"), t("guide_step1_desc"), "1"),
            Triple(t("guide_step2_title"), t("guide_step2_desc", Countries.free.size), "2"),
            Triple(t("guide_step3_title"), t("guide_step3_desc"), "3"),
        )
        for ((index, step) in steps.withIndex()) {
            val row = guideStep(step.third, step.first, step.second)
            guideCard.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = if (index == 0) dp(14) else dp(12) },
            )
        }
        val openGuide = makeButton(t("guide_open"), false)
        openGuide.setOnClickListener { showGuideDialog(false) }
        guideCard.addView(
            openGuide,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50),
            ).apply { topMargin = dp(16) },
        )
        settingsExtra.addView(guideCard, cardParams(14))

        // -----------------------------------------------------------------
        // VPN features card
        val featuresCard = card()
        featuresCard.addView(sectionHeader("sliders", t("features_title"), t("features_subtitle")))
        featuresList = LinearLayout(this)
        featuresList.orientation = LinearLayout.VERTICAL
        featuresList.layoutDirection = Loc.direction()
        featuresCard.addView(
            featuresList,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) },
        )
        val configureFeatures = makeButton(t("features_configure"), false)
        configureFeatures.setOnClickListener { selectTab(1) }
        featuresCard.addView(
            configureFeatures,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(50),
            ).apply { topMargin = dp(14) },
        )
        settingsExtra.addView(featuresCard, cardParams(14))

        val footer = LinearLayout(this)
        footer.orientation = LinearLayout.VERTICAL
        footer.setPadding(dp(6), dp(22), dp(6), dp(6))
        val footerSlogan = textView(Loc.brand() + " · " + t("slogan"), 13f, ACCENT_SOFT, weight = 2)
        footerSlogan.gravity = Gravity.CENTER
        footer.addView(footerSlogan)
        val footerNote = textView(
            t(
                "footer_note",
                Countries.free.joinToString(if (Loc.isRtl()) "، " else ", ") { Countries.name(it) },
            ),
            12.5f,
            MUTED,
        )
        footerNote.setPadding(0, dp(8), 0, 0)
        footerNote.gravity = Gravity.CENTER
        footerNote.setLineSpacing(0f, 1.2f)
        footer.addView(footerNote)
        settingsExtra.addView(footer)

        VpnState.addListener(vpnListener)
        selectTab(0)
        render()
        staggerIn(homeRoot, baseDelayMs = 30L, stepMs = 55L)
        maybeAutoConnect(savedInstanceState == null)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (closeOverlayPage?.invoke() == true) return
        if (closeSettingsPage?.invoke() == true) return
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        store = SessionStore(this)
        session = store.session
        VpnState.reconcileStale()
        country = if (VpnState.running || VpnState.connecting) VpnState.country else store.country
        ensureCountryAllowed()
        render()
        refreshDeviceStatus()
    }

    override fun onDestroy() {
        VpnState.removeListener(vpnListener)
        statusPulse?.cancel()
        statusPulse = null
        main.removeCallbacksAndMessages(null)
        work.shutdownNow()
        super.onDestroy()
    }

    // ---------------------------------------------------------------------
    // View helpers


    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        } catch (t: Throwable) {
            localError = t.message ?: url
            render()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun rounded(fill: Int, radiusDp: Int, strokeColor: Int? = null, strokeDp: Int = 1): GradientDrawable {
        val drawable = GradientDrawable()
        drawable.shape = GradientDrawable.RECTANGLE
        drawable.setColor(fill)
        drawable.cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != null) drawable.setStroke(dp(strokeDp), strokeColor)
        return drawable
    }

    private fun gradient(
        colors: IntArray,
        radiusDp: Int,
        strokeColor: Int? = null,
        strokeDp: Int = 1,
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR,
    ): GradientDrawable {
        val drawable = GradientDrawable(orientation, colors)
        drawable.shape = GradientDrawable.RECTANGLE
        drawable.cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != null) drawable.setStroke(dp(strokeDp), strokeColor)
        return drawable
    }

    private fun oval(fill: Int): GradientDrawable {
        val drawable = GradientDrawable()
        drawable.shape = GradientDrawable.OVAL
        drawable.setColor(fill)
        return drawable
    }

    private fun pressable(background: Drawable, rippleColor: Int = 0x33FF8C7D): Drawable =
        RippleDrawable(ColorStateList.valueOf(rippleColor), background, null)

    /** Smooth entrance: fade + slide, used for tabs, pages and overlays. */
    private fun animateIn(
        view: View,
        fromYdp: Int = 14,
        fromXdp: Int = 0,
        delayMs: Long = 0L,
        durationMs: Long = 280L,
    ) {
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = dp(fromYdp).toFloat()
        view.translationX = dp(fromXdp).toFloat()
        view.animate().alpha(1f).translationY(0f).translationX(0f)
            .setStartDelay(delayMs)
            .setDuration(durationMs)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
    }

    /** Card entrance stagger: children fade/slide in one after another. */
    private fun staggerIn(
        container: ViewGroup,
        baseDelayMs: Long = 0L,
        stepMs: Long = 45L,
        fromYdp: Int = 16,
    ) {
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child.visibility == View.GONE) continue
            animateIn(child, fromYdp = fromYdp, delayMs = baseDelayMs + i * stepMs)
        }
    }

    /** Fade/slide a full-screen overlay out, then detach it. */
    private fun animateOut(view: View, onDone: () -> Unit) {
        view.animate().cancel()
        view.animate().alpha(0f).translationY(dp(18).toFloat())
            .setDuration(180L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                (view.parent as? ViewGroup)?.removeView(view)
                view.alpha = 1f
                view.translationY = 0f
                onDone()
            }
            .start()
    }

    /** Row entrance animation for ListViews (countries, apps). */
    private fun listEntrance(list: ListView) {
        val set = AnimationSet(true)
        set.addAnimation(AlphaAnimation(0f, 1f))
        set.addAnimation(
            TranslateAnimation(0f, 0f, dp(14).toFloat(), 0f),
        )
        set.duration = 260L
        set.interpolator = DecelerateInterpolator(1.5f)
        list.layoutAnimation = LayoutAnimationController(set, 0.06f)
    }

    /**
     * Pad every surface from the real system-bar / cutout insets: header
     * below the status bar, content above the bottom nav, and the bottom
     * nav's own tabs above the phone navigation bar. Called whenever the
     * insets or the nav height change; safe before views exist.
     */
    private fun applyInsets() {
        if (!::homeRoot.isInitialized) return
        homeRoot.setPadding(
            dp(18) + insetLeftPx,
            insetTopPx + dp(12),
            dp(18) + insetRightPx,
            navHeightPx + dp(14),
        )
        if (::tabBarView.isInitialized) {
            tabBarView.setPadding(insetLeftPx, 0, insetRightPx, insetBottomPx)
        }
        if (::settingsContainer.isInitialized) {
            settingsContainer.setPadding(
                insetLeftPx, insetTopPx, insetRightPx, navHeightPx,
            )
        }
        val iterator = insetSpecs.iterator()
        while (iterator.hasNext()) {
            val spec = iterator.next()
            if (spec.view.parent == null && spec.view !== shell) {
                // Detached overlay; stop tracking it.
                if (!spec.view.isAttachedToWindow) {
                    iterator.remove()
                    continue
                }
            }
            spec.view.setPadding(
                dp(spec.sideDp) + insetLeftPx,
                insetTopPx + dp(spec.topExtraDp),
                dp(spec.sideDp) + insetRightPx,
                (if (spec.aboveNav) 0 else insetBottomPx) + dp(spec.bottomExtraDp),
            )
            if (spec.aboveNav) {
                val lp = spec.view.layoutParams as? FrameLayout.LayoutParams
                if (lp != null && lp.bottomMargin != navHeightPx) {
                    lp.bottomMargin = navHeightPx
                    spec.view.layoutParams = lp
                }
            }
        }
    }

    /** Register a full-screen overlay for inset padding (top + bottom). */
    private fun registerInsets(
        view: View,
        sideDp: Int = 18,
        topExtraDp: Int = 8,
        bottomExtraDp: Int = 16,
        aboveNav: Boolean = false,
    ) {
        insetSpecs.removeAll { it.view === view }
        insetSpecs.add(InsetSpec(view, sideDp, topExtraDp, bottomExtraDp, aboveNav))
        applyInsets()
    }

    private fun pressScale(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.985f).scaleY(0.985f).setDuration(80L).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(140L)
                        .setInterpolator(DecelerateInterpolator()).start()
            }
            false
        }
    }

    private fun textView(
        text: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
        weight: Int = -1,
    ): TextView {
        val view = TextView(this)
        view.text = text
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        view.setTextColor(color)
        val resolvedWeight = if (weight >= 0) weight else if (bold) 2 else 0
        view.typeface = when (resolvedWeight) {
            1 -> Fonts.medium(this)
            2 -> Fonts.bold(this)
            3 -> Fonts.black(this)
            else -> Fonts.regular(this)
        }
        view.includeFontPadding = true
        view.setLineSpacing(0f, 1.12f)
        return view
    }

    private fun icon(name: String, sizeDp: Int, tint: Int): ImageView {
        val view = ImageView(this)
        val res = resources.getIdentifier("zb_ic_$name", "drawable", packageName)
        if (res != 0) view.setImageResource(res)
        view.scaleType = ImageView.ScaleType.FIT_CENTER
        view.setColorFilter(tint)
        view.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        return view
    }

    private fun iconTile(name: String, sizeDp: Int, iconDp: Int, tint: Int, fill: Int): FrameLayout {
        val tile = FrameLayout(this)
        tile.background = rounded(fill, 14, BORDER)
        tile.addView(icon(name, iconDp, tint), FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER))
        tile.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        return tile
    }

    private fun iconButton(name: String, tint: Int, onClick: () -> Unit): FrameLayout {
        val button = FrameLayout(this)
        button.background = pressable(rounded(PANEL_ALT, 14, BORDER))
        button.isClickable = true
        button.isFocusable = true
        button.setOnClickListener { onClick() }
        button.addView(icon(name, 18, tint), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        button.layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        return button
    }

    private fun sectionHeader(iconName: String, title: String, subtitle: String): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(iconTile(iconName, 42, 21, ACCENT_SOFT, CARD_ACTIVE))
        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.addView(textView(title, 15.5f, TEXT, weight = 2))
        val sub = textView(subtitle, 12.5f, MUTED)
        sub.maxLines = 2
        sub.setLineSpacing(0f, 1.15f)
        column.addView(
            sub,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) },
        )
        row.addView(
            column,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(13)
                marginEnd = dp(8)
            },
        )
        return row
    }

    private fun guideStep(number: String, title: String, desc: String): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val badge = textView(number, 13f, Color.WHITE, weight = 2)
        badge.gravity = Gravity.CENTER
        badge.background = gradient(intArrayOf(ACCENT, ACCENT_DEEP), 16)
        row.addView(badge, LinearLayout.LayoutParams(dp(32), dp(32)))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.addView(textView(title, 14.5f, TEXT, weight = 2))
        val detail = textView(desc, 13f, MUTED)
        detail.setLineSpacing(0f, 1.22f)
        col.addView(
            detail,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(2) },
        )
        row.addView(
            col,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(13) },
        )
        return row
    }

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

    private fun setFlag(view: ImageView, code: String) {
        val bitmap = loadFlag(code)
        if (bitmap != null) view.setImageBitmap(bitmap) else view.setImageDrawable(null)
    }

    private fun flagView(code: String, widthDp: Int): ImageView {
        val view = ImageView(this)
        view.scaleType = ImageView.ScaleType.FIT_CENTER
        setFlag(view, code)
        view.layoutParams = LinearLayout.LayoutParams(dp(widthDp), dp((widthDp * 0.75f).toInt()))
        return view
    }

    private fun card(): LinearLayout {
        val view = LinearLayout(this)
        view.orientation = LinearLayout.VERTICAL
        view.setPadding(dp(18), dp(16), dp(18), dp(16))
        view.background = rounded(CARD, 20, BORDER)
        return view
    }

    private fun cardParams(top: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(top) }

    private fun makeButton(text: String, primary: Boolean): Button {
        val button = Button(this)
        button.text = text
        button.isAllCaps = false
        button.maxLines = 2
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (primary) 15f else 14f)
        button.setTextColor(if (primary) Color.WHITE else TEXT)
        button.typeface = Fonts.bold(this)
        if (primary) {
            button.background = pressable(
                gradient(
                    intArrayOf(ACCENT, ACCENT_DEEP),
                    14,
                    BORDER_STRONG,
                ),
            )
        } else {
            button.background = pressable(rounded(PANEL_ALT, 14, BORDER))
        }
        button.stateListAnimator = null
        button.minHeight = 0
        button.minimumHeight = 0
        button.minWidth = 0
        button.minimumWidth = 0
        button.setPadding(dp(18), dp(6), dp(18), dp(6))
        button.gravity = Gravity.CENTER
        button.includeFontPadding = true
        return button
    }

    private fun weightedParams(start: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, dp(52), 1f).apply {
            if (start != 0) marginStart = dp(start)
        }

    private fun styleRadio(button: RadioButton) {
        button.typeface = Fonts.medium(this)
        button.setTextColor(TEXT)
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        button.includeFontPadding = true
        button.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        button.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        button.buttonTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(ACCENT, FAINT),
        )
    }

    private fun styleSwitch(sw: Switch) {
        sw.typeface = Fonts.medium(this)
        sw.setTextColor(TEXT)
        sw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        sw.showText = false
        sw.text = null
        sw.switchMinWidth = dp(44)
        sw.thumbTextPadding = 0
        sw.setPadding(0, 0, 0, 0)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        sw.thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, Color.parseColor("#D8C4C7")))
        sw.trackTintList = ColorStateList(
            states,
            intArrayOf(ACCENT, Color.parseColor("#332025")),
        )
    }

    private fun styleDialog(dialog: AlertDialog) {
        val decor = dialog.window?.decorView ?: return
        decor.layoutDirection = Loc.direction()
        val alertTitleId = resources.getIdentifier("alertTitle", "id", "android")
        fun apply(view: View) {
            when (view) {
                is Button -> view.typeface = Fonts.bold(this)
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
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) apply(view.getChildAt(i))
            }
        }
        apply(decor)
        decor.alpha = 0f
        decor.animate().alpha(1f).setDuration(170).start()
    }

    private fun makeInput(hint: String, multiline: Boolean = false): EditText {
        val field = EditText(this)
        field.hint = hint
        field.setTextColor(TEXT)
        field.setHintTextColor(MUTED)
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        field.typeface = Fonts.regular(this)
        field.background = rounded(INNER, 14, BORDER)
        field.setPadding(dp(16), dp(14), dp(16), dp(14))
        field.includeFontPadding = true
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


    private fun setIcon(view: ImageView, name: String, tint: Int) {
        val res = resources.getIdentifier("zb_ic_$name", "drawable", packageName)
        if (res != 0) view.setImageResource(res)
        view.setColorFilter(tint)
    }

    private fun chevron(): TextView {
        val view = textView(if (Loc.isRtl()) "‹" else "›", 22f, FAINT)
        view.gravity = Gravity.CENTER
        return view
    }

    /** Search field with a leading icon. [outlined] is the v3 settings
     *  style: transparent fill, FAINT outline, radius 10, bare TEXT icon. */
    private fun searchField(hint: String, outlined: Boolean = false): Pair<FrameLayout, EditText> {
        val wrap = FrameLayout(this)
        wrap.layoutDirection = Loc.direction()
        val field = makeInput(hint)
        field.isSingleLine = true
        if (outlined) {
            field.background = rounded(BG, 10, FAINT)
            field.setHintTextColor(MUTED)
            field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        }
        field.setPadding(dp(46), dp(13), dp(16), dp(13))
        if (Loc.isRtl()) field.setPadding(dp(16), dp(13), dp(46), dp(13))
        if (outlined && Loc.isRtl()) field.setPadding(dp(16), dp(13), dp(56), dp(13))
        if (outlined && !Loc.isRtl()) field.setPadding(dp(56), dp(13), dp(16), dp(13))
        wrap.addView(field, FrameLayout.LayoutParams(-1, -1))
        val searchIcon = icon("search", if (outlined) 22 else 18, if (outlined) TEXT else MUTED)
        wrap.addView(
            searchIcon,
            FrameLayout.LayoutParams(
                dp(if (outlined) 22 else 18), dp(if (outlined) 22 else 18),
                Gravity.CENTER_VERTICAL or Gravity.START,
            ).apply { marginStart = dp(if (outlined) 16 else 14) },
        )
        return wrap to field
    }

    /** Wrap a settings control block in a grouped card surface. */
    private fun panel(view: View, padDp: Int = 18) {
        view.background = rounded(CARD, 20, BORDER)
        view.setPadding(dp(padDp), dp(10), dp(padDp), dp(10))
    }


    // ---------------------------------------------------------------------
    // Design v3 grouped-card helpers (render_v3.py geometry)

    /** UI-only preferences (relay, kill-switch, …) in the same prefs file
     *  SessionStore uses, without touching Session.kt. */
    private fun uiPrefs() = getSharedPreferences("zoneblade_prefs", Context.MODE_PRIVATE)
    private fun prefBool(key: String, def: Boolean): Boolean = uiPrefs().getBoolean(key, def)
    private fun setPrefBool(key: String, value: Boolean) {
        uiPrefs().edit().putBoolean(key, value).apply()
    }
    private fun prefString(key: String): String = uiPrefs().getString(key, "") ?: ""
    private fun setPrefString(key: String, value: String) {
        uiPrefs().edit().putString(key, value).apply()
    }

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "0.2.0"
    } catch (_: Throwable) {
        "1.0.0"
    }

    /** Persian digits for version strings in RTL, as in the renders. */
    private fun faDigits(raw: String): String {
        if (!Loc.isRtl()) return raw
        val digits = "۰۱۲۳۴۵۶۷۸۹"
        return raw.map { ch ->
            when {
                ch.isDigit() -> digits[ch - '0']
                ch == '.' -> '٫'
                else -> ch
            }
        }.joinToString("")
    }

    /** Group label: SOFT, bold 15, 34dp block above its card. */
    private fun groupLabel(text: String): TextView {
        val label = textView(text, 14f, ACCENT_SOFT, weight = 2)
        label.setPadding(dp(2), 0, dp(2), dp(8))
        return label
    }

    private fun groupedCard(): LinearLayout {
        val cardView = LinearLayout(this)
        cardView.orientation = LinearLayout.VERTICAL
        cardView.layoutDirection = Loc.direction()
        cardView.background = rounded(CARD, 20, BORDER)
        cardView.clipToOutline = true
        return cardView
    }

    private fun cardDivider(): View {
        val divider = View(this)
        divider.setBackgroundColor(BORDER)
        divider.layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply {
            marginStart = dp(64)
            marginEnd = dp(24)
        }
        return divider
    }

    /** One grouped-card row: bare TEXT icon, label (+sub), trailing control. */
    private fun cardRow(
        iconName: String,
        label: String,
        sub: String? = null,
        danger: Boolean = false,
        heightDp: Int = 66,
        trailing: View? = null,
        action: (() -> Unit)? = null,
    ): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.layoutDirection = Loc.direction()
        row.setPadding(dp(18), dp(6), dp(16), dp(6))
        if (action != null) {
            row.isClickable = true
            row.isFocusable = true
            row.background = pressable(ColorDrawable(Color.TRANSPARENT))
            row.setOnClickListener { action() }
            pressScale(row)
        }
        row.addView(icon(iconName, 23, if (danger) DANGER else TEXT))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val labelView = textView(
            label,
            if (sub != null) 15.5f else 16f,
            if (danger) DANGER else TEXT,
            weight = if (sub != null) 1 else 0,
        )
        labelView.maxLines = 2
        labelView.setLineSpacing(0f, 1.12f)
        labelView.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        col.addView(labelView)
        if (sub != null) {
            val subView = textView(sub, 12.5f, MUTED)
            subView.maxLines = 2
            subView.setLineSpacing(0f, 1.15f)
            subView.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            col.addView(subView, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        }
        row.addView(
            col,
            LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(14)
                marginEnd = dp(10)
            },
        )
        if (trailing != null) row.addView(trailing)
        row.minimumHeight = dp(heightDp)
        row.layoutParams = LinearLayout.LayoutParams(-1, -2)
        return row
    }

    private fun addCardRow(cardView: LinearLayout, row: View) {
        if (cardView.childCount > 0) cardView.addView(cardDivider())
        cardView.addView(row)
    }

    private fun chevronView(danger: Boolean = false): TextView {
        val view = textView(if (Loc.isRtl()) "‹" else "›", 20f, if (danger) DANGER else FAINT)
        view.gravity = Gravity.CENTER
        view.setPadding(dp(4), 0, dp(4), 0)
        return view
    }

    /** Clean switch: no ON/OFF text, accent track, white thumb. */
    private fun switchView(checked: Boolean, onChange: (Boolean) -> Unit): Switch {
        val sw = Switch(this)
        styleSwitch(sw)
        sw.isChecked = checked
        sw.setPadding(0, 0, 0, 0)
        sw.setOnCheckedChangeListener { _, value -> onChange(value) }
        return sw
    }

    /** Radio: 22dp ring, accent when selected, 11dp dot. */
    private fun radioView(selected: Boolean): FrameLayout {
        val wrap = FrameLayout(this)
        wrap.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
            setStroke(dp(2), if (selected) ACCENT else FAINT)
        }
        if (selected) {
            val dot = View(this)
            dot.background = oval(ACCENT)
            wrap.addView(dot, FrameLayout.LayoutParams(dp(11), dp(11), Gravity.CENTER))
            dot.scaleX = 0.4f
            dot.scaleY = 0.4f
            dot.animate().scaleX(1f).scaleY(1f).setDuration(220L)
                .setInterpolator(DecelerateInterpolator(2f)).start()
        }
        wrap.layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
        return wrap
    }

    /** Subpage header: bare back arrow at start side + title 25 beside it. */
    private fun backHeader(title: String, onBack: () -> Unit): LinearLayout {
        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.layoutDirection = Loc.direction()
        header.setPadding(dp(4), dp(10), dp(6), dp(8))
        val back = FrameLayout(this)
        back.isClickable = true
        back.isFocusable = true
        back.background = pressable(rounded(Color.TRANSPARENT, 12))
        back.setOnClickListener { onBack() }
        val arrow = icon("arrow_back", 24, TEXT)
        if (!Loc.isRtl()) arrow.rotation = 180f
        back.addView(arrow, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        header.addView(back, LinearLayout.LayoutParams(dp(46), dp(46)))
        val titleView = textView(title, 23f, TEXT, weight = 1)
        titleView.maxLines = 2
        header.addView(
            titleView,
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) },
        )
        return header
    }

    /** Primary save button: 54dp, radius 16, solid accent, check icon. */
    private fun primarySaveButton(label: String, action: () -> Unit): Button {
        val button = Button(this)
        button.text = label
        button.isAllCaps = false
        button.maxLines = 2
        button.includeFontPadding = true
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        button.setTextColor(Color.WHITE)
        button.typeface = Fonts.bold(this)
        button.background = pressable(rounded(ACCENT, 16))
        button.stateListAnimator = null
        button.minHeight = 0
        button.minimumHeight = 0
        val checkRes = resources.getIdentifier("zb_ic_check", "drawable", packageName)
        if (checkRes != 0) {
            val drawable = resources.getDrawable(checkRes, theme)?.mutate()
            drawable?.setTint(Color.WHITE)
            drawable?.setBounds(0, 0, dp(16), dp(16))
            button.setCompoundDrawablesRelative(drawable, null, null, null)
            button.compoundDrawablePadding = dp(6)
            button.setPadding(dp(20), 0, dp(20), 0)
            button.gravity = Gravity.CENTER
        }
        button.setOnClickListener { action() }
        button.layoutParams = LinearLayout.LayoutParams(-1, dp(56))
        return button
    }

    /** Warning strip: INNER radius 14, warn shield, muted text. */
    private fun warningBar(text: String): LinearLayout {
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.layoutDirection = Loc.direction()
        bar.setPadding(dp(16), dp(14), dp(16), dp(14))
        bar.background = rounded(INNER, 16, BORDER)
        bar.addView(icon("shield", 22, WARN))
        val label = textView(text, 13f, MUTED)
        label.setLineSpacing(0f, 1.22f)
        bar.addView(
            label,
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) },
        )
        return bar
    }

    /** LTR text field in an INNER radius-12 box with an end-side icon. */
    private fun boxedInput(hint: String, iconName: String, initial: String): Pair<FrameLayout, EditText> {
        val wrap = FrameLayout(this)
        wrap.layoutDirection = Loc.direction()
        wrap.background = rounded(INNER, 12, BORDER)
        val field = EditText(this)
        field.hint = hint
        field.setText(initial)
        field.setTextColor(TEXT)
        field.setHintTextColor(FAINT)
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        field.includeFontPadding = true
        field.typeface = Fonts.medium(this)
        field.background = null
        field.isSingleLine = true
        field.ellipsize = TextUtils.TruncateAt.END
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        field.layoutDirection = View.LAYOUT_DIRECTION_LTR
        field.textDirection = View.TEXT_DIRECTION_LTR
        field.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        field.setPadding(dp(16), 0, dp(58), 0)
        wrap.addView(field, FrameLayout.LayoutParams(-1, -1))
        wrap.addView(
            icon(iconName, 22, MUTED),
            FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER_VERTICAL or Gravity.END)
                .apply { marginEnd = dp(14) },
        )
        wrap.layoutParams = LinearLayout.LayoutParams(-1, dp(58))
        return wrap to field
    }

    private fun toastSaved() {
        Toast.makeText(this, t("saved_toast"), Toast.LENGTH_SHORT).show()
    }

    private fun updateStatusPulse(active: Boolean) {
        if (active) {
            if (statusPulse == null) {
                statusPulse = ObjectAnimator.ofPropertyValuesHolder(
                    statusDot,
                    PropertyValuesHolder.ofFloat(View.ALPHA, 1f, 0.35f),
                    PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 0.82f),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 0.82f),
                ).apply {
                    duration = 820L
                    repeatCount = ObjectAnimator.INFINITE
                    repeatMode = ObjectAnimator.REVERSE
                    interpolator = LinearInterpolator()
                }
                statusPulse?.start()
            }
        } else {
            statusPulse?.cancel()
            statusPulse = null
            statusDot.alpha = 1f
            statusDot.scaleX = 1f
            statusDot.scaleY = 1f
        }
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
        if (VpnState.running || VpnState.connecting) return
        // Only the free countries are offered; anything else (e.g. a country
        // stored by an older build) falls back to a free one.
        if (!Countries.isFree(country)) {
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
        // Per-app "only" mode bypasses our own UID by design, so the exit IP
        // can never be verified from this process: running in that mode is
        // connected, not connecting/problem forever.
        val verified = VpnState.running &&
            (VpnState.exitIp.isNotEmpty() || VpnState.unverifiablePerAppOnly)
        val vpnRunning = verified
        val vpnConnecting = VpnState.connecting || (VpnState.running && !verified)
        if (vpnConnecting && connectAttemptAt == 0L) {
            connectAttemptAt = System.currentTimeMillis()
            val generation = connectGeneration
            main.postDelayed({
                if (generation == connectGeneration &&
                    (VpnState.connecting || VpnState.running) &&
                    VpnState.exitIp.isEmpty() && !VpnState.unverifiablePerAppOnly
                ) {
                    connectionTimedOut = true
                    render()
                }
            }, 25_000L)
        }
        if (verified || (!VpnState.running && !VpnState.connecting)) {
            connectAttemptAt = 0L
            if (verified) connectionTimedOut = false
        }
        val shownCountry = if (vpnRunning || vpnConnecting) VpnState.country else country
        val selectedName = countryName(shownCountry)

        val busy = stringSet(deviceStatus, "busyCountries") + stringSet(deviceStatus, "busyToday")
        val slow = stringSet(deviceStatus, "slowCountries")
        val suspended = deviceStatus?.optBoolean("suspended", false) == true

        val error = when {
            verified -> ""
            VpnState.error.isNotEmpty() -> VpnState.error
            localError.isNotEmpty() -> localError
            else -> ""
        }

        // State: "connected" only with a verified public IP; a connecting
        // attempt that is not confirmed within 10 s is a problem, not success.
        val problem = (connectionTimedOut && vpnConnecting) ||
            (VpnState.error.isNotEmpty() && !vpnRunning && !vpnConnecting)
        val statusLabel = when {
            problem -> t("connection_problem")
            vpnRunning -> t("status_connected")
            vpnConnecting || registering || busyText.isNotEmpty() -> t("state_connecting")
            else -> t("state_off")
        }
        if (statusLabel != lastStatusLabel) {
            lastStatusLabel = statusLabel
            statusText.text = statusLabel
            statusText.animate().cancel()
            statusText.alpha = 0f
            statusText.translationY = dp(8).toFloat()
            statusText.animate().alpha(1f).translationY(0f)
                .setDuration(240L).setInterpolator(DecelerateInterpolator()).start()
        }
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (statusLabel.length > 18) 24f else 34f)
        statusDot.background = oval(
            when {
                vpnRunning -> GREEN
                problem -> DANGER
                vpnConnecting -> ACCENT
                else -> FAINT
            },
        )
        updateStatusPulse(vpnConnecting && !problem)
        connectButton.mode = when {
            problem -> PowerButton.Mode.PROBLEM
            vpnRunning -> PowerButton.Mode.CONNECTED
            vpnConnecting -> PowerButton.Mode.CONNECTING
            registering || busyText.isNotEmpty() -> PowerButton.Mode.DISABLED
            else -> PowerButton.Mode.IDLE
        }
        // Connecting stays tappable so the attempt can be cancelled.
        connectButton.isEnabled = !registering && busyText.isEmpty()

        val statusSummary = when {
            suspended -> t("status_suspended")
            vpnRunning && shownCountry in busy -> t("status_busy")
            vpnRunning && shownCountry in slow -> t("status_slow")
            else -> ""
        }
        val errorLine = if (error.isNotEmpty()) error else statusSummary
        if (errorLine != lastShownError) {
            lastShownError = errorLine
            errorText.alpha = 0f
            if (errorLine.isNotEmpty()) {
                errorText.animate().alpha(1f).setDuration(180L).start()
            }
        }
        errorText.text = errorLine
        errorText.setTextColor(if (error.isNotEmpty()) DANGER else WARN)
        errorText.visibility = if (errorLine.isEmpty()) View.GONE else View.VISIBLE

        val exitCountryName = countryName(
            VpnState.exitCountry.ifEmpty { shownCountry }.uppercase(java.util.Locale.ROOT),
        )
        val (subtitleIconName, subtitle) = when {
            problem -> "refresh" to t("hint_tap_retry")
            vpnRunning && VpnState.unverifiablePerAppOnly ->
                "split" to t("caption_selected_apps", store.perAppPackages.size)
            vpnRunning -> "globe" to t("connected_ip_line", VpnState.exitIp, exitCountryName)
            vpnConnecting -> "power" to t("hint_tap_cancel")
            busyText.isNotEmpty() -> "clock" to busyText
            else -> "power" to t("hint_tap_connect")
        }
        setIcon(subtitleIcon, subtitleIconName, if (problem) DANGER else MUTED)
        heroHint.text = subtitle
        heroHint.setTextColor(if (problem) DANGER else MUTED)

        // Segmented mode with sliding indicator + caption.
        val upstreamConfigured = VpnFeatures.parseUpstream(store.upstreamProxy).configured
        val activeMode = when {
            store.proxyServerMode -> 2
            store.perAppMode != PER_APP_OFF -> 1
            else -> 0
        }
        modeChipViews.forEachIndexed { index, (chip, chipIcon, chipLabel) ->
            val active = index == activeMode
            chip.background = null
            chipIcon.setColorFilter(if (active) ACCENT_SOFT else MUTED)
            chipLabel.setTextColor(if (active) TEXT else MUTED)
            chipLabel.typeface = if (active) Fonts.bold(this) else Fonts.medium(this)
        }
        if (::modeIndicator.isInitialized && modeChipViews.isNotEmpty()) {
            val animateSlide = lastModeIndex != -1 && lastModeIndex != activeMode
            lastModeIndex = activeMode
            val targetChip = modeChipViews[activeMode].first
            modeChipsRow.post {
                if (targetChip.width <= 0) return@post
                val lp = modeIndicator.layoutParams as FrameLayout.LayoutParams
                if (lp.width != targetChip.width) {
                    lp.width = targetChip.width
                    modeIndicator.layoutParams = lp
                }
                // Chip left is physical, so this slides correctly in RTL too.
                val targetX = (targetChip.left - dp(5)).toFloat()
                if (animateSlide) {
                    modeIndicator.animate().cancel()
                    modeIndicator.animate().translationX(targetX)
                        .setDuration(300L)
                        .setInterpolator(DecelerateInterpolator(1.8f))
                        .start()
                } else {
                    modeIndicator.translationX = targetX
                }
                modeIndicator.alpha = 1f
            }
        }
        captionRow.visibility = View.VISIBLE
        val (captionIconName, caption) = when (activeMode) {
            1 -> "split" to t("caption_selected_apps", store.perAppPackages.size)
            2 -> "tunnel" to t("caption_proxy")
            else -> "shield_check" to t("caption_all_apps")
        }
        setIcon(captionIcon, captionIconName, MUTED)
        captionText.text = caption

        // Location card: suggested (bolt) until a country is picked manually;
        // flag + country name once chosen / connected.
        if (shownCountry != lastFlagCountry) {
            setFlag(selectedFlag, shownCountry)
            lastFlagCountry = shownCountry
        }
        val suggested = !vpnRunning && !vpnConnecting && store.autoCountry
        locLabel.text = if (vpnRunning) t("connected_to") else t("location_label")
        selectedLocationText.text =
            if (suggested) t("location_suggested") else selectedName
        selectedFlag.visibility = if (suggested) View.GONE else View.VISIBLE
        locTileIcon.visibility = if (suggested) View.VISIBLE else View.GONE

        // VPN features
        val upstreamSummary = VpnFeatures.summary(store.upstreamProxy)
        val bypassRules = VpnFeatures.parseBypass(store.bypassList)
        val bypassSummary = when {
            bypassRules.count == 0 -> t("off")
            bypassRules.invalid.isNotEmpty() ->
                t("direct_rules_invalid", bypassRules.count, bypassRules.invalid.size)
            else -> t("direct_rules", bypassRules.count)
        }
        val perAppCount = store.perAppPackages.size
        val perAppSummary = when {
            store.perAppMode == PER_APP_ONLY && perAppCount > 0 ->
                t("per_app_only_short", perAppCount)
            store.perAppMode == PER_APP_EXCLUDE && perAppCount > 0 ->
                t("per_app_exclude_short", perAppCount)
            else -> ""
        }
        val splitSummary = when {
            perAppSummary.isEmpty() -> bypassSummary
            bypassRules.count == 0 -> perAppSummary
            else -> "$bypassSummary · $perAppSummary"
        }
        val upstreamInvalid = VpnFeatures.parseUpstream(store.upstreamProxy).let { it.configured && !it.valid }
        val featuresSignature = listOf(upstreamSummary, store.dnsProvider, store.blockQuic, store.blockIpv6, splitSummary, store.autoConnect).joinToString("|")
        if (featuresSignature == lastFeaturesSignature && featuresList.childCount > 0) {
            // unchanged; skip rebuilding rows
        } else {
        lastFeaturesSignature = featuresSignature
        featuresList.removeAllViews()
        val featureRows = listOf(
            Triple(t("features_upstream"), upstreamSummary, upstreamInvalid),
            Triple(t("features_dns"), VpnFeatures.dnsProvider(store.dnsProvider).label, false),
            Triple(t("features_block_quic"), if (store.blockQuic) t("on") else t("off"), false),
            Triple(t("features_block_ipv6"), if (store.blockIpv6) t("blocked") else t("off"), false),
            Triple(t("features_split"), splitSummary, bypassRules.invalid.isNotEmpty()),
            Triple(t("features_auto"), if (store.autoConnect) t("on") else t("off"), false),
        )
        for ((rowIndex, feature) in featureRows.withIndex()) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.layoutDirection = Loc.direction()
            val label = textView(feature.first, 13.5f, MUTED)
            label.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            row.addView(
                label,
                LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                ).apply { marginEnd = dp(10) },
            )
            val value = textView(
                feature.second,
                13.5f,
                if (feature.third) DANGER else TEXT,
                weight = 1,
            )
            value.textAlignment = View.TEXT_ALIGNMENT_VIEW_END
            row.addView(
                value,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            featuresList.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = if (rowIndex == 0) dp(8) else dp(12) },
            )
        }

        }
    }

    // ---------------------------------------------------------------------
    // Actions

    private fun onConnectClicked() {
        localError = ""
        if (VpnState.running || VpnState.connecting) {
            if (connectionTimedOut) {
                // Problem state: tap retries. Stop is queued ahead of the new
                // connect on the service's serial executor.
                connectionTimedOut = false
                connectAttemptAt = 0L
                startService(
                    Intent(this, ZoneBladeVpnService::class.java)
                        .setAction(ZoneBladeVpnService.ACTION_STOP),
                )
                startVpn()
                return
            }
            // Disconnect, or cancel a connecting attempt that has not been
            // confirmed yet. The power button stays tappable while connecting.
            connectGeneration++
            connectAttemptAt = 0L
            connectionTimedOut = false
            pendingConnectAfterRegister = false
            VpnState.connecting = false
            startService(
                Intent(this, ZoneBladeVpnService::class.java).setAction(ZoneBladeVpnService.ACTION_STOP),
            )
            render()
            return
        }
        if (registering || busyText.isNotEmpty()) return
        autoRegisterTriedThisTap = false
        if (session == null) {
            // No sign-up UI: pressing power silently registers this device
            // (puzzle first; human check only if the server demands it) and
            // then connects on its own.
            pendingConnectAfterRegister = true
            autoRegisterTriedThisTap = true
            startRegistration()
            return
        }
        proceedConnect()
    }

    /** Session check + VPN consent + start, shared by the normal power tap
     *  and the auto-connect after silent registration. A dead/incomplete
     *  stored session re-registers silently once instead of dead-ending. */
    private fun proceedConnect() {
        busyText = t("busy_checking")
        render()
        SessionKeeper.ensure(this, force = false, minRemainingMs = 60_000L) { result ->
            busyText = ""
            val s = result.session
            if (s == null || !s.isValid()) {
                session = store.session
                if (!result.suspended && !autoRegisterTriedThisTap) {
                    autoRegisterTriedThisTap = true
                    pendingConnectAfterRegister = true
                    startRegistration()
                    return@ensure
                }
                localError = when {
                    result.suspended -> result.error.ifEmpty { t("err_suspended") }
                    result.error.isNotEmpty() -> result.error
                    else -> t("err_need_setup")
                }
                render()
                return@ensure
            }
            session = s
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
        connectGeneration++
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

    private fun onCountryClicked(code: String, auto: Boolean = false) {
        val upper = code.uppercase(Locale.ROOT)
        if (Countries.find(upper) == null) return
        if (!Countries.isFree(upper)) {
            localError = t("locations_unavailable", Countries.name(upper))
            render()
            return
        }
        store.autoCountry = auto
        val activeCountry = if (VpnState.running || VpnState.connecting) VpnState.country else country
        if (upper == activeCountry && upper == country) { render(); return }
        country = upper
        store.country = upper
        localError = ""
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
            // The puzzle was not enough (403/429): open the captcha/human
            // check. pendingConnectAfterRegister stays set, so a successful
            // check registers and then connects without another tap.
            registering = false
            busyText = ""
            localError = ""
            render()
            try {
                startActivityForResult(Intent(this@MainActivity, HumanCheckActivity::class.java), REQ_HUMAN)
            } catch (t: Throwable) {
                pendingConnectAfterRegister = false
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
                localError = ""
                ensureCountryAllowed()
                render()
                refreshDeviceStatus()
                if (pendingConnectAfterRegister) {
                    pendingConnectAfterRegister = false
                    proceedConnect()
                }
            } else {
                pendingConnectAfterRegister = false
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

    /** Internal only: keeps busy/slow/suspended + stored plan fresh.
     *  There is no account UI to update. */
    private fun refreshDeviceStatus() {
        val current = session ?: return
        if (refreshingDevice) return
        refreshingDevice = true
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
                    error = Loc.serverMessage(e.message, "err_generic")
                }
            } catch (t: Throwable) {
                error = t.message ?: t("err_generic")
            }

            val finalCurrent = currentJson
            val finalError = error
            val finalSuspended = suspended
            main.post {
                if (isFinishing || isDestroyed) return@post
                refreshingDevice = false
                val stored = store.session
                if (stored == null) {
                    session = null
                    deviceStatus = null
                    if (finalSuspended) {
                        localError = finalError ?: t("err_suspended")
                    }
                    // Signed out server-side: stay silent; the next power
                    // tap re-registers this device automatically.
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
                    if (finalError != null && finalSuspended) {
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
                        pendingConnectAfterRegister = false
                        busyText = ""
                        localError = t("err_human_empty_token")
                        render()
                    }
                } else {
                    // Human check cancelled: abort the pending connect too.
                    pendingConnectAfterRegister = false
                    busyText = ""
                    localError = ""
                    render()
                }
            }
        }
    }

    /** Servers page (design v3): full-screen overlay, auto card, ping-all
     *  with progress + stop, grouped flag rows with ping pill + radio. */
    private fun showLocationPicker() {
        // Only free countries exist in the UI: no premium rows, locks or
        // plan labels, whatever an older build stored.
        val visibleCountries = Countries.all
            .filter { Countries.isFree(it.code) }
            .sortedBy { Countries.name(it.code) }
        val activeCountry = if (VpnState.running || VpnState.connecting) VpnState.country else country
        var autoKind = "fastest"
        var selectedAuto: String? = if (store.autoCountry) "fastest" else null
        var selectedCountry: String? = if (store.autoCountry) null else activeCountry

        val pingByCode = java.util.concurrent.ConcurrentHashMap<String, Long>()
        val failedCodes = java.util.Collections.newSetFromMap(
            java.util.concurrent.ConcurrentHashMap<String, Boolean>(),
        )
        val doneCount = java.util.concurrent.atomic.AtomicInteger(0)
        var pool: java.util.concurrent.ExecutorService? = null

        val overlay = LinearLayout(this)
        overlay.orientation = LinearLayout.VERTICAL
        overlay.layoutDirection = Loc.direction()
        overlay.setBackgroundColor(BG)
        overlay.isClickable = true
        var closing = false
        fun closePage() {
            if (closing) return
            closing = true
            serversStopped = true
            pool?.shutdownNow()
            if (closeOverlayPage != null) closeOverlayPage = null
            animateOut(overlay) {}
        }
        closeOverlayPage = { closePage(); true }
        overlay.addView(backHeader(t("settings_servers_row")) { closePage() })

        // ---- Automatic group ----
        overlay.addView(
            groupLabel(t("servers_auto_group")),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) },
        )
        val autoCard = groupedCard()
        overlay.addView(autoCard, LinearLayout.LayoutParams(-1, -2))

        val testingText = textView(t("servers_testing"), 13f, MUTED)
        val progressFill = View(this)
        progressFill.background = rounded(ACCENT, 3)
        val progressSpacer = View(this)
        val stopLabel = textView(t("servers_stop"), 13.5f, ACCENT_SOFT, weight = 1)
        val stopSquare = View(this)
        stopSquare.background = rounded(ACCENT_SOFT, 3)
        val stopRow = LinearLayout(this)
        stopRow.orientation = LinearLayout.HORIZONTAL
        stopRow.gravity = Gravity.CENTER_VERTICAL
        stopRow.isClickable = true
        stopRow.isFocusable = true
        stopRow.setPadding(dp(6), dp(4), dp(6), dp(4))
        stopRow.addView(stopSquare, LinearLayout.LayoutParams(dp(16), dp(16)))
        stopRow.addView(stopLabel, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })

        lateinit var listAdapter: BaseAdapter
        fun bestPing(): Pair<String, Long>? =
            pingByCode.entries.minByOrNull { it.value }?.let { it.key to it.value }

        fun refreshProgress() {
            val total = visibleCountries.size.coerceAtLeast(1)
            val done = doneCount.get().coerceAtMost(total)
            val fillParams = progressFill.layoutParams as LinearLayout.LayoutParams
            val spacerParams = progressSpacer.layoutParams as LinearLayout.LayoutParams
            fillParams.weight = done.toFloat()
            spacerParams.weight = (total - done).toFloat()
            progressFill.layoutParams = fillParams
            progressSpacer.layoutParams = spacerParams
            testingText.text = when {
                serversPingFinished && bestPing() != null ->
                    t("servers_best", Countries.name(bestPing()!!.first), bestPing()!!.second)
                serversPingFinished -> t("servers_tested")
                else -> t("servers_testing")
            }
            stopLabel.text = if (serversPingFinished || serversStopped) t("servers_retest") else t("servers_stop")
            stopSquare.visibility = if (serversPingFinished || serversStopped) View.GONE else View.VISIBLE
        }

        fun pingPill(code: String?): FrameLayout {
            val pill = FrameLayout(this)
            pill.background = rounded(PANEL_ALT, 13)
            val ping = code?.let { pingByCode[it] }
            when {
                ping != null -> {
                    val label = textView(t("ping_ms", ping), 12.5f, GREEN, weight = 2)
                    label.layoutDirection = View.LAYOUT_DIRECTION_LTR
                    label.gravity = Gravity.CENTER
                    pill.addView(label, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                }
                code != null && code in failedCodes -> {
                    val label = textView("—", 12f, FAINT, weight = 2)
                    label.gravity = Gravity.CENTER
                    pill.addView(label, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                }
                !serversPingFinished && !serversStopped -> {
                    val spinner = android.widget.ProgressBar(this)
                    spinner.isIndeterminate = true
                    spinner.indeterminateTintList = ColorStateList.valueOf(MUTED)
                    pill.addView(spinner, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
                }
                else -> {
                    val label = textView("—", 12f, FAINT, weight = 2)
                    label.gravity = Gravity.CENTER
                    pill.addView(label, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                }
            }
            pill.layoutParams = LinearLayout.LayoutParams(dp(56), dp(30))
            return pill
        }

        fun buildAutoCard() {
            autoCard.removeAllViews()
            val rows = listOf(
                Triple("fastest", "bolt", t("auto_fastest") to t("auto_fastest_sub")),
            )
            rows.forEachIndexed { index, (kind, iconName, texts) ->
                if (index > 0) autoCard.addView(cardDivider())
                val selected = selectedAuto == kind
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.layoutDirection = Loc.direction()
                row.setPadding(dp(18), dp(8), dp(18), dp(8))
                row.isClickable = true
                row.isFocusable = true
                row.background = if (selected) {
                    pressable(
                        GradientDrawable().apply {
                            setColor(CARD_ACTIVE)
                            cornerRadii = if (index == 0) {
                                floatArrayOf(
                                    dp(17).toFloat(), dp(17).toFloat(), dp(17).toFloat(), dp(17).toFloat(),
                                    0f, 0f, 0f, 0f,
                                )
                            } else {
                                floatArrayOf(
                                    0f, 0f, 0f, 0f,
                                    dp(17).toFloat(), dp(17).toFloat(), dp(17).toFloat(), dp(17).toFloat(),
                                )
                            }
                        },
                    )
                } else {
                    pressable(ColorDrawable(Color.TRANSPARENT))
                }
                val tile = FrameLayout(this)
                tile.background = rounded(if (selected) PANEL_ALT else CARD_ACTIVE, 10)
                tile.addView(
                    icon(iconName, 20, ACCENT_SOFT),
                    FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER),
                )
                row.addView(tile, LinearLayout.LayoutParams(dp(46), dp(46)))
                val col = LinearLayout(this)
                col.orientation = LinearLayout.VERTICAL
                col.addView(textView(texts.first, 16f, TEXT, weight = 2))
                val sub = textView(texts.second, 13f, MUTED)
                sub.maxLines = 2
                sub.setLineSpacing(0f, 1.15f)
                col.addView(sub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
                row.addView(
                    col,
                    LinearLayout.LayoutParams(0, -2, 1f).apply {
                        marginStart = dp(14)
                        marginEnd = dp(10)
                    },
                )
                if (selected) row.addView(pingPill(bestPing()?.first))
                row.addView(
                    radioView(selected),
                    LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(14) },
                )
                row.setOnClickListener {
                    autoKind = kind
                    setPrefString("autoKind", kind)
                    selectedAuto = kind
                    selectedCountry = null
                    buildAutoCard()
                    listAdapter.notifyDataSetChanged()
                    val best = bestPing()
                    if (serversPingFinished && best != null) {
                        closePage()
                        onCountryClicked(best.first, auto = true)
                    } else {
                        serversPendingAutoPick = true
                        testingText.text = t("auto_pinging")
                    }
                }
                row.minimumHeight = dp(72)
                autoCard.addView(row, LinearLayout.LayoutParams(-1, -2))
            }
        }
        buildAutoCard()

        // ---- Locations header + progress ----
        val locationsHeader = LinearLayout(this)
        locationsHeader.orientation = LinearLayout.HORIZONTAL
        locationsHeader.gravity = Gravity.CENTER_VERTICAL
        locationsHeader.layoutDirection = Loc.direction()
        val locationsLabel = textView(t("servers_locations"), 15f, ACCENT_SOFT, weight = 2)
        locationsHeader.addView(locationsLabel, LinearLayout.LayoutParams(0, -2, 1f))
        locationsHeader.addView(stopRow)
        overlay.addView(
            locationsHeader,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) },
        )
        overlay.addView(
            testingText,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) },
        )
        val progressTrack = LinearLayout(this)
        progressTrack.orientation = LinearLayout.HORIZONTAL
        progressTrack.layoutDirection = View.LAYOUT_DIRECTION_LTR
        progressTrack.background = rounded(PANEL_ALT, 3)
        progressTrack.clipToOutline = true
        progressFill.layoutParams = LinearLayout.LayoutParams(0, dp(5), 0f)
        progressSpacer.layoutParams = LinearLayout.LayoutParams(0, dp(5), 1f)
        progressTrack.addView(progressFill)
        progressTrack.addView(progressSpacer)
        overlay.addView(
            progressTrack,
            LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(10) },
        )

        // ---- Country list ----
        val list = ListView(this)
        list.divider = null
        list.dividerHeight = 0
        list.selector = ColorDrawable(Color.TRANSPARENT)
        list.background = rounded(CARD, 18, BORDER)
        list.clipToOutline = true
        list.isVerticalScrollBarEnabled = false
        listAdapter = object : BaseAdapter() {
            override fun getCount(): Int = visibleCountries.size
            override fun getItem(position: Int): Any = visibleCountries[position]
            override fun getItemId(position: Int): Long = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val item = visibleCountries[position]
                val selected = item.code == selectedCountry
                val wrap = LinearLayout(this@MainActivity)
                wrap.orientation = LinearLayout.VERTICAL
                wrap.layoutDirection = Loc.direction()
                if (position > 0) wrap.addView(cardDivider())
                val row = LinearLayout(this@MainActivity)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.layoutDirection = Loc.direction()
                row.setPadding(dp(18), dp(8), dp(18), dp(8))
                if (selected) {
                    row.background = GradientDrawable().apply {
                        setColor(CARD_ACTIVE)
                        val top = if (position == 0) dp(19).toFloat() else 0f
                        val bottom = if (position == visibleCountries.lastIndex) dp(19).toFloat() else 0f
                        cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
                    }
                }
                val flagFrame = FrameLayout(this@MainActivity)
                flagFrame.background = rounded(INNER, 6, BORDER)
                flagFrame.clipToOutline = true
                val flagImage = ImageView(this@MainActivity)
                flagImage.scaleType = ImageView.ScaleType.CENTER_CROP
                setFlag(flagImage, item.code)
                flagFrame.addView(flagImage, FrameLayout.LayoutParams(-1, -1))
                row.addView(flagFrame, LinearLayout.LayoutParams(dp(42), dp(31)))

                val name = textView(Countries.name(item.code), 16f, TEXT, weight = 1)
                name.maxLines = 2
                name.setLineSpacing(0f, 1.12f)
                row.addView(
                    name,
                    LinearLayout.LayoutParams(0, -2, 1f).apply {
                        marginStart = dp(16)
                        marginEnd = dp(12)
                    },
                )
                row.addView(pingPill(item.code))
                row.addView(
                    radioView(selected),
                    LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(14) },
                )
                row.minimumHeight = dp(62)
                wrap.addView(row, LinearLayout.LayoutParams(-1, -2))
                return wrap
            }
        }
        list.adapter = listAdapter
        list.setOnItemClickListener { _, _, position, _ ->
            val item = visibleCountries.getOrNull(position) ?: return@setOnItemClickListener
            selectedCountry = item.code
            selectedAuto = null
            closePage()
            onCountryClicked(item.code)
        }
        listEntrance(list)
        overlay.addView(
            list,
            LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(14) },
        )

        fun startPing() {
            serversStopped = false
            serversPingFinished = false
            pingByCode.clear()
            failedCodes.clear()
            doneCount.set(0)
            refreshProgress()
            listAdapter.notifyDataSetChanged()
            buildAutoCard()
            val suffix = ".free.zoneblade.com"
            val executor = Executors.newFixedThreadPool(24)
            pool = executor
            var lastNotify = 0L
            visibleCountries.forEach { item ->
                executor.execute {
                    if (!serversStopped) {
                        val started = System.currentTimeMillis()
                        try {
                            java.net.Socket().use { socket ->
                                socket.connect(
                                    java.net.InetSocketAddress(
                                        item.code.lowercase(Locale.ROOT) + suffix, 443,
                                    ),
                                    1500,
                                )
                            }
                            if (!serversStopped) pingByCode[item.code] = System.currentTimeMillis() - started
                        } catch (_: Throwable) {
                            if (!serversStopped) failedCodes.add(item.code)
                        }
                    }
                    val done = doneCount.incrementAndGet()
                    val now = System.currentTimeMillis()
                    val finished = done >= visibleCountries.size
                    if (finished || now - lastNotify > 300) {
                        lastNotify = now
                        main.post {
                            if (serversStopped && !finished) return@post
                            if (finished) {
                                serversPingFinished = true
                                executor.shutdown()
                            }
                            refreshProgress()
                            listAdapter.notifyDataSetChanged()
                            buildAutoCard()
                            if (finished && serversPendingAutoPick) {
                                serversPendingAutoPick = false
                                val best = bestPing()
                                if (best != null) {
                                    closePage()
                                    onCountryClicked(best.first, auto = true)
                                } else {
                                    testingText.text = t("connection_problem")
                                }
                            }
                        }
                    }
                }
            }
            executor.shutdown()
        }
        stopRow.setOnClickListener {
            if (serversPingFinished || serversStopped) {
                startPing()
            } else {
                serversStopped = true
                serversPendingAutoPick = false
                pool?.shutdownNow()
                refreshProgress()
                listAdapter.notifyDataSetChanged()
                buildAutoCard()
            }
        }

        shell.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        registerInsets(overlay, sideDp = 18, topExtraDp = 8, bottomExtraDp = 18)
        animateIn(overlay, fromYdp = 26, durationMs = 320L)
        staggerIn(overlay, baseDelayMs = 60L, stepMs = 50L)
        refreshProgress()
        startPing()
    }

    private fun loadLaunchableApps(): List<AppEntry> {
        cachedApps?.let { return it }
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
        cachedApps = result
        return result
    }

    /** App picker (design v2): full page above the bottom nav, count chip,
     *  search, grouped rows with square checkboxes, confirm button. */
    private fun showProxyServerDialog() {
        val types = arrayOf("HTTP", "SOCKS5", "Mixed")
        val values = arrayOf(PROXY_HTTP, PROXY_SOCKS5, PROXY_MIXED)
        val current = values.indexOf(store.proxyServerType).coerceAtLeast(0)
        android.app.AlertDialog.Builder(this)
            .setTitle(t("mode_proxy") + " · 127.0.0.1:" + PROXY_SERVER_PORT)
            .setSingleChoiceItems(types, current) { dialog, which ->
                store.proxyServerType = values[which]
                store.proxyServerMode = true
                val addr = "127.0.0.1:" + PROXY_SERVER_PORT
                val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("proxy", addr))
                android.widget.Toast.makeText(this, addr, android.widget.Toast.LENGTH_LONG).show()
                dialog.dismiss(); reloadVpnIfRunning(); render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showPerAppPickerDialog(
        apps: List<AppEntry>,
        initialSelected: Set<String>,
        onDone: (Set<String>) -> Unit,
    ) {
        var allApps: List<AppEntry> = apps
        val selected = LinkedHashSet<String>().apply { addAll(initialSelected) }
        var closed = false

        val overlay = LinearLayout(this)
        overlay.orientation = LinearLayout.VERTICAL
        overlay.layoutDirection = Loc.direction()
        overlay.setBackgroundColor(BG)
        overlay.isClickable = true

        fun closePage() {
            if (closed) return
            closed = true
            closeOverlayPage = null
            animateOut(overlay) {}
        }
        closeOverlayPage = { closePage(); true }

        // Header: back tile + title/subtitle (v2 back_header).
        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.layoutDirection = Loc.direction()
        val backTile = FrameLayout(this)
        backTile.background = pressable(rounded(CARD, 13, BORDER))
        backTile.isClickable = true
        backTile.isFocusable = true
        backTile.setOnClickListener { closePage() }
        val backArrow = icon("arrow_back", 22, TEXT)
        if (!Loc.isRtl()) backArrow.rotation = 180f
        backTile.addView(backArrow, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        header.addView(backTile, LinearLayout.LayoutParams(dp(48), dp(48)))
        val headerCol = LinearLayout(this)
        headerCol.orientation = LinearLayout.VERTICAL
        val pickerTitle = textView(t("per_app_picker_title"), 21f, TEXT, weight = 3)
        pickerTitle.maxLines = 2
        headerCol.addView(pickerTitle)
        val headerSubRow = LinearLayout(this)
        headerSubRow.orientation = LinearLayout.HORIZONTAL
        headerSubRow.gravity = Gravity.CENTER_VERTICAL
        headerSubRow.addView(icon("split", 16, MUTED))
        val headerSub = textView(t("per_app_subtitle"), 13.5f, MUTED)
        headerSub.maxLines = 2
        headerSub.setLineSpacing(0f, 1.15f)
        headerSubRow.addView(
            headerSub,
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) },
        )
        headerCol.addView(headerSubRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        header.addView(
            headerCol,
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) },
        )
        overlay.addView(header, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // Selected-count chip.
        val chip = LinearLayout(this)
        chip.orientation = LinearLayout.HORIZONTAL
        chip.gravity = Gravity.CENTER_VERTICAL
        chip.setPadding(dp(14), dp(9), dp(14), dp(9))
        chip.background = rounded(PANEL_ALT, 16, BORDER)
        chip.addView(icon("check", 15, ACCENT_SOFT))
        val countText = textView("", 13f, ACCENT_SOFT, weight = 2)
        chip.addView(countText, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        val chipRow = LinearLayout(this)
        chipRow.orientation = LinearLayout.HORIZONTAL
        chipRow.layoutDirection = Loc.direction()
        chipRow.addView(chip, LinearLayout.LayoutParams(-2, -2))
        overlay.addView(chipRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        fun updateCount() {
            countText.text = when (selected.size) {
                0 -> t("per_app_none_selected")
                1 -> t("per_app_selected_one")
                else -> t("per_app_selected_count", selected.size)
            }
        }
        updateCount()

        val (searchWrap, search) = searchField(t("per_app_search"))
        overlay.addView(
            searchWrap,
            LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(14) },
        )

        // Section label + total count.
        val sectionRow = LinearLayout(this)
        sectionRow.orientation = LinearLayout.HORIZONTAL
        sectionRow.gravity = Gravity.CENTER_VERTICAL
        sectionRow.layoutDirection = Loc.direction()
        sectionRow.addView(icon("globe", 17, ACCENT_SOFT))
        sectionRow.addView(
            textView(t("per_app_installed"), 15f, TEXT, weight = 2),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) },
        )
        val totalText = textView("", 12f, FAINT)
        sectionRow.addView(totalText)
        overlay.addView(
            sectionRow,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) },
        )

        val loadingText = textView(t("per_app_loading"), 14f, MUTED)
        loadingText.gravity = Gravity.CENTER
        loadingText.setPadding(0, dp(18), 0, dp(6))
        loadingText.visibility = if (allApps.isEmpty()) View.VISIBLE else View.GONE
        overlay.addView(loadingText)

        var filtered: List<AppEntry> = allApps
        val list = ListView(this)
        list.divider = null
        list.dividerHeight = 0
        list.selector = ColorDrawable(Color.TRANSPARENT)
        list.background = rounded(CARD, 18, BORDER)
        list.clipToOutline = true
        list.isVerticalScrollBarEnabled = false
        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = filtered.size
            override fun getItem(position: Int): Any = filtered[position]
            override fun getItemId(position: Int): Long = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val entry = filtered[position]
                val checked = entry.packageName in selected
                val wrap = LinearLayout(this@MainActivity)
                wrap.orientation = LinearLayout.VERTICAL
                wrap.layoutDirection = Loc.direction()
                if (position > 0) {
                    val divider = View(this@MainActivity)
                    divider.setBackgroundColor(BORDER)
                    divider.layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply {
                        marginStart = dp(70)
                        marginEnd = dp(18)
                    }
                    wrap.addView(divider)
                }
                val row = LinearLayout(this@MainActivity)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.layoutDirection = Loc.direction()
                row.setPadding(dp(18), dp(8), dp(18), dp(8))
                if (checked) {
                    row.background = GradientDrawable().apply {
                        setColor(CARD_ACTIVE)
                        val top = if (position == 0) dp(17).toFloat() else 0f
                        val bottom = if (position == filtered.lastIndex) dp(17).toFloat() else 0f
                        cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
                    }
                }
                // Square checkbox at the start side (v2).
                val checkBox = FrameLayout(this@MainActivity)
                checkBox.background = if (checked) {
                    rounded(ACCENT, 8)
                } else {
                    rounded(INNER, 8, FAINT)
                }
                if (checked) {
                    checkBox.addView(
                        icon("check", 16, Color.WHITE),
                        FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER),
                    )
                }
                row.addView(checkBox, LinearLayout.LayoutParams(dp(28), dp(28)))

                val iconView = ImageView(this@MainActivity)
                iconView.tag = entry.packageName
                val cachedIcon = appIconCache.get(entry.packageName)
                if (cachedIcon != null) {
                    iconView.setImageDrawable(cachedIcon)
                } else {
                    if (appIconLoading.add(entry.packageName)) {
                        Thread {
                            val loaded = try {
                                packageManager.getApplicationIcon(entry.packageName)
                            } catch (_: Throwable) {
                                null
                            }
                            if (loaded != null) appIconCache.put(entry.packageName, loaded)
                            appIconLoading.remove(entry.packageName)
                            main.post {
                                if (iconView.tag == entry.packageName && loaded != null) {
                                    iconView.setImageDrawable(loaded)
                                }
                            }
                        }.start()
                    }
                    iconView.setImageResource(R.drawable.ic_brand)
                }
                val iconTile = FrameLayout(this@MainActivity)
                iconTile.background = rounded(INNER, 12, BORDER)
                iconTile.clipToOutline = true
                iconTile.addView(iconView, FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER))
                row.addView(
                    iconTile,
                    LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(14) },
                )

                val column = LinearLayout(this@MainActivity)
                column.orientation = LinearLayout.VERTICAL
                val title = textView(entry.label, 14.5f, TEXT, weight = 2)
                title.maxLines = 2
                title.setLineSpacing(0f, 1.12f)
                title.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                column.addView(title)
                val sub = textView(entry.packageName, 12f, FAINT)
                sub.maxLines = 2
                sub.setLineSpacing(0f, 1.12f)
                sub.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                sub.layoutDirection = View.LAYOUT_DIRECTION_LTR
                column.addView(sub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                row.addView(
                    column,
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) },
                )
                row.minimumHeight = dp(66)
                wrap.addView(row, LinearLayout.LayoutParams(-1, -2))
                return wrap
            }
        }
        list.adapter = adapter
        listEntrance(list)
        overlay.addView(
            list,
            LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(14) },
        )

        fun applyFilter(query: String) {
            val q = query.trim().lowercase(Locale.ROOT)
            filtered = if (q.isEmpty()) allApps else allApps.filter {
                it.label.lowercase(Locale.ROOT).contains(q) ||
                    it.packageName.lowercase(Locale.ROOT).contains(q)
            }
            totalText.text = if (allApps.isEmpty()) "" else t("per_app_count", allApps.size)
            if (allApps.isNotEmpty() && filtered.isEmpty()) {
                loadingText.text = t("per_app_no_apps")
                loadingText.visibility = View.VISIBLE
            } else if (allApps.isNotEmpty()) {
                loadingText.visibility = View.GONE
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
        list.setOnItemClickListener { _, _, position, _ ->
            val entry = filtered.getOrNull(position) ?: return@setOnItemClickListener
            if (!selected.remove(entry.packageName)) selected.add(entry.packageName)
            updateCount()
            adapter.notifyDataSetChanged()
        }

        val confirm = primarySaveButton(t("per_app_confirm")) {
            val result = selected.toSet()
            closePage()
            onDone(result)
        }
        overlay.addView(
            confirm,
            LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(16) },
        )

        shell.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        registerInsets(
            overlay, sideDp = 18, topExtraDp = 8, bottomExtraDp = 16, aboveNav = true,
        )
        animateIn(overlay, fromYdp = 26, durationMs = 320L)
        staggerIn(overlay, baseDelayMs = 60L, stepMs = 45L)
        if (allApps.isEmpty()) {
            Thread {
                val loaded = loadLaunchableApps()
                main.post {
                    if (isFinishing || isDestroyed || closed) return@post
                    allApps = loaded
                    loadingText.visibility = View.GONE
                    if (loaded.isEmpty()) {
                        loadingText.text = t("per_app_no_apps")
                        loadingText.visibility = View.VISIBLE
                    }
                    applyFilter(search.text?.toString().orEmpty())
                }
            }.start()
        }
    }

    /** Settings (design v3): grouped nav list -> subpages with grouped
     *  72dp rows, bare TEXT icons, clean switches, primary save buttons. */
    private fun buildSettingsContent(onDone: () -> Unit): View {
        val settingsRoot = FrameLayout(this)
        settingsRoot.layoutDirection = Loc.direction()
        settingsRoot.setBackgroundColor(BG)
        fun pageContainer(): LinearLayout {
            val page = LinearLayout(this)
            page.orientation = LinearLayout.VERTICAL
            page.layoutDirection = Loc.direction()
            page.setPadding(dp(18), dp(6), dp(18), dp(32))
            return page
        }
        val generalPage = pageContainer()
        val connectionPage = pageContainer()
        val routingPage = pageContainer()
        val dnsPage = pageContainer()
        val aboutPage = pageContainer()
        val languagePage = pageContainer()
        settingsExtraTarget = generalPage

        val pageScroll = ScrollView(this)
        pageScroll.layoutDirection = Loc.direction()
        pageScroll.setBackgroundColor(BG)
        pageScroll.visibility = View.GONE
        pageScroll.isVerticalScrollBarEnabled = false
        val pageHolder = LinearLayout(this)
        pageHolder.orientation = LinearLayout.VERTICAL
        pageHolder.layoutDirection = Loc.direction()
        pageScroll.addView(pageHolder)

        val pageStack = ArrayList<Pair<String, LinearLayout>>()
        fun renderTopPage(forward: Boolean = true) {
            pageHolder.removeAllViews()
            val top = pageStack.lastOrNull()
            if (top == null) {
                pageScroll.visibility = View.GONE
                return
            }
            pageHolder.addView(
                backHeader(top.first) {
                    pageStack.removeAt(pageStack.lastIndex)
                    renderTopPage(forward = false)
                },
            )
            if (top.second.parent != null) (top.second.parent as ViewGroup).removeView(top.second)
            pageHolder.addView(top.second)
            pageScroll.visibility = View.VISIBLE
            pageScroll.scrollTo(0, 0)
            // Slide in from the start side going forward, back the other way.
            val slide = if (Loc.isRtl()) 26 else -26
            animateIn(
                pageHolder,
                fromYdp = 8,
                fromXdp = if (forward) slide else -slide,
                durationMs = 300L,
            )
            staggerIn(top.second, baseDelayMs = 70L, stepMs = 45L, fromYdp = 14)
        }
        fun openPage(title: String, page: LinearLayout) {
            pageStack.add(title to page)
            renderTopPage(forward = true)
        }
        closeSettingsPage = {
            if (pageStack.isNotEmpty()) {
                pageStack.removeAt(pageStack.lastIndex)
                renderTopPage(forward = false)
                true
            } else {
                false
            }
        }

        fun pageGroupLabel(page: LinearLayout, label: String, first: Boolean = false) {
            page.addView(
                groupLabel(label),
                LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = if (first) dp(10) else dp(22)
                },
            )
        }
        fun pageGroupCard(page: LinearLayout, label: String, first: Boolean = false): LinearLayout {
            pageGroupLabel(page, label, first)
            val cardView = groupedCard()
            page.addView(cardView, LinearLayout.LayoutParams(-1, -2))
            return cardView
        }

        // ---------------- General ----------------
        run {
            val cardView = pageGroupCard(generalPage, t("group_language_display"), first = true)
            val currentLanguage = AppLanguage.values().firstOrNull { it.code == Loc.language }
            addCardRow(
                cardView,
                cardRow(
                    "globe", t("row_app_language"), currentLanguage?.nativeName,
                    trailing = chevronView(),
                ) { openPage(t("row_app_language"), languagePage) },
            )
            val behavior = pageGroupCard(generalPage, t("group_app_behavior"))
            addCardRow(
                behavior,
                cardRow(
                    "power", t("row_auto_connect"),
                    trailing = switchView(store.autoConnect) { value ->
                        store.autoConnect = value
                    },
                ),
            )
            addCardRow(
                behavior,
                cardRow(
                    "refresh", t("row_check_update"),
                    t("row_version_installed", faDigits(versionName())),
                    trailing = chevronView(),
                ) { openUrl("https://github.com/iamnotmamad/tomato-vpn/releases") },
            )
            val reset = pageGroupCard(generalPage, t("group_reset"))
            addCardRow(
                reset,
                cardRow(
                    "refresh", t("row_reset_defaults"), t("row_reset_defaults_sub"),
                    danger = true, trailing = chevronView(danger = true),
                ) {
                    val dialog = AlertDialog.Builder(this)
                        .setTitle(t("reset_confirm_title"))
                        .setMessage(t("reset_confirm_message"))
                        .setPositiveButton(t("row_reset_defaults")) { _, _ ->
                            store.upstreamProxy = ""
                            store.blockQuic = false
                            store.blockIpv6 = false
                            store.autoConnect = false
                            store.warpFallback = true
                            store.dnsProvider = "cloudflare"
                            store.bypassList = ""
                            store.perAppMode = PER_APP_OFF
                            store.perAppPackages = emptySet()
                            store.autoCountry = false
                            setPrefBool("relayEnabled", false)
                            setPrefString("relayAddress", "")
                            setPrefBool("killSwitch", false)
                            setPrefBool("autoReconnect", true)
                            setPrefBool("warpAutoRetry", true)
                            Toast.makeText(this, t("reset_done"), Toast.LENGTH_SHORT).show()
                            recreate()
                        }
                        .setNegativeButton(t("cancel"), null)
                        .create()
                    dialog.show()
                    styleDialog(dialog)
                },
            )
        }

        // ---------------- Language ----------------
        run {
            val cardView = groupedCard()
            languagePage.addView(
                cardView,
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) },
            )
            for (language in AppLanguage.values()) {
                val selected = language.code == Loc.language
                addCardRow(
                    cardView,
                    cardRow(
                        "globe", language.nativeName,
                        if (language.code == "fa") t("language_fa_sub") else t("language_en_sub"),
                        trailing = radioView(selected),
                    ) {
                        if (!selected) {
                            store.language = language.code
                            Loc.setLanguage(language.code)
                            recreate()
                        }
                    },
                )
            }
        }

        // ---------------- Connection ----------------
        run {
            val cardView = pageGroupCard(connectionPage, t("group_connection_behavior"), first = true)
            addCardRow(
                cardView,
                cardRow(
                    "shield", t("row_kill_switch"), t("row_kill_switch_sub"),
                    trailing = switchView(prefBool("killSwitch", false)) { value ->
                        setPrefBool("killSwitch", value)
                    },
                ),
            )
            addCardRow(
                cardView,
                cardRow(
                    "refresh", t("row_auto_reconnect"), t("row_auto_reconnect_sub"),
                    trailing = switchView(prefBool("autoReconnect", true)) { value ->
                        setPrefBool("autoReconnect", value)
                    },
                ),
            )
            addCardRow(
                cardView,
                cardRow(
                    "bolt", t("row_fast_connect"), t("row_fast_connect_sub"),
                    trailing = switchView(store.autoCountry) { value ->
                        store.autoCountry = value
                        render()
                    },
                ),
            )
            addCardRow(
                cardView,
                cardRow(
                    "block", t("switch_block_quic"), t("row_block_quic_sub"),
                    trailing = switchView(store.blockQuic) { value ->
                        store.blockQuic = value
                        reloadVpnIfRunning()
                    },
                ),
            )

            pageGroupLabel(connectionPage, t("group_upstream"))
            val (upstreamWrap, upstreamField) = boxedInput(
                t("settings_upstream_hint"), "tunnel", store.upstreamProxy,
            )
            connectionPage.addView(upstreamWrap)
            val upstreamStatus = textView("", 13f, MUTED)
            connectionPage.addView(
                upstreamStatus,
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) },
            )
            fun updateUpstreamStatus() {
                val raw = upstreamField.text.toString()
                val parsed = VpnFeatures.parseUpstream(raw)
                upstreamStatus.text = upstreamStatusText(raw)
                upstreamStatus.setTextColor(
                    if (parsed.configured && !parsed.valid) DANGER else MUTED,
                )
            }
            upstreamField.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = updateUpstreamStatus()
            })
            updateUpstreamStatus()
            val upstreamButtons = LinearLayout(this)
            upstreamButtons.orientation = LinearLayout.HORIZONTAL
            upstreamButtons.layoutDirection = Loc.direction()
            val torButton = makeButton(t("tor_button"), false)
            torButton.setOnClickListener { upstreamField.setText("socks5://127.0.0.1:9050") }
            val clearUpstream = makeButton(t("clear"), false)
            clearUpstream.setOnClickListener { upstreamField.setText("") }
            upstreamButtons.addView(torButton, weightedParams())
            upstreamButtons.addView(clearUpstream, weightedParams(8))
            connectionPage.addView(
                upstreamButtons,
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) },
            )
            connectionPage.addView(
                primarySaveButton(t("save_settings")) {
                    val raw = upstreamField.text.toString()
                    val parsed = VpnFeatures.parseUpstream(raw)
                    if (parsed.configured && !parsed.valid) {
                        updateUpstreamStatus()
                        upstreamField.requestFocus()
                        return@primarySaveButton
                    }
                    store.upstreamProxy = raw
                    reloadVpnIfRunning()
                    toastSaved()
                },
                LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(22) },
            )
        }

        // ---------------- Routing ----------------
        run {
            val modeCard = pageGroupCard(routingPage, t("group_routing_mode"), first = true)
            fun buildModeCard() {
                modeCard.removeAllViews()
                val upstreamConfigured = VpnFeatures.parseUpstream(store.upstreamProxy).configured
                val onlySelected = store.perAppMode == PER_APP_ONLY
                addCardRow(
                    modeCard,
                    cardRow(
                        "globe", t("route_all"), t("route_all_sub"),
                        trailing = radioView(!onlySelected && !upstreamConfigured),
                    ) {
                        store.perAppMode = PER_APP_OFF
                        reloadVpnIfRunning()
                        buildModeCard()
                    },
                )
                val selectedSub = when (store.perAppPackages.size) {
                    0 -> t("per_app_none_selected")
                    1 -> t("per_app_selected_one")
                    else -> t("per_app_selected_count", store.perAppPackages.size)
                }
                addCardRow(
                    modeCard,
                    cardRow(
                        "fork", t("route_selected"), selectedSub,
                        trailing = radioView(onlySelected),
                    ) {
                        showPerAppPickerDialog(cachedApps ?: emptyList(), store.perAppPackages) { updated ->
                            if (updated.isNotEmpty()) {
                                store.perAppPackages = updated
                                store.perAppMode = PER_APP_ONLY
                                reloadVpnIfRunning()
                            }
                            buildModeCard()
                        }
                    },
                )
                addCardRow(
                    modeCard,
                    cardRow(
                        "tunnel", t("route_proxy"), t("route_proxy_sub"),
                        trailing = radioView(!onlySelected && upstreamConfigured),
                    ) { openPage(t("settings_connection_row"), connectionPage) },
                )
            }
            buildModeCard()

            val lanEntries = listOf(
                "192.168.0.0/16", "10.0.0.0/8", "172.16.0.0/12", "*.local",
            )
            fun lanEnabled(): Boolean =
                store.bypassList.contains("192.168.0.0/16")
            var lanSwitchRef: Switch? = null
            var syncingLan = false
            val bypassField = makeInput(t("settings_split_hint"), multiline = true)
            bypassField.layoutDirection = View.LAYOUT_DIRECTION_LTR
            bypassField.textDirection = View.TEXT_DIRECTION_LTR
            bypassField.setText(store.bypassList)
            val bypassStatus = textView("", 13f, MUTED)
            fun updateBypassStatus() {
                bypassStatus.text = bypassStatusText(bypassField.text.toString())
            }

            val options = pageGroupCard(routingPage, t("group_network_options"))
            val lanSwitch = switchView(lanEnabled()) { value ->
                if (syncingLan) return@switchView
                val current = store.bypassList.split(',', '\n', ' ', ';')
                    .map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                if (value) {
                    lanEntries.forEach { if (it !in current) current.add(it) }
                } else {
                    current.removeAll(lanEntries.toSet())
                }
                store.bypassList = current.joinToString(", ")
                bypassField.setText(store.bypassList)
                updateBypassStatus()
                reloadVpnIfRunning()
            }
            lanSwitchRef = lanSwitch
            addCardRow(
                options,
                cardRow(
                    "shield", t("row_bypass_lan"), t("row_bypass_lan_sub"),
                    trailing = lanSwitch,
                ),
            )
            addCardRow(
                options,
                cardRow(
                    "block", t("switch_block_ipv6"), t("row_block_ipv6_sub"),
                    trailing = switchView(store.blockIpv6) { value ->
                        store.blockIpv6 = value
                        reloadVpnIfRunning()
                    },
                ),
            )

            pageGroupLabel(routingPage, t("group_bypass_list"))
            routingPage.addView(bypassField, LinearLayout.LayoutParams(-1, -2))
            routingPage.addView(
                bypassStatus,
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) },
            )
            bypassField.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = updateBypassStatus()
            })
            updateBypassStatus()
            val clearBypass = makeButton(t("clear_bypass"), false)
            clearBypass.setOnClickListener { bypassField.setText("") }
            routingPage.addView(
                clearBypass,
                LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(12) },
            )
            routingPage.addView(
                primarySaveButton(t("save_settings")) {
                    store.bypassList = bypassField.text.toString()
                    syncingLan = true
                    lanSwitchRef?.isChecked = lanEnabled()
                    syncingLan = false
                    reloadVpnIfRunning()
                    toastSaved()
                },
                LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(18) },
            )
        }

        // ---------------- DNS ----------------
        run {
            val secondaryByProvider = mapOf(
                "cloudflare" to "1.0.0.1",
                "google" to "8.8.4.4",
                "quad9" to "149.112.112.112",
                "adguard" to "94.140.15.15",
            )
            pageGroupLabel(dnsPage, t("group_custom_dns"), first = true)
            fun dnsFieldBlock(label: String, initial: String): EditText {
                val labelRow = LinearLayout(this)
                labelRow.orientation = LinearLayout.HORIZONTAL
                labelRow.gravity = Gravity.CENTER_VERTICAL
                labelRow.layoutDirection = Loc.direction()
                labelRow.addView(icon("server", 20, MUTED))
                labelRow.addView(
                    textView(label, 15f, MUTED, weight = 1),
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
                )
                dnsPage.addView(labelRow, LinearLayout.LayoutParams(-1, -2))
                val (wrap, field) = boxedInput(initial, "check", initial)
                dnsPage.addView(
                    wrap,
                    LinearLayout.LayoutParams(-1, dp(60)).apply {
                        topMargin = dp(10)
                        bottomMargin = dp(24)
                    },
                )
                return field
            }
            val activeProvider = VpnFeatures.dnsProvider(store.dnsProvider)
            val primaryField = dnsFieldBlock(
                t("dns_primary"),
                prefString("customDnsPrimary").ifEmpty { activeProvider.server },
            )
            val secondaryField = dnsFieldBlock(
                t("dns_secondary"),
                prefString("customDnsSecondary").ifEmpty {
                    secondaryByProvider[activeProvider.key] ?: "1.0.0.1"
                },
            )
            dnsPage.addView(warningBar(t("dns_warning")), LinearLayout.LayoutParams(-1, -2))

            val providersCard = pageGroupCard(dnsPage, t("group_dns_providers"))
            fun buildProviders() {
                providersCard.removeAllViews()
                for (provider in VpnFeatures.dnsProviders) {
                    val selected = provider.key == store.dnsProvider
                    addCardRow(
                        providersCard,
                        cardRow(
                            "server", provider.label, provider.server,
                            trailing = radioView(selected),
                        ) {
                            store.dnsProvider = provider.key
                            primaryField.setText(provider.server)
                            secondaryField.setText(secondaryByProvider[provider.key] ?: "")
                            buildProviders()
                            reloadVpnIfRunning()
                        },
                    )
                }
            }
            buildProviders()

            val ipv4 = Regex("""^(\d{1,3}\.){3}\d{1,3}$""")
            dnsPage.addView(
                primarySaveButton(t("save_dns")) {
                    val primary = primaryField.text.toString().trim()
                    val secondary = secondaryField.text.toString().trim()
                    fun validIp(value: String): Boolean =
                        ipv4.matches(value) && value.split('.').all { it.toInt() in 0..255 }
                    if (!validIp(primary) || (secondary.isNotEmpty() && !validIp(secondary))) {
                        Toast.makeText(this, t("dns_invalid"), Toast.LENGTH_SHORT).show()
                        return@primarySaveButton
                    }
                    setPrefString("customDnsPrimary", primary)
                    setPrefString("customDnsSecondary", secondary)
                    val match = VpnFeatures.dnsProviders.firstOrNull { it.server == primary }
                    if (match != null) {
                        store.dnsProvider = match.key
                        buildProviders()
                    }
                    reloadVpnIfRunning()
                    toastSaved()
                },
                LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(22) },
            )
        }

        // ---------------- About ----------------
        run {
            // Prominent Tomato VPN logo (the tomato brand drawable).
            val logoTile = FrameLayout(this)
            logoTile.background = rounded(CARD, 34, BORDER)
            val tomatoLogo = ImageView(this)
            tomatoLogo.setImageResource(R.drawable.ic_brand)
            tomatoLogo.scaleType = ImageView.ScaleType.FIT_CENTER
            tomatoLogo.contentDescription = Loc.brand()
            logoTile.addView(
                tomatoLogo,
                FrameLayout.LayoutParams(dp(104), dp(104), Gravity.CENTER),
            )
            val logoRow = LinearLayout(this)
            logoRow.orientation = LinearLayout.HORIZONTAL
            logoRow.gravity = Gravity.CENTER
            logoRow.addView(logoTile, LinearLayout.LayoutParams(dp(136), dp(136)))
            aboutPage.addView(
                logoRow,
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) },
            )
            // Gentle idle pulse so the logo feels alive.
            ObjectAnimator.ofPropertyValuesHolder(
                logoTile,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.035f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.035f),
            ).apply {
                duration = 1600L
                repeatCount = ObjectAnimator.INFINITE
                repeatMode = ObjectAnimator.REVERSE
                interpolator = LinearInterpolator()
                start()
            }
            val brand = textView(Loc.brand(), 27f, TEXT, weight = 3)
            brand.layoutDirection = View.LAYOUT_DIRECTION_LTR
            brand.gravity = Gravity.CENTER
            aboutPage.addView(
                brand,
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) },
            )
            val sloganLine = textView(t("slogan"), 14f, ACCENT_SOFT, weight = 1)
            sloganLine.gravity = Gravity.CENTER
            aboutPage.addView(
                sloganLine,
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) },
            )
            val versionLine = textView(
                t("about_version_line", faDigits(versionName())), 14f, MUTED,
            )
            versionLine.gravity = Gravity.CENTER
            aboutPage.addView(
                versionLine,
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) },
            )
            val links = pageGroupCard(aboutPage, t("group_links"))
            addCardRow(
                links,
                cardRow(
                    "globe", t("about_website"), "persiabot.pages.dev",
                    trailing = chevronView(),
                ) { openUrl("https://persiabot.pages.dev") },
            )
            addCardRow(
                links,
                cardRow(
                    "link", t("about_telegram"), "@persiabot_org",
                    trailing = chevronView(),
                ) { openUrl("https://t.me/persiabot_org") },
            )
            addCardRow(
                links,
                cardRow(
                    "code", t("about_github"), "iamnotmamad/tomato-vpn",
                    trailing = chevronView(),
                ) { openUrl("https://github.com/iamnotmamad/tomato-vpn") },
            )
            addCardRow(
                links,
                cardRow(
                    "shield", t("about_open_source"), t("about_open_source_sub"),
                    trailing = chevronView(),
                ) { openUrl("https://github.com/iamnotmamad/tomato-vpn") },
            )
        }

        // ---------------- Settings main list ----------------
        val scroll = ScrollView(this)
        scroll.layoutDirection = Loc.direction()
        scroll.layoutParams = ViewGroup.LayoutParams(-1, -1)
        scroll.setBackgroundColor(BG)
        scroll.isVerticalScrollBarEnabled = false
        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.layoutDirection = Loc.direction()
        content.setPadding(dp(18), dp(16), dp(18), dp(32))
        scroll.addView(content)
        settingsContent = content
        content.addView(textView(t("settings_title"), 27f, TEXT, weight = 1))
        val (settingsSearchWrap, settingsSearch) = searchField(
            t("settings_search_short"), outlined = true,
        )
        content.addView(
                settingsSearchWrap,
            LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(14) },
        )
        val noResult = textView(t("settings_no_result"), 14f, MUTED)
        noResult.gravity = Gravity.CENTER
        noResult.setPadding(0, dp(20), 0, dp(6))
        noResult.visibility = View.GONE
        content.addView(noResult)

        val groupWrappers = ArrayList<LinearLayout>()
        fun navGroup(
            label: String,
            first: Boolean,
            rows: List<Triple<String, String, () -> Unit>>,
        ) {
            val wrapper = LinearLayout(this)
            wrapper.orientation = LinearLayout.VERTICAL
            wrapper.layoutDirection = Loc.direction()
            wrapper.addView(
                groupLabel(label),
                LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = if (first) dp(22) else dp(22)
                },
            )
            val cardView = groupedCard()
            for ((iconName, rowLabel, action) in rows) {
                addCardRow(
                    cardView,
                    cardRow(
                        iconName, rowLabel, heightDp = 62,
                        trailing = chevronView(), action = action,
                    ),
                )
            }
            wrapper.addView(cardView, LinearLayout.LayoutParams(-1, -2))
            groupWrappers.add(wrapper)
            content.addView(wrapper, LinearLayout.LayoutParams(-1, -2))
        }
        navGroup(
            t("settings_group_general"), first = true,
            listOf(
                Triple("sliders", t("settings_group_general")) {
                    openPage(t("settings_group_general"), generalPage)
                },
                Triple("globe", t("settings_servers_row")) { showLocationPicker() },
            ),
        )
        navGroup(
            t("settings_group_network"), first = false,
            listOf(
                Triple("lockglobe", t("settings_connection_row")) {
                    openPage(t("settings_connection_row"), connectionPage)
                },
                Triple("fork", t("settings_routing_row")) {
                    openPage(t("settings_routing_row"), routingPage)
                },
                Triple("server", "DNS") { openPage("DNS", dnsPage) },
            ),
        )
        navGroup(
            t("settings_group_app"), first = false,
            listOf(
                Triple("info", t("settings_about_row")) {
                    openPage(t("settings_about_row"), aboutPage)
                },
            ),
        )

        fun collectText(view: View, out: StringBuilder) {
            if (view is TextView) {
                out.append(view.text).append(' ').append(view.hint ?: "").append(' ')
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) collectText(view.getChildAt(i), out)
            }
        }
        settingsSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                var anyVisible = false
                for (wrapper in groupWrappers) {
                    if (query.isEmpty()) {
                        wrapper.visibility = View.VISIBLE
                        anyVisible = true
                        continue
                    }
                    val text = StringBuilder()
                    collectText(wrapper, text)
                    val visible = text.toString().lowercase(Locale.ROOT).contains(query)
                    wrapper.visibility = if (visible) View.VISIBLE else View.GONE
                    if (visible) anyVisible = true
                }
                noResult.visibility =
                    if (!anyVisible && query.isNotEmpty()) View.VISIBLE else View.GONE
            }
        })

        settingsRoot.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        settingsRoot.addView(pageScroll, FrameLayout.LayoutParams(-1, -1))
        staggerIn(content, baseDelayMs = 40L, stepMs = 55L)
        return settingsRoot
    }

    private var currentTab = -1

    private fun selectTab(index: Int) {
        if (!::homeContainer.isInitialized) return
        val settings = index == 1
        val changed = currentTab != -1 && currentTab != index
        currentTab = index
        homeContainer.visibility = if (settings) View.GONE else View.VISIBLE
        settingsContainer.visibility = if (settings) View.VISIBLE else View.GONE
        if (changed) {
            // Slide toward the tapped tab (mirrored in RTL).
            val dir = if (settings) 1 else -1
            val slide = if (Loc.isRtl()) -22 * dir else 22 * dir
            animateIn(
                if (settings) settingsContainer else homeContainer,
                fromYdp = 6, fromXdp = slide, durationMs = 300L,
            )
            if (settings) {
                settingsContent?.let { staggerIn(it, baseDelayMs = 50L, stepMs = 50L) }
            } else if (::homeRoot.isInitialized) {
                staggerIn(homeRoot, baseDelayMs = 40L, stepMs = 45L)
            }
            val pill = if (settings) settingsPill else homePill
            pill.scaleX = 0.82f
            pill.scaleY = 0.82f
            pill.animate().scaleX(1f).scaleY(1f).setDuration(260L)
                .setInterpolator(DecelerateInterpolator(2f)).start()
        }
        homePill.background = if (settings) null else rounded(CARD_ACTIVE, 17, BORDER)
        settingsPill.background = if (settings) rounded(CARD_ACTIVE, 17, BORDER) else null
        homeTabIcon.setColorFilter(if (settings) MUTED else ACCENT_SOFT)
        settingsTabIcon.setColorFilter(if (settings) ACCENT_SOFT else MUTED)
        homeTabLabel.setTextColor(if (settings) MUTED else TEXT)
        settingsTabLabel.setTextColor(if (settings) TEXT else MUTED)
        homeTabLabel.typeface = if (settings) Fonts.medium(this) else Fonts.bold(this)
        settingsTabLabel.typeface = if (settings) Fonts.bold(this) else Fonts.medium(this)
        if (settings && !settingsBuilt) {
            settingsBuilt = true
            val content = buildSettingsContent { selectTab(0) }
            settingsContainer.addView(content, FrameLayout.LayoutParams(-1, -1))
            val target = settingsExtraTarget
            if (target != null) {
                // settingsExtra children: guide, features, footer.
                val children = ArrayList<View>()
                while (settingsExtra.childCount > 0) {
                    val child = settingsExtra.getChildAt(0)
                    settingsExtra.removeView(child)
                    children.add(child)
                }
                children.forEach { child ->
                    target.addView(child, LinearLayout.LayoutParams(-1, -2))
                }
            }
        }
    }

    private fun showGuideDialog(welcome: Boolean) {
        store.guideSeen = true
        val scroll = ScrollView(this)
        scroll.layoutDirection = Loc.direction()
        scroll.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (resources.displayMetrics.heightPixels * 0.68f).toInt(),
        )
        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.layoutDirection = Loc.direction()
        content.setPadding(dp(22), dp(20), dp(22), dp(12))
        scroll.addView(content)

        val logo = FrameLayout(this)
        logo.background = rounded(CARD_ACTIVE, 15, BORDER)
        val logoIcon = ImageView(this)
        logoIcon.setImageResource(R.drawable.ic_brand)
        logo.addView(logoIcon, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))
        content.addView(
            logo,
            LinearLayout.LayoutParams(dp(72), dp(72)).apply { gravity = Gravity.CENTER_HORIZONTAL },
        )

        val title = textView(
            if (welcome) t("guide_welcome_title") else t("guide_title"),
            21f,
            TEXT,
            weight = 3,
        )
        title.gravity = Gravity.CENTER
        title.maxLines = 2
        content.addView(
            title,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) },
        )

        val subtitleText = if (welcome) t("slogan") else t("guide_subtitle")
        val subtitle = textView(subtitleText, 13.5f, ACCENT_SOFT, weight = 1)
        subtitle.gravity = Gravity.CENTER
        content.addView(
            subtitle,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) },
        )

        val steps = listOf(
            Triple(t("guide_step1_title"), t("guide_step1_desc"), "1"),
            Triple(t("guide_step2_title"), t("guide_step2_desc", Countries.free.size), "2"),
            Triple(t("guide_step3_title"), t("guide_step3_desc"), "3"),
        )
        for ((index, step) in steps.withIndex()) {
            content.addView(
                guideStep(step.third, step.first, step.second),
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = if (index == 0) dp(16) else dp(13) },
            )
        }

        val tips = LinearLayout(this)
        tips.orientation = LinearLayout.VERTICAL
        tips.layoutDirection = Loc.direction()
        tips.setPadding(dp(18), dp(16), dp(18), dp(16))
        tips.background = rounded(PANEL_ALT, 24, BORDER)
        val tipsTitle = textView(t("guide_tips_title"), 13.5f, ACCENT_SOFT, weight = 2)
        tips.addView(tipsTitle)
        val freeNames = Countries.free.joinToString(if (Loc.isRtl()) "، " else ", ") { Countries.name(it) }
        val tipTexts = listOf(
            t("guide_tip_1", freeNames),
            t("guide_tip_2"),
            t("guide_tip_3"),
        )
        for ((index, tipText) in tipTexts.withIndex()) {
            val tipRow = LinearLayout(this)
            tipRow.orientation = LinearLayout.HORIZONTAL
            val bullet = textView("•", 13f, ACCENT_HOT, weight = 2)
            tipRow.addView(bullet, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(7) })
            val text = textView(tipText, 13f, TEXT)
            text.setLineSpacing(0f, 1.22f)
            tipRow.addView(
                text,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            tips.addView(
                tipRow,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = if (index == 0) dp(8) else dp(7) },
            )
        }
        content.addView(
            tips,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) },
        )

        val dialog = AlertDialog.Builder(this)
            .setView(scroll)
            .setPositiveButton(if (welcome) t("guide_start") else t("guide_close"), null)
            .create()
        dialog.show()
        styleDialog(dialog)
    }

}

internal class PowerButton(context: Context) : FrameLayout(context) {
    enum class Mode { IDLE, CONNECTING, CONNECTED, PROBLEM, DISABLED }

    private val core = PowerCoreView(context)
    private var popAnimator: ValueAnimator? = null

    var mode: Mode = Mode.IDLE
        set(value) {
            if (field == value) return
            field = value
            core.mode = value
            popAnimator?.cancel()
            popAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 430L
                interpolator = DecelerateInterpolator()
                addUpdateListener { core.pop = it.animatedValue as Float }
                start()
            }
        }

    init {
        isClickable = true
        isFocusable = true
        contentDescription = Loc.t("power_connect")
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

/** Circular power button: soft glyph, accent ring when connected, a sweep
 *  arc while connecting (the button stays tappable to cancel). */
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

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1B0D11")
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpf(1f)
        color = Color.parseColor("#361A20")
    }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dpf(3f)
    }
    private val glyph = RectF()
    private val arcRect = RectF()
    private var phase = 0f
    private var phaseAnimator: ValueAnimator? = null

    private fun resume() {
        if (phaseAnimator != null) return
        phaseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1400L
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
        val radius = minOf(width, height) / 2f - dpf(6f)
        canvas.save()
        val scale = 1f + 0.04f * pop
        canvas.scale(scale, scale, cx, cy)

        // Soft shadow under the circle.
        fillPaint.setShadowLayer(dpf(18f), 0f, dpf(10f), Color.argb(140, 0, 0, 0))
        canvas.drawCircle(cx, cy, radius, fillPaint)
        fillPaint.clearShadowLayer()
        borderPaint.color = when (mode) {
            PowerButton.Mode.CONNECTED -> Color.parseColor("#FF4B4B")
            PowerButton.Mode.PROBLEM -> Color.parseColor("#FF6B75")
            else -> Color.parseColor("#361A20")
        }
        canvas.drawCircle(cx, cy, radius, borderPaint)

        val wave = (kotlin.math.sin(phase * Math.PI * 2.0).toFloat() + 1f) / 2f
        when (mode) {
            PowerButton.Mode.CONNECTING -> {
                arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
                arcPaint.color = Color.argb(46, 255, 75, 75)
                canvas.drawArc(arcRect, 0f, 360f, false, arcPaint)
                arcPaint.color = Color.parseColor("#FF4B4B")
                canvas.drawArc(arcRect, phase * 360f - 90f, 100f, false, arcPaint)
            }
            PowerButton.Mode.CONNECTED -> {
                arcPaint.color = Color.argb((40 + 60 * wave).toInt(), 255, 75, 75)
                canvas.drawCircle(cx, cy, radius + dpf(4f) + dpf(3f) * wave, arcPaint)
            }
            PowerButton.Mode.IDLE -> {
                // Gentle breathing pulse inviting the tap.
                arcPaint.color = Color.argb((14 + 30 * wave).toInt(), 255, 140, 125)
                canvas.drawCircle(cx, cy, radius + dpf(3f) + dpf(4f) * wave, arcPaint)
            }
            PowerButton.Mode.DISABLED -> {
                arcPaint.color = Color.argb((30 + 50 * wave).toInt(), 255, 140, 125)
                canvas.drawArc(
                    RectF(cx - radius, cy - radius, cx + radius, cy + radius),
                    phase * 360f - 90f, 70f, false, arcPaint,
                )
            }
            else -> {}
        }

        glyphPaint.color = when (mode) {
            PowerButton.Mode.CONNECTING -> Color.parseColor("#FF4B4B")
            PowerButton.Mode.PROBLEM -> Color.parseColor("#FF6B75")
            PowerButton.Mode.DISABLED -> Color.parseColor("#8E6C70")
            else -> Color.parseColor("#FF8C7D")
        }
        glyphPaint.strokeWidth = radius * 0.075f
        val gr = radius * 0.37f
        glyph.set(cx - gr, cy - gr, cx + gr, cy + gr)
        canvas.drawArc(glyph, -55f, 290f, false, glyphPaint)
        canvas.drawLine(cx, cy - gr * 1.45f, cx, cy - gr * 0.2f, glyphPaint)
        canvas.restore()
    }
}

/** Concentric rings behind the power button (236/308/380/456dp). */
internal class RingsView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = Color.argb(33, 255, 75, 75)
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        for (diameter in intArrayOf(236, 308, 380, 456)) {
            canvas.drawCircle(cx, cy, diameter * density / 2f, paint)
        }
    }
}

internal class WorldMapView(context: Context) : View(context) {
    private val bitmap: Bitmap? = try {
        BitmapFactory.decodeResource(resources, R.drawable.zb_world_map)
    } catch (_: Throwable) {
        null
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        alpha = 34
        colorFilter = PorterDuffColorFilter(Color.parseColor("#FF8C7D"), PorterDuff.Mode.SRC_IN)
    }
    private val src = android.graphics.Rect()
    private val dst = RectF()

    override fun onDraw(canvas: Canvas) {
        val bmp = bitmap ?: return
        if (width <= 0 || height <= 0) return
        // Cover the hero width, cropped by the screen edges.
        val scale = maxOf(width / bmp.width.toFloat(), height / bmp.height.toFloat())
        val drawWidth = bmp.width * scale
        val drawHeight = bmp.height * scale
        val left = (width - drawWidth) / 2f
        val top = (height - drawHeight) / 2f
        src.set(0, 0, bmp.width, bmp.height)
        dst.set(left, top, left + drawWidth, top + drawHeight)
        canvas.drawBitmap(bmp, src, dst, paint)
    }
}
