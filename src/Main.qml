import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Controls.impl
import QtQuick.Layouts

ApplicationWindow {
    id: win
    width: 1120
    height: 760
    minimumWidth: 900
    minimumHeight: 680
    visible: true
    title: "Tomato VPN"
    font.family: "Vazirmatn"
    color: bgColor
    LayoutMirroring.enabled: rightToLeft
    LayoutMirroring.childrenInherit: true

    Material.theme: Material.Dark
    Material.accent: accentColor
    Material.background: bgColor
    Material.foreground: textColor
    Material.primary: accentColor

    // -----------------------------------------------------------------------
    // Palette (matched to docs/design-mobile.md)

    readonly property bool rightToLeft: Qt.application.layoutDirection === Qt.RightToLeft
    readonly property bool editingText: {
        const focused = activeFocusItem
        return !!focused && focused.hasOwnProperty("cursorPosition")
    }
    readonly property bool automationMode: typeof automation !== "undefined" && automation === true

    readonly property color bgDeep: "#100709"
    readonly property color bgColor: "#100709"
    readonly property color navColor: "#14090C"
    readonly property color panelColor: "#1B0D11"
    readonly property color panelAlt: "#261217"
    readonly property color panelHover: "#361A20"
    readonly property color activeColor: "#361A20"
    readonly property color innerColor: "#150A0D"
    readonly property color borderColor: "#3A2026"
    readonly property color borderStrong: "#5A2D36"
    readonly property color textColor: "#FFF4F2"
    readonly property color mutedColor: "#C99BA0"
    readonly property color faintColor: "#8E6C70"
    readonly property color accentBlue: "#FF4B4B"
    readonly property color accentTint: "#361A20"
    readonly property color redTint: "#33FF6B75"
    readonly property color bgNavy: "#1B0D11"
    readonly property color accentColor: "#FF4B4B"
    readonly property color accentDeep: "#D92B3A"
    readonly property color accentCyan: "#FF8C7D"
    readonly property color softColor: "#FF8C7D"
    readonly property color accentGreen: "#2DD4A0"
    readonly property color accentRed: "#FF6B75"
    readonly property color dangerColor: "#FF6B75"
    readonly property color accentYellow: "#FFC857"
    readonly property color warnColor: "#FFC857"
    readonly property color onAccent: "#FFFFFF"
    readonly property color overlayColor: "#c2080405"
    readonly property int cardRadius: 22

    // -----------------------------------------------------------------------
    // Screen state

    property string page: "home" // home | settings | servers | app-picker | error
    property string settingsSubpage: ""
    property string serversReturn: "home"
    property bool proxyCopied: false
    property string serverNotice: ""
    property string appPickerMode: "only"
    property string appPickerReturnPage: "home"
    property string appPickerReturnSubpage: ""
    property var appSelection: []
    property string resetNotice: ""

    readonly property string stateKey: backend.connectionState === "problem" ? "problem"
                                      : backend.connected ? "connected"
                                      : backend.connectionState === "connecting" ? "connecting"
                                      : "disconnected"
    readonly property string powerLabel: stateKey === "problem" ? qsTr("Retry")
                                      : backend.connecting ? qsTr("Cancel")
                                      : backend.connected ? qsTr("Disconnect")
                                      : qsTr("Connect")
    readonly property string statusHeadline: stateKey === "problem" ? qsTr("Connection problem")
                                           : backend.connected ? qsTr("Connected")
                                           : backend.connectionState === "connecting" ? qsTr("Connecting…")
                                           : qsTr("Not connected")
    readonly property string problemReason: backend.exitError.length > 0 ? backend.exitError
                                          : qsTr("The server did not respond within 10 seconds. Check your internet connection.")
    readonly property color stateColor: stateKey === "connected" ? accentGreen
                                      : stateKey === "problem" ? dangerColor
                                      : stateKey === "connecting" ? accentColor : softColor
    readonly property string httpProxyAddress: backend.connected && backend.localProxyAddress.length > 0
                                              ? backend.localProxyAddress
                                              : "127.0.0.1:" + backend.configuredProxyPort
    readonly property string socksProxyAddress: backend.connected && backend.localSocksAddress.length > 0
                                                ? backend.localSocksAddress
                                                : "127.0.0.1:" + backend.configuredSocksPort
    readonly property int freeCountryCount: {
        var all = backend.countries
        var n = 0
        for (var i = 0; i < all.length; ++i)
            if (all[i].free)
                ++n
        return n
    }
    readonly property bool showAllCountries: backend.plan === "premium" || backend.showPremiumCountries
    readonly property var fastestEntry: {
        var all = backend.countries
        var pings = backend.countryPings
        var best = null
        for (var i = 0; i < all.length; ++i) {
            var c = all[i]
            if (c.locked)
                continue
            var p = pings[c.code]
            if (p !== undefined && (best === null || p < best.ping))
                best = { code: c.code, name: c.name, city: c.city || "", ping: p }
        }
        if (best === null) {
            for (var j = 0; j < all.length; ++j) {
                if (!all[j].locked) {
                    best = { code: all[j].code, name: all[j].name, city: all[j].city || "", ping: -1 }
                    break
                }
            }
        }
        return best || { code: backend.selectedCountry, name: backend.selectedCountryName, city: "", ping: -1 }
    }
    readonly property var suggestedEntry: {
        var code = backend.selectedCountry
        var all = backend.countries
        var pings = backend.countryPings
        for (var i = 0; i < all.length; ++i) {
            if (all[i].code === code) {
                var p = pings[code]
                if (p === undefined && fastestEntry && fastestEntry.ping >= 0)
                    return fastestEntry
                return { code: code, name: all[i].name, city: all[i].city || "", ping: p === undefined ? -1 : p }
            }
        }
        return fastestEntry
    }
    readonly property var filteredCountries: {
        var query = locationSearch.text.trim().toLowerCase()
        var all = backend.countries
        var out = []
        for (var i = 0; i < all.length; ++i) {
            var c = all[i]
            if (query.length === 0
                    || String(c.name || "").toLowerCase().indexOf(query) >= 0
                    || String(c.code || "").toLowerCase().indexOf(query) >= 0
                    || String(c.city || "").toLowerCase().indexOf(query) >= 0) {
                out.push(c)
            }
        }
        return out
    }
    readonly property var filteredApps: {
        var query = appSearch.text.trim().toLowerCase()
        var all = backend.installedApps
        var out = []
        for (var i = 0; i < all.length; ++i) {
            var app = all[i]
            if (query.length === 0
                    || String(app.name || "").toLowerCase().indexOf(query) >= 0
                    || String(app.id || "").toLowerCase().indexOf(query) >= 0) {
                out.push(app)
            }
        }
        return out
    }

    // -----------------------------------------------------------------------
    // Components

    component ZbIcon: Item {
        id: icon
        property string iconName: ""
        property int px: 18
        property color color: win.mutedColor
        width: px
        height: px
        Layout.preferredWidth: px
        Layout.preferredHeight: px
        IconImage {
            anchors.fill: parent
            source: icon.iconName.length > 0 ? "qrc:/icons/" + icon.iconName + ".svg" : ""
            sourceSize: Qt.size(icon.px, icon.px)
            fillMode: Image.PreserveAspectFit
            smooth: true
            color: icon.color
        }
    }

    component TomatoLogo: Image {
        id: tomatoLogo
        property int size: 44
        width: size
        height: size
        Layout.preferredWidth: size
        Layout.preferredHeight: size
        source: "qrc:/zoneblade.svg"
        sourceSize: Qt.size(size * 2, size * 2)
        fillMode: Image.PreserveAspectFit
        smooth: true
        mipmap: true
    }

    component FlagImage: Image {
        id: flag
        property string code: ""
        property int flagWidth: 32
        source: code.length > 0 ? backend.flagUrl(code) : ""
        sourceSize: Qt.size(flagWidth * 2, Math.round(flagWidth * 1.5))
        width: flagWidth
        height: Math.round(flagWidth * 0.75)
        Layout.preferredWidth: flagWidth
        Layout.preferredHeight: height
        fillMode: Image.PreserveAspectFit
        smooth: true
        mipmap: true
        asynchronous: false
    }

    component SoftButton: Button {
        id: soft
        property string iconName: ""
        property color tone: win.textColor
        property color fillColor: win.innerColor
        property color lineColor: win.borderColor
        property color hoverColor: win.panelHover
        focusPolicy: Qt.NoFocus
        implicitHeight: 34
        leftPadding: 12
        rightPadding: 12
        topPadding: 0
        bottomPadding: 0
        background: Rectangle {
            radius: 11
            color: soft.enabled ? (soft.hovered || soft.down ? soft.hoverColor : soft.fillColor)
                                : Qt.rgba(0.3, 0.18, 0.20, 0.22)
            border.width: 1
            border.color: soft.lineColor
            opacity: soft.enabled ? 1.0 : 0.55
        }
        implicitWidth: softRow.implicitWidth + leftPadding + rightPadding
        contentItem: RowLayout {
            id: softRow
            spacing: 5
            ZbIcon {
                visible: soft.iconName.length > 0
                iconName: soft.iconName
                px: 15
                color: soft.tone
                Layout.alignment: Qt.AlignVCenter
            }
            Label {
                Layout.alignment: Qt.AlignVCenter
                text: soft.text
                font.pixelSize: 12
                font.weight: Font.Bold
                color: soft.tone
                elide: Text.ElideRight
            }
        }
    }

    component IconButton: Button {
        id: iconButton
        property string iconName: "close"
        property color iconColor: win.mutedColor
        property color fillColor: win.innerColor
        property color hoverColor: win.panelHover
        property int iconSize: 16
        property int tileSize: 42
        property int tileRadius: 13
        focusPolicy: Qt.NoFocus
        implicitWidth: tileSize
        implicitHeight: tileSize
        padding: 0
        background: Rectangle {
            radius: iconButton.tileRadius
            color: iconButton.hovered ? iconButton.hoverColor : iconButton.fillColor
            border.width: 1
            border.color: win.borderColor
        }
        contentItem: Item {
            ZbIcon {
                anchors.centerIn: parent
                iconName: iconButton.iconName
                px: iconButton.iconSize
                color: iconButton.iconColor
            }
        }
    }

    component ZbButton: Button {
        id: primaryButton
        property string iconName: ""
        property bool primary: true
        property color tone: primary ? "#FFFFFF" : win.textColor
        property color fillColor: primary ? win.accentColor : win.panelColor
        property color lineColor: primary ? "transparent" : win.borderColor
        focusPolicy: Qt.NoFocus
        implicitHeight: 56
        padding: 0
        background: Rectangle {
            radius: 16
            color: primaryButton.enabled
                   ? (primaryButton.down ? (primaryButton.primary ? win.accentDeep : win.panelHover)
                                         : (primaryButton.hovered ? (primaryButton.primary ? "#FF5B59" : win.panelHover)
                                                                  : primaryButton.fillColor))
                   : "#4A2A30"
            border.width: primaryButton.primary ? 0 : 1
            border.color: primaryButton.lineColor
        }
        contentItem: Item {
            RowLayout {
                anchors.centerIn: parent
                spacing: 8
                ZbIcon {
                    visible: primaryButton.iconName.length > 0
                    iconName: primaryButton.iconName
                    px: 18
                    color: primaryButton.tone
                }
                Label {
                    text: primaryButton.text
                    font.pixelSize: 16
                    font.weight: Font.Bold
                    color: primaryButton.tone
                }
            }
        }
    }

    component ZbSwitch: Switch {
        id: toggle
        focusPolicy: Qt.NoFocus
        implicitWidth: 48
        implicitHeight: 28
        padding: 0
        indicator: Rectangle {
            x: 0
            y: 0
            width: 48
            height: 28
            radius: 14
            color: toggle.checked ? win.accentColor : win.panelAlt
            border.width: toggle.checked ? 0 : 1
            border.color: win.borderColor
            Rectangle {
                width: 20
                height: 20
                radius: 10
                y: 4
                x: toggle.checked ? 24 : 4
                color: toggle.checked ? win.textColor : win.mutedColor
                Behavior on x { NumberAnimation { duration: 120 } }
            }
        }
        background: Item {}
    }

    component Field: TextField {
        id: field
        color: win.textColor
        placeholderTextColor: win.faintColor
        selectionColor: win.accentBlue
        selectedTextColor: "#FFFFFF"
        font.pixelSize: 13
        implicitHeight: 46
        leftPadding: 12
        rightPadding: 12
        selectByMouse: true
        background: Rectangle {
            radius: 14
            color: win.innerColor
            border.width: 1
            border.color: field.activeFocus ? win.accentBlue : win.borderColor
        }
    }

    component BackHeader: Item {
        id: header
        width: 376
        height: 68
        property string title: ""
        property string subtitle: ""
        property string iconName: "globe"
        property string backObjectName: "backButton"
        signal backClicked()
        RowLayout {
            anchors.fill: parent
            anchors.topMargin: 2
            spacing: 12
            IconButton {
                objectName: header.backObjectName
                iconName: "chevron-right"
                iconColor: win.textColor
                fillColor: win.panelColor
                hoverColor: win.panelHover
                iconSize: 20
                tileSize: 42
                tileRadius: 13
                rotation: win.rightToLeft ? 0 : 180
                onClicked: header.backClicked()
            }
            ColumnLayout {
                Layout.fillWidth: true
                Layout.minimumWidth: 0
                spacing: 1
                Label {
                    Layout.fillWidth: true
                    text: header.title
                    horizontalAlignment: Text.AlignLeft
                    font.pixelSize: 24
                    font.weight: Font.ExtraBold
                    color: win.textColor
                    elide: Text.ElideRight
                }
                RowLayout {
                    Layout.fillWidth: true
                    spacing: 6
                    visible: header.subtitle.length > 0
                    ZbIcon {
                        iconName: header.iconName
                        px: 13
                        color: win.mutedColor
                    }
                    Label {
                        Layout.fillWidth: true
                        text: header.subtitle
                        horizontalAlignment: Text.AlignLeft
                        font.pixelSize: 12
                        color: win.mutedColor
                        elide: Text.ElideRight
                    }
                }
            }
        }
    }

    component BackHeaderWide: BackHeader {
        width: 376
    }

    component SettingsRow: Button {
        id: row
        property string iconName: ""
        property string label: ""
        property string valueText: ""
        property bool danger: false
        property bool showChevron: true
        property bool showDivider: true
        focusPolicy: Qt.NoFocus
        implicitHeight: 47
        width: parent ? parent.width : 376
        padding: 0
        background: Rectangle {
            radius: 14
            color: row.hovered || row.down ? win.panelAlt : "transparent"
            Rectangle {
                visible: row.showDivider
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.leftMargin: 58
                anchors.rightMargin: 12
                anchors.top: parent.top
                height: 1
                color: win.borderColor
            }
        }
        contentItem: Item {
            RowLayout {
                anchors.fill: parent
                anchors.leftMargin: 12
                anchors.rightMargin: 12
                spacing: 10
                Rectangle {
                    width: 34
                    height: 34
                    radius: 10
                    color: win.panelAlt
                    ZbIcon {
                        anchors.centerIn: parent
                        iconName: row.iconName
                        px: 18
                        color: row.danger ? win.dangerColor : win.softColor
                    }
                }
                Label {
                    Layout.fillWidth: true
                    Layout.minimumWidth: 0
                    text: row.label
                    font.pixelSize: 15
                    font.weight: Font.Medium
                    color: row.danger ? win.dangerColor : win.textColor
                    elide: Text.ElideRight
                }
                Label {
                    visible: row.valueText.length > 0
                    Layout.maximumWidth: 150
                    text: row.valueText
                    font.pixelSize: 12
                    color: win.mutedColor
                    elide: Text.ElideRight
                    horizontalAlignment: win.rightToLeft ? Text.AlignLeft : Text.AlignRight
                }
                ZbIcon {
                    visible: row.showChevron
                    iconName: "chevron-right"
                    px: 14
                    color: row.danger ? win.dangerColor : win.faintColor
                    rotation: win.rightToLeft ? 180 : 0
                }
            }
        }
    }

    component SectionTitle: RowLayout {
        id: section
        property string label: ""
        property string iconName: "globe"
        property string note: ""
        property alias noteObjectName: noteLabel.objectName
        width: parent ? parent.width : 376
        height: 24
        spacing: 7
        ZbIcon { iconName: section.iconName; px: 15; color: win.softColor }
        Label {
            text: section.label
            font.pixelSize: 14
            font.weight: Font.Bold
            color: win.textColor
        }
        Item { Layout.fillWidth: true }
        Label {
            id: noteLabel
            visible: section.note.length > 0
            text: section.note
            font.pixelSize: 12
            color: win.faintColor
            elide: Text.ElideRight
        }
    }

    component Sidebar: Rectangle {
        id: sideBar
        color: win.navColor
        border.width: 0

        Rectangle {
            anchors.right: parent.right
            anchors.top: parent.top
            anchors.bottom: parent.bottom
            width: 1
            color: win.borderColor
        }

        ColumnLayout {
            anchors.fill: parent
            anchors.leftMargin: 16
            anchors.rightMargin: 16
            anchors.topMargin: 22
            anchors.bottomMargin: 18
            spacing: 8

            RowLayout {
                Layout.fillWidth: true
                Layout.bottomMargin: 8
                spacing: 10
                TomatoLogo {
                    objectName: "brandLogo"
                    size: 44
                    Layout.alignment: Qt.AlignVCenter
                }
                ColumnLayout {
                    Layout.fillWidth: true
                    spacing: 0
                    Label {
                        text: "Tomato VPN"
                        font.pixelSize: 17
                        font.weight: Font.ExtraBold
                        color: win.textColor
                        elide: Text.ElideRight
                    }
                    Label {
                        text: "VPN"
                        font.pixelSize: 11
                        font.weight: Font.Bold
                        color: win.softColor
                    }
                }
            }

            Rectangle { Layout.fillWidth: true; height: 1; color: win.borderColor; Layout.bottomMargin: 6 }

            Repeater {
                model: [
                    { key: "home", label: qsTr("Home"), icon: "home", obj: "navOverviewButton" },
                    { key: "servers", label: qsTr("Servers"), icon: "globe", obj: "serversNavButton" },
                    { key: "settings", label: qsTr("Settings"), icon: "sliders", obj: "settingsButton" },
                    { key: "accounts", label: qsTr("Accounts"), icon: "user", obj: "accountNavButton" },
                    { key: "logs", label: qsTr("Logs"), icon: "logs", obj: "logsNavButton" }
                ]
                delegate: Button {
                    id: sideNavButton
                    required property var modelData
                    readonly property bool active: (modelData.key === "home" && win.page === "home")
                                                  || (modelData.key === "servers" && win.page === "servers")
                                                  || (modelData.key === "settings" && win.page === "settings")
                    objectName: sideNavButton.modelData.obj
                    Layout.fillWidth: true
                    implicitHeight: 44
                    padding: 0
                    focusPolicy: Qt.NoFocus
                    background: Rectangle {
                        radius: 13
                        color: sideNavButton.active ? win.activeColor
                               : (sideNavButton.hovered ? win.panelAlt : "transparent")
                        border.width: sideNavButton.active ? 1 : 0
                        border.color: win.borderStrong
                    }
                    contentItem: Item {
                        RowLayout {
                            anchors.fill: parent
                            anchors.leftMargin: 12
                            anchors.rightMargin: 12
                            spacing: 10
                            ZbIcon {
                                iconName: sideNavButton.modelData.icon
                                px: 19
                                color: sideNavButton.active ? win.softColor : win.mutedColor
                            }
                            Label {
                                Layout.fillWidth: true
                                text: sideNavButton.modelData.label
                                font.pixelSize: 14
                                font.weight: sideNavButton.active ? Font.Bold : Font.Medium
                                color: sideNavButton.active ? win.textColor : win.mutedColor
                                elide: Text.ElideRight
                            }
                        }
                    }
                    onClicked: {
                        if (modelData.key === "home")
                            win.goTab("home")
                        else if (modelData.key === "servers")
                            win.openServers("home")
                        else if (modelData.key === "settings")
                            win.goTab("settings")
                        else if (modelData.key === "accounts")
                            accountDialog.open()
                        else if (modelData.key === "logs")
                            logDialog.open()
                    }
                }
            }

            Item { Layout.fillHeight: true }

            Rectangle {
                Layout.fillWidth: true
                implicitHeight: sideStatus.implicitHeight + 26
                radius: 18
                color: win.panelColor
                border.width: 1
                border.color: win.borderColor

                ColumnLayout {
                    id: sideStatus
                    anchors.fill: parent
                    anchors.margins: 13
                    spacing: 9

                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 7
                        Rectangle {
                            width: 9
                            height: 9
                            radius: 5
                            color: win.stateKey === "connected" ? win.accentGreen
                                   : win.stateKey === "problem" ? win.dangerColor
                                   : win.stateKey === "connecting" ? win.warnColor : win.faintColor
                        }
                        Label {
                            Layout.fillWidth: true
                            text: win.stateKey === "connected" ? qsTr("Connected")
                                  : win.stateKey === "problem" ? qsTr("Connection problem")
                                  : win.stateKey === "connecting" ? qsTr("Connecting…")
                                  : qsTr("Not connected")
                            font.pixelSize: 13
                            font.weight: Font.Bold
                            color: win.textColor
                            elide: Text.ElideRight
                        }
                    }
                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 6
                        ZbIcon { iconName: "globe"; px: 14; color: win.softColor }
                        Label {
                            Layout.fillWidth: true
                            text: backend.selectedCountryName
                            horizontalAlignment: Text.AlignLeft
                            font.pixelSize: 12
                            color: win.mutedColor
                            elide: Text.ElideRight
                        }
                    }
                    ZbButton {
                        objectName: "sideConnectButton"
                        Layout.fillWidth: true
                        implicitHeight: 38
                        iconName: "power"
                        primary: !backend.connected
                        text: win.powerLabel
                        onClicked: {
                            if (!backend.signedIn)
                                accountDialog.open()
                            else if (win.stateKey === "problem")
                                win.retryConnection()
                            else
                                backend.toggleConnection()
                        }
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Helpers and navigation

    function goTab(tab) {
        if (win.page === "servers")
            backend.stopCountryPingTest()
        win.page = tab
        win.settingsSubpage = ""
    }

    function openServers(from) {
        win.serversReturn = from && from.length > 0 ? from
                            : (win.page === "settings" ? "settings" : "home")
        win.page = "servers"
        win.serverNotice = ""
        locationSearch.text = ""
        backend.startCountryPingTest()
    }

    function closeServers() {
        backend.stopCountryPingTest()
        win.page = win.serversReturn.length > 0 ? win.serversReturn : "home"
    }

    function openSettingsSubpage(key) {
        win.page = "settings"
        win.settingsSubpage = key
    }

    function closeSettingsSubpage() {
        win.settingsSubpage = ""
    }

    function openErrorPage() {
        win.page = "error"
    }

    function openAppPicker(mode, returnPage, returnSubpage) {
        win.appPickerMode = mode && mode.length > 0 ? mode : "only"
        win.appPickerReturnPage = returnPage && returnPage.length > 0
                                  ? returnPage : (win.page === "settings" ? "settings" : "home")
        win.appPickerReturnSubpage = returnSubpage !== undefined ? returnSubpage
                                     : (win.page === "settings" ? win.settingsSubpage : "")
        win.appSelection = backend.perAppPackages.slice()
        appSearch.text = ""
        win.page = "app-picker"
        backend.refreshInstalledApps()
    }

    function closeAppPicker(confirm) {
        if (confirm) {
            const packages = win.appSelection.slice()
            backend.setPerAppPackages(packages)
            if (win.appPickerMode === "only" || win.appPickerMode === "exclude")
                backend.setPerAppMode(packages.length > 0 ? win.appPickerMode : "off")
        }
        win.page = win.appPickerReturnPage
        if (win.page === "settings")
            win.settingsSubpage = win.appPickerReturnSubpage
    }

    function appSelected(id) {
        return win.appSelection.indexOf(id) >= 0
    }

    function toggleApp(id) {
        var next = win.appSelection.slice()
        var index = next.indexOf(id)
        if (index >= 0)
            next.splice(index, 1)
        else
            next.push(id)
        win.appSelection = next
    }

    function appInitial(name) {
        var text = String(name || "?").trim()
        return text.length > 0 ? text.charAt(0).toUpperCase() : "?"
    }

    function appColor(id) {
        const colors = ["#4096DC", "#D65482", "#34BE78", "#F0B43C", "#E63C3C", "#3CC86E", "#5A78DC", "#C84646"]
        var hash = 0
        var text = String(id || "")
        for (var i = 0; i < text.length; ++i)
            hash = (hash * 31 + text.charCodeAt(i)) % 1000003
        return colors[Math.abs(hash) % colors.length]
    }

    function matches(query, haystack) {
        if (!query || query.trim().length === 0)
            return true
        return String(haystack).toLowerCase().indexOf(query.trim().toLowerCase()) >= 0
    }

    function languageName() {
        var code = translator.preference.length > 0 ? translator.preference : translator.language
        if (code === "fa")
            return "فارسی"
        if (code === "da")
            return "Dansk"
        return "English"
    }

    function settingsGroups() {
        var generalRows = [
            { key: "general", icon: "sliders", label: qsTr("General"), value: win.languageName() + " · " + qsTr("Dark"), kind: "nav" },
            { key: "accounts", icon: "user", label: qsTr("Accounts"), value: backend.planLabel, kind: "nav" },
            { key: "servers", icon: "globe", label: qsTr("Servers"), value: backend.selectedCountryName, kind: "nav" }
        ]
        var networkRows = [
            { key: "connection", icon: "shield-check", label: qsTr("Connection"), value: win.stateShortLabel(), kind: "nav" },
            { key: "routing", icon: "split", label: qsTr("Routing"), value: win.routingSummary(), kind: "nav" },
            { key: "dns", icon: "network", label: qsTr("DNS"), value: win.dnsPrimary(backend.dnsProvider), kind: "nav" },
            { key: "premium", icon: "crown", label: qsTr("Show premium countries"), value: "", kind: "switch" },
            { key: "warp", icon: "shield", label: qsTr("WARP middle layer"), value: backend.warpEnabled ? qsTr("On") : qsTr("Off"), kind: "nav" },
            { key: "upstream", icon: "link", label: qsTr("Upstream proxy"), value: backend.upstreamProxy.length > 0 ? (backend.upstreamProxyValid ? qsTr("On") : qsTr("Needs attention")) : qsTr("Off"), kind: "nav" }
        ]
        var appRows = [
            { key: "data", icon: "clock", label: qsTr("Data usage"), value: qsTr("Unlimited"), kind: "nav" },
            { key: "logs", icon: "link", label: qsTr("Logs"), value: "", kind: "nav" },
            { key: "about", icon: "badge-check", label: qsTr("About"), value: qsTr("Version %1").arg(backend.updateCurrentVersion), kind: "nav" },
            { key: "reset", icon: "refresh", label: qsTr("Reset to defaults"), value: "", kind: "danger" }
        ]
        return [
            { key: "general", title: qsTr("General"), icon: "sliders", rows: generalRows },
            { key: "network", title: qsTr("Network"), icon: "network", rows: networkRows },
            { key: "apps", title: qsTr("Apps"), icon: "badge-check", rows: appRows }
        ]
    }

    function filteredSettingsGroups() {
        var query = settingsSearch.text.trim().toLowerCase()
        var groups = settingsGroups()
        if (query.length === 0) {
            for (var g = 0; g < groups.length; ++g) {
                for (var r = 0; r < groups[g].rows.length; ++r)
                    groups[g].rows[r].divider = r > 0
            }
            return groups
        }
        var out = []
        for (var i = 0; i < groups.length; ++i) {
            var group = groups[i]
            var titleMatch = String(group.title).toLowerCase().indexOf(query) >= 0
            var rows = []
            for (var j = 0; j < group.rows.length; ++j) {
                var row = group.rows[j]
                if (titleMatch
                        || String(row.label).toLowerCase().indexOf(query) >= 0
                        || String(row.value).toLowerCase().indexOf(query) >= 0) {
                    row.divider = rows.length > 0
                    rows.push(row)
                }
            }
            if (rows.length > 0)
                out.push({ key: group.key, title: group.title, icon: group.icon, rows: rows })
        }
        return out
    }

    function activateSettingsRow(key) {
        if (key === "general") win.openSettingsSubpage("general")
        else if (key === "accounts") accountDialog.open()
        else if (key === "servers") win.openServers("settings")
        else if (key === "connection") win.openSettingsSubpage("connection")
        else if (key === "routing") win.openSettingsSubpage("routing")
        else if (key === "dns") win.openSettingsSubpage("dns")
        else if (key === "warp") win.openSettingsSubpage("warp")
        else if (key === "upstream") win.openSettingsSubpage("upstream")
        else if (key === "data") win.openSettingsSubpage("data")
        else if (key === "logs") logDialog.open()
        else if (key === "about") win.openSettingsSubpage("about")
        else if (key === "reset") resetConfirmDialog.open()
    }

    function stateShortLabel() {
        if (win.stateKey === "problem")
            return qsTr("Problem")
        if (backend.connected)
            return qsTr("Connected")
        if (win.stateKey === "connecting")
            return qsTr("Connecting…")
        return qsTr("Disconnected")
    }

    function routingSummary() {
        if (backend.perAppMode === "only")
            return qsTr("%1 apps").arg(backend.perAppPackages.length)
        if (backend.perAppMode === "exclude")
            return qsTr("%1 bypassed").arg(backend.perAppPackages.length)
        return qsTr("All traffic")
    }

    function dnsPrimary(provider) {
        if (provider === "google") return "8.8.8.8"
        if (provider === "quad9") return "9.9.9.9"
        if (provider === "adguard") return "94.140.14.14"
        return "1.1.1.1"
    }

    function dnsSecondary(provider) {
        if (provider === "google") return "8.8.4.4"
        if (provider === "quad9") return "149.112.112.112"
        if (provider === "adguard") return "94.140.15.15"
        return "1.0.0.1"
    }

    function openHumanCheck() {
        if (accountDialog.opened)
            accountDialog.close()
        if (backend.nativeHumanCheck)
            backend.startHumanCheck()
        else
            humanPopup.open()
    }

    function retryConnection() {
        if (!backend.signedIn) {
            accountDialog.open()
            return
        }
        if (win.stateKey === "problem") {
            backend.disconnectVpn()
            backend.connectVpn()
        } else {
            backend.toggleConnection()
        }
    }

    Component.onCompleted: backend.bootstrap()

    Connections {
        target: backend
        function onHumanCheckRequested() {
            if (accountDialog.opened)
                accountDialog.close()
            if (backend.humanCheckAvailable)
                win.openHumanCheck()
        }
        function onHumanCheckFailed() {
            humanPopup.open()
        }
        function onSessionChanged() {
            if (!backend.signedIn && accountDialog.opened)
                accountDialog.open()
        }
    }

    Shortcut {
        sequence: "?"
        enabled: !win.editingText
        onActivated: help.opened ? help.close() : help.open()
    }
    Shortcut { sequence: "Ctrl+Q"; onActivated: Qt.quit() }
    Shortcut {
        sequence: "Space"
        enabled: !win.editingText && !accountDialog.opened && !humanPopup.opened
                 && !help.opened && !logDialog.opened && !resetConfirmDialog.opened
        onActivated: {
            if (!backend.signedIn)
                accountDialog.open()
            else
                backend.toggleConnection()
        }
    }
    // Automation shortcuts (only active when driven by the screenshot harness).
    Shortcut { sequence: "Ctrl+1"; enabled: win.automationMode; onActivated: win.goTab("home") }
    Shortcut { sequence: "Ctrl+2"; enabled: win.automationMode; onActivated: win.goTab("settings") }
    Shortcut { sequence: "Ctrl+3"; enabled: win.automationMode; onActivated: win.openServers("home") }
    Shortcut { sequence: "Ctrl+4"; enabled: win.automationMode; onActivated: win.openAppPicker("only", "home", "") }
    Shortcut { sequence: "Ctrl+5"; enabled: win.automationMode; onActivated: win.openErrorPage() }
    Shortcut { sequence: "Ctrl+6"; enabled: win.automationMode; onActivated: win.openServers("home") }
    Shortcut { sequence: "Ctrl+Shift+1"; enabled: win.automationMode; onActivated: win.openSettingsSubpage("general") }
    Shortcut { sequence: "Ctrl+Shift+2"; enabled: win.automationMode; onActivated: win.openSettingsSubpage("connection") }
    Shortcut { sequence: "Ctrl+Shift+3"; enabled: win.automationMode; onActivated: win.openSettingsSubpage("routing") }
    Shortcut { sequence: "Ctrl+Shift+4"; enabled: win.automationMode; onActivated: win.openSettingsSubpage("dns") }
    Shortcut { sequence: "Ctrl+Shift+5"; enabled: win.automationMode; onActivated: win.openSettingsSubpage("warp") }
    Shortcut { sequence: "Ctrl+Shift+6"; enabled: win.automationMode; onActivated: win.openSettingsSubpage("upstream") }
    Shortcut { sequence: "Ctrl+Shift+7"; enabled: win.automationMode; onActivated: win.openSettingsSubpage("data") }
    Shortcut { sequence: "Ctrl+Shift+8"; enabled: win.automationMode; onActivated: win.openSettingsSubpage("about") }
    Shortcut { sequence: "Ctrl+Shift+H"; enabled: win.automationMode; onActivated: win.openHumanCheck() }
    Shortcut { sequence: "Ctrl+Shift+L"; enabled: win.automationMode; onActivated: logDialog.open() }
    Shortcut { sequence: "Ctrl+Shift+A"; enabled: win.automationMode; onActivated: accountDialog.open() }
    Shortcut { sequence: "Ctrl+Shift+E"; enabled: win.automationMode; onActivated: win.openSettingsSubpage("routing") }

    Timer {
        interval: 1000
        repeat: true
        running: backend.hasLink
        onTriggered: backend.refreshLinkExpiry()
    }
    Timer {
        id: copyResetTimer
        interval: 1800
        repeat: false
        onTriggered: win.proxyCopied = false
    }

    // -----------------------------------------------------------------------
    // Scaled 412x915 phone surface (matches docs/design-mobile.md geometry).

    Rectangle {
        anchors.fill: parent
        color: win.bgColor
    }

    RowLayout {
        id: shell
        anchors.fill: parent
        spacing: 0

        Sidebar {
            Layout.preferredWidth: 220
            Layout.minimumWidth: 220
            Layout.maximumWidth: 220
            Layout.fillHeight: true
        }

        Rectangle {
            id: stage
            Layout.fillWidth: true
            Layout.fillHeight: true
            color: win.bgColor
            clip: true
            focus: true

        // ===================================================================
        // HOME (desktop two-column overview)
        // ===================================================================
        Item {
            id: homePage
            anchors.fill: parent
            visible: win.page === "home"

            ColumnLayout {
                anchors.fill: parent
                anchors.leftMargin: 24
                anchors.rightMargin: 24
                anchors.topMargin: 24
                anchors.bottomMargin: 22
                spacing: 16

                // Page header
                RowLayout {
                    Layout.fillWidth: true
                    spacing: 12
                    ColumnLayout {
                        spacing: 1
                        RowLayout {
                            spacing: 9
                            ZbIcon { iconName: "home"; px: 20; color: win.softColor }
                            Label {
                                text: qsTr("Home")
                                font.pixelSize: 25
                                font.weight: Font.ExtraBold
                                color: win.textColor
                            }
                        }
                        Label {
                            text: qsTr("Manage connection, network and apps")
                            font.pixelSize: 13
                            color: win.mutedColor
                        }
                    }
                    Item { Layout.fillWidth: true }
                    Rectangle {
                        implicitWidth: headerStateRow.implicitWidth + 26
                        implicitHeight: 36
                        radius: 18
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        RowLayout {
                            id: headerStateRow
                            anchors.centerIn: parent
                            spacing: 7
                            Rectangle {
                                width: 8
                                height: 8
                                radius: 4
                                color: win.stateKey === "connected" ? win.accentGreen
                                       : win.stateKey === "problem" ? win.dangerColor
                                       : win.stateKey === "connecting" ? win.warnColor : win.faintColor
                            }
                            Label {
                                text: win.stateKey === "connected" ? qsTr("Connected")
                                      : win.stateKey === "problem" ? qsTr("Connection problem")
                                      : win.stateKey === "connecting" ? qsTr("Connecting…")
                                      : qsTr("Not connected")
                                font.pixelSize: 13
                                font.weight: Font.Bold
                                color: win.textColor
                            }
                        }
                    }
                }

                RowLayout {
                    Layout.fillWidth: true
                    Layout.fillHeight: true
                    spacing: 16

                    // Left: connection hero
                    Rectangle {
                        Layout.fillWidth: true
                        Layout.fillHeight: true
                        Layout.minimumWidth: 300
                        Layout.preferredWidth: 520
                        radius: 28
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        clip: true

                        Image {
                            objectName: "heroMap"
                            anchors.fill: parent
                            anchors.margins: 1
                            source: "qrc:/world-map.png"
                            fillMode: Image.PreserveAspectFit
                            opacity: 0.14
                            smooth: true
                            mipmap: true
                            mirror: win.rightToLeft
                        }

                        ColumnLayout {
                            anchors.fill: parent
                            anchors.leftMargin: 22
                            anchors.rightMargin: 22
                            anchors.topMargin: 18
                            anchors.bottomMargin: 18
                            spacing: 7

                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 7
                                ZbIcon { iconName: "shield-check"; px: 15; color: win.softColor }
                                Label {
                                    Layout.fillWidth: true
                                    text: qsTr("Connection status")
                                    font.pixelSize: 13
                                    font.weight: Font.Bold
                                    color: win.mutedColor
                                }
                                Label {
                                    text: backend.selectedCountryName
                                    font.pixelSize: 12
                                    color: win.faintColor
                                    elide: Text.ElideRight
                                }
                            }

                            Item {
                                id: powerHost
                                Layout.fillWidth: true
                                Layout.fillHeight: true
                                Layout.minimumHeight: 240

                                Item {
                                    id: powerArea
                                    anchors.centerIn: parent
                                    readonly property real side: Math.min(parent.width, parent.height, 360)
                                    width: side
                                    height: side

                                    Canvas {
                                        anchors.fill: parent
                                        onWidthChanged: requestPaint()
                                        onHeightChanged: requestPaint()
                                        onPaint: {
                                            var ctx = getContext("2d")
                                            ctx.clearRect(0, 0, width, height)
                                            var c = width / 2
                                            ctx.lineWidth = 1.2
                                            ctx.strokeStyle = "rgba(255, 75, 75, 0.16)"
                                            var radii = [0.31, 0.38, 0.45, 0.492]
                                            for (var i = 0; i < radii.length; ++i) {
                                                ctx.beginPath()
                                                ctx.arc(c, c, width * radii[i], 0, Math.PI * 2)
                                                ctx.stroke()
                                            }
                                        }
                                    }

                                    Item {
                                        id: sweep
                                        anchors.centerIn: parent
                                        width: connectButton.width + 34
                                        height: connectButton.height + 34
                                        visible: win.stateKey === "connecting"
                                        Canvas {
                                            anchors.fill: parent
                                            onPaint: {
                                                var ctx = getContext("2d")
                                                ctx.clearRect(0, 0, width, height)
                                                var cx = width / 2, cy = height / 2, r = width / 2 - 3
                                                ctx.lineWidth = 5
                                                ctx.lineCap = "round"
                                                ctx.strokeStyle = win.accentColor
                                                ctx.beginPath()
                                                ctx.arc(cx, cy, r, -Math.PI * 0.53, Math.PI * 0.42)
                                                ctx.stroke()
                                                ctx.strokeStyle = "rgba(255,75,75,0.22)"
                                                ctx.beginPath()
                                                ctx.arc(cx, cy, r, Math.PI * 0.47, Math.PI * 1.42)
                                                ctx.stroke()
                                            }
                                        }
                                        RotationAnimator {
                                            target: sweep
                                            from: 0
                                            to: 360
                                            duration: 1400
                                            loops: Animation.Infinite
                                            running: win.stateKey === "connecting"
                                        }
                                    }

                                    Button {
                                        id: connectButton
                                        objectName: "connectButton"
                                        anchors.centerIn: parent
                                        readonly property int diameter: Math.max(116, Math.min(154, Math.round(powerArea.side * 0.44)))
                                        width: diameter
                                        height: diameter
                                        padding: 0
                                        focusPolicy: Qt.NoFocus
                                        text: win.powerLabel
                                        Accessible.name: text
                                        onClicked: {
                                            if (!backend.signedIn) {
                                                accountDialog.open()
                                            } else if (win.stateKey === "problem") {
                                                win.retryConnection()
                                            } else {
                                                backend.toggleConnection()
                                            }
                                        }
                                        background: Rectangle {
                                            radius: width / 2
                                            color: win.panelAlt
                                            border.width: 1.6
                                            border.color: win.stateKey === "connected" ? win.accentGreen
                                                          : win.stateKey === "problem" ? win.dangerColor
                                                          : win.stateKey === "connecting" ? win.accentColor : win.borderColor
                                            scale: connectButton.down ? 0.97 : (connectButton.hovered ? 1.02 : 1.0)
                                            Behavior on scale { NumberAnimation { duration: 110; easing.type: Easing.OutCubic } }
                                        }
                                        contentItem: Item {
                                            Canvas {
                                                id: powerGlyph
                                                objectName: "powerGlyph"
                                                anchors.centerIn: parent
                                                width: Math.round(connectButton.diameter * 0.38)
                                                height: width
                                                property color iconColor: "#ffffff"
                                                property color glyphColor: win.stateColor
                                                onGlyphColorChanged: requestPaint()
                                                onWidthChanged: requestPaint()
                                                onHeightChanged: requestPaint()
                                                onPaint: {
                                                    var ctx = getContext("2d")
                                                    ctx.clearRect(0, 0, width, height)
                                                    var c = width / 2
                                                    var r = width * 0.27
                                                    ctx.strokeStyle = glyphColor
                                                    ctx.lineWidth = width * 0.085
                                                    ctx.lineCap = "round"
                                                    ctx.beginPath()
                                                    ctx.arc(c, c + r * 0.10, r, -Math.PI * 0.28, Math.PI * 1.28)
                                                    ctx.stroke()
                                                    ctx.beginPath()
                                                    ctx.moveTo(c, c - r * 1.24)
                                                    ctx.lineTo(c, c - r * 0.14)
                                                    ctx.stroke()
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            RowLayout {
                                Layout.alignment: Qt.AlignHCenter
                                spacing: 10
                                Label {
                                    objectName: "statusText"
                                    text: win.statusHeadline
                                    font.pixelSize: win.width < 1000 ? 24 : 30
                                    font.weight: Font.ExtraBold
                                    color: win.stateKey === "problem" ? win.dangerColor : win.textColor
                                }
                                Rectangle {
                                    width: 10
                                    height: 10
                                    radius: 5
                                    Layout.alignment: Qt.AlignVCenter
                                    color: win.stateKey === "connected" ? win.accentGreen
                                           : win.stateKey === "problem" ? win.dangerColor
                                           : win.stateKey === "connecting" ? win.warnColor : win.faintColor
                                }
                            }

                            Row {
                                visible: win.stateKey === "disconnected" && backend.signedIn
                                Layout.alignment: Qt.AlignHCenter
                                spacing: 6
                                ZbIcon { iconName: "shield-check"; px: 15; color: win.mutedColor; anchors.verticalCenter: parent.verticalCenter }
                                Label { text: qsTr("Tap to connect"); font.pixelSize: 14; color: win.mutedColor; anchors.verticalCenter: parent.verticalCenter }
                            }
                            Row {
                                visible: win.stateKey === "disconnected" && !backend.signedIn
                                Layout.alignment: Qt.AlignHCenter
                                spacing: 6
                                ZbIcon { iconName: "user-plus"; px: 15; color: win.mutedColor; anchors.verticalCenter: parent.verticalCenter }
                                Label {
                                    objectName: "heroHint"
                                    text: qsTr("Register this device to begin.")
                                    font.pixelSize: 14
                                    color: win.mutedColor
                                    anchors.verticalCenter: parent.verticalCenter
                                }
                            }
                            Row {
                                visible: win.stateKey === "connecting"
                                Layout.alignment: Qt.AlignHCenter
                                spacing: 6
                                ZbIcon { iconName: "close"; px: 14; color: win.softColor; anchors.verticalCenter: parent.verticalCenter }
                                Label { text: qsTr("Tap to cancel"); font.pixelSize: 14; color: win.softColor; anchors.verticalCenter: parent.verticalCenter }
                            }
                            Row {
                                visible: win.stateKey === "connected"
                                Layout.alignment: Qt.AlignHCenter
                                spacing: 6
                                ZbIcon { iconName: "shield-check"; px: 15; color: win.accentGreen; anchors.verticalCenter: parent.verticalCenter }
                                Label {
                                    text: qsTr("%1 · Public IP").arg(backend.selectedCountryName)
                                    font.pixelSize: 14
                                    font.weight: Font.Medium
                                    color: win.mutedColor
                                    anchors.verticalCenter: parent.verticalCenter
                                    elide: Text.ElideRight
                                    width: Math.min(implicitWidth, 220)
                                }
                                Label {
                                    text: backend.exitIp.length > 0 ? backend.exitIp : "—"
                                    font.pixelSize: 14
                                    font.weight: Font.Bold
                                    color: win.accentGreen
                                    anchors.verticalCenter: parent.verticalCenter
                                }
                            }
                            Row {
                                visible: win.stateKey === "problem"
                                Layout.alignment: Qt.AlignHCenter
                                spacing: 6
                                ZbIcon { iconName: "refresh"; px: 14; color: win.mutedColor; anchors.verticalCenter: parent.verticalCenter }
                                Label { text: qsTr("Tap to retry"); font.pixelSize: 14; color: win.mutedColor; anchors.verticalCenter: parent.verticalCenter }
                            }
                            Label {
                                objectName: "errorText"
                                Layout.fillWidth: true
                                visible: text.length > 0
                                horizontalAlignment: Text.AlignHCenter
                                text: backend.errorMessage.length > 0 ? backend.errorMessage
                                      : (win.stateKey === "problem" ? win.problemReason : "")
                                color: win.dangerColor
                                font.pixelSize: 12
                                wrapMode: Text.Wrap
                                lineHeight: 1.4
                                maximumLineCount: 2
                                elide: Text.ElideRight
                                MouseArea {
                                    anchors.fill: parent
                                    enabled: win.stateKey === "problem"
                                    onClicked: win.openErrorPage()
                                }
                            }

                            Rectangle {
                                id: segmentControl
                                Layout.fillWidth: true
                                implicitHeight: 50
                                radius: 25
                                color: win.innerColor
                                border.width: 1
                                border.color: win.borderColor

                                RowLayout {
                                    anchors.fill: parent
                                    anchors.margins: 5
                                    spacing: 3
                                    Repeater {
                                        model: [
                                            { key: "off", label: qsTr("All apps"), icon: "globe" },
                                            { key: "only", label: qsTr("Selected apps"), icon: "split" },
                                            { key: "exclude", label: qsTr("Proxy"), icon: "tunnel" }
                                        ]
                                        delegate: Button {
                                            id: segmentButton
                                            required property var modelData
                                            readonly property bool active: backend.perAppMode === modelData.key
                                            objectName: "segment_" + modelData.key
                                            Layout.fillWidth: true
                                            Layout.fillHeight: true
                                            padding: 0
                                            focusPolicy: Qt.NoFocus
                                            background: Rectangle {
                                                radius: 20
                                                color: segmentButton.active ? win.activeColor : "transparent"
                                                border.width: segmentButton.active ? 1 : 0
                                                border.color: win.borderStrong
                                            }
                                            contentItem: Item {
                                                RowLayout {
                                                    anchors.centerIn: parent
                                                    width: Math.min(parent.width - 6, implicitWidth)
                                                    spacing: 4
                                                    ZbIcon {
                                                        iconName: segmentButton.modelData.icon
                                                        px: 14
                                                        color: segmentButton.active ? win.softColor : win.mutedColor
                                                    }
                                                    Label {
                                                        Layout.fillWidth: true
                                                        Layout.minimumWidth: 0
                                                        text: segmentButton.modelData.label
                                                        font.pixelSize: 11
                                                        font.weight: segmentButton.active ? Font.Bold : Font.Medium
                                                        color: segmentButton.active ? win.textColor : win.mutedColor
                                                        elide: Text.ElideRight
                                                        horizontalAlignment: Text.AlignHCenter
                                                    }
                                                }
                                            }
                                            onClicked: {
                                                if (modelData.key === "off")
                                                    backend.setPerAppMode("off")
                                                else
                                                    win.openAppPicker(modelData.key, win.page, win.settingsSubpage)
                                            }
                                        }
                                    }
                                }
                            }

                            Item {
                                Layout.fillWidth: true
                                implicitHeight: 38
                                Row {
                                    visible: backend.signedIn
                                    anchors.centerIn: parent
                                    spacing: 6
                                    ZbIcon {
                                        iconName: backend.perAppMode === "off" ? "shield-check" : "split"
                                        px: 15
                                        color: win.mutedColor
                                        anchors.verticalCenter: parent.verticalCenter
                                    }
                                    Label {
                                        text: backend.perAppMode === "only" ? qsTr("Only selected apps use the VPN.")
                                              : backend.perAppMode === "exclude" ? qsTr("Selected apps bypass the VPN tunnel.")
                                              : qsTr("All app traffic goes through the VPN.")
                                        font.pixelSize: 13
                                        color: win.mutedColor
                                        anchors.verticalCenter: parent.verticalCenter
                                    }
                                }
                                ZbButton {
                                    objectName: "heroRegisterButton"
                                    visible: !backend.signedIn
                                    anchors.centerIn: parent
                                    width: 190
                                    height: 36
                                    iconName: "user-plus"
                                    primary: true
                                    text: qsTr("Set up this device")
                                    onClicked: accountDialog.open()
                                }
                            }
                        }
                    }

                    // Right: location, traffic and details
                    ColumnLayout {
                        Layout.fillHeight: true
                        Layout.preferredWidth: 320
                        Layout.minimumWidth: 300
                        Layout.maximumWidth: 340
                        spacing: 12

                        Button {
                            id: locationCard
                            objectName: "allLocationsButton"
                            Layout.fillWidth: true
                            implicitHeight: 104
                            padding: 0
                            focusPolicy: Qt.NoFocus
                            onClicked: win.openServers("home")
                            background: Rectangle {
                                radius: 22
                                color: locationCard.hovered ? "#211014" : win.panelColor
                                border.width: 1
                                border.color: win.borderColor
                            }
                            contentItem: Item {
                                RowLayout {
                                    anchors.fill: parent
                                    anchors.leftMargin: 14
                                    anchors.rightMargin: 14
                                    spacing: 10
                                    Rectangle {
                                        width: 50
                                        height: 50
                                        radius: 14
                                        color: win.activeColor
                                        ZbIcon {
                                            visible: win.stateKey !== "connected"
                                            anchors.centerIn: parent
                                            iconName: "bolt"
                                            px: 25
                                            color: win.stateKey === "problem" ? win.warnColor
                                                   : win.stateKey === "connecting" ? win.accentColor : win.softColor
                                        }
                                        FlagImage {
                                            visible: win.stateKey === "connected"
                                            anchors.centerIn: parent
                                            code: backend.selectedCountry
                                            flagWidth: 34
                                        }
                                    }
                                    ColumnLayout {
                                        Layout.fillWidth: true
                                        Layout.minimumWidth: 0
                                        spacing: 1
                                        RowLayout {
                                            spacing: 5
                                            Label {
                                                text: win.stateKey === "connected" ? qsTr("Current location")
                                                      : win.stateKey === "disconnected" ? qsTr("Suggested location") : qsTr("Location")
                                                font.pixelSize: 12
                                                color: win.mutedColor
                                            }
                                            ZbIcon {
                                                visible: backend.plan === "premium"
                                                iconName: "crown"
                                                px: 12
                                                color: win.warnColor
                                            }
                                        }
                                        RowLayout {
                                            Layout.fillWidth: true
                                            spacing: 6
                                            Label {
                                                objectName: "selectedCountryName"
                                                Layout.fillWidth: true
                                                Layout.minimumWidth: 0
                                                text: backend.selectedCountryName
                                                font.pixelSize: 17
                                                font.weight: Font.Bold
                                                color: win.textColor
                                                elide: Text.ElideRight
                                            }
                                            Label {
                                                objectName: "selectedCountryCode"
                                                text: backend.selectedCountry
                                                font.pixelSize: 11
                                                font.weight: Font.Bold
                                                color: win.softColor
                                                visible: win.stateKey === "connected"
                                            }
                                        }
                                    }
                                    Rectangle {
                                        visible: win.stateKey === "connected" || win.stateKey === "problem"
                                        implicitWidth: pingRow.implicitWidth + 16
                                        implicitHeight: 28
                                        radius: 14
                                        color: win.innerColor
                                        border.width: 1
                                        border.color: win.borderColor
                                        RowLayout {
                                            id: pingRow
                                            anchors.centerIn: parent
                                            spacing: 4
                                            ZbIcon {
                                                iconName: win.stateKey === "problem" ? "block" : "bolt"
                                                px: 13
                                                color: win.stateKey === "problem" ? win.dangerColor : win.accentGreen
                                            }
                                            Label {
                                                objectName: "latencyText"
                                                text: win.stateKey === "problem" ? qsTr("No response")
                                                      : (win.fastestEntry && win.fastestEntry.ping >= 0 ? qsTr("%1 ms").arg(win.fastestEntry.ping) : "—")
                                                font.pixelSize: 11
                                                font.weight: Font.Bold
                                                color: win.stateKey === "problem" ? win.dangerColor : win.accentGreen
                                            }
                                        }
                                    }
                                    ZbIcon { iconName: win.rightToLeft ? "chevron-right" : "chevron-right"; px: 17; color: win.faintColor }
                                }
                            }
                        }

                        Button {
                            id: trafficCard
                            objectName: "trafficCard"
                            Layout.fillWidth: true
                            implicitHeight: 94
                            padding: 0
                            focusPolicy: Qt.NoFocus
                            onClicked: win.openSettingsSubpage("data")
                            background: Rectangle {
                                radius: 22
                                color: trafficCard.hovered ? "#211014" : win.panelColor
                                border.width: 1
                                border.color: win.borderColor
                            }
                            contentItem: Item {
                                RowLayout {
                                    anchors.fill: parent
                                    anchors.leftMargin: 14
                                    anchors.rightMargin: 14
                                    spacing: 10
                                    Rectangle {
                                        width: 48
                                        height: 48
                                        radius: 24
                                        color: "transparent"
                                        border.width: 3
                                        border.color: win.softColor
                                        Label {
                                            anchors.centerIn: parent
                                            text: "∞"
                                            font.pixelSize: 23
                                            color: win.softColor
                                        }
                                    }
                                    ColumnLayout {
                                        Layout.fillWidth: true
                                        Layout.minimumWidth: 0
                                        spacing: 1
                                        Label { text: qsTr("Volume"); font.pixelSize: 11; color: win.mutedColor }
                                        Label {
                                            Layout.fillWidth: true
                                            Layout.minimumWidth: 0
                                            text: qsTr("Unlimited")
                                            font.pixelSize: 17
                                            font.weight: Font.Bold
                                            color: win.textColor
                                            elide: Text.ElideRight
                                        }
                                    }
                                    ColumnLayout {
                                        Layout.alignment: Qt.AlignVCenter
                                        spacing: 1
                                        Label { text: qsTr("Downloaded"); font.pixelSize: 10; color: win.mutedColor }
                                        Label {
                                            text: backend.sessionDownloadText
                                            font.pixelSize: 12
                                            font.weight: Font.Bold
                                            color: win.textColor
                                        }
                                    }
                                    ZbIcon { iconName: "chevron-right"; px: 16; color: win.faintColor }
                                }
                            }
                        }

                        Rectangle {
                            Layout.fillWidth: true
                            Layout.fillHeight: true
                            Layout.minimumHeight: 170
                            radius: 22
                            color: win.panelColor
                            border.width: 1
                            border.color: win.borderColor

                            ColumnLayout {
                                anchors.fill: parent
                                anchors.margins: 16
                                spacing: 10

                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 7
                                    ZbIcon { iconName: "info"; px: 16; color: win.softColor }
                                    Label {
                                        Layout.fillWidth: true
                                        text: qsTr("Connection status")
                                        font.pixelSize: 14
                                        font.weight: Font.Bold
                                        color: win.textColor
                                    }
                                }
                                Rectangle { Layout.fillWidth: true; height: 1; color: win.borderColor }

                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 8
                                    ZbIcon { iconName: "globe"; px: 15; color: win.mutedColor }
                                    Label { Layout.fillWidth: true; text: qsTr("Server"); font.pixelSize: 13; color: win.mutedColor }
                                    Label {
                                        Layout.maximumWidth: 150
                                        text: backend.selectedCountryName + " · " + backend.selectedCountry
                                        font.pixelSize: 13
                                        font.weight: Font.Bold
                                        color: win.textColor
                                        elide: Text.ElideRight
                                    }
                                }
                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 8
                                    ZbIcon { iconName: "shield-check"; px: 15; color: win.mutedColor }
                                    Label { Layout.fillWidth: true; text: qsTr("Public IP"); font.pixelSize: 13; color: win.mutedColor }
                                    Label {
                                        objectName: "exitIp"
                                        text: backend.exitIp.length > 0 ? backend.exitIp : "—"
                                        font.pixelSize: 13
                                        font.weight: Font.Bold
                                        color: win.stateKey === "connected" ? win.accentGreen : win.textColor
                                    }
                                }
                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 8
                                    ZbIcon { iconName: "split"; px: 15; color: win.mutedColor }
                                    Label { Layout.fillWidth: true; text: qsTr("Routing"); font.pixelSize: 13; color: win.mutedColor }
                                    Label {
                                        text: win.routingSummary()
                                        font.pixelSize: 13
                                        font.weight: Font.Bold
                                        color: win.textColor
                                    }
                                }
                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 8
                                    ZbIcon { iconName: "shield"; px: 15; color: win.mutedColor }
                                    Label { Layout.fillWidth: true; text: qsTr("WARP middle layer"); font.pixelSize: 13; color: win.mutedColor }
                                    Label {
                                        text: backend.warpEnabled ? qsTr("On") : qsTr("Off")
                                        font.pixelSize: 13
                                        font.weight: Font.Bold
                                        color: backend.warpEnabled ? win.accentGreen : win.mutedColor
                                    }
                                }
                                Item { Layout.fillHeight: true }
                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 6
                                    ZbIcon { iconName: "shield-check"; px: 13; color: win.faintColor }
                                    Label {
                                        Layout.fillWidth: true
                                        text: qsTr("Connected is only shown after your public IP is verified.")
                                        font.pixelSize: 12
                                        color: win.faintColor
                                        wrapMode: Text.Wrap
                                        lineHeight: 1.4
                                        horizontalAlignment: Text.AlignLeft
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ===================================================================
        // SERVERS (locationDialog compatibility wrapper)
        // ===================================================================
        Item {
            id: serversPage
            objectName: "locationDialog"
            anchors.fill: parent
            visible: win.page === "servers"
            property bool opened: visible
            property alias query: locationSearch.text
            property string notice: win.serverNotice
            property Item contentItem: serversBody
            function open() { win.openServers(win.page === "servers" ? "home" : win.page) }
            function close() { win.closeServers() }

            Item {
                id: serversBody
                anchors.fill: parent
                Flickable {
                    id: serversFlick
                    anchors.left: parent.left
                    anchors.right: parent.right
                    anchors.top: parent.top
                    anchors.bottom: parent.bottom
                    contentWidth: width
                    contentHeight: serversColumn.implicitHeight + 24
                    clip: true
                    boundsBehavior: Flickable.StopAtBounds
                    ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

                    ColumnLayout {
                        id: serversColumn
                        x: 18
                        y: 36
                        width: serversFlick.width - 36
                        spacing: 10

                        BackHeader {
                            Layout.fillWidth: true
                            Layout.preferredHeight: 68
                            title: qsTr("Servers")
                            subtitle: qsTr("Choose a destination country")
                            iconName: "globe"
                            backObjectName: "locationCloseButton"
                            onBackClicked: win.closeServers()
                        }

                        Rectangle {
                            Layout.fillWidth: true
                            Layout.topMargin: 2
                            height: 52
                            radius: 15
                            color: win.panelColor
                            border.width: 1
                            border.color: locationSearch.activeFocus ? win.accentBlue : win.borderColor

                            ZbIcon {
                                anchors.left: parent.left
                                anchors.leftMargin: 14
                                anchors.verticalCenter: parent.verticalCenter
                                iconName: "search"
                                px: 19
                                color: locationSearch.text.length > 0 ? win.softColor : win.mutedColor
                            }
                            TextField {
                                id: locationSearch
                                objectName: "locationSearch"
                                anchors.left: parent.left
                                anchors.right: clearSearchButton.left
                                anchors.top: parent.top
                                anchors.bottom: parent.bottom
                                anchors.leftMargin: 42
                                anchors.rightMargin: 4
                                placeholderText: qsTr("Search country or city")
                                font.pixelSize: 15
                                color: win.textColor
                                placeholderTextColor: win.faintColor
                                background: Item {}
                                selectByMouse: true
                            }
                            IconButton {
                                id: clearSearchButton
                                visible: locationSearch.text.length > 0
                                anchors.right: parent.right
                                anchors.rightMargin: 10
                                anchors.verticalCenter: parent.verticalCenter
                                tileSize: 26
                                tileRadius: 13
                                iconSize: 12
                                iconName: "close"
                                fillColor: win.panelAlt
                                iconColor: win.mutedColor
                                onClicked: locationSearch.text = ""
                            }
                        }

                        // Suggested / fastest cards
                        RowLayout {
                            Layout.fillWidth: true
                            spacing: 8
                            Repeater {
                                model: [
                                    { key: "suggested", label: qsTr("Suggested"), icon: "bolt", entry: win.suggestedEntry },
                                    { key: "fastest", label: qsTr("Fastest"), icon: "clock", entry: win.fastestEntry }
                                ]
                                delegate: Button {
                                    id: autoCard
                                    required property var modelData
                                    readonly property var entry: modelData.key === "suggested" ? win.suggestedEntry : win.fastestEntry
                                    objectName: modelData.key + "Card"
                                    Layout.fillWidth: true
                                    implicitHeight: 102
                                    padding: 0
                                    focusPolicy: Qt.NoFocus
                                    onClicked: {
                                        if (entry && entry.code) {
                                            backend.setCountry(entry.code)
                                            win.closeServers()
                                        }
                                    }
                                    background: Rectangle {
                                        radius: 20
                                        color: autoCard.hovered ? "#211014" : win.panelColor
                                        border.width: 1
                                        border.color: win.borderColor
                                    }
                                    contentItem: Item {
                                        ColumnLayout {
                                            anchors.fill: parent
                                            anchors.leftMargin: 12
                                            anchors.rightMargin: 12
                                            anchors.topMargin: 10
                                            anchors.bottomMargin: 10
                                            spacing: 2
                                            RowLayout {
                                                spacing: 6
                                                Rectangle {
                                                    width: 30
                                                    height: 30
                                                    radius: 10
                                                    color: win.activeColor
                                                    ZbIcon { anchors.centerIn: parent; iconName: autoCard.modelData.icon; px: 17; color: win.softColor }
                                                }
                                                Label {
                                                    Layout.fillWidth: true
                                                    text: autoCard.modelData.label
                                                    horizontalAlignment: Text.AlignLeft
                                                    font.pixelSize: 15
                                                    font.weight: Font.Bold
                                                    color: win.textColor
                                                }
                                            }
                                            Label {
                                                Layout.fillWidth: true
                                                text: autoCard.entry ? autoCard.entry.name + (autoCard.entry.city ? " · " + autoCard.entry.city : "") : "—"
                                                horizontalAlignment: Text.AlignLeft
                                                font.pixelSize: 12
                                                color: win.mutedColor
                                                elide: Text.ElideRight
                                            }
                                            RowLayout {
                                                spacing: 4
                                                ZbIcon { iconName: "bolt"; px: 12; color: win.accentGreen }
                                                Label {
                                                    objectName: autoCard.modelData.key + "Ping"
                                                    text: !autoCard.entry || autoCard.entry.ping < 0
                                                          ? (backend.countryPingRunning ? "…" : "—")
                                                          : qsTr("%1 ms").arg(autoCard.entry.ping)
                                                    font.pixelSize: 12
                                                    font.weight: Font.Bold
                                                    color: win.accentGreen
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        SectionTitle {
                            Layout.fillWidth: true
                            Layout.topMargin: 2
                            label: qsTr("All countries")
                            iconName: "globe"
                            note: backend.countryPingRunning ? qsTr("Testing…")
                                  : win.showAllCountries ? qsTr("%1 countries").arg(backend.countries.length)
                                  : qsTr("%1 free countries").arg(win.freeCountryCount)
                            noteObjectName: "locationCountLabel"
                        }

                        // Country list (or empty state)
                        Rectangle {
                            visible: filteredCountries.length > 0
                            Layout.fillWidth: true
                            implicitHeight: countryColumn.implicitHeight + 12
                            radius: 22
                            color: win.panelColor
                            border.width: 1
                            border.color: win.borderColor

                            Column {
                                id: countryColumn
                                x: 6
                                y: 6
                                width: parent.width - 12
                                Repeater {
                                    model: win.filteredCountries
                                    delegate: Button {
                                        id: pickButton
                                        required property var modelData
                                        readonly property var pingValue: backend.countryPings[modelData.code]
                                        objectName: "pick_" + modelData.code
                                        width: countryColumn.width
                                        height: 60
                                        padding: 0
                                        focusPolicy: Qt.NoFocus
                                        onClicked: {
                                            if (modelData.locked) {
                                                win.serverNotice = qsTr("%1 needs Tomato VPN Premium. Choose a free country or link a Premium account.").arg(modelData.name)
                                            } else {
                                                win.serverNotice = ""
                                                const code = modelData.code
                                                win.closeServers()
                                                backend.setCountry(code)
                                            }
                                        }
                                        background: Rectangle {
                                            radius: 16
                                            color: pickButton.modelData.selected ? win.activeColor
                                                   : (pickButton.hovered ? win.panelAlt : "transparent")
                                            Rectangle {
                                                visible: pickButton.modelData.selected
                                                anchors.fill: parent
                                                anchors.margins: -1
                                                radius: 17
                                                color: "transparent"
                                                border.width: 1
                                                border.color: win.borderStrong
                                            }
                                        }
                                        contentItem: Item {
                                            RowLayout {
                                                anchors.fill: parent
                                                anchors.leftMargin: 8
                                                anchors.rightMargin: 10
                                                spacing: 7
                                                FlagImage {
                                                    code: pickButton.modelData.code
                                                    flagWidth: 26
                                                }
                                                ColumnLayout {
                                                    Layout.fillWidth: true
                                                    Layout.minimumWidth: 0
                                                    spacing: 0
                                                    Label {
                                                        Layout.fillWidth: true
                                                        text: pickButton.modelData.name
                                                        horizontalAlignment: Text.AlignLeft
                                                        font.pixelSize: 16
                                                        font.weight: Font.Bold
                                                        color: win.textColor
                                                        elide: Text.ElideRight
                                                    }
                                                    RowLayout {
                                                        spacing: 4
                                                        ZbIcon { iconName: "globe"; px: 11; color: win.faintColor }
                                                        Label {
                                                            Layout.fillWidth: true
                                                            text: pickButton.modelData.city.length > 0 ? pickButton.modelData.city
                                                                  : (pickButton.modelData.busy ? qsTr("Busy") : pickButton.modelData.slow ? qsTr("Slow") : "")
                                                            horizontalAlignment: Text.AlignLeft
                                                            font.pixelSize: 12
                                                            color: pickButton.modelData.busy ? win.dangerColor
                                                                   : pickButton.modelData.slow ? win.warnColor : win.mutedColor
                                                            elide: Text.ElideRight
                                                        }
                                                    }
                                                }
                                                Rectangle {
                                                    width: 36
                                                    height: 32
                                                    radius: 10
                                                    color: win.panelAlt
                                                    border.width: 1
                                                    border.color: win.borderColor
                                                    Label {
                                                        anchors.centerIn: parent
                                                        text: pickButton.modelData.code
                                                        font.pixelSize: 13
                                                        font.weight: Font.ExtraBold
                                                        color: win.softColor
                                                    }
                                                }
                                                RowLayout {
                                                    Layout.preferredWidth: 86
                                                    LayoutMirroring.enabled: false
                                                    spacing: 5
                                                    Row {
                                                        Layout.alignment: Qt.AlignVCenter
                                                        spacing: 2
                                                        Repeater {
                                                            model: 4
                                                            delegate: Rectangle {
                                                                required property int index
                                                                width: 4
                                                                height: 4 + index * 2
                                                                radius: 1
                                                                color: {
                                                                    if (pickButton.pingValue === undefined)
                                                                        return win.panelAlt
                                                                    var on = pickButton.pingValue < 60 ? 4 : pickButton.pingValue < 85 ? 3 : 2
                                                                    return index < on ? (pickButton.pingValue < 60 ? win.accentGreen : pickButton.pingValue < 85 ? win.softColor : win.warnColor) : win.panelAlt
                                                                }
                                                            }
                                                        }
                                                    }
                                                    Label {
                                                        text: pickButton.pingValue !== undefined ? String(pickButton.pingValue)
                                                              : (backend.countryPingRunning ? "…" : "—")
                                                        font.pixelSize: 14
                                                        font.weight: Font.Bold
                                                        color: pickButton.pingValue === undefined ? win.faintColor
                                                               : pickButton.pingValue < 60 ? win.accentGreen
                                                               : pickButton.pingValue < 85 ? win.softColor : win.warnColor
                                                    }
                                                    Label {
                                                        visible: pickButton.pingValue !== undefined
                                                        text: qsTr("ms")
                                                        font.pixelSize: 11
                                                        color: win.mutedColor
                                                    }
                                                }
                                                Rectangle {
                                                    visible: pickButton.modelData.selected
                                                    width: 24
                                                    height: 24
                                                    radius: 12
                                                    color: win.accentColor
                                                    ZbIcon { anchors.centerIn: parent; iconName: "check"; px: 14; color: "#FFFFFF" }
                                                }
                                                Label {
                                                    visible: pickButton.modelData.locked && win.showAllCountries
                                                    text: qsTr("Premium")
                                                    font.pixelSize: 9
                                                    font.weight: Font.Bold
                                                    color: win.warnColor
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Empty search state
                        ColumnLayout {
                            objectName: "locationEmptyState"
                            visible: filteredCountries.length === 0
                            Layout.fillWidth: true
                            Layout.topMargin: 18
                            spacing: 12
                            Rectangle {
                                Layout.alignment: Qt.AlignHCenter
                                width: 104
                                height: 104
                                radius: 52
                                color: win.panelColor
                                border.width: 1
                                border.color: win.borderColor
                                ZbIcon { anchors.centerIn: parent; iconName: "search"; px: 44; color: win.softColor }
                            }
                            Label {
                                Layout.alignment: Qt.AlignHCenter
                                text: qsTr("No country found")
                                font.pixelSize: 24
                                font.weight: Font.ExtraBold
                                color: win.textColor
                            }
                            RowLayout {
                                Layout.alignment: Qt.AlignHCenter
                                spacing: 6
                                ZbIcon { iconName: "globe"; px: 14; color: win.mutedColor }
                                Label {
                                    text: qsTr("No results for \"%1\". Check the spelling.").arg(locationSearch.text)
                                    font.pixelSize: 14
                                    color: win.mutedColor
                                }
                            }
                            ZbButton {
                                Layout.alignment: Qt.AlignHCenter
                                Layout.preferredWidth: 240
                                iconName: "close"
                                text: qsTr("Clear search")
                                onClicked: locationSearch.text = ""
                            }
                            SectionTitle {
                                Layout.fillWidth: true
                                Layout.topMargin: 8
                                label: qsTr("Suggestions")
                                iconName: "bolt"
                            }
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 8
                                Repeater {
                                    model: backend.quickCountries.slice(0, 3)
                                    delegate: Button {
                                        id: suggestionButton
                                        required property var modelData
                                        objectName: "suggestion_" + modelData.code
                                        Layout.fillWidth: true
                                        implicitHeight: 52
                                        padding: 0
                                        focusPolicy: Qt.NoFocus
                                        onClicked: locationSearch.text = modelData.name
                                        background: Rectangle {
                                            radius: 15
                                            color: suggestionButton.hovered ? win.panelAlt : win.panelColor
                                            border.width: 1
                                            border.color: win.borderColor
                                        }
                                        contentItem: RowLayout {
                                            anchors.leftMargin: 10
                                            anchors.rightMargin: 10
                                            spacing: 6
                                            Label {
                                                Layout.fillWidth: true
                                                text: suggestionButton.modelData.name
                                                font.pixelSize: 14
                                                font.weight: Font.Bold
                                                color: win.textColor
                                                elide: Text.ElideRight
                                            }
                                            Label {
                                                text: suggestionButton.modelData.code
                                                font.pixelSize: 12
                                                font.weight: Font.ExtraBold
                                                color: win.softColor
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Hidden premium hint
                        Rectangle {
                            visible: !win.showAllCountries
                            Layout.fillWidth: true
                            implicitHeight: 46
                            radius: 15
                            color: win.innerColor
                            border.width: 1
                            border.color: win.borderColor
                            ZbIcon {
                                anchors.left: parent.left
                                anchors.leftMargin: 14
                                anchors.verticalCenter: parent.verticalCenter
                                iconName: "crown"
                                px: 18
                                color: win.warnColor
                            }
                            Label {
                                anchors.left: parent.left
                                anchors.leftMargin: 40
                                anchors.right: parent.right
                                anchors.rightMargin: 140
                                anchors.verticalCenter: parent.verticalCenter
                                text: qsTr("Premium countries are hidden")
                                font.pixelSize: 13
                                font.weight: Font.Medium
                                color: win.mutedColor
                                elide: Text.ElideRight
                            }
                            Label {
                                anchors.right: parent.right
                                anchors.rightMargin: 14
                                anchors.verticalCenter: parent.verticalCenter
                                text: qsTr("Show in Settings")
                                font.pixelSize: 12
                                color: win.faintColor
                            }
                            MouseArea {
                                anchors.fill: parent
                                onClicked: {
                                    backend.stopCountryPingTest()
                                    win.page = "settings"
                                    win.settingsSubpage = ""
                                }
                            }
                        }

                        Label {
                            objectName: "locationNotice"
                            visible: text.length > 0
                            Layout.fillWidth: true
                            Layout.bottomMargin: 8
                            text: win.serverNotice
                            wrapMode: Text.Wrap
                            lineHeight: 1.4
                            font.pixelSize: 12
                            color: win.warnColor
                            horizontalAlignment: Text.AlignHCenter
                        }
                    }
                }
            }
        }

        // ===================================================================
        // CONNECTION ERROR PAGE
        // ===================================================================
        Item {
            id: errorPage
            objectName: "errorPage"
            anchors.fill: parent
            visible: win.page === "error"

            Flickable {
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.top: parent.top
                anchors.bottom: parent.bottom
                contentWidth: width
                contentHeight: errorColumn.implicitHeight + 30
                clip: true
                boundsBehavior: Flickable.StopAtBounds

                ColumnLayout {
                    id: errorColumn
                    x: 18
                    y: 40
                    width: parent.width - 36
                    spacing: 14

                    BackHeader {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 68
                        title: qsTr("Connection status")
                        subtitle: qsTr("Last connection attempt")
                        iconName: "shield"
                        onBackClicked: win.goTab("home")
                    }

                    Rectangle {
                        Layout.alignment: Qt.AlignHCenter
                        Layout.topMargin: 30
                        width: 104
                        height: 104
                        radius: 52
                        color: win.panelColor
                        border.width: 1.6
                        border.color: win.dangerColor
                        ZbIcon { anchors.centerIn: parent; iconName: "block"; px: 44; color: win.dangerColor }
                    }
                    Label {
                        Layout.alignment: Qt.AlignHCenter
                        text: qsTr("Connection failed")
                        font.pixelSize: 26
                        font.weight: Font.ExtraBold
                        color: win.textColor
                    }
                    RowLayout {
                        Layout.alignment: Qt.AlignHCenter
                        spacing: 6
                        ZbIcon { iconName: "refresh"; px: 14; color: win.mutedColor }
                        Label {
                            text: qsTr("%1 server did not respond within 10 seconds.").arg(backend.selectedCountryName)
                            font.pixelSize: 14
                            color: win.mutedColor
                        }
                    }
                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: 92
                        radius: 18
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        Column {
                            anchors.fill: parent
                            anchors.leftMargin: 14
                            anchors.rightMargin: 14
                            Repeater {
                                model: [
                                    { icon: "globe", label: qsTr("Server"), value: backend.selectedCountryName + " · " + backend.selectedCountry },
                                    { icon: "clock", label: qsTr("Attempt time"), value: "10 s" }
                                ]
                                delegate: Item {
                                    required property var modelData
                                    required property int index
                                    width: parent.width
                                    height: 46
                                    Rectangle {
                                        visible: index > 0
                                        anchors.left: parent.left
                                        anchors.right: parent.right
                                        anchors.leftMargin: 34
                                        height: 1
                                        color: win.borderColor
                                    }
                                    RowLayout {
                                        anchors.fill: parent
                                        spacing: 8
                                        ZbIcon { iconName: modelData.icon; px: 17; color: win.softColor }
                                        Label {
                                            Layout.fillWidth: true
                                            text: modelData.label
                                            font.pixelSize: 14
                                            color: win.mutedColor
                                        }
                                        Label {
                                            text: modelData.value
                                            font.pixelSize: 14
                                            font.weight: Font.Bold
                                            color: win.textColor
                                        }
                                    }
                                }
                            }
                        }
                    }
                    ZbButton {
                        objectName: "errorRetryButton"
                        Layout.fillWidth: true
                        Layout.topMargin: 8
                        iconName: "refresh"
                        text: qsTr("Try again")
                        onClicked: {
                            win.goTab("home")
                            win.retryConnection()
                        }
                    }
                    ZbButton {
                        objectName: "errorChangeServerButton"
                        Layout.fillWidth: true
                        iconName: "globe"
                        primary: false
                        text: qsTr("Change server")
                        onClicked: win.openServers("home")
                    }
                    RowLayout {
                        Layout.alignment: Qt.AlignHCenter
                        Layout.topMargin: 8
                        spacing: 6
                        ZbIcon { iconName: "shield-check"; px: 14; color: win.faintColor }
                        Label {
                            objectName: "errorTruthNote"
                            text: qsTr("Connected is only shown after your public IP is verified.")
                            font.pixelSize: 12
                            color: win.faintColor
                        }
                    }
                }
            }
        }

        // ===================================================================
        // SETTINGS
        // ===================================================================
        Item {
            id: settingsPage
            objectName: "settingsDialog"
            anchors.fill: parent
            visible: win.page === "settings" && win.settingsSubpage.length === 0
            property bool opened: win.page === "settings"
            property alias contentItem: settingsBody
            function open() { win.goTab("settings") }
            function close() { win.goTab("home") }

            Item {
                id: settingsBody
                anchors.fill: parent

                Flickable {
                    id: settingsFlick
                    anchors.left: parent.left
                    anchors.right: parent.right
                    anchors.top: parent.top
                    anchors.bottom: parent.bottom
                    contentWidth: width
                    contentHeight: settingsColumn.implicitHeight + 24
                    clip: true
                    boundsBehavior: Flickable.StopAtBounds
                    ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

                    ColumnLayout {
                        id: settingsColumn
                        x: 18
                        y: 36
                        width: settingsFlick.width - 36
                        spacing: 10

                        RowLayout {
                            Layout.fillWidth: true
                            spacing: 12
                            Rectangle {
                                width: 50
                                height: 50
                                radius: 14
                                color: win.panelColor
                                border.width: 1
                                border.color: win.borderColor
                                ZbIcon { anchors.centerIn: parent; iconName: "sliders"; px: 26; color: win.softColor }
                            }
                            ColumnLayout {
                                Layout.fillWidth: true
                                Layout.minimumWidth: 0
                                spacing: 1
                                Label {
                                    Layout.fillWidth: true
                                    text: qsTr("Settings")
                                    font.pixelSize: 26
                                    font.weight: Font.ExtraBold
                                    color: win.textColor
                                    elide: Text.ElideRight
                                }
                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 6
                                    ZbIcon { iconName: "sliders"; px: 13; color: win.mutedColor }
                                    Label {
                                        Layout.fillWidth: true
                                        text: qsTr("Manage connection, network and apps")
                                        font.pixelSize: 12
                                        color: win.mutedColor
                                        elide: Text.ElideRight
                                    }
                                }
                            }
                            IconButton {
                                objectName: "settingsDoneButton"
                                iconName: "close"
                                iconColor: win.mutedColor
                                fillColor: win.panelColor
                                iconSize: 16
                                tileSize: 42
                                Accessible.name: qsTr("Done")
                                onClicked: win.goTab("home")
                            }
                        }

                        Rectangle {
                            objectName: "updateBanner"
                            visible: backend.updateStatus === "available"
                                     || backend.updateStatus === "downloading"
                                     || backend.updateStatus === "ready"
                                     || backend.updateStatus === "error"
                            Layout.fillWidth: true
                            implicitHeight: updateBannerRow.implicitHeight + 20
                            radius: 16
                            color: win.panelColor
                            border.width: 1
                            border.color: backend.updateStatus === "ready" || backend.updateStatus === "error"
                                          ? win.borderStrong : win.borderColor

                            RowLayout {
                                id: updateBannerRow
                                anchors.fill: parent
                                anchors.margins: 12
                                spacing: 10
                                ZbIcon {
                                    iconName: "refresh"
                                    px: 16
                                    color: backend.updateStatus === "error" ? win.dangerColor : win.softColor
                                }
                                Label {
                                    objectName: "updateStatusLabel"
                                    Layout.fillWidth: true
                                    Layout.minimumWidth: 0
                                    text: backend.updateStatusText
                                    font.pixelSize: 12
                                    color: win.textColor
                                    wrapMode: Text.Wrap
                                    lineHeight: 1.4
                                    horizontalAlignment: Text.AlignLeft
                                }
                                SoftButton {
                                    objectName: "updateActionButton"
                                    visible: backend.updateReady
                                    text: qsTr("Restart and update")
                                    onClicked: backend.applyUpdate()
                                }
                                SoftButton {
                                    objectName: "updateRetryButton"
                                    visible: backend.updateStatus === "error"
                                    text: qsTr("Retry")
                                    onClicked: backend.checkForUpdates()
                                }
                            }
                        }

                        // Search field.
                        Rectangle {
                            Layout.fillWidth: true
                            Layout.topMargin: 2
                            height: 52
                            radius: 15
                            color: win.panelColor
                            border.width: 1
                            border.color: settingsSearch.activeFocus ? win.accentBlue : win.borderColor
                            ZbIcon {
                                anchors.left: parent.left
                                anchors.leftMargin: 14
                                anchors.verticalCenter: parent.verticalCenter
                                iconName: "search"
                                px: 19
                                color: settingsSearch.text.length > 0 ? win.softColor : win.mutedColor
                            }
                            TextField {
                                id: settingsSearch
                                objectName: "settingsSearch"
                                anchors.left: parent.left
                                anchors.right: clearSettingsSearch.left
                                anchors.top: parent.top
                                anchors.bottom: parent.bottom
                                anchors.leftMargin: 42
                                anchors.rightMargin: 4
                                placeholderText: qsTr("Search settings")
                                font.pixelSize: 15
                                color: win.textColor
                                placeholderTextColor: win.faintColor
                                background: Item {}
                                selectByMouse: true
                            }
                            IconButton {
                                id: clearSettingsSearch
                                visible: settingsSearch.text.length > 0
                                anchors.right: parent.right
                                anchors.rightMargin: 10
                                anchors.verticalCenter: parent.verticalCenter
                                tileSize: 26
                                tileRadius: 13
                                iconSize: 12
                                iconName: "close"
                                fillColor: win.panelAlt
                                iconColor: win.mutedColor
                                onClicked: settingsSearch.text = ""
                            }
                        }

                        Repeater {
                            model: win.filteredSettingsGroups()
                            delegate: ColumnLayout {
                                id: settingsGroupView
                                required property var modelData
                                Layout.fillWidth: true
                                Layout.topMargin: 4
                                spacing: 8

                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 7
                                    ZbIcon { iconName: settingsGroupView.modelData.icon; px: 15; color: win.softColor }
                                    Label {
                                        Layout.fillWidth: true
                                        text: settingsGroupView.modelData.title
                                        font.pixelSize: 14
                                        font.weight: Font.Bold
                                        color: win.mutedColor
                                    }
                                }

                                Rectangle {
                                    Layout.fillWidth: true
                                    implicitHeight: groupRows.height + 12
                                    radius: 20
                                    color: win.panelColor
                                    border.width: 1
                                    border.color: win.borderColor

                                    Column {
                                        id: groupRows
                                        x: 6
                                        y: 6
                                        width: parent.width - 12
                                        spacing: 0

                                        Repeater {
                                            model: settingsGroupView.modelData.rows
                                            delegate: Item {
                                                id: settingsRowHolder
                                                required property var modelData
                                                width: groupRows.width
                                                height: modelData.kind === "switch" ? 51 : 47

                                                SettingsRow {
                                                    objectName: "settings_" + settingsRowHolder.modelData.key
                                                    anchors.fill: parent
                                                    visible: settingsRowHolder.modelData.kind !== "switch"
                                                    iconName: settingsRowHolder.modelData.icon
                                                    label: settingsRowHolder.modelData.label
                                                    valueText: settingsRowHolder.modelData.value
                                                    danger: settingsRowHolder.modelData.kind === "danger"
                                                    showDivider: settingsRowHolder.modelData.divider
                                                    onClicked: win.activateSettingsRow(settingsRowHolder.modelData.key)
                                                }

                                                Rectangle {
                                                    visible: settingsRowHolder.modelData.kind === "switch"
                                                    anchors.fill: parent
                                                    radius: 14
                                                    color: rowSwitchArea.containsMouse ? win.panelAlt : "transparent"
                                                    Rectangle {
                                                        visible: settingsRowHolder.modelData.divider
                                                        anchors.left: parent.left
                                                        anchors.right: parent.right
                                                        anchors.leftMargin: 58
                                                        anchors.rightMargin: 12
                                                        anchors.top: parent.top
                                                        height: 1
                                                        color: win.borderColor
                                                    }
                                                    RowLayout {
                                                        anchors.fill: parent
                                                        anchors.leftMargin: 12
                                                        anchors.rightMargin: 12
                                                        spacing: 10
                                                        Rectangle {
                                                            width: 34
                                                            height: 34
                                                            radius: 10
                                                            color: win.panelAlt
                                                            ZbIcon { anchors.centerIn: parent; iconName: settingsRowHolder.modelData.icon; px: 18; color: win.softColor }
                                                        }
                                                        Label {
                                                            Layout.fillWidth: true
                                                            Layout.minimumWidth: 0
                                                            text: settingsRowHolder.modelData.label
                                                            font.pixelSize: 15
                                                            font.weight: Font.Medium
                                                            color: win.textColor
                                                            elide: Text.ElideRight
                                                        }
                                                        ZbSwitch {
                                                            objectName: "showPremiumCountriesSwitch"
                                                            checked: backend.showPremiumCountries
                                                            onToggled: {
                                                                if (checked !== backend.showPremiumCountries)
                                                                    backend.setShowPremiumCountries(checked)
                                                            }
                                                        }
                                                    }
                                                    MouseArea {
                                                        id: rowSwitchArea
                                                        anchors.fill: parent
                                                        hoverEnabled: true
                                                        acceptedButtons: Qt.NoButton
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // No search results.
                        ColumnLayout {
                            objectName: "settingsNoResults"
                            visible: win.filteredSettingsGroups().length === 0
                            Layout.fillWidth: true
                            Layout.topMargin: 22
                            spacing: 12
                            Rectangle {
                                Layout.alignment: Qt.AlignHCenter
                                width: 96
                                height: 96
                                radius: 48
                                color: win.panelColor
                                border.width: 1
                                border.color: win.borderColor
                                ZbIcon { anchors.centerIn: parent; iconName: "search"; px: 40; color: win.softColor }
                            }
                            Label {
                                Layout.alignment: Qt.AlignHCenter
                                text: qsTr("No settings found")
                                font.pixelSize: 22
                                font.weight: Font.ExtraBold
                                color: win.textColor
                            }
                            Label {
                                Layout.alignment: Qt.AlignHCenter
                                Layout.fillWidth: true
                                horizontalAlignment: Text.AlignHCenter
                                text: qsTr("No results for \"%1\". Try another word.").arg(settingsSearch.text)
                                font.pixelSize: 14
                                color: win.mutedColor
                                wrapMode: Text.Wrap
                                lineHeight: 1.4
                            }
                            ZbButton {
                                Layout.alignment: Qt.AlignHCenter
                                Layout.preferredWidth: 220
                                implicitHeight: 48
                                iconName: "close"
                                text: qsTr("Clear search")
                                onClicked: settingsSearch.text = ""
                            }
                        }
                    }
                }
            }
        }

        // ===================================================================
        // SETTINGS SUBPAGES
        // ===================================================================

        // Shared subpage scaffold is built per page to keep bindings direct.
        // ---- General ----
        Item {
            id: generalPage
            objectName: "generalPage"
            anchors.fill: parent
            visible: win.page === "settings" && win.settingsSubpage === "general"

            Flickable {
                id: generalFlick
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.top: parent.top
                anchors.bottom: parent.bottom
                contentWidth: width
                contentHeight: generalColumn.implicitHeight + 28
                clip: true
                boundsBehavior: Flickable.StopAtBounds
                ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

                ColumnLayout {
                    id: generalColumn
                    x: 18
                    y: 36
                    width: generalFlick.width - 36
                    spacing: 12

                    BackHeader {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 68
                        title: qsTr("General")
                        subtitle: qsTr("Language, startup and logging")
                        iconName: "sliders"
                        backObjectName: "generalBackButton"
                        onBackClicked: win.closeSettingsSubpage()
                    }

                    SectionTitle { Layout.fillWidth: true; label: qsTr("Language"); iconName: "globe" }
                    GridLayout {
                        Layout.fillWidth: true
                        columns: 2
                        columnSpacing: 8
                        rowSpacing: 8
                        Repeater {
                            model: [
                                { key: "system", label: qsTr("Follow system") },
                                { key: "en", label: "English" },
                                { key: "fa", label: "فارسی" },
                                { key: "da", label: "Dansk" }
                            ]
                            delegate: ChoiceButton {
                                required property var modelData
                                readonly property bool active: modelData.key === "system"
                                                             ? translator.preference.length === 0
                                                             : translator.preference === modelData.key
                                objectName: "language_" + modelData.key
                                Layout.fillWidth: true
                                Layout.minimumWidth: 0
                                text: modelData.label
                                highlighted: active
                                onClicked: translator.setLanguage(modelData.key)
                            }
                        }
                    }
                    Label {
                        Layout.fillWidth: true
                        text: qsTr("Choose the app language. Right-to-left languages mirror the layout.")
                        wrapMode: Text.Wrap
                        lineHeight: 1.4
                        horizontalAlignment: Text.AlignLeft
                        font.pixelSize: 12
                        color: win.mutedColor
                    }

                    SectionTitle { Layout.fillWidth: true; label: qsTr("Startup and recovery"); iconName: "clock" }
                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: generalSwitchRows.height + 16
                        radius: 20
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        Column {
                            id: generalSwitchRows
                            x: 12
                            y: 10
                            width: parent.width - 24
                            spacing: 2
                            SwitchRow {
                                objectName: "autoConnectRow"
                                iconName: "bolt"
                                label: qsTr("Auto-connect on launch")
                                switchObjectName: "autoConnectSwitch"
                                checked: backend.autoConnect
                                onToggleRequested: function(value) { backend.setAutoConnect(value) }
                            }
                            SwitchRow {
                                objectName: "autoStartRow"
                                iconName: "power"
                                label: qsTr("Start Tomato VPN at login")
                                switchObjectName: "autoStartSwitch"
                                checked: backend.autoStart
                                onToggleRequested: function(value) { backend.setAutoStart(value) }
                            }
                            SwitchRow {
                                objectName: "autoReconnectRow"
                                iconName: "refresh"
                                label: qsTr("Reconnect automatically if the tunnel drops")
                                switchObjectName: "autoReconnectSwitch"
                                checked: backend.autoReconnect
                                onToggleRequested: function(value) { backend.setAutoReconnect(value) }
                            }
                        }
                    }

                    SectionTitle { Layout.fillWidth: true; label: qsTr("Log level"); iconName: "logs" }
                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 6
                        Repeater {
                            model: [
                                { key: "error", label: qsTr("Error") },
                                { key: "warn", label: qsTr("Warn") },
                                { key: "info", label: qsTr("Info") },
                                { key: "debug", label: qsTr("Debug") }
                            ]
                            delegate: ChoiceButton {
                                required property var modelData
                                objectName: "logLevel_" + modelData.key
                                Layout.fillWidth: true
                                Layout.minimumWidth: 0
                                implicitHeight: 38
                                text: modelData.label
                                highlighted: backend.logLevel === modelData.key
                                onClicked: backend.setLogLevel(modelData.key)
                            }
                        }
                    }
                    Label {
                        Layout.fillWidth: true
                        text: qsTr("Engine logs are kept locally and can be viewed from Settings > Logs.")
                        wrapMode: Text.Wrap
                        lineHeight: 1.4
                        horizontalAlignment: Text.AlignLeft
                        font.pixelSize: 12
                        color: win.mutedColor
                    }
                }
            }
        }

        // ---- Connection ----
        Item {
            id: connectionPage
            objectName: "connectionPage"
            anchors.fill: parent
            visible: win.page === "settings" && win.settingsSubpage === "connection"

            Flickable {
                id: connectionFlick
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.top: parent.top
                anchors.bottom: parent.bottom
                contentWidth: width
                contentHeight: connectionColumn.implicitHeight + 28
                clip: true
                boundsBehavior: Flickable.StopAtBounds
                ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

                ColumnLayout {
                    id: connectionColumn
                    x: 18
                    y: 36
                    width: connectionFlick.width - 36
                    spacing: 12

                    BackHeader {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 68
                        title: qsTr("Connection")
                        subtitle: qsTr("Choose how apps reach Tomato VPN")
                        iconName: "shield-check"
                        backObjectName: "connectionBackButton"
                        onBackClicked: win.closeSettingsSubpage()
                    }

                    SectionTitle { Layout.fillWidth: true; label: qsTr("Connection method"); iconName: "server" }
                    ColumnLayout {
                        Layout.fillWidth: true
                        spacing: 8
                        Repeater {
                            model: [
                                { key: "proxy", objectName: "proxyModeButton", label: qsTr("Proxy server"), icon: "server" },
                                { key: "system-proxy", objectName: "systemProxyModeButton", label: qsTr("System proxy"), icon: "monitor" },
                                { key: "tun", objectName: "tunModeButton", label: qsTr("System tunnel"), icon: "tunnel" }
                            ]
                            delegate: ChoiceButton {
                                required property var modelData
                                objectName: modelData.objectName
                                Layout.fillWidth: true
                                implicitHeight: 48
                                text: modelData.label
                                iconName: modelData.icon
                                highlighted: backend.connectionMethod === modelData.key
                                onClicked: backend.setConnectionMethod(modelData.key)
                            }
                        }
                    }
                    Label {
                        Layout.fillWidth: true
                        text: qsTr("Proxy server opens local HTTP and SOCKS5 proxies for apps you configure. System proxy also points this computer's proxy settings at them. System tunnel routes all traffic through a TUN device and asks for administrator rights.")
                        wrapMode: Text.Wrap
                        lineHeight: 1.4
                        horizontalAlignment: Text.AlignLeft
                        font.pixelSize: 12
                        color: win.mutedColor
                    }

                    Rectangle {
                        visible: backend.connectionMethod !== "tun"
                        Layout.fillWidth: true
                        implicitHeight: portRow.implicitHeight + 28
                        radius: 18
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        ColumnLayout {
                            id: portRow
                            anchors.fill: parent
                            anchors.margins: 14
                            spacing: 10
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 10
                                Label { text: qsTr("HTTP port"); font.pixelSize: 12; color: win.mutedColor }
                                Field {
                                    id: portField
                                    objectName: "portField"
                                    Layout.fillWidth: true
                                    implicitHeight: 42
                                    text: backend.configuredProxyPort
                                    validator: IntValidator { bottom: 1024; top: 65535 }
                                    inputMethodHints: Qt.ImhDigitsOnly
                                    onEditingFinished: backend.setConfiguredProxyPort(parseInt(text))
                                }
                            }
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 10
                                Label { text: qsTr("SOCKS5 port"); font.pixelSize: 12; color: win.mutedColor }
                                Field {
                                    id: socksPortField
                                    objectName: "socksPortField"
                                    Layout.fillWidth: true
                                    implicitHeight: 42
                                    text: backend.configuredSocksPort
                                    validator: IntValidator { bottom: 1024; top: 65535 }
                                    inputMethodHints: Qt.ImhDigitsOnly
                                    onEditingFinished: backend.setConfiguredSocksPort(parseInt(text))
                                }
                            }
                            Label {
                                visible: backend.connected && backend.localProxyAddress.length > 0 && backend.localSocksAddress.length > 0
                                Layout.fillWidth: true
                                text: qsTr("Listening on HTTP %1 and SOCKS5 %2").arg(backend.localProxyAddress).arg(backend.localSocksAddress)
                                font.pixelSize: 12
                                color: win.mutedColor
                                wrapMode: Text.Wrap
                                lineHeight: 1.4
                                horizontalAlignment: Text.AlignLeft
                            }
                        }
                    }
                    Label {
                        visible: backend.connectionMethod === "system-proxy"
                        Layout.fillWidth: true
                        text: qsTr("Works with GNOME-compatible desktops, Linux desktop sessions, macOS network services and Windows. Restart open apps after toggling it. On desktops without a system proxy setting, use System tunnel or point apps at the local address.")
                        wrapMode: Text.Wrap
                        lineHeight: 1.4
                        horizontalAlignment: Text.AlignLeft
                        font.pixelSize: 12
                        color: win.mutedColor
                    }

                    SectionTitle { Layout.fillWidth: true; label: qsTr("Tunnel options"); iconName: "tunnel" }
                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: tunnelOptions.height + 20
                        radius: 20
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        ColumnLayout {
                            id: tunnelOptions
                            x: 14
                            y: 12
                            width: parent.width - 28
                            spacing: 10

                            Label { text: qsTr("TUN stack"); font.pixelSize: 12; color: win.mutedColor }
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 6
                                Repeater {
                                    model: Qt.platform.os === "linux"
                                           ? [{ key: "gvisor", label: qsTr("GVisor") }]
                                           : [
                                               { key: "mixed", label: qsTr("Mixed") },
                                               { key: "system", label: qsTr("System") },
                                               { key: "gvisor", label: qsTr("GVisor") }
                                             ]
                                    delegate: ChoiceButton {
                                        required property var modelData
                                        objectName: "stack_" + modelData.key
                                        Layout.fillWidth: true
                                        implicitHeight: 38
                                        text: modelData.label
                                        highlighted: backend.tunStack === modelData.key
                                        onClicked: backend.setTunStack(modelData.key)
                                    }
                                }
                            }
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 10
                                ColumnLayout {
                                    Layout.fillWidth: true
                                    spacing: 3
                                    Label { text: qsTr("Interface MTU"); font.pixelSize: 12; color: win.mutedColor }
                                    Field {
                                        id: tunMtuField
                                        objectName: "tunMtuField"
                                        Layout.fillWidth: true
                                        implicitHeight: 42
                                        text: backend.tunMtu
                                        validator: IntValidator { bottom: 1280; top: 1500 }
                                        inputMethodHints: Qt.ImhDigitsOnly
                                        onEditingFinished: backend.setTunMtu(parseInt(text))
                                    }
                                }
                                ColumnLayout {
                                    Layout.fillWidth: true
                                    spacing: 3
                                    Label { text: qsTr("Connect timeout (s)"); font.pixelSize: 12; color: win.mutedColor }
                                    Field {
                                        id: connectTimeoutField
                                        objectName: "connectTimeoutField"
                                        Layout.fillWidth: true
                                        implicitHeight: 42
                                        text: backend.connectTimeoutSec
                                        validator: IntValidator { bottom: 5; top: 60 }
                                        inputMethodHints: Qt.ImhDigitsOnly
                                        onEditingFinished: backend.setConnectTimeoutSec(parseInt(text))
                                    }
                                }
                            }
                            SwitchRow {
                                width: parent.width
                                iconName: "shield"
                                label: qsTr("Strict route in System tunnel")
                                switchObjectName: "strictRouteSwitch"
                                checked: backend.tunStrictRoute
                                onToggleRequested: function(value) { backend.setTunStrictRoute(value) }
                            }
                            SwitchRow {
                                width: parent.width
                                iconName: "block"
                                label: qsTr("Block QUIC (UDP 443)")
                                switchObjectName: "blockQuicSwitch"
                                checked: backend.blockQuic
                                onToggleRequested: function(value) { backend.setBlockQuic(value) }
                            }
                            SwitchRow {
                                width: parent.width
                                iconName: "block"
                                label: qsTr("Block IPv6")
                                switchObjectName: "blockIpv6Switch"
                                checked: backend.blockIpv6
                                onToggleRequested: function(value) { backend.setBlockIpv6(value) }
                            }
                            Label {
                                Layout.fillWidth: true
                                text: qsTr("Tunnel options are written to the generated sing-box config and apply while System tunnel is connected.")
                                wrapMode: Text.Wrap
                                lineHeight: 1.4
                                horizontalAlignment: Text.AlignLeft
                                font.pixelSize: 12
                                color: win.mutedColor
                            }
                        }
                    }

                    SectionTitle { Layout.fillWidth: true; label: qsTr("sing-box engine"); iconName: "bolt" }
                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: singBoxColumn.implicitHeight + 28
                        radius: 20
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        ColumnLayout {
                            id: singBoxColumn
                            anchors.fill: parent
                            anchors.margins: 14
                            spacing: 10
                            Field {
                                id: singBoxField
                                objectName: "singBoxField"
                                Layout.fillWidth: true
                                placeholderText: "/usr/bin/sing-box"
                                text: backend.singBoxPath
                                onEditingFinished: backend.setSingBoxPath(text)
                            }
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 8
                                SoftButton {
                                    objectName: "applySingBoxButton"
                                    Layout.fillWidth: true
                                    implicitHeight: 38
                                    text: qsTr("Apply")
                                    onClicked: backend.setSingBoxPath(singBoxField.text)
                                }
                                SoftButton {
                                    objectName: "autoSingBoxButton"
                                    Layout.fillWidth: true
                                    implicitHeight: 38
                                    text: qsTr("Auto")
                                    onClicked: {
                                        backend.setSingBoxPath("")
                                        singBoxField.text = backend.singBoxPath
                                    }
                                }
                            }
                            Label {
                                objectName: "singBoxStatus"
                                Layout.fillWidth: true
                                text: backend.singBoxStatus
                                color: backend.singBoxAvailable ? win.mutedColor : win.dangerColor
                                wrapMode: Text.Wrap
                                lineHeight: 1.4
                                horizontalAlignment: Text.AlignLeft
                                font.pixelSize: 12
                            }
                            Label {
                                Layout.fillWidth: true
                                text: qsTr("Tomato VPN Desktop runs sing-box as a local engine and talks to Tomato VPN's device API directly. No browser, Chrome profile or linked account is required.")
                                wrapMode: Text.Wrap
                                lineHeight: 1.4
                                horizontalAlignment: Text.AlignLeft
                                font.pixelSize: 12
                                color: win.mutedColor
                            }
                        }
                    }
                }
            }
        }

        // ---- Routing ----
        Item {
            id: routingPage
            objectName: "routingPage"
            anchors.fill: parent
            visible: win.page === "settings" && win.settingsSubpage === "routing"

            Flickable {
                id: routingFlick
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.top: parent.top
                anchors.bottom: parent.bottom
                contentWidth: width
                contentHeight: routingColumn.implicitHeight + 28
                clip: true
                boundsBehavior: Flickable.StopAtBounds
                ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

                ColumnLayout {
                    id: routingColumn
                    x: 18
                    y: 36
                    width: routingFlick.width - 36
                    spacing: 12

                    BackHeader {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 68
                        title: qsTr("Routing")
                        subtitle: qsTr("Choose which apps use the VPN")
                        iconName: "split"
                        backObjectName: "routingBackButton"
                        onBackClicked: win.closeSettingsSubpage()
                    }

                    SectionTitle { Layout.fillWidth: true; label: qsTr("Routing mode"); iconName: "split" }
                    ColumnLayout {
                        Layout.fillWidth: true
                        spacing: 8
                        Repeater {
                            model: [
                                { key: "off", icon: "globe", label: qsTr("All apps"), sub: qsTr("All app traffic goes through the VPN.") },
                                { key: "only", icon: "split", label: qsTr("Selected apps"), sub: qsTr("Only selected apps use the VPN.") },
                                { key: "exclude", icon: "tunnel", label: qsTr("Proxy"), sub: qsTr("Selected apps bypass the VPN tunnel.") }
                            ]
                            delegate: Button {
                                id: routingModeCard
                                required property var modelData
                                readonly property bool active: backend.perAppMode === modelData.key
                                objectName: "routingMode_" + modelData.key
                                Layout.fillWidth: true
                                implicitHeight: 62
                                padding: 0
                                focusPolicy: Qt.NoFocus
                                onClicked: {
                                    if (modelData.key === "off") {
                                        backend.setPerAppMode("off")
                                    } else if (backend.perAppPackages.length > 0) {
                                        backend.setPerAppMode(modelData.key)
                                    } else {
                                        win.openAppPicker(modelData.key, "settings", "routing")
                                    }
                                }
                                background: Rectangle {
                                    radius: 16
                                    color: routingModeCard.active ? win.activeColor : win.panelColor
                                    border.width: 1
                                    border.color: routingModeCard.active ? win.borderStrong : win.borderColor
                                }
                                contentItem: RowLayout {
                                    anchors.leftMargin: 12
                                    anchors.rightMargin: 14
                                    spacing: 10
                                    Rectangle {
                                        width: 38
                                        height: 38
                                        radius: 11
                                        color: win.panelAlt
                                        ZbIcon { anchors.centerIn: parent; iconName: routingModeCard.modelData.icon; px: 20; color: win.softColor }
                                    }
                                    ColumnLayout {
                                        Layout.fillWidth: true
                                        Layout.minimumWidth: 0
                                        spacing: 0
                                        Label { text: routingModeCard.modelData.label; font.pixelSize: 16; font.weight: Font.Bold; color: win.textColor }
                                        Label { Layout.fillWidth: true; text: routingModeCard.modelData.sub; font.pixelSize: 12; color: win.mutedColor; elide: Text.ElideRight }
                                    }
                                    Rectangle {
                                        width: 24
                                        height: 24
                                        radius: 12
                                        color: "transparent"
                                        border.width: 2
                                        border.color: routingModeCard.active ? win.accentColor : win.faintColor
                                        Rectangle {
                                            visible: routingModeCard.active
                                            anchors.centerIn: parent
                                            width: 11
                                            height: 11
                                            radius: 6
                                            color: win.accentColor
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: 58
                        radius: 16
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        RowLayout {
                            anchors.fill: parent
                            anchors.leftMargin: 14
                            anchors.rightMargin: 10
                            spacing: 10
                            ColumnLayout {
                                Layout.fillWidth: true
                                spacing: 0
                                Label {
                                    text: backend.perAppMode === "off" ? qsTr("All apps") : qsTr("Selected apps")
                                    font.pixelSize: 15
                                    font.weight: Font.Bold
                                    color: win.textColor
                                }
                                Label {
                                    objectName: "selectedAppsCount"
                                    text: qsTr("%1 apps selected").arg(backend.perAppPackages.length)
                                    font.pixelSize: 12
                                    color: win.mutedColor
                                }
                            }
                            SoftButton {
                                objectName: "chooseAppsButton"
                                implicitHeight: 38
                                iconName: "split"
                                text: qsTr("Choose apps")
                                onClicked: win.openAppPicker(backend.perAppMode === "exclude" ? "exclude" : "only", "settings", "routing")
                            }
                        }
                    }

                    SectionTitle { Layout.fillWidth: true; label: qsTr("Split tunneling bypass list"); iconName: "shield" }
                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: bypassColumn.implicitHeight + 28
                        radius: 20
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        ColumnLayout {
                            id: bypassColumn
                            anchors.fill: parent
                            anchors.margins: 14
                            spacing: 10
                            TextArea {
                                id: bypassField
                                objectName: "bypassField"
                                Layout.fillWidth: true
                                Layout.preferredHeight: 88
                                text: backend.bypassList
                                wrapMode: TextArea.Wrap
                                font.pixelSize: 13
                                color: win.textColor
                                padding: 0
                                leftPadding: 14
                                rightPadding: 14
                                topPadding: 13
                                bottomPadding: 13
                                background: Rectangle {
                                    color: win.innerColor
                                    border.color: win.borderColor
                                    border.width: 1
                                    radius: 12
                                }
                                Label {
                                    x: bypassField.leftPadding
                                    y: bypassField.topPadding
                                    width: bypassField.availableWidth
                                    visible: bypassField.text.length === 0
                                    text: qsTr("example.com, *.local, 192.168.0.0/16")
                                    font.pixelSize: 13
                                    color: win.faintColor
                                    elide: Text.ElideRight
                                    horizontalAlignment: Text.AlignLeft
                                }
                            }
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 8
                                SoftButton {
                                    objectName: "applyBypassButton"
                                    Layout.fillWidth: true
                                    implicitHeight: 38
                                    text: qsTr("Apply")
                                    onClicked: backend.setBypassList(bypassField.text)
                                }
                                SoftButton {
                                    objectName: "clearBypassButton"
                                    Layout.fillWidth: true
                                    implicitHeight: 38
                                    text: qsTr("Clear")
                                    onClicked: {
                                        bypassField.text = ""
                                        backend.setBypassList("")
                                    }
                                }
                            }
                            Label {
                                objectName: "bypassStatus"
                                Layout.fillWidth: true
                                text: backend.bypassStatus
                                font.pixelSize: 12
                                color: win.mutedColor
                                wrapMode: Text.Wrap
                                lineHeight: 1.4
                                horizontalAlignment: Text.AlignLeft
                            }
                            Label {
                                Layout.fillWidth: true
                                text: qsTr("Matching domains and IP ranges connect directly, outside the VPN.")
                                wrapMode: Text.Wrap
                                lineHeight: 1.4
                                horizontalAlignment: Text.AlignLeft
                                font.pixelSize: 12
                                color: win.mutedColor
                            }
                        }
                    }
                }
            }
        }

        // ---- DNS ----
        Item {
            id: dnsPage
            objectName: "dnsPage"
            anchors.fill: parent
            visible: win.page === "settings" && win.settingsSubpage === "dns"

            Flickable {
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.top: parent.top
                anchors.bottom: parent.bottom
                contentWidth: width
                contentHeight: dnsColumn.implicitHeight + 28
                clip: true
                boundsBehavior: Flickable.StopAtBounds
                ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

                ColumnLayout {
                    id: dnsColumn
                    x: 18
                    y: 36
                    width: parent.width - 36
                    spacing: 12

                    BackHeader {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 68
                        title: qsTr("DNS")
                        subtitle: qsTr("Choose the resolver used inside the VPN")
                        iconName: "network"
                        backObjectName: "dnsBackButton"
                        onBackClicked: win.closeSettingsSubpage()
                    }

                    SectionTitle { Layout.fillWidth: true; label: qsTr("VPN DNS"); iconName: "network" }
                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: dnsOptions.height + 20
                        radius: 20
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        ColumnLayout {
                            id: dnsOptions
                            x: 14
                            y: 12
                            width: parent.width - 28
                            spacing: 8
                            Repeater {
                                model: [
                                    { key: "cloudflare", label: "Cloudflare", primary: "1.1.1.1", secondary: "1.0.0.1" },
                                    { key: "google", label: "Google", primary: "8.8.8.8", secondary: "8.8.4.4" },
                                    { key: "quad9", label: "Quad9", primary: "9.9.9.9", secondary: "149.112.112.112" },
                                    { key: "adguard", label: "AdGuard", primary: "94.140.14.14", secondary: "94.140.15.15" }
                                ]
                                delegate: Button {
                                    id: dnsChoice
                                    required property var modelData
                                    readonly property bool active: backend.dnsProvider === modelData.key
                                    objectName: "dns_" + modelData.key
                                    Layout.fillWidth: true
                                    implicitHeight: 60
                                    padding: 0
                                    focusPolicy: Qt.NoFocus
                                    onClicked: backend.setDnsProvider(modelData.key)
                                    background: Rectangle {
                                        radius: 14
                                        color: dnsChoice.active ? win.activeColor : win.innerColor
                                        border.width: 1
                                        border.color: dnsChoice.active ? win.accentColor : win.borderColor
                                    }
                                    contentItem: RowLayout {
                                        anchors.fill: parent
                                        anchors.leftMargin: 14
                                        anchors.rightMargin: 14
                                        spacing: 10
                                        ZbIcon { iconName: "network"; px: 18; color: win.softColor; Layout.alignment: Qt.AlignVCenter }
                                        ColumnLayout {
                                            Layout.fillWidth: true
                                            Layout.minimumWidth: 0
                                            spacing: 1
                                            Label { Layout.fillWidth: true; text: dnsChoice.modelData.label; font.pixelSize: 15; font.weight: Font.Bold; color: win.textColor; elide: Text.ElideRight; horizontalAlignment: Text.AlignLeft }
                                            Label { Layout.fillWidth: true; text: dnsChoice.modelData.primary + " · " + dnsChoice.modelData.secondary; font.pixelSize: 12; color: win.mutedColor; elide: Text.ElideRight; horizontalAlignment: Text.AlignLeft }
                                        }
                                        ZbIcon { visible: dnsChoice.active; iconName: "check"; px: 16; color: win.accentGreen; Layout.alignment: Qt.AlignVCenter }
                                    }
                                }
                            }
                        }
                    }
                    Label {
                        Layout.fillWidth: true
                        text: qsTr("Used in System tunnel mode to resolve names through the VPN.")
                        wrapMode: Text.Wrap
                        lineHeight: 1.4
                        horizontalAlignment: Text.AlignLeft
                        font.pixelSize: 12
                        color: win.mutedColor
                    }
                    Label {
                        Layout.fillWidth: true
                        text: qsTr("Invalid DNS configuration can stop the VPN from resolving names.")
                        wrapMode: Text.Wrap
                        lineHeight: 1.4
                        horizontalAlignment: Text.AlignLeft
                        font.pixelSize: 12
                        color: win.faintColor
                    }
                }
            }
        }

        // ---- WARP ----
        Item {
            id: warpPage
            objectName: "warpPage"
            anchors.fill: parent
            visible: win.page === "settings" && win.settingsSubpage === "warp"

            Flickable {
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.top: parent.top
                anchors.bottom: parent.bottom
                contentWidth: width
                contentHeight: warpColumn.implicitHeight + 28
                clip: true
                boundsBehavior: Flickable.StopAtBounds
                ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

                ColumnLayout {
                    id: warpColumn
                    x: 18
                    y: 36
                    width: parent.width - 36
                    spacing: 12

                    BackHeader {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 68
                        title: qsTr("WARP middle layer")
                        subtitle: qsTr("Route traffic through Cloudflare WARP")
                        iconName: "shield"
                        backObjectName: "warpBackButton"
                        onBackClicked: win.closeSettingsSubpage()
                    }

                    SectionTitle { Layout.fillWidth: true; label: qsTr("WARP options"); iconName: "shield" }
                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: warpRows.height + 16
                        radius: 20
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        Column {
                            id: warpRows
                            x: 12
                            y: 10
                            width: parent.width - 24
                            spacing: 2
                            SwitchRow {
                                width: parent.width
                                iconName: "shield"
                                label: qsTr("WARP middle layer")
                                switchObjectName: "warpEnabledSwitch"
                                checked: backend.warpEnabled
                                onToggleRequested: function(value) { backend.setWarpEnabled(value) }
                            }
                            SwitchRow {
                                width: parent.width
                                iconName: "refresh"
                                label: qsTr("Choose the fastest WARP endpoint automatically")
                                switchObjectName: "warpAutoSwitch"
                                checked: backend.warpAuto
                                enabled: backend.warpEnabled
                                onToggleRequested: function(value) { backend.setWarpAuto(value) }
                            }
                            SwitchRow {
                                width: parent.width
                                iconName: "badge-check"
                                label: qsTr("Use WARP CAPTCHA verification")
                                switchObjectName: "warpCaptchaSwitch"
                                checked: backend.warpCaptcha
                                enabled: backend.warpEnabled
                                onToggleRequested: function(value) { backend.setWarpCaptcha(value) }
                            }
                        }
                    }
                    Label {
                        Layout.fillWidth: true
                        text: qsTr("WARP adds a Cloudflare middle layer when the chosen Tomato VPN server is unreachable. It is off by default and applies to new connections.")
                        wrapMode: Text.Wrap
                        lineHeight: 1.4
                        horizontalAlignment: Text.AlignLeft
                        font.pixelSize: 12
                        color: win.mutedColor
                    }
                }
            }
        }

        // ---- Upstream proxy ----
        Item {
            id: upstreamPage
            objectName: "upstreamPage"
            anchors.fill: parent
            visible: win.page === "settings" && win.settingsSubpage === "upstream"

            Flickable {
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.top: parent.top
                anchors.bottom: parent.bottom
                contentWidth: width
                contentHeight: upstreamColumn.implicitHeight + 28
                clip: true
                boundsBehavior: Flickable.StopAtBounds
                ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

                ColumnLayout {
                    id: upstreamColumn
                    x: 18
                    y: 36
                    width: parent.width - 36
                    spacing: 12

                    BackHeader {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 68
                        title: qsTr("Upstream proxy")
                        subtitle: qsTr("Chain Tomato VPN through another VPN or proxy")
                        iconName: "link"
                        backObjectName: "upstreamBackButton"
                        onBackClicked: win.closeSettingsSubpage()
                    }

                    SectionTitle { Layout.fillWidth: true; label: qsTr("Upstream VPN"); iconName: "link" }
                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: upstreamBox.implicitHeight + 28
                        radius: 20
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        ColumnLayout {
                            id: upstreamBox
                            anchors.fill: parent
                            anchors.margins: 14
                            spacing: 10
                            Field {
                                id: upstreamField
                                objectName: "upstreamField"
                                Layout.fillWidth: true
                                placeholderText: "socks5://127.0.0.1:1080"
                                text: backend.upstreamProxy
                                onEditingFinished: backend.setUpstreamProxy(text)
                            }
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 8
                                SoftButton {
                                    objectName: "applyUpstreamButton"
                                    Layout.fillWidth: true
                                    implicitHeight: 38
                                    text: qsTr("Apply")
                                    onClicked: backend.setUpstreamProxy(upstreamField.text)
                                }
                                SoftButton {
                                    objectName: "torUpstreamButton"
                                    implicitHeight: 38
                                    text: qsTr("Tor (9050)")
                                    onClicked: {
                                        upstreamField.text = "socks5://127.0.0.1:9050"
                                        backend.setUpstreamProxy(upstreamField.text)
                                    }
                                }
                                SoftButton {
                                    objectName: "clearUpstreamButton"
                                    implicitHeight: 38
                                    text: qsTr("Clear")
                                    onClicked: {
                                        upstreamField.text = ""
                                        backend.setUpstreamProxy("")
                                    }
                                }
                            }
                            Label {
                                objectName: "upstreamStatus"
                                Layout.fillWidth: true
                                text: backend.upstreamProxyStatus
                                color: backend.upstreamProxyValid ? win.mutedColor : win.dangerColor
                                wrapMode: Text.Wrap
                                lineHeight: 1.4
                                horizontalAlignment: Text.AlignLeft
                                font.pixelSize: 12
                            }
                            Label {
                                Layout.fillWidth: true
                                text: qsTr("Chain Tomato VPN through your own VPN or proxy client. Supports socks5://, http:// and https:// with optional user:password@.")
                                wrapMode: Text.Wrap
                                lineHeight: 1.4
                                horizontalAlignment: Text.AlignLeft
                                font.pixelSize: 12
                                color: win.mutedColor
                            }
                        }
                    }
                }
            }
        }

        // ---- Data usage ----
        Item {
            id: dataPage
            objectName: "dataPage"
            anchors.fill: parent
            visible: win.page === "settings" && win.settingsSubpage === "data"

            Flickable {
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.top: parent.top
                anchors.bottom: parent.bottom
                contentWidth: width
                contentHeight: dataColumn.implicitHeight + 28
                clip: true
                boundsBehavior: Flickable.StopAtBounds
                ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

                ColumnLayout {
                    id: dataColumn
                    x: 18
                    y: 36
                    width: parent.width - 36
                    spacing: 12

                    BackHeader {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 68
                        title: qsTr("Data usage")
                        subtitle: qsTr("Your unlimited session traffic")
                        iconName: "activity"
                        backObjectName: "dataBackButton"
                        onBackClicked: win.closeSettingsSubpage()
                    }

                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: 174
                        radius: 24
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        ColumnLayout {
                            anchors.fill: parent
                            anchors.margins: 18
                            spacing: 6
                            RowLayout {
                                Layout.fillWidth: true
                                ColumnLayout {
                                    Layout.fillWidth: true
                                    spacing: 1
                                    Label { text: qsTr("Volume"); font.pixelSize: 12; color: win.mutedColor }
                                    Label { text: qsTr("Unlimited"); font.pixelSize: 20; font.weight: Font.Bold; color: win.textColor }
                                }
                                Rectangle {
                                    width: 58
                                    height: 58
                                    radius: 29
                                    color: "transparent"
                                    border.width: 4
                                    border.color: win.softColor
                                    Label { anchors.centerIn: parent; text: "∞"; font.pixelSize: 28; color: win.softColor }
                                }
                            }
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 22
                                ColumnLayout {
                                    spacing: 1
                                    Label { text: qsTr("Downloaded"); font.pixelSize: 12; color: win.mutedColor }
                                    Label { objectName: "sessionDownloadText"; text: backend.sessionDownloadText; font.pixelSize: 15; font.weight: Font.Bold; color: win.textColor }
                                }
                                ColumnLayout {
                                    spacing: 1
                                    Label { text: qsTr("Uploaded"); font.pixelSize: 12; color: win.mutedColor }
                                    Label { objectName: "sessionUploadText"; text: backend.sessionUploadText; font.pixelSize: 15; font.weight: Font.Bold; color: win.textColor }
                                }
                                ColumnLayout {
                                    spacing: 1
                                    Label { text: qsTr("Total"); font.pixelSize: 12; color: win.mutedColor }
                                    Label { objectName: "trafficTotalText"; text: backend.sessionTrafficText; font.pixelSize: 15; font.weight: Font.Bold; color: win.textColor }
                                }
                            }
                        }
                    }

                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: 145
                        radius: 20
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        ColumnLayout {
                            anchors.fill: parent
                            anchors.margins: 16
                            spacing: 8
                            RowLayout {
                                Layout.fillWidth: true
                                ZbIcon { iconName: "activity"; px: 16; color: win.softColor }
                                Label { Layout.fillWidth: true; text: qsTr("Current speed"); font.pixelSize: 12; color: win.mutedColor }
                                Label { objectName: "speedText"; text: backend.currentSpeedText; font.pixelSize: 15; font.weight: Font.Bold; color: win.textColor }
                            }
                            Canvas {
                                id: speedSparkline
                                objectName: "speedSparkline"
                                Layout.fillWidth: true
                                Layout.fillHeight: true
                                property var values: backend.speedHistory
                                onValuesChanged: requestPaint()
                                onPaint: {
                                    var ctx = getContext("2d")
                                    ctx.clearRect(0, 0, width, height)
                                    ctx.fillStyle = "rgba(255,140,125,0.08)"
                                    ctx.fillRect(0, 0, width, height)
                                    var vals = values || []
                                    if (vals.length < 2)
                                        return
                                    var max = 1
                                    for (var i = 0; i < vals.length; ++i)
                                        max = Math.max(max, Number(vals[i]))
                                    ctx.strokeStyle = win.softColor
                                    ctx.lineWidth = 2
                                    ctx.beginPath()
                                    for (var j = 0; j < vals.length; ++j) {
                                        var x = width * j / (vals.length - 1)
                                        var y = height - 6 - (height - 12) * Number(vals[j]) / max
                                        if (j === 0) ctx.moveTo(x, y)
                                        else ctx.lineTo(x, y)
                                    }
                                    ctx.stroke()
                                }
                            }
                        }
                    }

                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: addressColumn.implicitHeight + 28
                        radius: 20
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        ColumnLayout {
                            id: addressColumn
                            anchors.fill: parent
                            anchors.margins: 14
                            spacing: 10
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 8
                                ColumnLayout {
                                    Layout.fillWidth: true
                                    spacing: 1
                                    Label { text: qsTr("HTTP proxy"); font.pixelSize: 12; color: win.mutedColor }
                                    Label { objectName: "proxyAddressLabel"; text: win.httpProxyAddress; font.pixelSize: 14; font.weight: Font.Bold; color: win.textColor }
                                }
                                SoftButton {
                                    objectName: "copyProxyButton"
                                    implicitHeight: 34
                                    iconName: win.proxyCopied ? "check" : "copy"
                                    text: win.proxyCopied ? qsTr("Copied") : qsTr("Copy")
                                    onClicked: {
                                        backend.copyText(win.httpProxyAddress)
                                        win.proxyCopied = true
                                        copyResetTimer.restart()
                                    }
                                }
                            }
                            Rectangle { Layout.fillWidth: true; height: 1; color: win.borderColor }
                            RowLayout {
                                Layout.fillWidth: true
                                spacing: 8
                                ColumnLayout {
                                    Layout.fillWidth: true
                                    spacing: 1
                                    Label { text: qsTr("SOCKS5 proxy"); font.pixelSize: 12; color: win.mutedColor }
                                    Label { objectName: "socksAddressLabel"; text: win.socksProxyAddress; font.pixelSize: 14; font.weight: Font.Bold; color: win.textColor }
                                }
                                SoftButton {
                                    implicitHeight: 34
                                    iconName: "copy"
                                    text: qsTr("Copy")
                                    onClicked: backend.copyText(win.socksProxyAddress)
                                }
                            }
                        }
                    }

                    ZbButton {
                        objectName: "resetTrafficButton"
                        Layout.fillWidth: true
                        iconName: "refresh"
                        primary: false
                        implicitHeight: 50
                        text: qsTr("Reset traffic counters")
                        onClicked: backend.resetTrafficStats()
                    }
                }
            }
        }

        // ---- About ----
        Item {
            id: aboutPage
            objectName: "aboutPage"
            anchors.fill: parent
            visible: win.page === "settings" && win.settingsSubpage === "about"

            Flickable {
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.top: parent.top
                anchors.bottom: parent.bottom
                contentWidth: width
                contentHeight: aboutColumn.implicitHeight + 28
                clip: true
                boundsBehavior: Flickable.StopAtBounds
                ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

                ColumnLayout {
                    id: aboutColumn
                    x: 18
                    y: 36
                    width: parent.width - 36
                    spacing: 12

                    BackHeader {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 68
                        title: qsTr("About")
                        subtitle: qsTr("Tomato VPN for desktop")
                        iconName: "badge-check"
                        backObjectName: "aboutBackButton"
                        onBackClicked: win.closeSettingsSubpage()
                    }

                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: aboutHero.implicitHeight + 32
                        radius: 22
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        ColumnLayout {
                            id: aboutHero
                            anchors.fill: parent
                            anchors.margins: 16
                            spacing: 6
                            RowLayout {
                                spacing: 10
                                TomatoLogo {
                                    size: 50
                                    Layout.alignment: Qt.AlignVCenter
                                }
                                ColumnLayout {
                                    Layout.fillWidth: true
                                    spacing: 0
                                    Label { text: "Tomato VPN"; font.pixelSize: 19; font.weight: Font.ExtraBold; color: win.textColor }
                                    Label { text: qsTr("Version %1").arg(backend.updateCurrentVersion); font.pixelSize: 12; color: win.mutedColor }
                                }
                            }
                            Label {
                                Layout.fillWidth: true
                                text: qsTr("Tomato VPN routes traffic through a country of your choice. The device token belongs to this app; no browser, Chrome profile or linked account is needed. A linked account and Premium can be managed from Account and device.")
                                wrapMode: Text.Wrap
                                lineHeight: 1.4
                                horizontalAlignment: Text.AlignLeft
                                font.pixelSize: 13
                                color: win.mutedColor
                            }
                        }
                    }

                    SectionTitle { Layout.fillWidth: true; label: qsTr("Updates"); iconName: "refresh" }
                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: updateBox.implicitHeight + 28
                        radius: 20
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        ColumnLayout {
                            id: updateBox
                            anchors.fill: parent
                            anchors.margins: 14
                            spacing: 10
                            Label {
                                objectName: "updateCurrentVersion"
                                Layout.fillWidth: true
                                text: qsTr("Current version: %1").arg(backend.updateCurrentVersion)
                                font.pixelSize: 13
                                color: win.textColor
                            }
                            Label {
                                objectName: "updateSettingsStatus"
                                Layout.fillWidth: true
                                visible: text.length > 0
                                text: backend.updateStatusText
                                wrapMode: Text.Wrap
                                lineHeight: 1.4
                                horizontalAlignment: Text.AlignLeft
                                font.pixelSize: 12
                                color: backend.updateStatus === "error" ? win.dangerColor : win.mutedColor
                            }
                            SoftButton {
                                objectName: "checkUpdatesButton"
                                Layout.fillWidth: true
                                implicitHeight: 40
                                iconName: "refresh"
                                text: qsTr("Check for updates")
                                enabled: backend.updateStatus !== "checking" && backend.updateStatus !== "downloading"
                                onClicked: backend.checkForUpdates()
                            }
                            SoftButton {
                                objectName: "installUpdateButton"
                                Layout.fillWidth: true
                                implicitHeight: 40
                                iconName: "refresh"
                                visible: backend.updateReady
                                text: qsTr("Restart and update")
                                onClicked: backend.applyUpdate()
                            }
                            Label {
                                Layout.fillWidth: true
                                text: qsTr("Tomato VPN checks GitHub Releases on every launch and downloads the latest version automatically.")
                                wrapMode: Text.Wrap
                                lineHeight: 1.4
                                horizontalAlignment: Text.AlignLeft
                                font.pixelSize: 12
                                color: win.mutedColor
                            }
                        }
                    }

                    SoftButton {
                        objectName: "helpButton"
                        Layout.fillWidth: true
                        implicitHeight: 46
                        iconName: "info"
                        text: qsTr("Shortcuts")
                        onClicked: help.open()
                    }
                }
            }
        }

        // ===================================================================
        // APP PICKER
        // ===================================================================
        Item {
            id: appPickerPage
            objectName: "appPicker"
            anchors.fill: parent
            visible: win.page === "app-picker"

            Flickable {
                id: appsFlick
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.top: parent.top
                anchors.bottom: appPickerConfirmButton.top
                anchors.bottomMargin: 8
                contentWidth: width
                contentHeight: appsColumn.implicitHeight + 28
                clip: true
                boundsBehavior: Flickable.StopAtBounds
                ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

                ColumnLayout {
                    id: appsColumn
                    x: 18
                    y: 36
                    width: appsFlick.width - 36
                    spacing: 10

                    BackHeader {
                        Layout.fillWidth: true
                        Layout.preferredHeight: 68
                        title: qsTr("Selected apps")
                        subtitle: win.appPickerMode === "exclude"
                                  ? qsTr("Selected apps bypass the VPN tunnel.")
                                  : qsTr("Only these apps use the VPN.")
                        iconName: "split"
                        backObjectName: "appPickerBackButton"
                        onBackClicked: win.closeAppPicker(false)
                    }

                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 8
                        Rectangle {
                            implicitWidth: selectedCountRow.implicitWidth + 22
                            height: 28
                            radius: 14
                            color: win.panelColor
                            border.width: 1
                            border.color: win.borderColor
                            RowLayout {
                                id: selectedCountRow
                                anchors.centerIn: parent
                                spacing: 5
                                ZbIcon { iconName: "check"; px: 13; color: win.softColor }
                                Label {
                                    objectName: "appSelectedCount"
                                    text: qsTr("%1 apps selected").arg(win.appSelection.length)
                                    font.pixelSize: 12
                                    font.weight: Font.Bold
                                    color: win.softColor
                                }
                            }
                        }
                        Rectangle {
                            visible: backend.appsLoading
                            implicitWidth: loadingRow.implicitWidth + 22
                            height: 28
                            radius: 14
                            color: win.panelColor
                            border.width: 1
                            border.color: win.borderColor
                            RowLayout {
                                id: loadingRow
                                anchors.centerIn: parent
                                spacing: 5
                                ZbIcon { iconName: "clock"; px: 13; color: win.accentGreen }
                                Label { text: qsTr("Updating list…"); font.pixelSize: 12; color: win.accentGreen }
                            }
                        }
                        Item { Layout.fillWidth: true }
                    }

                    Rectangle {
                        Layout.fillWidth: true
                        height: 52
                        radius: 15
                        color: win.panelColor
                        border.width: 1
                        border.color: appSearch.activeFocus ? win.accentBlue : win.borderColor
                        ZbIcon {
                            anchors.left: parent.left
                            anchors.leftMargin: 14
                            anchors.verticalCenter: parent.verticalCenter
                            iconName: "search"
                            px: 19
                            color: appSearch.text.length > 0 ? win.softColor : win.mutedColor
                        }
                        TextField {
                            id: appSearch
                            objectName: "appSearch"
                            anchors.left: parent.left
                            anchors.right: clearAppSearch.left
                            anchors.top: parent.top
                            anchors.bottom: parent.bottom
                            anchors.leftMargin: 42
                            anchors.rightMargin: 4
                            placeholderText: qsTr("Search apps")
                            font.pixelSize: 15
                            color: win.textColor
                            placeholderTextColor: win.faintColor
                            background: Item {}
                            selectByMouse: true
                        }
                        IconButton {
                            id: clearAppSearch
                            visible: appSearch.text.length > 0
                            anchors.right: parent.right
                            anchors.rightMargin: 10
                            anchors.verticalCenter: parent.verticalCenter
                            tileSize: 26
                            tileRadius: 13
                            iconSize: 12
                            iconName: "close"
                            fillColor: win.panelAlt
                            iconColor: win.mutedColor
                            onClicked: appSearch.text = ""
                        }
                    }

                    SectionTitle {
                        Layout.fillWidth: true
                        Layout.topMargin: 4
                        label: qsTr("Installed apps")
                        iconName: "globe"
                        note: qsTr("%1 apps").arg(win.filteredApps.length)
                    }

                    // Loading state before cached list exists.
                    ColumnLayout {
                        visible: backend.appsLoading && backend.installedApps.length === 0
                        Layout.fillWidth: true
                        Layout.topMargin: 24
                        spacing: 12
                        BusyIndicator {
                            Layout.alignment: Qt.AlignHCenter
                            running: true
                            implicitWidth: 42
                            implicitHeight: 42
                        }
                        Label {
                            Layout.alignment: Qt.AlignHCenter
                            text: qsTr("Loading installed apps…")
                            font.pixelSize: 14
                            color: win.mutedColor
                        }
                    }

                    // Empty states.
                    ColumnLayout {
                        visible: !backend.appsLoading && win.filteredApps.length === 0
                        Layout.fillWidth: true
                        Layout.topMargin: 20
                        spacing: 10
                        Rectangle {
                            Layout.alignment: Qt.AlignHCenter
                            width: 92
                            height: 92
                            radius: 46
                            color: win.panelColor
                            border.width: 1
                            border.color: win.borderColor
                            ZbIcon { anchors.centerIn: parent; iconName: "search"; px: 38; color: win.softColor }
                        }
                        Label {
                            Layout.alignment: Qt.AlignHCenter
                            text: appSearch.text.length > 0 ? qsTr("No apps found") : qsTr("No installed apps found")
                            font.pixelSize: 21
                            font.weight: Font.ExtraBold
                            color: win.textColor
                        }
                        Label {
                            Layout.alignment: Qt.AlignHCenter
                            Layout.fillWidth: true
                            horizontalAlignment: Text.AlignHCenter
                            text: appSearch.text.length > 0
                                  ? qsTr("No results for \"%1\".").arg(appSearch.text)
                                  : qsTr("Install a desktop app with a launcher entry and try again.")
                            font.pixelSize: 13
                            color: win.mutedColor
                            wrapMode: Text.Wrap
                            lineHeight: 1.4
                        }
                        SoftButton {
                            Layout.alignment: Qt.AlignHCenter
                            visible: appSearch.text.length > 0
                            text: qsTr("Clear search")
                            onClicked: appSearch.text = ""
                        }
                    }

                    // App rows.
                    Rectangle {
                        visible: win.filteredApps.length > 0
                        Layout.fillWidth: true
                        implicitHeight: appRows.height + 12
                        radius: 22
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        Column {
                            id: appRows
                            x: 6
                            y: 6
                            width: parent.width - 12
                            spacing: 0
                            Repeater {
                                model: win.filteredApps
                                delegate: Button {
                                    id: appRow
                                    required property var modelData
                                    readonly property bool selected: win.appSelected(String(modelData.id))
                                    objectName: "app_" + modelData.id
                                    width: appRows.width
                                    height: 62
                                    padding: 0
                                    focusPolicy: Qt.NoFocus
                                    onClicked: win.toggleApp(String(modelData.id))
                                    background: Rectangle {
                                        radius: 15
                                        color: appRow.selected ? win.activeColor : (appRow.hovered ? win.panelAlt : "transparent")
                                        Rectangle {
                                            visible: appRow.selected
                                            anchors.fill: parent
                                            anchors.margins: -1
                                            radius: 16
                                            color: "transparent"
                                            border.width: 1
                                            border.color: win.borderStrong
                                        }
                                    }
                                    contentItem: Item {
                                        RowLayout {
                                            anchors.fill: parent
                                            anchors.leftMargin: 10
                                            anchors.rightMargin: 10
                                            spacing: 10
                                            Rectangle {
                                                width: 28
                                                height: 28
                                                radius: 8
                                                color: appRow.selected ? win.accentColor : win.innerColor
                                                border.width: appRow.selected ? 0 : 1
                                                border.color: win.borderColor
                                                ZbIcon {
                                                    visible: appRow.selected
                                                    anchors.centerIn: parent
                                                    iconName: "check"
                                                    px: 16
                                                    color: "#FFFFFF"
                                                }
                                            }
                                            Rectangle {
                                                width: 42
                                                height: 42
                                                radius: 12
                                                color: win.appColor(String(appRow.modelData.id))
                                                clip: true
                                                Label {
                                                    anchors.centerIn: parent
                                                    visible: !appIconImage.visible
                                                    text: win.appInitial(appRow.modelData.name)
                                                    font.pixelSize: 19
                                                    font.weight: Font.ExtraBold
                                                    color: "#FFFFFF"
                                                }
                                                Image {
                                                    id: appIconImage
                                                    anchors.fill: parent
                                                    anchors.margins: 4
                                                    source: appRow.modelData.iconUrl ? appRow.modelData.iconUrl : ""
                                                    fillMode: Image.PreserveAspectFit
                                                    smooth: true
                                                    asynchronous: true
                                                    visible: status === Image.Ready
                                                }
                                            }
                                            ColumnLayout {
                                                Layout.fillWidth: true
                                                Layout.minimumWidth: 0
                                                spacing: 1
                                                Label {
                                                    Layout.fillWidth: true
                                                    text: appRow.modelData.name
                                                    horizontalAlignment: Text.AlignLeft
                                                    font.pixelSize: 16
                                                    font.weight: Font.Bold
                                                    color: win.textColor
                                                    elide: Text.ElideRight
                                                }
                                                Label {
                                                    Layout.fillWidth: true
                                                    text: appRow.modelData.id
                                                    horizontalAlignment: Text.AlignLeft
                                                    font.pixelSize: 11
                                                    color: win.faintColor
                                                    elide: Text.ElideRight
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                }
            }
            ZbButton {
                id: appPickerConfirmButton
                objectName: "appPickerConfirmButton"
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.bottom: parent.bottom
                anchors.leftMargin: 18
                anchors.rightMargin: 18
                anchors.bottomMargin: 20
                height: 56
                iconName: "check"
                text: qsTr("Confirm selection")
                onClicked: win.closeAppPicker(true)
            }
        }
        }
    }

    // =======================================================================
    // Reusable controls for settings pages

    component ChoiceButton: Button {
        id: choice
        property string iconName: ""
        focusPolicy: Qt.NoFocus
        implicitHeight: 44
        padding: 0
        background: Rectangle {
            radius: 12
            color: choice.highlighted ? win.activeColor
                   : (choice.hovered ? win.panelHover : win.innerColor)
            border.width: 1
            border.color: choice.highlighted ? win.accentColor : win.borderColor
            opacity: choice.enabled ? 1.0 : 0.45
        }
        contentItem: Item {
            RowLayout {
                anchors.centerIn: parent
                width: Math.min(parent.width, implicitWidth)
                spacing: 6
                ZbIcon {
                    visible: choice.iconName.length > 0
                    iconName: choice.iconName
                    px: 16
                    color: choice.highlighted ? win.softColor : win.mutedColor
                }
                Label {
                    Layout.fillWidth: true
                    text: choice.text
                    font.pixelSize: 13
                    font.weight: choice.highlighted ? Font.Bold : Font.Medium
                    color: choice.highlighted ? win.textColor : win.mutedColor
                    horizontalAlignment: Text.AlignHCenter
                    verticalAlignment: Text.AlignVCenter
                    elide: Text.ElideRight
                }
            }
        }
    }

    component SwitchRow: Item {
        id: switchRow
        property string iconName: "shield"
        property string label: ""
        property string switchObjectName: ""
        property bool checked: false
        signal toggleRequested(bool value)
        width: parent ? parent.width : 340
        height: 54

        RowLayout {
            anchors.fill: parent
            anchors.leftMargin: 2
            anchors.rightMargin: 2
            spacing: 10
            Rectangle {
                width: 34
                height: 34
                radius: 10
                color: win.panelAlt
                ZbIcon { anchors.centerIn: parent; iconName: switchRow.iconName; px: 18; color: win.softColor }
            }
            Label {
                Layout.fillWidth: true
                Layout.minimumWidth: 0
                text: switchRow.label
                font.pixelSize: 14
                font.weight: Font.Medium
                color: win.textColor
                wrapMode: Text.Wrap
                lineHeight: 1.4
                horizontalAlignment: Text.AlignLeft
                maximumLineCount: 2
                elide: Text.ElideRight
            }
            ZbSwitch {
                objectName: switchRow.switchObjectName
                checked: switchRow.checked
                enabled: switchRow.enabled
                onToggled: {
                    if (checked !== switchRow.checked)
                        switchRow.toggleRequested(checked)
                }
            }
        }
    }

    // =======================================================================
    // Popups (account, logs, human check, help, reset confirmation)

    Popup {
        id: accountDialog
        objectName: "accountDialog"
        anchors.centerIn: Overlay.overlay
        modal: true
        focus: true
        width: Math.min(win.width - 40, 400)
        height: Math.min(win.height - 60, Math.max(240, accountContent.implicitHeight + 44))
        padding: 20
        closePolicy: Popup.CloseOnEscape
        Overlay.modal: Rectangle { color: win.overlayColor }
        background: Rectangle {
            radius: 22
            color: win.panelColor
            border.color: win.borderStrong
            border.width: 1
        }
        contentItem: ScrollView {
            id: accountScroll
            LayoutMirroring.enabled: win.rightToLeft
            LayoutMirroring.childrenInherit: true
            clip: true
            contentWidth: availableWidth
            ScrollBar.horizontal.policy: ScrollBar.AlwaysOff
            ScrollBar.vertical.policy: ScrollBar.AsNeeded

            ColumnLayout {
                id: accountContent
                width: accountScroll.availableWidth
                spacing: 12

                RowLayout {
                    Layout.fillWidth: true
                    Layout.leftMargin: win.rightToLeft ? 20 : 0
                    Layout.rightMargin: win.rightToLeft ? 0 : 20
                    spacing: 10
                    Rectangle {
                        width: 40
                        height: 40
                        radius: 12
                        color: win.activeColor
                        ZbIcon { anchors.centerIn: parent; iconName: "user"; px: 21; color: win.softColor }
                    }
                    Label {
                        Layout.fillWidth: true
                        text: backend.signedIn ? qsTr("Account and device") : qsTr("Connect this device")
                        font.pixelSize: 19
                        font.weight: Font.ExtraBold
                        color: win.textColor
                        elide: Text.ElideRight
                    }
                    IconButton {
                        id: accountCloseButton
                        objectName: "accountCloseButton"
                        iconName: "close"
                        iconColor: win.mutedColor
                        fillColor: win.panelAlt
                        hoverColor: win.panelHover
                        iconSize: 15
                        tileSize: 38
                        tileRadius: 12
                        Accessible.name: qsTr("Close")
                        onClicked: accountDialog.close()
                    }
                }

                RowLayout {
                    Layout.fillWidth: true
                    visible: backend.busy
                    spacing: 10
                    BusyIndicator { running: backend.busy; implicitWidth: 24; implicitHeight: 24 }
                    Label {
                        Layout.fillWidth: true
                        text: backend.busyText
                        font.pixelSize: 12
                        color: win.textColor
                        elide: Text.ElideRight
                    }
                }

                Label {
                    visible: backend.errorMessage.length > 0
                    Layout.fillWidth: true
                    text: backend.errorMessage
                    color: win.dangerColor
                    font.pixelSize: 12
                    wrapMode: Text.Wrap
                    lineHeight: 1.4
                    horizontalAlignment: Text.AlignLeft
                }

                ColumnLayout {
                    visible: !backend.signedIn
                    Layout.fillWidth: true
                    spacing: 12
                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: registerInfo.implicitHeight + 26
                        radius: 15
                        color: win.innerColor
                        border.width: 1
                        border.color: win.borderColor
                        RowLayout {
                            id: registerInfo
                            anchors.fill: parent
                            anchors.margins: 13
                            spacing: 10
                            ZbIcon {
                                Layout.alignment: Qt.AlignTop
                                iconName: "shield-lock"
                                px: 20
                                color: win.softColor
                            }
                            Label {
                                Layout.fillWidth: true
                                text: qsTr("Tomato VPN gives every installation a free device token. Register this device to get its own session, refreshed automatically. No browser, Chrome profile or linked account is needed.")
                                wrapMode: Text.Wrap
                                lineHeight: 1.4
                                horizontalAlignment: Text.AlignLeft
                                font.pixelSize: 12
                                color: win.mutedColor
                            }
                        }
                    }
                    ZbButton {
                        id: registerButton
                        objectName: "registerButton"
                        Layout.fillWidth: true
                        iconName: "user-plus"
                        text: qsTr("Register this device")
                        enabled: !backend.busy
                        onClicked: backend.registerWithPuzzle()
                    }
                    ZbButton {
                        id: humanCheckButton
                        objectName: "humanCheckButton"
                        Layout.fillWidth: true
                        iconName: "badge-check"
                        primary: false
                        text: qsTr("Verify I'm human")
                        enabled: !backend.busy && backend.humanCheckAvailable
                        onClicked: win.openHumanCheck()
                    }
                    Label {
                        visible: !backend.humanCheckAvailable
                        Layout.fillWidth: true
                        text: qsTr("The human check needs Qt WebEngine, which is not installed.")
                        wrapMode: Text.Wrap
                        lineHeight: 1.4
                        horizontalAlignment: Text.AlignLeft
                        font.pixelSize: 12
                        color: win.mutedColor
                    }
                }

                ColumnLayout {
                    visible: backend.signedIn
                    Layout.fillWidth: true
                    spacing: 10
                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: deviceGrid.implicitHeight + 26
                        radius: 15
                        color: win.innerColor
                        border.width: 1
                        border.color: win.borderColor
                        GridLayout {
                            id: deviceGrid
                            anchors.fill: parent
                            anchors.margins: 13
                            columns: 2
                            columnSpacing: 14
                            rowSpacing: 7
                            Label { text: qsTr("Plan"); font.pixelSize: 12; color: win.mutedColor }
                            Label { Layout.fillWidth: true; text: backend.planLabel; font.pixelSize: 12; font.weight: Font.Bold; color: win.textColor }
                            Label { text: qsTr("Device"); font.pixelSize: 12; color: win.mutedColor }
                            Label { Layout.fillWidth: true; text: backend.deviceId; font.pixelSize: 12; color: win.textColor; elide: Text.ElideMiddle }
                            Label { text: qsTr("Source"); font.pixelSize: 12; color: win.mutedColor }
                            Label { Layout.fillWidth: true; text: qsTr("Registered by this app"); font.pixelSize: 12; color: win.textColor; elide: Text.ElideRight }
                            Label { text: qsTr("Account"); font.pixelSize: 12; color: win.mutedColor }
                            Label { Layout.fillWidth: true; text: backend.accountEmail.length > 0 ? backend.accountEmail : qsTr("Not linked"); font.pixelSize: 12; color: win.textColor; elide: Text.ElideRight }
                            Label { text: qsTr("Access"); font.pixelSize: 12; color: win.mutedColor }
                            Label { Layout.fillWidth: true; text: backend.sessionExpiryText; font.pixelSize: 12; color: win.textColor; elide: Text.ElideRight }
                        }
                    }
                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 8
                        SoftButton {
                            id: linkButton
                            objectName: "linkButton"
                            Layout.fillWidth: true
                            implicitHeight: 40
                            text: qsTr("Link account or Premium")
                            enabled: !backend.linkBusy
                            onClicked: backend.requestLinkCode()
                        }
                    }
                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 8
                        visible: backend.hasLink
                        SoftButton {
                            id: openLinkButton
                            objectName: "openLinkButton"
                            Layout.fillWidth: true
                            implicitHeight: 40
                            text: qsTr("Open sign-in page")
                            onClicked: backend.openLinkUrl()
                        }
                        SoftButton {
                            id: copyLinkButton
                            objectName: "copyLinkButton"
                            Layout.fillWidth: true
                            implicitHeight: 40
                            text: qsTr("Copy code")
                            onClicked: backend.copyText(backend.linkCode)
                        }
                    }
                    Rectangle {
                        visible: backend.hasLink
                        Layout.fillWidth: true
                        implicitHeight: 68
                        radius: 15
                        color: win.activeColor
                        border.width: 1
                        border.color: win.borderColor
                        RowLayout {
                            anchors.fill: parent
                            anchors.leftMargin: 14
                            anchors.rightMargin: 14
                            spacing: 10
                            ZbIcon { iconName: "key"; px: 20; color: win.softColor }
                            Label {
                                objectName: "linkCode"
                                Layout.fillWidth: true
                                text: backend.linkCode
                                font.pixelSize: 22
                                font.weight: Font.Bold
                                color: win.accentBlue
                                font.letterSpacing: 2
                            }
                            Label {
                                text: backend.linkExpiryText
                                font.pixelSize: 11
                                color: win.mutedColor
                            }
                        }
                    }
                    Label {
                        Layout.fillWidth: true
                        text: qsTr("Sign in with the code to connect an account or activate Premium on this device.")
                        wrapMode: Text.Wrap
                        lineHeight: 1.4
                        horizontalAlignment: Text.AlignLeft
                        font.pixelSize: 12
                        color: win.mutedColor
                    }
                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 8
                        SoftButton {
                            objectName: "refreshStatusButton"
                            Layout.fillWidth: true
                            implicitHeight: 38
                            text: qsTr("Refresh status")
                            onClicked: backend.refreshStatus()
                        }
                        SoftButton {
                            id: signOutButton
                            objectName: "signOutButton"
                            Layout.fillWidth: true
                            implicitHeight: 38
                            tone: win.dangerColor
                            iconName: "logout"
                            text: qsTr("Sign out")
                            onClicked: {
                                backend.signOut()
                                accountDialog.close()
                            }
                        }
                    }
                }
            }
        }
    }

    // Logs
    Popup {
        id: logDialog
        objectName: "logDialog"
        anchors.centerIn: Overlay.overlay
        modal: true
        focus: true
        width: Math.min(win.width - 32, 760)
        height: Math.min(win.height - 60, 580)
        padding: 20
        closePolicy: Popup.CloseOnEscape
        Overlay.modal: Rectangle { color: win.overlayColor }
        background: Rectangle {
            color: win.panelColor
            border.color: win.borderStrong
            border.width: 1
            radius: 22
        }
        contentItem: ColumnLayout {
            LayoutMirroring.enabled: win.rightToLeft
            LayoutMirroring.childrenInherit: true
            spacing: 10
            RowLayout {
                Layout.fillWidth: true
                Label {
                    Layout.fillWidth: true
                    text: qsTr("Logs")
                    font.pixelSize: 19
                    font.weight: Font.ExtraBold
                    color: win.textColor
                }
                SoftButton {
                    objectName: "logCopyButton"
                    implicitHeight: 34
                    iconName: "copy"
                    text: qsTr("Copy")
                    onClicked: backend.copyText(logArea.text)
                }
                SoftButton {
                    objectName: "logClearButton"
                    implicitHeight: 34
                    iconName: "refresh"
                    text: qsTr("Clear")
                    onClicked: backend.clearEngineLog()
                }
                IconButton {
                    objectName: "logCloseButton"
                    iconName: "close"
                    iconColor: win.mutedColor
                    fillColor: win.panelAlt
                    iconSize: 14
                    tileSize: 34
                    tileRadius: 10
                    Accessible.name: qsTr("Close")
                    onClicked: logDialog.close()
                }
            }
            ScrollView {
                id: logScroll
                Layout.fillWidth: true
                Layout.fillHeight: true
                clip: true
                ScrollBar.horizontal.policy: ScrollBar.AlwaysOff
                TextArea {
                    id: logArea
                    objectName: "logText"
                    width: logScroll.availableWidth
                    readOnly: true
                    selectByMouse: true
                    text: backend.engineLog.length > 0 ? backend.engineLog : qsTr("No log output yet.")
                    color: win.textColor
                    font.family: win.rightToLeft ? "Vazirmatn" : "monospace"
                    font.pixelSize: 12
                    wrapMode: TextArea.Wrap
                    padding: 0
                    leftPadding: 16
                    rightPadding: 16
                    topPadding: 16
                    bottomPadding: 16
                    background: Rectangle {
                        color: win.innerColor
                        border.color: win.borderColor
                        border.width: 1
                        radius: 12
                    }
                }
            }
        }
    }

    // Human check popup / Windows native fallback.
    Popup {
        id: humanPopup
        objectName: "humanPopup"
        anchors.centerIn: Overlay.overlay
        modal: true
        focus: true
        width: win.width
        height: win.height
        padding: 0
        closePolicy: Popup.CloseOnEscape
        Overlay.modal: Rectangle { color: win.bgColor }
        background: Rectangle {
            color: win.bgColor
            border.width: 0
            radius: 0
        }
        onClosed: backend.cancelHumanCheck()
        contentItem: Item {
            LayoutMirroring.enabled: win.rightToLeft
            LayoutMirroring.childrenInherit: true
            Loader {
                id: humanLoader
                anchors.fill: parent
                active: humanPopup.opened && backend.humanCheckAvailable && !backend.nativeHumanCheck
                source: "qrc:/HumanCheck.qml"
                onLoaded: {
                    item.tokenFound.connect(function(token) {
                        backend.registerWithHumanToken(token)
                        humanPopup.close()
                    })
                    item.cancelled.connect(function() {
                        humanPopup.close()
                    })
                }
            }
            ColumnLayout {
                visible: !backend.humanCheckAvailable || backend.humanCheckError.length > 0
                anchors.fill: parent
                anchors.margins: 22
                spacing: 12
                Rectangle {
                    width: 52
                    height: 52
                    radius: 16
                    color: win.panelColor
                    border.width: 1
                    border.color: win.borderColor
                    ZbIcon { anchors.centerIn: parent; iconName: "shield-check"; px: 26; color: win.softColor }
                }
                Label {
                    Layout.fillWidth: true
                    text: backend.humanCheckError.length > 0
                          ? qsTr("The human check could not start")
                          : qsTr("Human check is not available")
                    font.pixelSize: 20
                    font.weight: Font.ExtraBold
                    color: win.textColor
                }
                Label {
                    Layout.fillWidth: true
                    text: backend.humanCheckError.length > 0
                          ? backend.humanCheckError
                          : qsTr("This build has no Qt WebEngine. Install Qt WebEngine to register this device.")
                    wrapMode: Text.Wrap
                    lineHeight: 1.4
                    horizontalAlignment: Text.AlignLeft
                    font.pixelSize: 13
                    color: win.mutedColor
                }
                Item { Layout.fillHeight: true }
                SoftButton {
                    objectName: "webView2DownloadButton"
                    visible: backend.nativeHumanCheck && backend.humanCheckError.length > 0
                    Layout.fillWidth: true
                    implicitHeight: 44
                    text: qsTr("Get WebView2 Runtime")
                    onClicked: backend.openUrl("https://developer.microsoft.com/microsoft-edge/webview2/")
                }
                SoftButton {
                    objectName: "humanRetryButton"
                    visible: backend.nativeHumanCheck && backend.humanCheckError.length > 0
                    Layout.fillWidth: true
                    implicitHeight: 44
                    text: qsTr("Try again")
                    onClicked: {
                        humanPopup.close()
                        Qt.callLater(backend.startHumanCheck)
                    }
                }
                ZbButton {
                    objectName: "humanCloseButton"
                    Layout.fillWidth: true
                    primary: false
                    iconName: "close"
                    text: qsTr("Close")
                    onClicked: humanPopup.close()
                }
            }
        }
    }

    // Help / shortcuts popup.
    Popup {
        id: help
        objectName: "help"
        anchors.centerIn: Overlay.overlay
        modal: true
        focus: true
        width: Math.min(win.width - 40, 400)
        padding: 22
        closePolicy: Popup.CloseOnEscape
        Overlay.modal: Rectangle { color: win.overlayColor }
        background: Rectangle {
            color: win.panelColor
            border.color: win.borderStrong
            border.width: 1
            radius: 22
        }
        contentItem: ColumnLayout {
            LayoutMirroring.enabled: win.rightToLeft
            LayoutMirroring.childrenInherit: true
            spacing: 11
            RowLayout {
                Layout.fillWidth: true
                ZbIcon { iconName: "info"; px: 20; color: win.softColor }
                Label {
                    Layout.fillWidth: true
                    text: qsTr("Shortcuts")
                    font.pixelSize: 18
                    font.weight: Font.ExtraBold
                    color: win.textColor
                }
                IconButton {
                    iconName: "close"
                    iconColor: win.mutedColor
                    fillColor: win.panelAlt
                    iconSize: 14
                    tileSize: 34
                    tileRadius: 10
                    Accessible.name: qsTr("Close")
                    onClicked: help.close()
                }
            }
            Repeater {
                model: [
                    { keys: "Space", action: qsTr("Connect or disconnect") },
                    { keys: "?", action: qsTr("Show or hide this help") },
                    { keys: "Ctrl+Q", action: qsTr("Quit") }
                ]
                delegate: RowLayout {
                    required property var modelData
                    Layout.fillWidth: true
                    spacing: 16
                    Label {
                        Layout.preferredWidth: 64
                        text: modelData.keys
                        color: win.accentBlue
                        font.weight: Font.Bold
                    }
                    Label { Layout.fillWidth: true; text: modelData.action; color: win.textColor; elide: Text.ElideRight }
                }
            }
            Rectangle { Layout.fillWidth: true; height: 1; color: win.borderColor; Layout.topMargin: 2 }
            Label {
                Layout.fillWidth: true
                text: qsTr("Tomato VPN routes traffic through a country of your choice. The device token belongs to this app; no browser, Chrome profile or linked account is needed. A linked account and Premium can be managed from Account and device.")
                wrapMode: Text.Wrap
                lineHeight: 1.4
                horizontalAlignment: Text.AlignLeft
                font.pixelSize: 12
                color: win.mutedColor
            }
        }
    }

    // Reset confirmation dialog.
    Popup {
        id: resetConfirmDialog
        objectName: "resetConfirmDialog"
        anchors.centerIn: Overlay.overlay
        modal: true
        focus: true
        width: Math.min(win.width - 44, 380)
        padding: 22
        closePolicy: Popup.CloseOnEscape
        Overlay.modal: Rectangle { color: win.overlayColor }
        background: Rectangle {
            color: win.panelColor
            border.color: win.borderStrong
            border.width: 1
            radius: 22
        }
        contentItem: ColumnLayout {
            spacing: 12
            Rectangle {
                width: 48
                height: 48
                radius: 14
                color: win.innerColor
                border.width: 1
                border.color: win.borderColor
                ZbIcon { anchors.centerIn: parent; iconName: "refresh"; px: 24; color: win.dangerColor }
            }
            Label {
                Layout.fillWidth: true
                text: qsTr("Reset to defaults?")
                font.pixelSize: 20
                font.weight: Font.ExtraBold
                color: win.textColor
            }
            Label {
                Layout.fillWidth: true
                text: qsTr("Restore all settings to their defaults? Your account, data counters and logs are kept.")
                wrapMode: Text.Wrap
                lineHeight: 1.4
                horizontalAlignment: Text.AlignLeft
                font.pixelSize: 13
                color: win.mutedColor
            }
            RowLayout {
                Layout.fillWidth: true
                spacing: 8
                SoftButton {
                    objectName: "resetCancelButton"
                    Layout.fillWidth: true
                    implicitHeight: 46
                    text: qsTr("Cancel")
                    onClicked: resetConfirmDialog.close()
                }
                ZbButton {
                    objectName: "resetConfirmButton"
                    Layout.fillWidth: true
                    implicitHeight: 46
                    iconName: "refresh"
                    text: qsTr("Yes, reset")
                    onClicked: {
                        backend.resetSettings()
                        resetConfirmDialog.close()
                        win.resetNotice = qsTr("Settings restored to defaults.")
                    }
                }
            }
        }
    }
}
