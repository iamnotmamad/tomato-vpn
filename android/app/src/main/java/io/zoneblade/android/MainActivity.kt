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
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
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

        private val quickCountries: List<Country> =
            Countries.free.mapNotNull { Countries.find(it) }

        private val BG = Color.parseColor("#0B0506")
        private val BG_TOP = Color.parseColor("#210B10")
        private val BG_DEEP = Color.parseColor("#070304")
        private val CARD = Color.parseColor("#160C0F")
        private val PANEL = CARD
        private val PANEL_ALT = Color.parseColor("#261418")
        private val PANEL_HOVER = Color.parseColor("#351A20")
        private val INNER = Color.parseColor("#100709")
        private val CARD_ACTIVE = Color.parseColor("#36181E")
        private val TEXT = Color.parseColor("#FFF4F2")
        private val MUTED = Color.parseColor("#CDA9AB")
        private val ACCENT = Color.parseColor("#FF4B4B")
        private val ACCENT_DEEP = Color.parseColor("#D92B3A")
        private val ACCENT_HOT = Color.parseColor("#FF7A5C")
        private val ACCENT_SOFT = Color.parseColor("#FFB6A6")
        private val GREEN = Color.parseColor("#34D399")
        private val DANGER = Color.parseColor("#FF8F86")
        private val WARN = Color.parseColor("#FFC857")
        private val BORDER = Color.argb(46, 255, 140, 120)
        private val BORDER_STRONG = Color.argb(135, 255, 100, 85)
        private val ACCENT_TINT = Color.argb(42, 255, 75, 75)
        private val GREEN_TINT = Color.argb(38, 52, 211, 153)
        private val YELLOW_TINT = Color.argb(36, 255, 200, 87)
        private val DIALOG_BG = Color.parseColor("#160B0E")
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
    private var lastFlagCountry = ""
    private var statusPulse: ObjectAnimator? = null
    private val entranceViews = ArrayList<View>()

    private lateinit var statusText: TextView
    private lateinit var statusDot: View
    private lateinit var exitText: TextView
    private lateinit var exitCountryText: TextView
    private lateinit var connectButton: PowerButton
    private lateinit var errorText: TextView
    private lateinit var heroHint: TextView
    private lateinit var heroRegisterButton: Button
    private lateinit var accountPlanText: TextView
    private lateinit var accountText: TextView
    private lateinit var accountButtons: LinearLayout
    private lateinit var linkText: TextView
    private lateinit var locLabel: TextView
    private lateinit var selectedLocationText: TextView
    private lateinit var selectedCodeText: TextView
    private lateinit var selectedConnectedText: TextView
    private lateinit var selectedFlag: ImageView
    private lateinit var planMini: TextView
    private lateinit var deviceStatusSummary: TextView
    private lateinit var deviceBadge: ImageView
    private lateinit var featuresList: LinearLayout
    private lateinit var homeScroll: ScrollView
    private lateinit var settingsContainer: FrameLayout
    private lateinit var homeTab: TextView
    private lateinit var settingsTab: TextView
    private lateinit var settingsExtra: LinearLayout
    private var settingsBuilt = false
    private var lastFeaturesSignature = ""
    private var lastAccountSignature = ""
    private var cachedApps: List<AppEntry>? = null
    private val appIconCache = LruCache<String, Drawable>(128)
    private val appIconLoading = HashSet<String>()
    private var connectAttemptAt = 0L
    private var connectionTimedOut = false
    private var autoConnectTried = false
    private val flagCache = LruCache<String, Bitmap>(32)
    private val countryRows = LinkedHashMap<String, LinearLayout>()
    private val countryChecks = LinkedHashMap<String, View>()
    private val countryTags = LinkedHashMap<String, TextView>()
    private val countryCodes = LinkedHashMap<String, TextView>()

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
        window.navigationBarColor = BG_DEEP

        val scroll = ScrollView(this)
        scroll.layoutDirection = Loc.direction()
        scroll.background = gradient(
            intArrayOf(BG_TOP, BG, BG),
            0,
            orientation = GradientDrawable.Orientation.TOP_BOTTOM,
        )
        scroll.isFillViewport = true
        scroll.fitsSystemWindows = true
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = Loc.direction()
        root.setPadding(dp(16), dp(16), dp(16), dp(72))
        scroll.addView(
            root,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        homeScroll = scroll
        val shell = FrameLayout(this)
        shell.layoutDirection = Loc.direction()
        shell.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        settingsContainer = FrameLayout(this)
        settingsContainer.layoutDirection = Loc.direction()
        settingsContainer.setBackgroundColor(BG)
        settingsContainer.visibility = View.GONE
        shell.addView(settingsContainer, FrameLayout.LayoutParams(-1, -1))
        val tabBar = LinearLayout(this)
        tabBar.orientation = LinearLayout.HORIZONTAL
        tabBar.layoutDirection = Loc.direction()
        tabBar.setPadding(dp(6), dp(6), dp(6), dp(6))
        tabBar.background = rounded(PANEL_ALT, 22, BORDER_STRONG)
        tabBar.elevation = dp(10).toFloat()
        homeTab = textView(t("tab_home"), 14f, TEXT, weight = 2)
        settingsTab = textView(t("tab_settings"), 14f, MUTED, weight = 2)
        for ((tab, index) in listOf(homeTab to 0, settingsTab to 1)) {
            tab.gravity = Gravity.CENTER
            tab.isClickable = true
            tab.setOnClickListener { selectTab(index) }
            tabBar.addView(tab, LinearLayout.LayoutParams(0, dp(46), 1f))
        }
        shell.addView(tabBar, FrameLayout.LayoutParams(-1, dp(58), Gravity.BOTTOM).apply {
            marginStart = dp(16); marginEnd = dp(16); bottomMargin = dp(14)
        })
        setContentView(shell)
        selectTab(0)

        // -----------------------------------------------------------------
        // Header
        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL

        val brand = FrameLayout(this)
        brand.background = gradient(
            intArrayOf(Color.parseColor("#34131A"), Color.parseColor("#1C0A0E")),
            14,
            BORDER_STRONG,
        )
        val brandIcon = ImageView(this)
        brandIcon.setImageResource(R.drawable.ic_brand)
        brandIcon.layoutParams = FrameLayout.LayoutParams(dp(27), dp(27), Gravity.CENTER)
        brand.addView(brandIcon)
        header.addView(brand, LinearLayout.LayoutParams(dp(44), dp(44)))

        val headerCol = LinearLayout(this)
        headerCol.orientation = LinearLayout.VERTICAL
        val brandTitle = textView(Loc.brand(), 21f, TEXT, weight = 3)
        brandTitle.letterSpacing = 0.01f
        headerCol.addView(brandTitle)
        val taglineRow = LinearLayout(this)
        taglineRow.orientation = LinearLayout.HORIZONTAL
        taglineRow.gravity = Gravity.CENTER_VERTICAL
        val sloganText = textView(t("slogan"), 11f, ACCENT_SOFT, weight = 1)
        sloganText.isSingleLine = true
        sloganText.ellipsize = TextUtils.TruncateAt.END
        taglineRow.addView(
            sloganText,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        val langToggle = textView(if (Loc.language == "en") "فا" else "EN", 11f, TEXT, weight = 2)
        langToggle.gravity = Gravity.CENTER
        langToggle.setPadding(dp(10), dp(4), dp(10), dp(4))
        langToggle.background = pressable(rounded(ACCENT_TINT, 9, BORDER_STRONG))
        langToggle.isClickable = true
        langToggle.setOnClickListener { toggleLanguage() }
        taglineRow.addView(
            langToggle,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(6) },
        )
        headerCol.addView(
            taglineRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(2) },
        )
        header.addView(
            headerCol,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(11)
                marginEnd = dp(6)
            },
        )

        val guideButton = iconButton("shield_check", ACCENT_SOFT) { showGuideDialog(false) }
        header.addView(guideButton)
        val settingsButton = iconButton("settings", TEXT) { selectTab(1) }
        header.addView(
            settingsButton,
            LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginStart = dp(6) },
        )
        root.addView(header, cardParams(0))
        entranceViews.add(header)

        // -----------------------------------------------------------------
        // Hero card
        val hero = FrameLayout(this)
        hero.background = gradient(
            intArrayOf(Color.parseColor("#34131A"), Color.parseColor("#1D0B0F"), Color.parseColor("#120709")),
            26,
            BORDER_STRONG,
        )
        hero.clipToOutline = true

        hero.addView(
            WorldMapView(this),
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
        )

        val heroContent = LinearLayout(this)
        heroContent.orientation = LinearLayout.VERTICAL
        heroContent.gravity = Gravity.CENTER_HORIZONTAL
        heroContent.setPadding(dp(16), dp(18), dp(16), dp(16))

        connectButton = PowerButton(this)
        connectButton.setOnClickListener { onConnectClicked() }
        heroContent.addView(connectButton, LinearLayout.LayoutParams(dp(132), dp(132)))

        val statusRow = LinearLayout(this)
        statusRow.orientation = LinearLayout.HORIZONTAL
        statusRow.gravity = Gravity.CENTER_VERTICAL
        statusDot = View(this)
        statusDot.background = oval(MUTED)
        statusRow.addView(
            statusDot,
            LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(9) },
        )
        statusText = textView(t("status_not_connected"), 24f, TEXT, weight = 2)
        statusRow.addView(statusText)
        heroContent.addView(
            statusRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) },
        )

        errorText = textView("", 12.5f, DANGER)
        errorText.gravity = Gravity.CENTER
        errorText.setLineSpacing(0f, 1.15f)
        errorText.visibility = View.GONE
        heroContent.addView(
            errorText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) },
        )

        heroHint = textView("", 12f, MUTED)
        heroHint.gravity = Gravity.CENTER
        heroHint.setLineSpacing(0f, 1.15f)
        heroContent.addView(
            heroHint,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) },
        )

        heroRegisterButton = makeButton(t("register_device"), true)
        heroRegisterButton.setOnClickListener { if (!registering) startRegistration() }
        heroContent.addView(
            heroRegisterButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(40),
            ).apply {
                topMargin = dp(8)
                marginStart = dp(8)
                marginEnd = dp(8)
            },
        )

        // Connection details inset panel
        val details = LinearLayout(this)
        details.orientation = LinearLayout.VERTICAL
        details.setPadding(dp(15), dp(14), dp(15), dp(14))
        details.background = rounded(Color.argb(205, 15, 7, 9), 18, BORDER)

        val detailsHeader = LinearLayout(this)
        detailsHeader.orientation = LinearLayout.HORIZONTAL
        detailsHeader.gravity = Gravity.CENTER_VERTICAL
        detailsHeader.addView(icon("sliders", 16, ACCENT_HOT))
        val detailsTitle = textView(t("details_title"), 13f, TEXT, weight = 2)
        detailsHeader.addView(
            detailsTitle,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) },
        )
        planMini = textView(t("plan_free"), 9f, ACCENT_SOFT, weight = 2)
        planMini.setPadding(dp(7), dp(2), dp(7), dp(2))
        planMini.background = rounded(ACCENT_TINT, 11, BORDER)
        detailsHeader.addView(planMini)
        details.addView(detailsHeader)

        val locationRow = LinearLayout(this)
        locationRow.orientation = LinearLayout.HORIZONTAL
        locationRow.gravity = Gravity.CENTER_VERTICAL
        selectedFlag = ImageView(this)
        selectedFlag.scaleType = ImageView.ScaleType.FIT_CENTER
        locationRow.addView(selectedFlag, LinearLayout.LayoutParams(dp(52), dp(39)))

        val locationCol = LinearLayout(this)
        locationCol.orientation = LinearLayout.VERTICAL
        locLabel = textView(t("selected_location"), 10f, MUTED, weight = 2)
        locLabel.letterSpacing = 0.08f
        locationCol.addView(locLabel)
        selectedLocationText = textView("", 18f, TEXT, weight = 2)
        selectedLocationText.isSingleLine = true
        selectedLocationText.ellipsize = TextUtils.TruncateAt.END
        locationCol.addView(selectedLocationText)
        val codeRow = LinearLayout(this)
        codeRow.orientation = LinearLayout.HORIZONTAL
        codeRow.gravity = Gravity.CENTER_VERTICAL
        selectedCodeText = textView("GB", 11f, ACCENT_SOFT, weight = 2)
        selectedCodeText.setPadding(dp(7), dp(2), dp(7), dp(2))
        selectedCodeText.background = rounded(PANEL_ALT, 6)
        codeRow.addView(selectedCodeText)
        selectedConnectedText = textView(t("selected"), 11f, MUTED, weight = 2)
        codeRow.addView(
            selectedConnectedText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(8) },
        )
        locationCol.addView(
            codeRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) },
        )
        locationRow.addView(
            locationCol,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) },
        )
        details.addView(
            locationRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) },
        )

        deviceStatusSummary = textView("", 11f, WARN)
        deviceStatusSummary.setLineSpacing(0f, 1.1f)
        deviceStatusSummary.visibility = View.GONE
        details.addView(
            deviceStatusSummary,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )

        val divider = View(this)
        divider.setBackgroundColor(BORDER)
        details.addView(
            divider,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(12)
                bottomMargin = dp(10)
            },
        )

        val ipRow = LinearLayout(this)
        ipRow.orientation = LinearLayout.HORIZONTAL
        ipRow.gravity = Gravity.CENTER_VERTICAL
        ipRow.addView(icon("globe", 15, MUTED))
        val ipLabel = textView(t("public_ip"), 11f, MUTED)
        ipRow.addView(
            ipLabel,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) },
        )
        exitText = textView("—", 13f, TEXT, weight = 2)
        exitText.layoutDirection = View.LAYOUT_DIRECTION_LTR
        ipRow.addView(exitText)
        exitCountryText = textView("", 11f, ACCENT_SOFT, weight = 2)
        ipRow.addView(
            exitCountryText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(6) },
        )
        details.addView(ipRow)

        val allLocations = LinearLayout(this)
        allLocations.orientation = LinearLayout.HORIZONTAL
        allLocations.gravity = Gravity.CENTER_VERTICAL
        allLocations.setPadding(dp(12), 0, dp(10), 0)
        allLocations.background = pressable(rounded(PANEL_ALT, 12, BORDER))
        allLocations.setOnClickListener { showLocationPicker() }
        allLocations.addView(icon("globe", 16, ACCENT_HOT))
        val allLocationsLabel = textView(t("all_locations"), 12f, TEXT, weight = 2)
        allLocations.addView(
            allLocationsLabel,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) },
        )
        val countBadge = textView(Countries.all.size.toString(), 10f, ACCENT_SOFT, weight = 2)
        countBadge.setPadding(dp(8), dp(2), dp(8), dp(2))
        countBadge.background = rounded(ACCENT_TINT, 11, BORDER)
        allLocations.addView(countBadge)
        details.addView(
            allLocations,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(42),
            ).apply { topMargin = dp(12) },
        )

        heroContent.addView(
            details,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(16) },
        )
        hero.addView(
            heroContent,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT),
        )
        root.addView(hero, cardParams(16))
        entranceViews.add(hero)

        // -----------------------------------------------------------------
        // Quick connect card
        val quickCard = card()
        val quickHeader = sectionHeader(
            "bolt",
            t("quick_title"),
            t("quick_subtitle", quickCountries.size, Countries.all.size),
        )
        quickHeader.addView(icon("shield", 18, MUTED))
        quickCard.addView(quickHeader)

        val grid = LinearLayout(this)
        grid.orientation = LinearLayout.VERTICAL
        val chunked = quickCountries.chunked(3)
        for ((rowIndex, chunk) in chunked.withIndex()) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            for ((index, item) in chunk.withIndex()) {
                val itemView = buildCountryCard(item)
                row.addView(
                    itemView,
                    LinearLayout.LayoutParams(0, dp(104), 1f).apply {
                        if (index > 0) marginStart = dp(8)
                    },
                )
            }
            for (i in chunk.size until 3) {
                row.addView(
                    View(this),
                    LinearLayout.LayoutParams(0, 1, 1f).apply {
                        if (i > 0) marginStart = dp(8)
                    },
                )
            }
            grid.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { if (rowIndex > 0) topMargin = dp(8) },
            )
        }
        quickCard.addView(
            grid,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) },
        )
        root.addView(quickCard, cardParams(14))
        entranceViews.add(quickCard)

        // Arman-style mode selector + unlimited traffic card
        val modeRow = LinearLayout(this)
        modeRow.orientation = LinearLayout.HORIZONTAL
        modeRow.layoutDirection = Loc.direction()
        modeRow.setPadding(dp(5), dp(5), dp(5), dp(5))
        modeRow.background = rounded(PANEL_ALT, 26, BORDER)
        fun modeChip(label: String, active: Boolean, action: () -> Unit): TextView {
            val chip = textView(label, 12.5f, if (active) TEXT else MUTED, weight = 2)
            chip.gravity = Gravity.CENTER
            chip.isClickable = true
            if (active) chip.background = rounded(CARD_ACTIVE, 21, BORDER_STRONG)
            chip.setOnClickListener { action() }
            return chip
        }
        modeRow.addView(modeChip(t("mode_all_apps"), store.perAppMode == PER_APP_OFF) {
            store.perAppMode = PER_APP_OFF; reloadVpnIfRunning(); recreate()
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        modeRow.addView(modeChip(t("mode_selected_apps"), store.perAppMode == PER_APP_ONLY) {
            showPerAppPickerDialog(cachedApps ?: emptyList(), store.perAppPackages) { updated ->
                        if (updated.isNotEmpty()) {
                            store.perAppPackages = updated
                            store.perAppMode = PER_APP_ONLY
                            reloadVpnIfRunning(); recreate()
                        }
                    }
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        modeRow.addView(modeChip(t("mode_proxy"), false) { selectTab(1) },
            LinearLayout.LayoutParams(0, dp(42), 1f))
        root.addView(modeRow, cardParams(14))

        val unlimitedCard = card()
        val unlimitedRow = LinearLayout(this)
        unlimitedRow.orientation = LinearLayout.HORIZONTAL
        unlimitedRow.gravity = Gravity.CENTER_VERTICAL
        unlimitedRow.layoutDirection = Loc.direction()
        val infinity = textView("∞", 34f, ACCENT_SOFT, weight = 3)
        infinity.gravity = Gravity.CENTER
        infinity.background = oval(ACCENT_TINT)
        unlimitedRow.addView(infinity, LinearLayout.LayoutParams(dp(58), dp(58)))
        val unlimitedCol = LinearLayout(this)
        unlimitedCol.orientation = LinearLayout.VERTICAL
        unlimitedCol.addView(textView(t("traffic_label"), 11f, MUTED, weight = 2))
        unlimitedCol.addView(textView(t("traffic_unlimited"), 19f, TEXT, weight = 3))
        unlimitedRow.addView(unlimitedCol, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
        unlimitedCard.addView(unlimitedRow)
        root.addView(unlimitedCard, cardParams(14))

        // Everything below the connect + quick-connect cards lives in Settings.
        settingsExtra = LinearLayout(this)
        settingsExtra.orientation = LinearLayout.VERTICAL
        settingsExtra.layoutDirection = Loc.direction()

        // -----------------------------------------------------------------
        // Quick guide card
        val guideCard = card()
        guideCard.addView(sectionHeader("shield_check", t("guide_title"), t("guide_subtitle")))
        val steps = listOf(
            Triple(t("guide_step1_title"), t("guide_step1_desc"), "1"),
            Triple(t("guide_step2_title"), t("guide_step2_desc", Countries.all.size), "2"),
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
                dp(42),
            ).apply { topMargin = dp(14) },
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
                dp(42),
            ).apply { topMargin = dp(12) },
        )
        settingsExtra.addView(featuresCard, cardParams(14))

        // -----------------------------------------------------------------
        // This device card
        val accountCard = card()
        val accountHeader = sectionHeader("user", t("device_title"), t("device_subtitle"))
        deviceBadge = icon("check", 13, GREEN)
        deviceBadge.setPadding(dp(5), dp(5), dp(5), dp(5))
        deviceBadge.background = oval(GREEN_TINT)
        deviceBadge.visibility = View.GONE
        accountHeader.addView(deviceBadge, LinearLayout.LayoutParams(dp(24), dp(24)))
        accountCard.addView(accountHeader)

        accountPlanText = textView("", 13f, TEXT, weight = 2)
        accountCard.addView(
            accountPlanText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) },
        )
        accountText = textView("", 12f, MUTED)
        accountText.setLineSpacing(0f, 1.2f)
        accountCard.addView(
            accountText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) },
        )
        linkText = textView("", 12.5f, ACCENT_SOFT, weight = 2)
        linkText.visibility = View.GONE
        linkText.setOnClickListener { linkInfo?.let { openUrl(it.second) } }
        accountCard.addView(
            linkText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) },
        )
        accountButtons = LinearLayout(this)
        accountButtons.orientation = LinearLayout.VERTICAL
        accountCard.addView(
            accountButtons,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) },
        )
        settingsExtra.addView(accountCard, cardParams(14))

        val footer = LinearLayout(this)
        footer.orientation = LinearLayout.VERTICAL
        footer.setPadding(dp(4), dp(18), dp(4), 0)
        val footerSlogan = textView(Loc.brand() + " · " + t("slogan"), 12f, ACCENT_SOFT, weight = 2)
        footerSlogan.gravity = Gravity.CENTER
        footer.addView(footerSlogan)
        val footerNote = textView(
            t(
                "footer_note",
                Countries.free.joinToString(if (Loc.isRtl()) "، " else ", ") { Countries.name(it) },
                Countries.all.size,
            ),
            11f,
            MUTED,
        )
        footerNote.setPadding(0, dp(6), 0, 0)
        footerNote.gravity = Gravity.CENTER
        footerNote.setLineSpacing(0f, 1.2f)
        footer.addView(footerNote)
        settingsExtra.addView(footer)

        VpnState.addListener(vpnListener)
        render()
        maybeAutoConnect(savedInstanceState == null)
        startEntranceAnimations()
        if (savedInstanceState == null && !store.guideSeen) {
            root.postDelayed({
                if (!isFinishing && !isDestroyed && !store.guideSeen) showGuideDialog(true)
            }, 650L)
        }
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
        statusPulse?.cancel()
        statusPulse = null
        main.removeCallbacksAndMessages(null)
        work.shutdownNow()
        super.onDestroy()
    }

    // ---------------------------------------------------------------------
    // View helpers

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

    private fun pressable(background: Drawable, rippleColor: Int = 0x33FFB4A3): Drawable =
        RippleDrawable(ColorStateList.valueOf(rippleColor), background, null)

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
        view.includeFontPadding = false
        return view
    }

    private fun icon(name: String, sizeDp: Int, tint: Int): ImageView {
        val view = ImageView(this)
        val res = resources.getIdentifier("zb_ic_$name", "drawable", packageName)
        if (res != 0) view.setImageResource(res)
        view.setColorFilter(tint)
        view.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        return view
    }

    private fun iconTile(name: String, sizeDp: Int, iconDp: Int, tint: Int, fill: Int): FrameLayout {
        val tile = FrameLayout(this)
        tile.background = rounded(fill, 11, BORDER)
        tile.addView(icon(name, iconDp, tint), FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER))
        tile.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        return tile
    }

    private fun iconButton(name: String, tint: Int, onClick: () -> Unit): FrameLayout {
        val button = FrameLayout(this)
        button.background = pressable(rounded(PANEL_ALT, 12, BORDER))
        button.isClickable = true
        button.isFocusable = true
        button.setOnClickListener { onClick() }
        button.addView(icon(name, 18, tint), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        button.layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
        return button
    }

    private fun sectionHeader(iconName: String, title: String, subtitle: String): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(iconTile(iconName, 36, 18, ACCENT_HOT, ACCENT_TINT))
        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.addView(textView(title, 14f, TEXT, weight = 2))
        val sub = textView(subtitle, 10f, MUTED)
        sub.isSingleLine = true
        sub.ellipsize = TextUtils.TruncateAt.END
        column.addView(sub)
        row.addView(
            column,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
                marginEnd = dp(8)
            },
        )
        return row
    }

    private fun guideStep(number: String, title: String, desc: String): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val badge = textView(number, 12f, Color.WHITE, weight = 2)
        badge.gravity = Gravity.CENTER
        badge.background = gradient(intArrayOf(ACCENT, ACCENT_DEEP), 14)
        row.addView(badge, LinearLayout.LayoutParams(dp(28), dp(28)))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.addView(textView(title, 13f, TEXT, weight = 2))
        val detail = textView(desc, 11.5f, MUTED)
        detail.setLineSpacing(0f, 1.18f)
        col.addView(
            detail,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(2) },
        )
        row.addView(
            col,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(11) },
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
        view.setPadding(dp(16), dp(15), dp(16), dp(15))
        view.background = rounded(CARD, 20, BORDER)
        return view
    }

    private fun cardParams(top: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(top) }

    private fun buildCountryCard(item: Country): LinearLayout {
        val view = LinearLayout(this)
        view.orientation = LinearLayout.VERTICAL
        view.setPadding(dp(9), dp(8), dp(9), dp(7))
        view.background = pressable(rounded(PANEL_ALT, 14, BORDER))
        view.isClickable = true
        view.setOnClickListener { onCountryClicked(item.code) }

        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.addView(flagView(item.code, 34))
        top.addView(
            View(this),
            LinearLayout.LayoutParams(0, 1, 1f),
        )
        val checkWrap = FrameLayout(this)
        checkWrap.background = oval(ACCENT)
        checkWrap.addView(icon("check", 11, Color.WHITE), FrameLayout.LayoutParams(dp(11), dp(11), Gravity.CENTER))
        top.addView(checkWrap, LinearLayout.LayoutParams(dp(18), dp(18)))
        view.addView(
            top,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        val code = textView(item.code, 13f, TEXT, weight = 2)
        view.addView(
            code,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(5) },
        )
        val name = textView(Countries.name(item.code), 9.5f, MUTED)
        name.isSingleLine = true
        name.ellipsize = TextUtils.TruncateAt.END
        view.addView(
            name,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        val tag = textView(t("tag_free"), 9f, MUTED)
        tag.isSingleLine = true
        view.addView(
            tag,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) },
        )

        countryRows[item.code] = view
        countryChecks[item.code] = checkWrap
        countryTags[item.code] = tag
        countryCodes[item.code] = code
        return view
    }

    private fun makeButton(text: String, primary: Boolean): Button {
        val button = Button(this)
        button.text = text
        button.isAllCaps = false
        button.isSingleLine = true
        button.ellipsize = TextUtils.TruncateAt.END
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (primary) 14f else 13f)
        button.setTextColor(if (primary) Color.WHITE else TEXT)
        button.typeface = Fonts.bold(this)
        if (primary) {
            button.background = pressable(
                gradient(
                    intArrayOf(ACCENT, ACCENT_DEEP),
                    12,
                    Color.parseColor("#B3FF9A8A"),
                ),
            )
        } else {
            button.background = pressable(rounded(PANEL_ALT, 12, BORDER))
        }
        button.stateListAnimator = null
        button.minHeight = 0
        button.minimumHeight = 0
        button.minWidth = 0
        button.minimumWidth = 0
        button.setPadding(dp(14), 0, dp(14), 0)
        button.gravity = Gravity.CENTER
        button.includeFontPadding = false
        return button
    }

    private fun weightedParams(start: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, dp(44), 1f).apply {
            if (start != 0) marginStart = dp(start)
        }

    private fun styleRadio(button: RadioButton) {
        button.typeface = Fonts.medium(this)
        button.setTextColor(TEXT)
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        button.includeFontPadding = false
        button.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        button.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        button.buttonTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(ACCENT_HOT, Color.parseColor("#8E6C70")),
        )
    }

    private fun styleSwitch(sw: Switch) {
        sw.typeface = Fonts.medium(this)
        sw.setTextColor(TEXT)
        sw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        sw.showText = true
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        sw.thumbTintList = ColorStateList(states, intArrayOf(ACCENT_HOT, Color.parseColor("#E7C3C3")))
        sw.trackTintList = ColorStateList(
            states,
            intArrayOf(Color.parseColor("#CCFF4B4B"), Color.parseColor("#5E3A41")),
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
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        field.typeface = Fonts.regular(this)
        field.background = rounded(INNER, 12, BORDER)
        field.setPadding(dp(12), dp(11), dp(12), dp(11))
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

    private fun startEntranceAnimations() {
        for ((index, view) in entranceViews.withIndex()) {
            view.alpha = 0f
            view.translationY = dp(18).toFloat()
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(55L * index)
                .setDuration(420L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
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
            main.postDelayed({
                if ((VpnState.connecting || VpnState.running) && VpnState.exitIp.isEmpty()) {
                    connectionTimedOut = true
                    localError = t("connection_problem")
                    render()
                }
            }, 10_000L)
        }
        if (verified || (!VpnState.running && !VpnState.connecting)) {
            connectAttemptAt = 0L
            if (verified) connectionTimedOut = false
        }
        val shownCountry = if (vpnRunning || vpnConnecting) VpnState.country else country
        val premium = session?.isPremium() == true
        val signedIn = session != null
        val shownItem = Countries.find(shownCountry)
        val lockNote = if (shownItem != null && !premium && !Countries.isFree(shownItem.code)) {
            " · " + t("plan_premium")
        } else {
            ""
        }
        val selectedName = countryName(shownCountry)

        val busy = stringSet(deviceStatus, "busyCountries") + stringSet(deviceStatus, "busyToday")
        val slow = stringSet(deviceStatus, "slowCountries")
        val suspended = deviceStatus?.optBoolean("suspended", false) == true

        val error = when {
            VpnState.error.isNotEmpty() -> VpnState.error
            localError.isNotEmpty() -> localError
            else -> ""
        }
        val busyAction = vpnConnecting || registering || busyText.isNotEmpty()

        // Hero
        val statusLabel = when {
            connectionTimedOut && vpnConnecting -> t("connection_problem")
            vpnRunning -> t("status_connected")
            vpnConnecting -> t("status_connecting")
            busyText.isNotEmpty() -> busyText
            else -> t("status_not_connected")
        }
        statusText.text = statusLabel
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (statusLabel.length > 18) 19f else 24f)
        statusDot.background = oval(
            when {
                vpnRunning -> GREEN
                vpnConnecting -> ACCENT
                else -> MUTED
            },
        )
        updateStatusPulse(vpnRunning || vpnConnecting)
        connectButton.mode = when {
            vpnRunning -> PowerButton.Mode.CONNECTED
            vpnConnecting -> PowerButton.Mode.CONNECTING
            busyAction -> PowerButton.Mode.DISABLED
            else -> PowerButton.Mode.IDLE
        }
        connectButton.isEnabled = !busyAction

        if (error != lastShownError) {
            lastShownError = error
            errorText.alpha = 0f
            if (error.isNotEmpty()) {
                errorText.animate().alpha(1f).setDuration(180L).start()
            }
        }
        errorText.text = error
        errorText.visibility = if (error.isEmpty()) View.GONE else View.VISIBLE
        heroHint.visibility = if (error.isEmpty()) View.VISIBLE else View.GONE
        heroHint.text = when {
            !signedIn -> t("hero_hint_register")
            vpnRunning -> t("hero_hint_connected")
            vpnConnecting -> t("hero_hint_connecting")
            else -> t("hero_hint_ready")
        }
        heroRegisterButton.text = t("register_device")
        heroRegisterButton.visibility = if (error.isEmpty() && !signedIn) View.VISIBLE else View.GONE

        // Connection details
        if (shownCountry != lastFlagCountry) {
            setFlag(selectedFlag, shownCountry)
            if (lastFlagCountry.isNotEmpty()) {
                selectedFlag.animate().cancel()
                selectedFlag.alpha = 0.25f
                selectedFlag.animate().alpha(1f).setDuration(220L).start()
            }
            lastFlagCountry = shownCountry
        }
        locLabel.text = if (vpnRunning) t("connected_to") else t("selected_location")
        selectedLocationText.text = selectedName + lockNote
        selectedCodeText.text = shownCountry
        selectedConnectedText.text = when {
            vpnRunning -> t("status_connected")
            vpnConnecting -> t("status_connecting")
            else -> t("selected")
        }
        selectedConnectedText.setTextColor(
            when {
                vpnRunning -> GREEN
                vpnConnecting -> ACCENT_SOFT
                else -> MUTED
            },
        )
        planMini.visibility = if (signedIn) View.VISIBLE else View.GONE
        planMini.text = if (premium) t("plan_premium") else t("plan_free")

        val statusSummary = when {
            suspended -> t("status_suspended")
            vpnRunning && shownCountry in busy -> t("status_busy")
            vpnRunning && shownCountry in slow -> t("status_slow")
            !signedIn -> t("status_no_session")
            else -> ""
        }
        deviceStatusSummary.text = statusSummary
        deviceStatusSummary.visibility = if (statusSummary.isEmpty()) View.GONE else View.VISIBLE

        exitText.text = if (vpnRunning) VpnState.exitIp.ifEmpty { "—" } else "—"
        val exitCountry = if (vpnRunning) VpnState.exitCountry else ""
        exitCountryText.text = exitCountry
        exitCountryText.visibility = if (exitCountry.isEmpty()) View.GONE else View.VISIBLE

        // Quick countries
        for (item in quickCountries) {
            val selected = item.code == shownCountry
            val row = countryRows[item.code] ?: continue
            row.background = pressable(
                rounded(
                    if (selected) CARD_ACTIVE else PANEL_ALT,
                    14,
                    if (selected) ACCENT_HOT else BORDER,
                    if (selected) 2 else 1,
                ),
            )
            countryChecks[item.code]?.visibility = if (selected) View.VISIBLE else View.INVISIBLE
            countryCodes[item.code]?.setTextColor(if (selected) ACCENT_SOFT else TEXT)
            val tag = countryTags[item.code] ?: continue
            when {
                item.code in busy -> {
                    tag.text = t("tag_busy")
                    tag.setTextColor(DANGER)
                }
                item.code in slow -> {
                    tag.text = t("tag_slow")
                    tag.setTextColor(WARN)
                }
                vpnRunning && VpnState.exitCountry.equals(item.code, ignoreCase = true) -> {
                    tag.text = t("status_connected")
                    tag.setTextColor(GREEN)
                }
                selected -> {
                    tag.text = t("selected")
                    tag.setTextColor(ACCENT_SOFT)
                }
                else -> {
                    tag.text = t("tag_free")
                    tag.setTextColor(MUTED)
                }
            }
        }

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
            val label = textView(feature.first, 12f, MUTED)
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
                12f,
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
                ).apply { topMargin = if (rowIndex == 0) dp(4) else dp(8) },
            )
        }

        }

        // This device
        val s = session
        if (s == null) {
            accountPlanText.text = t("device_not_setup")
            accountText.text = t("device_not_setup_desc")
            deviceBadge.visibility = View.GONE
        } else {
            val planLabel = if (premium) t("plan_premium") else t("plan_free")
            accountPlanText.text = t("device_plan_line", planLabel, s.deviceId.take(8))
            val lines = ArrayList<String>()
            lines.add(
                if (s.accountEmail.isNotEmpty()) t("account_email", s.accountEmail)
                else t("account_not_linked"),
            )
            val remaining = s.expiresAtMs() - System.currentTimeMillis()
            if (remaining > 0) lines.add(t("access_valid_for", formatDuration(remaining)))
            else if (s.isValid()) lines.add(t("access_needs_refresh"))
            if (suspended) lines.add(t("device_suspended_line"))
            accountText.text = lines.joinToString("\n")
            deviceBadge.visibility = if (suspended) View.GONE else View.VISIBLE
        }

        val info = linkInfo
        if (info != null) {
            linkText.text = t("link_code_line", info.first)
            linkText.visibility = View.VISIBLE
        } else {
            linkText.visibility = View.GONE
        }

        renderAccountButtons()
    }

    private fun renderAccountButtons() {
        accountButtons.removeAllViews()
        val s = session
        if (s == null) {
            val setup = makeButton(
                if (registering) t("setting_up") else t("register_device"),
                true,
            )
            setup.isEnabled = !registering
            setup.setOnClickListener { startRegistration() }
            accountButtons.addView(
                setup,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)),
            )
            return
        }
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val refresh = makeButton(if (refreshingAccount) t("refreshing") else t("refresh_account"), false)
        refresh.isEnabled = !refreshingAccount
        refresh.setOnClickListener { refreshAccount(true) }
        row.addView(refresh, weightedParams())
        val link = makeButton(t("link_account"), false)
        link.isEnabled = !refreshingAccount
        link.setOnClickListener { requestLinkCode() }
        row.addView(link, weightedParams(8))
        accountButtons.addView(
            row,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        val signOut = makeButton(t("sign_out"), false)
        signOut.setOnClickListener { confirmSignOut() }
        accountButtons.addView(
            signOut,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply {
                topMargin = dp(8)
            },
        )
    }

    // ---------------------------------------------------------------------
    // Actions

    private fun onConnectClicked() {
        localError = ""
        if (VpnState.running) {
            startService(
                Intent(this, ZoneBladeVpnService::class.java).setAction(ZoneBladeVpnService.ACTION_STOP),
            )
            return
        }
        if (VpnState.connecting || registering || busyText.isNotEmpty()) return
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
        countryRows[upper]?.let { card ->
            card.animate().cancel()
            card.animate()
                .scaleX(0.94f)
                .scaleY(0.94f)
                .setDuration(70L)
                .withEndAction {
                    card.animate().scaleX(1f).scaleY(1f).setDuration(170L).start()
                }
                .start()
        }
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
        renderAccountButtons()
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
                val expires = obj.optString("expiresAt")
                if (url.isEmpty()) throw ApiException(0, t("err_no_signin_link"))
                main.post {
                    if (isFinishing || isDestroyed) return@post
                    linkInfo = Triple(code, url, expires)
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

    private fun showLocationPicker() {
        val premium = session?.isPremium() == true
        val visibleCountries = if (premium || store.showPremiumCountries) Countries.all
            else Countries.all.filter { Countries.isFree(it.code) }
        val activeCountry = if (VpnState.running || VpnState.connecting) VpnState.country else country

        val container = LinearLayout(this)
        container.orientation = LinearLayout.VERTICAL
        container.layoutDirection = Loc.direction()
        container.setPadding(dp(18), dp(6), dp(18), 0)

        val search = makeInput(t("locations_search", Countries.all.size))
        search.isSingleLine = true
        container.addView(
            search,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        val autoRow = LinearLayout(this)
        autoRow.orientation = LinearLayout.HORIZONTAL
        autoRow.layoutDirection = Loc.direction()
        val autoStatus = textView("", 11f, MUTED)
        fun pingAllAndPick() {
            autoStatus.text = t("auto_pinging")
            Thread {
                val suffix = if (premium) ".gw.zoneblade.com" else ".free.zoneblade.com"
                val results = java.util.Collections.synchronizedList(ArrayList<Pair<String, Long>>())
                val threads = visibleCountries.map { item ->
                    Thread {
                        val started = System.currentTimeMillis()
                        try {
                            java.net.Socket().use { socket ->
                                socket.connect(java.net.InetSocketAddress(item.code.lowercase(Locale.ROOT) + suffix, 443), 1500)
                            }
                            results.add(item.code to (System.currentTimeMillis() - started))
                        } catch (_: Throwable) { }
                    }
                }
                threads.forEach { it.start() }; threads.forEach { it.join(2500) }
                val best = results.minByOrNull { it.second }?.first
                main.post {
                    if (isFinishing || isDestroyed) return@post
                    if (best == null) { autoStatus.text = t("connection_problem"); return@post }
                    store.autoCountry = true
                    onCountryClicked(best)
                }
            }.start()
        }
        val recommended = makeButton(t("auto_recommended"), true)
        recommended.setOnClickListener { pingAllAndPick() }
        val fastest = makeButton(t("auto_fastest"), false)
        fastest.setOnClickListener { pingAllAndPick() }
        autoRow.addView(recommended, weightedParams())
        autoRow.addView(fastest, weightedParams(8))
        container.addView(autoRow, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(10) })
        container.addView(autoStatus)

        val list = ListView(this)
        list.divider = null
        list.dividerHeight = 0
        list.selector = ColorDrawable(Color.TRANSPARENT)
        list.setBackgroundColor(Color.TRANSPARENT)
        container.addView(
            list,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(380),
            ).apply { topMargin = dp(8) },
        )

        var filtered: List<Country> = visibleCountries
        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = filtered.size
            override fun getItem(position: Int): Any = filtered[position]
            override fun getItemId(position: Int): Long = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val item = filtered[position]
                val selected = item.code == activeCountry
                val row = LinearLayout(this@MainActivity)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.layoutDirection = Loc.direction()
                row.setPadding(dp(10), dp(8), dp(10), dp(8))
                row.background = rounded(
                    if (selected) CARD_ACTIVE else Color.TRANSPARENT,
                    12,
                    if (selected) ACCENT_HOT else null,
                )
                row.addView(flagView(item.code, 36), LinearLayout.LayoutParams(dp(36), dp(27)))

                val column = LinearLayout(this@MainActivity)
                column.orientation = LinearLayout.VERTICAL
                val title = textView(Countries.name(item.code), 14f, TEXT, weight = 2)
                title.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                column.addView(title)
                val free = Countries.isFree(item.code)
                val sub = textView(
                    if (free) t("locations_free_line", item.code) else t("locations_premium_line", item.code),
                    10.5f,
                    if (free) MUTED else WARN,
                )
                sub.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                column.addView(sub)
                row.addView(
                    column,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(11)
                    },
                )

                when {
                    selected -> row.addView(icon("check", 16, ACCENT_HOT))
                    !free -> row.addView(icon("crown", 16, if (premium) ACCENT_HOT else WARN))
                }
                return row
            }
        }
        list.adapter = adapter

        fun applyFilter(query: String) {
            val q = query.trim().lowercase(Locale.ROOT)
            filtered = if (q.isEmpty()) {
                visibleCountries
            } else {
                visibleCountries.filter {
                    Countries.englishName(it.code).lowercase(Locale.ROOT).contains(q) ||
                        Countries.name(it.code).lowercase(Locale.ROOT).contains(q) ||
                        it.code.lowercase(Locale.ROOT).startsWith(q)
                }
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
            .setTitle(t("locations_title"))
            .setView(container)
            .setNegativeButton(t("dialog_close"), null)
            .create()

        list.setOnItemClickListener { _, _, position, _ ->
            val item = filtered.getOrNull(position) ?: return@setOnItemClickListener
            if (!premium && !Countries.isFree(item.code)) {
                Toast.makeText(
                    this,
                    t("locations_locked_toast", Countries.name(item.code)),
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                dialog.dismiss()
                onCountryClicked(item.code)
            }
        }
        dialog.show()
        styleDialog(dialog)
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
                    if (checked) CARD_ACTIVE else Color.TRANSPARENT,
                    12,
                    if (checked) ACCENT_HOT else null,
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
                val title = textView(entry.label, 14f, TEXT, weight = 2)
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
                    intArrayOf(ACCENT_HOT, Color.parseColor("#8E6C70")),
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

    private fun buildSettingsContent(onDone: () -> Unit): View {
        val scroll = ScrollView(this)
        scroll.layoutDirection = Loc.direction()
        scroll.layoutParams = ViewGroup.LayoutParams(-1, -1)
        scroll.setBackgroundColor(BG)
        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.layoutDirection = Loc.direction()
        content.setPadding(dp(20), dp(20), dp(20), dp(92))
        scroll.addView(content)
        val pageTitle = textView(t("settings_title"), 24f, TEXT, weight = 3)
        content.addView(pageTitle)
        val pageSubtitle = textView(t("features_subtitle"), 12.5f, MUTED)
        pageSubtitle.setPadding(0, dp(4), 0, dp(4))
        content.addView(pageSubtitle)
        val settingsSearch = makeInput(t("settings_search"))
        settingsSearch.isSingleLine = true
        content.addView(settingsSearch, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        fun collectText(view: View, out: StringBuilder) {
            if (view is TextView) out.append(view.text).append(' ').append(view.hint ?: "").append(' ')
            if (view is ViewGroup) for (i in 0 until view.childCount) collectText(view.getChildAt(i), out)
        }
        settingsSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                for (i in 0 until content.childCount) {
                    val child = content.getChildAt(i)
                    if (child === pageTitle || child === pageSubtitle || child === settingsSearch) continue
                    if (query.isEmpty()) { child.visibility = View.VISIBLE; continue }
                    val text = StringBuilder(); collectText(child, text)
                    child.visibility = if (text.toString().lowercase(Locale.ROOT).contains(query)) View.VISIBLE else View.GONE
                }
            }
        })

        fun addLabel(text: String) {
            val label = textView(text, 11.5f, ACCENT_SOFT, weight = 2)
            label.letterSpacing = 0.06f
            label.setPadding(0, dp(14), 0, dp(5))
            content.addView(label)
        }

        fun addHint(text: String): TextView {
            val hint = textView(text, 11f, MUTED)
            hint.setLineSpacing(0f, 1.15f)
            hint.setPadding(0, 0, 0, dp(6))
            content.addView(hint)
            return hint
        }

        fun addStatus(): TextView {
            val status = textView("", 12f, MUTED)
            status.setPadding(0, dp(4), 0, 0)
            content.addView(status)
            return status
        }

        // General
        addLabel(t("settings_group_general"))
        addLabel(t("settings_language"))
        addHint(t("settings_language_desc"))
        val languages = AppLanguage.values()
        val langGroup = RadioGroup(this)
        langGroup.orientation = RadioGroup.HORIZONTAL
        langGroup.layoutDirection = Loc.direction()
        val langIds = IntArray(languages.size)
        languages.forEachIndexed { index, language ->
            val button = RadioButton(this)
            button.id = View.generateViewId()
            button.text = language.nativeName
            styleRadio(button)
            button.isChecked = language.code == Loc.language
            langIds[index] = button.id
            langGroup.addView(
                button,
                RadioGroup.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        content.addView(langGroup)

        // Network
        addLabel(t("settings_group_network"))
        addLabel(t("settings_upstream_label"))
        val upstreamField = makeInput(t("settings_upstream_hint"))
        upstreamField.layoutDirection = View.LAYOUT_DIRECTION_LTR
        upstreamField.textDirection = View.TEXT_DIRECTION_LTR
        upstreamField.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        upstreamField.setText(store.upstreamProxy)
        content.addView(upstreamField)
        val upstreamStatus = addStatus()
        val upstreamButtons = LinearLayout(this)
        upstreamButtons.orientation = LinearLayout.HORIZONTAL
        upstreamButtons.layoutDirection = Loc.direction()
        val torButton = makeButton(t("tor_button"), false)
        torButton.setOnClickListener { upstreamField.setText("socks5://127.0.0.1:9050") }
        val clearUpstream = makeButton(t("clear"), false)
        clearUpstream.setOnClickListener { upstreamField.setText("") }
        upstreamButtons.addView(torButton, weightedParams())
        upstreamButtons.addView(clearUpstream, weightedParams(8))
        content.addView(
            upstreamButtons,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )

        fun updateUpstreamStatus() {
            val raw = upstreamField.text.toString()
            val parsed = VpnFeatures.parseUpstream(raw)
            upstreamStatus.text = upstreamStatusText(raw)
            upstreamStatus.setTextColor(if (parsed.configured && !parsed.valid) DANGER else MUTED)
        }
        upstreamField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateUpstreamStatus()
            }
        })
        updateUpstreamStatus()

        // Feature switches
        addLabel(t("settings_protection"))
        val quicSwitch = Switch(this)
        quicSwitch.text = t("switch_block_quic")
        styleSwitch(quicSwitch)
        quicSwitch.isChecked = store.blockQuic
        content.addView(quicSwitch)

        val ipv6Switch = Switch(this)
        ipv6Switch.text = t("switch_block_ipv6")
        styleSwitch(ipv6Switch)
        ipv6Switch.isChecked = store.blockIpv6
        content.addView(ipv6Switch)

        val autoSwitch = Switch(this)
        autoSwitch.text = t("switch_auto_connect")
        styleSwitch(autoSwitch)
        autoSwitch.isChecked = store.autoConnect
        content.addView(autoSwitch)

        val premiumSwitch = Switch(this)
        premiumSwitch.text = t("switch_show_premium")
        styleSwitch(premiumSwitch)
        premiumSwitch.isChecked = store.showPremiumCountries
        content.addView(premiumSwitch)

        // DNS provider
        addLabel(t("settings_dns"))
        val dnsGroup = RadioGroup(this)
        dnsGroup.layoutDirection = Loc.direction()
        val dnsIds = IntArray(VpnFeatures.dnsProviders.size)
        val activeDns = store.dnsProvider
        VpnFeatures.dnsProviders.forEachIndexed { index, provider ->
            val button = RadioButton(this)
            button.id = View.generateViewId()
            button.text = "${provider.label} (${provider.server})"
            styleRadio(button)
            button.isChecked = provider.key == activeDns
            dnsIds[index] = button.id
            dnsGroup.addView(button)
        }
        content.addView(dnsGroup)

        // Split tunneling bypass list
        addLabel(t("settings_split"))
        val bypassField = makeInput(t("settings_split_hint"), multiline = true)
        bypassField.layoutDirection = View.LAYOUT_DIRECTION_LTR
        bypassField.textDirection = View.TEXT_DIRECTION_LTR
        bypassField.setText(store.bypassList)
        content.addView(bypassField)
        val bypassStatus = addStatus()
        val clearBypass = makeButton(t("clear_bypass"), false)
        clearBypass.setOnClickListener { bypassField.setText("") }
        content.addView(
            clearBypass,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44),
            ).apply { topMargin = dp(8) },
        )

        fun updateBypassStatus() {
            bypassStatus.text = bypassStatusText(bypassField.text.toString())
        }
        bypassField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateBypassStatus()
            }
        })
        updateBypassStatus()

        // App
        addLabel(t("settings_group_app"))
        addLabel(t("settings_per_app"))
        addHint(t("settings_per_app_desc"))
        val perAppGroup = RadioGroup(this)
        perAppGroup.orientation = RadioGroup.VERTICAL
        perAppGroup.layoutDirection = Loc.direction()
        val perAppOff = RadioButton(this)
        perAppOff.id = View.generateViewId()
        perAppOff.text = t("per_app_mode_off")
        styleRadio(perAppOff)
        val perAppOnly = RadioButton(this)
        perAppOnly.id = View.generateViewId()
        perAppOnly.text = t("per_app_mode_only")
        styleRadio(perAppOnly)
        val perAppExclude = RadioButton(this)
        perAppExclude.id = View.generateViewId()
        perAppExclude.text = t("per_app_mode_exclude")
        styleRadio(perAppExclude)
        perAppGroup.addView(perAppOff)
        perAppGroup.addView(perAppOnly)
        perAppGroup.addView(perAppExclude)
        perAppGroup.check(
            when (store.perAppMode) {
                PER_APP_ONLY -> perAppOnly.id
                PER_APP_EXCLUDE -> perAppExclude.id
                else -> perAppOff.id
            },
        )
        content.addView(perAppGroup)

        var draftPerAppPackages = store.perAppPackages.toSet()
        val perAppStatus = addStatus()
        val chooseApps = makeButton(t("per_app_choose"), false)
        content.addView(
            chooseApps,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44),
            ).apply { topMargin = dp(8) },
        )
        fun updatePerAppStatus() {
            perAppStatus.text = when (draftPerAppPackages.size) {
                0 -> t("per_app_none_selected")
                1 -> t("per_app_selected_one")
                else -> t("per_app_selected_count", draftPerAppPackages.size)
            }
        }
        updatePerAppStatus()
        chooseApps.setOnClickListener {
            val snapshot = draftPerAppPackages
            showPerAppPickerDialog(cachedApps ?: emptyList(), snapshot) { updated ->
                draftPerAppPackages = updated
                updatePerAppStatus()
            }
        }

        // About
        addLabel(t("settings_about"))
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "0.2.0"
        } catch (_: Throwable) {
            "1.0.0"
        }
        val aboutLine = textView(t("settings_about_line", versionName), 12f, MUTED)
        content.addView(aboutLine)
        val openGuide = makeButton(t("settings_open_guide"), false)
        content.addView(
            openGuide,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44),
            ).apply { topMargin = dp(10) },
        )

        openGuide.setOnClickListener {
            selectTab(0)
            showGuideDialog(false)
        }
        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.layoutDirection = Loc.direction()
        val cancelButton = makeButton(t("cancel"), false)
        cancelButton.setOnClickListener { onDone() }
        val saveButton = makeButton(t("save"), true)
        actions.addView(cancelButton, weightedParams())
        actions.addView(saveButton, weightedParams(8))
        content.addView(actions, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(18) })
        saveButton.setOnClickListener {
            val rawUpstream = upstreamField.text.toString()
            val parsed = VpnFeatures.parseUpstream(rawUpstream)
            if (parsed.configured && !parsed.valid) {
                updateUpstreamStatus()
                upstreamField.requestFocus()
                return@setOnClickListener
            }
            val dnsIndex = dnsIds.indexOf(dnsGroup.checkedRadioButtonId)
            val langIndex = langIds.indexOf(langGroup.checkedRadioButtonId)
            val selectedLanguage = languages.getOrNull(langIndex)?.code ?: Loc.language
            val selectedPerAppMode = when (perAppGroup.checkedRadioButtonId) {
                perAppOnly.id -> PER_APP_ONLY
                perAppExclude.id -> PER_APP_EXCLUDE
                else -> PER_APP_OFF
            }
            if (selectedPerAppMode == PER_APP_ONLY && draftPerAppPackages.isEmpty()) {
                Toast.makeText(this, t("per_app_need_selection"), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val languageChanged = selectedLanguage != Loc.language
            store.upstreamProxy = rawUpstream
            store.blockQuic = quicSwitch.isChecked
            store.blockIpv6 = ipv6Switch.isChecked
            store.autoConnect = autoSwitch.isChecked
            store.showPremiumCountries = premiumSwitch.isChecked
            store.dnsProvider = VpnFeatures.dnsProviders[if (dnsIndex >= 0) dnsIndex else 0].key
            store.bypassList = bypassField.text.toString()
            store.perAppMode = selectedPerAppMode
            store.perAppPackages = draftPerAppPackages
            if (languageChanged) {
                store.language = selectedLanguage
                Loc.setLanguage(selectedLanguage)
                recreate()
                return@setOnClickListener
            }
            onDone()
            reloadVpnIfRunning()
            Toast.makeText(this, t("save"), Toast.LENGTH_SHORT).show()
        }
        return scroll
    }

    private fun selectTab(index: Int) {
        if (!::homeScroll.isInitialized) return
        val settings = index == 1
        homeScroll.visibility = if (settings) View.GONE else View.VISIBLE
        settingsContainer.visibility = if (settings) View.VISIBLE else View.GONE
        homeTab.background = if (settings) null else rounded(ACCENT_TINT, 16, BORDER)
        settingsTab.background = if (settings) rounded(ACCENT_TINT, 16, BORDER) else null
        homeTab.setTextColor(if (settings) MUTED else TEXT)
        settingsTab.setTextColor(if (settings) TEXT else MUTED)
        if (settings && !settingsBuilt) {
            settingsBuilt = true
            val content = buildSettingsContent { selectTab(0) }
            settingsContainer.addView(content, FrameLayout.LayoutParams(-1, -1))
            // Append guide/features/device cards under the settings form.
            val scroll = content as ScrollView
            val inner = scroll.getChildAt(0) as LinearLayout
            if (settingsExtra.parent != null) (settingsExtra.parent as ViewGroup).removeView(settingsExtra)
            inner.addView(settingsExtra, LinearLayout.LayoutParams(-1, -2))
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
        content.setPadding(dp(20), dp(16), dp(20), dp(8))
        scroll.addView(content)

        val logo = FrameLayout(this)
        logo.background = gradient(
            intArrayOf(Color.parseColor("#3B151C"), Color.parseColor("#1C0A0E")),
            15,
            BORDER_STRONG,
        )
        val logoIcon = ImageView(this)
        logoIcon.setImageResource(R.drawable.ic_brand)
        logo.addView(logoIcon, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        content.addView(
            logo,
            LinearLayout.LayoutParams(dp(50), dp(50)).apply { gravity = Gravity.CENTER_HORIZONTAL },
        )

        val title = textView(
            if (welcome) t("guide_welcome_title") else t("guide_title"),
            19f,
            TEXT,
            weight = 3,
        )
        title.gravity = Gravity.CENTER
        content.addView(
            title,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) },
        )

        val subtitleText = if (welcome) t("slogan") else t("guide_subtitle")
        val subtitle = textView(subtitleText, 12.5f, ACCENT_SOFT, weight = 1)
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
            Triple(t("guide_step2_title"), t("guide_step2_desc", Countries.all.size), "2"),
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
        tips.setPadding(dp(14), dp(12), dp(14), dp(12))
        tips.background = rounded(PANEL_ALT, 16, BORDER)
        val tipsTitle = textView(t("guide_tips_title"), 12f, ACCENT_SOFT, weight = 2)
        tips.addView(tipsTitle)
        val freeNames = Countries.free.joinToString(if (Loc.isRtl()) "، " else ", ") { Countries.name(it) }
        val tipTexts = listOf(
            t("guide_tip_1", freeNames, Countries.all.size),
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
            val text = textView(tipText, 11.5f, TEXT)
            text.setLineSpacing(0f, 1.18f)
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
    enum class Mode { IDLE, CONNECTING, CONNECTED, DISABLED }

    private val core = PowerCoreView(context)
    private val label = TextView(context)
    private var popAnimator: ValueAnimator? = null

    var mode: Mode = Mode.IDLE
        set(value) {
            if (field == value) return
            field = value
            core.mode = value
            updateLabel()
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
        addView(core, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        label.gravity = Gravity.CENTER
        label.typeface = Fonts.bold(context)
        label.setTextColor(Color.WHITE)
        label.includeFontPadding = false
        label.isSingleLine = true
        label.maxLines = 1
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        addView(
            label,
            LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM,
            ).apply {
                bottomMargin = dp(16)
                leftMargin = dp(10)
                rightMargin = dp(10)
            },
        )
        core.mode = mode
        updateLabel()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun updateLabel() {
        label.text = when (mode) {
            Mode.CONNECTED -> Loc.t("power_disconnect")
            Mode.CONNECTING -> Loc.t("power_connecting")
            else -> Loc.t("power_connect")
        }
        label.setTextSize(
            TypedValue.COMPLEX_UNIT_SP,
            if (mode == Mode.CONNECTED || mode == Mode.CONNECTING) 11.5f else 13f,
        )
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
        strokeWidth = dpf(1.2f)
        color = Color.argb(90, 255, 255, 255)
    }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = dpf(3.4f)
        color = Color.WHITE
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dpf(2.6f)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpf(1.6f)
    }
    private val box = RectF()
    private val glyph = RectF()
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
        val scale = 1f + 0.055f * pop
        canvas.scale(scale, scale, cx, cy)

        val inset = dpf(8f)
        box.set(inset, inset, width - inset, height - inset)
        val radius = dpf(30f)

        val ringInset = dpf(3f)
        ringRect.set(ringInset, ringInset, width - ringInset, height - ringInset)
        val ringRadius = radius + (inset - ringInset)
        val wave = (kotlin.math.sin(phase * Math.PI * 2.0).toFloat() + 1f) / 2f

        val colors = when (mode) {
            PowerButton.Mode.CONNECTED -> intArrayOf(
                Color.parseColor("#2BD49B"),
                Color.parseColor("#11926B"),
                Color.parseColor("#0A6148"),
            )
            PowerButton.Mode.CONNECTING -> intArrayOf(
                Color.parseColor("#FF8A5C"),
                Color.parseColor("#FF4B4B"),
                Color.parseColor("#8A1622"),
            )
            PowerButton.Mode.DISABLED -> intArrayOf(
                Color.parseColor("#6E3D43"),
                Color.parseColor("#4E282D"),
                Color.parseColor("#32171B"),
            )
            PowerButton.Mode.IDLE -> intArrayOf(
                Color.parseColor("#FF6659"),
                Color.parseColor("#E0313F"),
                Color.parseColor("#7A1420"),
            )
        }
        fillPaint.shader = LinearGradient(
            0f,
            box.top,
            width.toFloat(),
            box.bottom,
            colors,
            floatArrayOf(0f, 0.56f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(box, radius, radius, fillPaint)
        canvas.drawRoundRect(box, radius, radius, borderPaint)

        val gcx = cx
        val gcy = cy - dpf(10f)
        val gr = dpf(17f)
        glyph.set(gcx - gr, gcy - gr, gcx + gr, gcy + gr)
        glyphPaint.alpha = if (mode == PowerButton.Mode.DISABLED) 145 else 255
        canvas.drawArc(glyph, -55f, 290f, false, glyphPaint)
        canvas.drawLine(gcx, gcy - gr * 1.34f, gcx, gcy - gr * 0.26f, glyphPaint)

        // Draw the halo/loading ring after the button so it sits around the
        // rounded-square edge instead of sliding underneath a circular clip.
        when (mode) {
            PowerButton.Mode.CONNECTED -> {
                ringPaint.color = Color.argb((26 + 78 * wave).toInt(), 52, 211, 153)
                canvas.drawRoundRect(ringRect, ringRadius, ringRadius, ringPaint)
            }
            PowerButton.Mode.IDLE -> {
                ringPaint.color = Color.argb((18 + 46 * wave).toInt(), 255, 118, 98)
                canvas.drawRoundRect(ringRect, ringRadius, ringRadius, ringPaint)
            }
            PowerButton.Mode.CONNECTING -> {
                ringPath.reset()
                ringPath.addRoundRect(ringRect, ringRadius, ringRadius, Path.Direction.CW)
                ringMeasure.setPath(ringPath, false)
                val length = ringMeasure.length
                if (length > 0f) {
                    arcPaint.color = Color.argb(60, 255, 138, 92)
                    canvas.drawPath(ringPath, arcPaint)
                    val segment = length * 0.24f
                    val start = phase * length
                    val end = start + segment
                    segmentPath.reset()
                    if (end <= length) {
                        ringMeasure.getSegment(start, end, segmentPath, true)
                    } else {
                        ringMeasure.getSegment(start, length, segmentPath, true)
                        ringMeasure.getSegment(0f, end - length, segmentPath, true)
                    }
                    arcPaint.color = Color.parseColor("#FFB199")
                    canvas.drawPath(segmentPath, arcPaint)
                }
            }
            PowerButton.Mode.DISABLED -> {}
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
        alpha = 34
        colorFilter = PorterDuffColorFilter(Color.parseColor("#FF8A80"), PorterDuff.Mode.SRC_IN)
    }
    private val src = android.graphics.Rect()
    private val dst = RectF()

    override fun onDraw(canvas: Canvas) {
        val bmp = bitmap ?: return
        if (width <= 0 || height <= 0) return
        val scale = minOf(width / bmp.width.toFloat(), height / bmp.height.toFloat())
        val drawWidth = bmp.width * scale
        val drawHeight = bmp.height * scale
        val left = width - drawWidth
        val top = (height - drawHeight) / 2f
        src.set(0, 0, bmp.width, bmp.height)
        dst.set(left, top, left + drawWidth, top + drawHeight)
        canvas.drawBitmap(bmp, src, dst, paint)
    }
}
