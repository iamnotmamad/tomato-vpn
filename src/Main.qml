import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Controls.impl
import QtQuick.Layouts

ApplicationWindow {
    id: win
    width: 1120
    height: 780
    minimumWidth: 420
    minimumHeight: 620
    visible: true
    title: "Tomato VPN"
    font.family: "Vazirmatn"
    LayoutMirroring.enabled: rightToLeft
    LayoutMirroring.childrenInherit: true

    Material.theme: Material.Dark
    Material.accent: win.accentBlue
    Material.background: win.bgNavy
    Material.foreground: win.textColor
    Material.primary: win.accentBlue

    // -----------------------------------------------------------------------
    // Reusable visual pieces

    component ZbIcon: IconImage {
        id: icon
        property string iconName: ""
        property int px: 18
        source: iconName.length > 0 ? "qrc:/icons/" + iconName + ".svg" : ""
        sourceSize: Qt.size(px, px)
        width: px
        height: px
        Layout.preferredWidth: px
        Layout.preferredHeight: px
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
        property color tone: "#FFF4F2"
        property color fillColor: "#150A0D"
        property color lineColor: "#3A2026"
        property color hoverColor: "#2D171C"
        focusPolicy: Qt.NoFocus
        implicitHeight: 34
        leftPadding: 12
        rightPadding: 12
        topPadding: 0
        bottomPadding: 0
        background: Rectangle {
            radius: 10
            color: soft.enabled ? (soft.hovered || soft.down ? soft.hoverColor : soft.fillColor)
                                : Qt.rgba(0.3, 0.18, 0.20, 0.22)
            border.width: 1
            border.color: soft.lineColor
            opacity: soft.enabled ? 1.0 : 0.55
        }
        contentItem: Label {
            text: soft.text
            font.pixelSize: 12
            font.bold: true
            color: soft.tone
            horizontalAlignment: Text.AlignHCenter
            verticalAlignment: Text.AlignVCenter
            elide: Text.ElideRight
        }
    }

    component IconButton: Button {
        id: iconButton
        property string iconName: "close"
        property color iconColor: "#C99BA0"
        property color fillColor: "#150A0D"
        property color hoverColor: "#2D171C"
        property int iconSize: 16
        property int tileSize: 32
        focusPolicy: Qt.NoFocus
        implicitWidth: tileSize
        implicitHeight: tileSize
        padding: 0
        background: Rectangle {
            radius: 10
            color: iconButton.hovered ? iconButton.hoverColor : iconButton.fillColor
            border.width: 1
            border.color: Qt.rgba(1.0, 0.46, 0.44, 0.18)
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

    // -----------------------------------------------------------------------
    // Window state and palette

    readonly property bool rightToLeft: Qt.application.layoutDirection === Qt.RightToLeft
    // Shortcuts must not hijack keys while the user types in a field.
    readonly property bool editingText: {
        const focused = activeFocusItem
        return !!focused && focused.hasOwnProperty("cursorPosition")
    }
    readonly property bool sidebarCompact: width < 900
    readonly property int sidebarWidth: width < 560 ? 64
                                         : sidebarCompact ? 76
                                         : (width < 1060 ? 196 : 226)

    readonly property color bgDeep: "#080405"
    readonly property color bgNavy: "#100709"
    readonly property color sidebarColor: "#14090C"
    readonly property color panelColor: "#1B0D11"
    readonly property color panelAlt: "#261217"
    readonly property color panelHover: "#361A20"
    readonly property color innerColor: "#150A0D"
    readonly property color borderColor: Qt.rgba(1.0, 0.46, 0.44, 0.18)
    readonly property color borderStrong: Qt.rgba(1.0, 0.42, 0.40, 0.52)
    readonly property color textColor: "#FFF4F2"
    readonly property color mutedColor: "#C99BA0"
    readonly property color accentBlue: "#FF4B4B"
    readonly property color accentCyan: "#FF8C7D"
    readonly property color accentGreen: "#2dd4a0"
    readonly property color accentRed: "#FF6B75"
    readonly property color accentYellow: "#ffc857"
    readonly property color onAccent: "#ffffff"
    readonly property color accentTint: Qt.rgba(1.0, 0.294, 0.294, 0.18)
    readonly property color greenTint: Qt.rgba(0.18, 0.83, 0.65, 0.16)
    readonly property color redTint: Qt.rgba(1.0, 0.42, 0.44, 0.16)
    readonly property color yellowTint: Qt.rgba(1.0, 0.78, 0.34, 0.15)
    readonly property color overlayColor: "#c2080405"
    readonly property int cardRadius: 20

    property string activePage: "overview"
    property bool proxyCopied: false
    readonly property string httpProxyAddress: backend.connected && backend.localProxyAddress.length > 0
                                              ? backend.localProxyAddress
                                              : "127.0.0.1:" + backend.configuredProxyPort
    readonly property string socksProxyAddress: backend.connected && backend.localSocksAddress.length > 0
                                                ? backend.localSocksAddress
                                                : "127.0.0.1:" + backend.configuredSocksPort
    readonly property string statusHeadline: backend.connected ? qsTr("Connected")
                                             : backend.connecting ? qsTr("Connecting…")
                                             : qsTr("Not connected")
    readonly property string serverHint: backend.connectionMethod === "tun"
                                         ? qsTr("All system traffic is routed through a full VPN tunnel. Administrator rights are required.")
                                         : backend.connectionMethod === "system-proxy"
                                           ? qsTr("The local proxy server is on, and the system proxy points to it while connected. Restart apps opened earlier.")
                                           : qsTr("Apps connect to the local proxy server on this computer.")

    property var navItems: [
        { key: "overview", label: qsTr("Overview"), objectName: "navOverviewButton", icon: "home" },
        { key: "servers", label: qsTr("Servers"), objectName: "allLocationsButton", icon: "globe" },
        { key: "account", label: qsTr("Accounts"), objectName: "accountButton", icon: "user" },
        { key: "settings", label: qsTr("Settings"), objectName: "settingsButton", icon: "settings" },
        { key: "logs", label: qsTr("Logs"), objectName: "navLogsButton", icon: "logs" },
        { key: "about", label: qsTr("About"), objectName: "helpButton", icon: "info" }
    ]

    Component.onCompleted: backend.bootstrap()

    function openHumanCheck() {
        if (accountDialog.opened)
            accountDialog.close()
        if (backend.nativeHumanCheck)
            backend.startHumanCheck()
        else
            humanPopup.open()
    }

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
        enabled: !win.editingText && !accountDialog.opened && !settingsDialog.opened && !humanPopup.opened
                 && !help.opened && !locationDialog.opened && !logDialog.opened
        onActivated: {
            if (!backend.signedIn) {
                accountDialog.open()
            } else {
                backend.toggleConnection()
            }
        }
    }

    Timer {
        interval: 1000
        repeat: true
        running: backend.hasLink
        onTriggered: backend.refreshLinkExpiry()
    }

    // Timer restarted on every copy to reset the "Copied" confirmation.
    Timer {
        id: copyResetTimer
        interval: 1800
        repeat: false
        onTriggered: win.proxyCopied = false
    }

    // -----------------------------------------------------------------------
    // Ambient background

    Rectangle {
        anchors.fill: parent
        gradient: Gradient {
            GradientStop { position: 0.0; color: win.bgDeep }
            GradientStop { position: 0.45; color: win.bgNavy }
            GradientStop { position: 1.0; color: "#040203" }
        }
    }
    RowLayout {
        anchors.fill: parent
        spacing: 0

        // -------------------------------------------------------------------
        // Left navigation rail
        Rectangle {
            Layout.preferredWidth: win.sidebarWidth
            Layout.fillHeight: true
            color: win.sidebarColor

            Rectangle {
                anchors.right: parent.right
                anchors.top: parent.top
                anchors.bottom: parent.bottom
                width: 1
                color: win.borderColor
            }

            ColumnLayout {
                anchors.fill: parent
                anchors.margins: win.sidebarCompact ? 10 : 16
                spacing: win.sidebarCompact ? 8 : 11

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 10

                    Image {
                        objectName: "brandLogo"
                        Layout.preferredWidth: win.sidebarCompact ? 40 : 42
                        Layout.preferredHeight: Layout.preferredWidth
                        Layout.alignment: Qt.AlignVCenter
                        source: "qrc:/zoneblade.svg"
                        sourceSize: Qt.size(84, 84)
                        fillMode: Image.PreserveAspectFit
                        smooth: true
                    }
                    ColumnLayout {
                        visible: !win.sidebarCompact
                        Layout.fillWidth: true
                        Layout.minimumWidth: 0
                        spacing: 0
                        Label {
                            Layout.fillWidth: true
                            text: "Tomato VPN"
                            font.pixelSize: 18
                            font.bold: true
                            color: win.textColor
                            elide: Text.ElideRight
                        }
                        Label {
                            Layout.fillWidth: true
                            text: qsTr("Geography is not a crime (:")
                            font.pixelSize: 9
                            color: win.mutedColor
                            wrapMode: Text.Wrap
                            maximumLineCount: 2
                            elide: Text.ElideRight
                        }
                    }
                }

                Rectangle {
                    Layout.fillWidth: true
                    Layout.topMargin: 2
                    height: 1
                    color: win.borderColor
                }

                Label {
                    visible: !win.sidebarCompact
                    text: qsTr("Navigation")
                    font.pixelSize: 10
                    font.bold: true
                    font.letterSpacing: 1.3
                    color: win.mutedColor
                    Layout.leftMargin: 6
                }

                ColumnLayout {
                    Layout.fillWidth: true
                    spacing: 4

                    Repeater {
                        model: win.navItems
                        delegate: Button {
                            id: navButton
                            required property var modelData
                            readonly property bool active: win.activePage === modelData.key
                            objectName: modelData.objectName
                            Layout.fillWidth: true
                            implicitHeight: 44
                            padding: 0
                            focusPolicy: Qt.NoFocus
                            text: modelData.label
                            ToolTip.visible: hovered && win.sidebarCompact
                            ToolTip.text: modelData.label
                            ToolTip.delay: 350
                            onClicked: {
                                win.activePage = modelData.key
                                if (modelData.key === "overview") {
                                    mainFlick.contentY = 0
                                } else if (modelData.key === "servers") {
                                    locationDialog.open()
                                } else if (modelData.key === "account") {
                                    accountDialog.open()
                                } else if (modelData.key === "settings") {
                                    settingsDialog.open()
                                } else if (modelData.key === "logs") {
                                    logDialog.open()
                                } else if (modelData.key === "about") {
                                    help.opened ? help.close() : help.open()
                                }
                            }
                            background: Rectangle {
                                radius: 12
                                color: navButton.active ? win.accentTint
                                       : (navButton.hovered ? win.panelHover : "transparent")
                                border.width: 1
                                border.color: navButton.active ? win.borderStrong
                                            : (navButton.hovered ? win.borderColor : "transparent")
                                Rectangle {
                                    visible: navButton.active
                                    width: 3
                                    height: 20
                                    radius: 1.5
                                    anchors.left: parent.left
                                    anchors.verticalCenter: parent.verticalCenter
                                    color: win.accentCyan
                                }
                            }
                            contentItem: RowLayout {
                                spacing: 11
                                ZbIcon {
                                    Layout.leftMargin: win.sidebarCompact
                                                     ? Math.max(0, (navButton.availableWidth - 20) / 2) : 14
                                    iconName: navButton.modelData.icon
                                    px: 20
                                    color: navButton.active ? win.accentCyan
                                           : (navButton.hovered ? win.textColor : win.mutedColor)
                                }
                                Label {
                                    visible: !win.sidebarCompact
                                    Layout.fillWidth: true
                                    Layout.rightMargin: 10
                                    text: navButton.text
                                    font.pixelSize: 12
                                    font.bold: navButton.active
                                    color: navButton.active ? win.textColor : win.mutedColor
                                    elide: Text.ElideRight
                                }
                            }
                        }
                    }
                }

                Item { Layout.fillHeight: true }

                Rectangle {
                    objectName: "trafficCard"
                    visible: !win.sidebarCompact
                    Layout.fillWidth: true
                    implicitHeight: trafficColumn.implicitHeight + 24
                    radius: 16
                    color: win.panelColor
                    border.width: 1
                    border.color: win.borderColor

                    ColumnLayout {
                        id: trafficColumn
                        anchors.fill: parent
                        anchors.margins: 12
                        spacing: 3

                        RowLayout {
                            Layout.fillWidth: true
                            spacing: 6
                            ZbIcon { iconName: "activity"; px: 14; color: win.accentCyan }
                            Label {
                                Layout.fillWidth: true
                                text: qsTr("Current speed")
                                font.pixelSize: 10
                                color: win.mutedColor
                                elide: Text.ElideRight
                            }
                            Rectangle {
                                width: 7
                                height: 7
                                radius: 3.5
                                color: backend.connected ? win.accentGreen : win.mutedColor
                            }
                        }
                        Label {
                            objectName: "speedText"
                            Layout.fillWidth: true
                            text: backend.currentSpeedText
                            font.pixelSize: 18
                            font.bold: true
                            color: win.textColor
                            elide: Text.ElideRight
                        }
                        Canvas {
                            id: speedSparkline
                            objectName: "speedSparkline"
                            Layout.fillWidth: true
                            Layout.preferredHeight: 34
                            property var history: backend.speedHistory
                            onHistoryChanged: requestPaint()
                            onWidthChanged: requestPaint()
                            onHeightChanged: requestPaint()
                            onPaint: {
                                var ctx = getContext("2d")
                                ctx.clearRect(0, 0, width, height)
                                var data = history || []
                                var maxValue = 1
                                for (var i = 0; i < data.length; ++i)
                                    if (data[i] > maxValue)
                                        maxValue = data[i]
                                ctx.strokeStyle = "rgba(201,155,160,0.25)"
                                ctx.lineWidth = 1
                                ctx.beginPath()
                                ctx.moveTo(0, height - 1)
                                ctx.lineTo(width, height - 1)
                                ctx.stroke()
                                if (data.length < 2)
                                    return
                                var step = width / Math.max(1, data.length - 1)
                                ctx.beginPath()
                                for (var j = 0; j < data.length; ++j) {
                                    var x = j * step
                                    var y = height - 3 - (data[j] / maxValue) * (height - 9)
                                    if (j === 0)
                                        ctx.moveTo(x, y)
                                    else
                                        ctx.lineTo(x, y)
                                }
                                ctx.strokeStyle = accentCyan
                                ctx.lineWidth = 2
                                ctx.lineJoin = "round"
                                ctx.stroke()
                                ctx.lineTo(width, height)
                                ctx.lineTo(0, height)
                                ctx.closePath()
                                ctx.fillStyle = "rgba(255,75,75,0.16)"
                                ctx.fill()
                            }
                        }
                        RowLayout {
                            Layout.fillWidth: true
                            spacing: 4
                            Label {
                                text: qsTr("Total")
                                font.pixelSize: 10
                                color: win.mutedColor
                            }
                            Item { Layout.fillWidth: true }
                            Label {
                                objectName: "trafficTotalText"
                                text: backend.sessionTrafficText
                                font.pixelSize: 10
                                font.bold: true
                                color: win.textColor
                            }
                        }
                    }
                }
            }
        }

        // -------------------------------------------------------------------
        // Main scrollable content
        Item {
            Layout.fillWidth: true
            Layout.fillHeight: true
            clip: true

            Flickable {
                id: mainFlick
                anchors.fill: parent
                contentWidth: width
                contentHeight: Math.max(height, mainColumn.implicitHeight + 44)
                boundsBehavior: Flickable.StopAtBounds
                clip: true
                ScrollBar.vertical: ScrollBar {
                    policy: mainFlick.contentHeight > mainFlick.height + 1 ? ScrollBar.AsNeeded : ScrollBar.AlwaysOff
                    contentItem: Rectangle {
                        implicitWidth: 5
                        radius: 2.5
                        color: win.mutedColor
                        opacity: 0.45
                    }
                    background: Item {}
                }

                ColumnLayout {
                    id: mainColumn
                    x: win.width < 760 ? 14 : (win.width < 1040 ? 20 : 28)
                    y: win.width < 760 ? 14 : 22
                    width: mainFlick.width - x * 2
                    spacing: 18

                    // -------------------------------------------------------
                    // Header
                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 12

                        ColumnLayout {
                            Layout.fillWidth: true
                            Layout.minimumWidth: 0
                            spacing: 1
                            Label {
                                text: qsTr("Overview")
                                font.pixelSize: 24
                                font.bold: true
                                color: win.textColor
                            }
                            Label {
                                Layout.fillWidth: true
                                text: backend.connected ? backend.statusText : qsTr("Geography is not a crime (:")
                                font.pixelSize: 11
                                color: win.mutedColor
                                elide: Text.ElideRight
                            }
                        }

                        Rectangle {
                            visible: backend.signedIn
                            implicitWidth: sessionChip.implicitWidth + 26
                            implicitHeight: 38
                            radius: height / 2
                            color: win.panelColor
                            border.color: win.borderColor
                            border.width: 1

                            RowLayout {
                                id: sessionChip
                                anchors.centerIn: parent
                                spacing: 8

                                Rectangle {
                                    width: 26
                                    height: 26
                                    radius: 13
                                    color: win.accentTint
                                    ZbIcon {
                                        anchors.centerIn: parent
                                        iconName: "crown"
                                        px: 14
                                        color: backend.plan === "premium" ? win.accentYellow : win.accentCyan
                                    }
                                }
                                Label {
                                    objectName: "planLabel"
                                    text: backend.planLabel
                                    font.pixelSize: 12
                                    font.bold: true
                                    color: win.textColor
                                }
                                Label {
                                    visible: backend.accountEmail.length > 0 && mainColumn.width >= 560
                                    text: backend.accountEmail
                                    font.pixelSize: 11
                                    color: win.mutedColor
                                    elide: Text.ElideRight
                                    Layout.maximumWidth: 140
                                }
                                Label {
                                    visible: backend.accountEmail.length === 0 && backend.sessionLabel.length > 0 && mainColumn.width >= 560
                                    text: backend.sessionLabel
                                    font.pixelSize: 11
                                    color: win.mutedColor
                                    elide: Text.ElideRight
                                    Layout.maximumWidth: 150
                                }
                                Rectangle {
                                    width: 8
                                    height: 8
                                    radius: 4
                                    color: backend.connected ? win.accentGreen : win.accentBlue
                                }
                            }
                        }
                    }

                    // -------------------------------------------------------
                    // Update manager banner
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
                                color: backend.updateStatus === "error" ? win.accentRed : win.accentCyan
                            }
                            Label {
                                objectName: "updateStatusLabel"
                                Layout.fillWidth: true
                                Layout.minimumWidth: 0
                                text: backend.updateStatusText
                                font.pixelSize: 12
                                color: win.textColor
                                wrapMode: Text.Wrap
                            }
                            SoftButton {
                                objectName: "updateActionButton"
                                visible: backend.updateReady
                                text: qsTr("Restart and update")
                                tone: win.accentCyan
                                fillColor: win.accentTint
                                lineColor: win.borderStrong
                                hoverColor: win.panelHover
                                onClicked: backend.applyUpdate()
                            }
                            SoftButton {
                                objectName: "updateRetryButton"
                                visible: backend.updateStatus === "error"
                                text: qsTr("Retry")
                                tone: win.textColor
                                fillColor: win.panelAlt
                                lineColor: win.borderColor
                                hoverColor: win.panelHover
                                onClicked: backend.checkForUpdates()
                            }
                        }
                    }

                    // -------------------------------------------------------
                    // Hero: power control, connection info and location panel
                    Rectangle {
                        id: heroCard
                        Layout.fillWidth: true
                        implicitHeight: heroGrid.implicitHeight + 48
                        radius: 26
                        color: win.panelColor
                        border.width: 1
                        border.color: win.borderColor
                        clip: true

                        Rectangle {
                            anchors.fill: parent
                            radius: parent.radius
                            gradient: Gradient {
                                GradientStop { position: 0.0; color: "#3A171C" }
                                GradientStop { position: 0.52; color: "#261015" }
                                GradientStop { position: 1.0; color: "#190B0E" }
                            }
                        }
                        Image {
                            objectName: "heroMap"
                            anchors.fill: parent
                            source: "qrc:/world-map.png"
                            fillMode: Image.PreserveAspectCrop
                            horizontalAlignment: Image.AlignHCenter
                            verticalAlignment: Image.AlignVCenter
                            mirror: win.rightToLeft
                            opacity: 0.17
                            smooth: true
                            mipmap: true
                        }
                        GridLayout {
                            id: heroGrid
                            anchors.fill: parent
                            anchors.margins: mainColumn.width < 520 ? 16 : 24
                            columns: mainColumn.width >= 740 ? 2 : 1
                            columnSpacing: 24
                            rowSpacing: 20

                            ColumnLayout {
                                id: heroLeft
                                Layout.fillWidth: true
                                Layout.minimumWidth: 0
                                Layout.alignment: Qt.AlignTop
                                spacing: 11

                                Item {
                                    id: connectWrap
                                    Layout.alignment: Qt.AlignHCenter
                                    readonly property int buttonSize: Math.max(126, Math.min(148, Math.round(win.height * 0.20)))
                                    implicitWidth: buttonSize
                                    implicitHeight: buttonSize

                                    Button {
                                        id: connectButton
                                        objectName: "connectButton"
                                        anchors.fill: parent
                                        padding: 0
                                        text: backend.connecting ? qsTr("Cancel")
                                              : backend.connected ? qsTr("Disconnect")
                                              : qsTr("Connect")
                                        highlighted: !backend.connected && !backend.connecting
                                        focusPolicy: Qt.NoFocus
                                        Accessible.name: text
                                        onClicked: {
                                            if (!backend.signedIn)
                                                accountDialog.open()
                                            else
                                                backend.toggleConnection()
                                        }
                                        background: Rectangle {
                                            radius: Math.round(width * 0.29)
                                            gradient: Gradient {
                                                GradientStop {
                                                    position: 0.0
                                                    color: backend.connected ? "#23c98c"
                                                         : backend.connecting ? win.accentCyan
                                                         : win.accentBlue
                                                }
                                                GradientStop {
                                                    position: 0.58
                                                    color: backend.connected ? "#0f8f66" : "#D92B3A"
                                                }
                                                GradientStop {
                                                    position: 1.0
                                                    color: backend.connected ? "#0a6249" : "#A31C2A"
                                                }
                                            }
                                            border.width: 1
                                            border.color: Qt.rgba(1, 1, 1, 0.28)
                                            opacity: backend.connecting ? 0.88 : 1.0
                                            scale: connectButton.down ? 0.96 : (connectButton.hovered ? 1.02 : 1.0)
                                            Behavior on scale { NumberAnimation { duration: 110; easing.type: Easing.OutCubic } }
                                        }
                                        contentItem: Item {
                                            ColumnLayout {
                                                anchors.centerIn: parent
                                                spacing: 7
                                                Canvas {
                                                    id: powerGlyph
                                                    objectName: "powerGlyph"
                                                    Layout.alignment: Qt.AlignHCenter
                                                    Layout.preferredWidth: Math.round(connectButton.width * 0.28)
                                                    Layout.preferredHeight: Layout.preferredWidth
                                                    property color iconColor: "#ffffff"
                                                    onIconColorChanged: requestPaint()
                                                    onWidthChanged: requestPaint()
                                                    onHeightChanged: requestPaint()
                                                    onPaint: {
                                                        var ctx = getContext("2d")
                                                        ctx.clearRect(0, 0, width, height)
                                                        var c = width / 2
                                                        var r = width * 0.30
                                                        ctx.strokeStyle = iconColor
                                                        ctx.lineWidth = Math.max(3, width * 0.088)
                                                        ctx.lineCap = "round"
                                                        ctx.beginPath()
                                                        // 270-degree ring with its opening centered at the top.
                                                        ctx.arc(c, c + r * 0.08, r, -Math.PI * 0.28, Math.PI * 1.28)
                                                        ctx.stroke()
                                                        ctx.beginPath()
                                                        ctx.moveTo(c, c - r * 1.02)
                                                        ctx.lineTo(c, c - r * 0.08)
                                                        ctx.stroke()
                                                    }
                                                }
                                                Label {
                                                    Layout.alignment: Qt.AlignHCenter
                                                    text: connectButton.text
                                                    font.pixelSize: Math.max(11, Math.min(14, Math.round(connectButton.width * 0.095)))
                                                    font.bold: true
                                                    color: "#ffffff"
                                                }
                                            }
                                        }
                                    }
                                }

                                RowLayout {
                                    Layout.alignment: Qt.AlignHCenter
                                    spacing: 9
                                    Rectangle {
                                        width: 10
                                        height: 10
                                        radius: 5
                                        color: backend.connected ? win.accentGreen
                                               : backend.connecting ? win.accentBlue
                                               : win.mutedColor
                                    }
                                    Label {
                                        objectName: "statusText"
                                        text: win.statusHeadline
                                        font.pixelSize: 27
                                        font.bold: true
                                        color: win.textColor
                                    }
                                }

                                Label {
                                    objectName: "errorText"
                                    visible: backend.errorMessage.length > 0
                                    Layout.fillWidth: true
                                    Layout.maximumWidth: 560
                                    Layout.alignment: Qt.AlignHCenter
                                    horizontalAlignment: Text.AlignHCenter
                                    text: backend.errorMessage
                                    color: win.accentRed
                                    font.pixelSize: 12
                                    wrapMode: Text.Wrap
                                    maximumLineCount: 3
                                    elide: Text.ElideRight
                                }

                                Label {
                                    objectName: "heroHint"
                                    visible: backend.errorMessage.length === 0 && !backend.signedIn
                                    Layout.fillWidth: true
                                    horizontalAlignment: Text.AlignHCenter
                                    text: qsTr("Register this device to begin.")
                                    color: win.mutedColor
                                    font.pixelSize: 12
                                    wrapMode: Text.Wrap
                                }

                                SoftButton {
                                    objectName: "heroRegisterButton"
                                    visible: backend.errorMessage.length === 0 && !backend.signedIn
                                    Layout.alignment: Qt.AlignHCenter
                                    Layout.preferredHeight: 36
                                    text: qsTr("Set up this device")
                                    tone: win.onAccent
                                    fillColor: win.accentBlue
                                    lineColor: "#FF9A8C"
                                    hoverColor: "#D92B3A"
                                    onClicked: accountDialog.open()
                                }

                                Label {
                                    visible: backend.errorMessage.length === 0 && backend.signedIn
                                    Layout.fillWidth: true
                                    Layout.maximumWidth: 480
                                    Layout.alignment: Qt.AlignHCenter
                                    horizontalAlignment: Text.AlignHCenter
                                    text: backend.mode === "tun"
                                          ? qsTr("All system traffic goes through Tomato VPN while connected.")
                                          : backend.connected
                                            ? (backend.connectionMethod === "system-proxy"
                                               ? qsTr("Protected by the system proxy. Apps that honor it go through Tomato VPN; restart apps that were already open.")
                                               : qsTr("Apps that use the local HTTP or SOCKS proxy go through Tomato VPN."))
                                            : qsTr("Ready to connect. Pick a server and a connection method below.")
                                    color: win.mutedColor
                                    font.pixelSize: 12
                                    wrapMode: Text.Wrap
                                }

                                // Segmented connection method control
                                Rectangle {
                                    Layout.alignment: Qt.AlignHCenter
                                    Layout.topMargin: 2
                                    Layout.minimumWidth: 0
                                    Layout.preferredWidth: Math.min(Math.max(0, heroLeft.width), 420)
                                    Layout.preferredHeight: 44
                                    radius: 14
                                    color: Qt.rgba(0.055, 0.022, 0.027, 0.76)
                                    border.width: 1
                                    border.color: win.borderColor

                                    RowLayout {
                                        anchors.fill: parent
                                        anchors.margins: 4
                                        spacing: 4

                                        Repeater {
                                            model: [
                                                { key: "proxy", objectName: "methodProxy", label: qsTr("Proxy"), icon: "server" },
                                                { key: "system-proxy", objectName: "methodSystemProxy", label: qsTr("System proxy"), icon: "monitor" },
                                                { key: "tun", objectName: "methodTun", label: qsTr("TUN"), icon: "tunnel" }
                                            ]
                                            delegate: Button {
                                                id: methodButton
                                                required property var modelData
                                                objectName: modelData.objectName
                                                Layout.fillWidth: true
                                                Layout.minimumWidth: 0
                                                Layout.fillHeight: true
                                                padding: 0
                                                text: modelData.label
                                                highlighted: backend.connectionMethod === modelData.key
                                                focusPolicy: Qt.NoFocus
                                                onClicked: backend.setConnectionMethod(modelData.key)
                                                background: Rectangle {
                                                    radius: 10
                                                    color: methodButton.highlighted ? win.accentBlue
                                                           : (methodButton.hovered ? win.panelHover : "transparent")
                                                    border.width: 1
                                                    border.color: methodButton.highlighted ? "#FF9A8C" : "transparent"
                                                }
                                                contentItem: Item {
                                                    RowLayout {
                                                        visible: methodButton.width >= 112
                                                        anchors.centerIn: parent
                                                        spacing: 6
                                                        ZbIcon {
                                                            iconName: methodButton.modelData.icon
                                                            px: 15
                                                            color: methodButton.highlighted ? win.onAccent : win.mutedColor
                                                        }
                                                        Label {
                                                            text: methodButton.text
                                                            font.pixelSize: 12
                                                            font.bold: methodButton.highlighted
                                                            color: methodButton.highlighted ? win.onAccent : win.mutedColor
                                                        }
                                                    }
                                                    Label {
                                                        visible: methodButton.width < 112
                                                        anchors.centerIn: parent
                                                        width: Math.max(0, methodButton.width - 8)
                                                        horizontalAlignment: Text.AlignHCenter
                                                        text: methodButton.text
                                                        font.pixelSize: methodButton.width < 96 ? 10 : 11
                                                        font.bold: methodButton.highlighted
                                                        color: methodButton.highlighted ? win.onAccent : win.mutedColor
                                                        elide: Text.ElideRight
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                Label {
                                    Layout.fillWidth: true
                                    Layout.maximumWidth: 500
                                    Layout.alignment: Qt.AlignHCenter
                                    horizontalAlignment: Text.AlignHCenter
                                    text: win.serverHint
                                    font.pixelSize: 11
                                    color: win.mutedColor
                                    wrapMode: Text.Wrap
                                }
                            }

                            // Connection details / selected location panel
                            Rectangle {
                                objectName: "connectionDetailsCard"
                                Layout.fillWidth: heroGrid.columns === 1
                                Layout.minimumWidth: 0
                                Layout.preferredWidth: heroGrid.columns === 1 ? -1 : 336
                                Layout.maximumWidth: heroGrid.columns === 1 ? 100000 : 336
                                Layout.alignment: Qt.AlignTop
                                implicitHeight: detailsColumn.implicitHeight + 36
                                radius: 18
                                color: Qt.rgba(0.045, 0.018, 0.022, 0.78)
                                border.width: 1
                                border.color: win.borderColor

                                ColumnLayout {
                                    id: detailsColumn
                                    anchors.fill: parent
                                    anchors.margins: 18
                                    spacing: 11

                                    RowLayout {
                                        Layout.fillWidth: true
                                        spacing: 8
                                        ZbIcon { iconName: "sliders"; px: 16; color: win.accentCyan }
                                        Label {
                                            Layout.fillWidth: true
                                            text: qsTr("Connection details")
                                            font.pixelSize: 13
                                            font.bold: true
                                            color: win.textColor
                                        }
                                        Rectangle {
                                            visible: backend.signedIn
                                            implicitWidth: planMini.implicitWidth + 14
                                            implicitHeight: 22
                                            radius: 11
                                            color: win.accentTint
                                            border.width: 1
                                            border.color: win.borderColor
                                            Label {
                                                id: planMini
                                                anchors.centerIn: parent
                                                text: backend.planLabel
                                                font.pixelSize: 9
                                                font.bold: true
                                                color: win.accentCyan
                                            }
                                        }
                                    }

                                    RowLayout {
                                        Layout.fillWidth: true
                                        spacing: 12
                                        FlagImage {
                                            code: backend.selectedCountry
                                            flagWidth: 58
                                        }
                                        ColumnLayout {
                                            Layout.fillWidth: true
                                            spacing: 2
                                            Label {
                                                Layout.fillWidth: true
                                                text: qsTr("Connected to")
                                                font.pixelSize: 10
                                                font.bold: true
                                                font.letterSpacing: 0.8
                                                color: win.mutedColor
                                            }
                                            Label {
                                                objectName: "selectedCountryName"
                                                Layout.fillWidth: true
                                                text: backend.selectedCountryName
                                                font.pixelSize: 19
                                                font.bold: true
                                                color: win.textColor
                                                elide: Text.ElideRight
                                            }
                                            RowLayout {
                                                spacing: 7
                                                Rectangle {
                                                    implicitWidth: codeLabel.implicitWidth + 12
                                                    implicitHeight: 20
                                                    radius: 6
                                                    color: win.panelAlt
                                                    Label {
                                                        id: codeLabel
                                                        anchors.centerIn: parent
                                                        objectName: "selectedCountryCode"
                                                        text: backend.selectedCountry
                                                        font.pixelSize: 11
                                                        font.bold: true
                                                        color: win.accentCyan
                                                    }
                                                }
                                                Label {
                                                    visible: backend.connected && backend.exitCountry === backend.selectedCountry
                                                    text: qsTr("Connected")
                                                    font.pixelSize: 11
                                                    font.bold: true
                                                    color: win.accentGreen
                                                }
                                            }
                                        }
                                    }

                                    Label {
                                        objectName: "deviceStatusSummary"
                                        visible: backend.deviceStatusSummary.length > 0
                                        Layout.fillWidth: true
                                        text: backend.deviceStatusSummary
                                        font.pixelSize: 11
                                        color: win.accentYellow
                                        wrapMode: Text.Wrap
                                    }

                                    Rectangle {
                                        Layout.fillWidth: true
                                        height: 1
                                        color: win.borderColor
                                    }

                                    RowLayout {
                                        Layout.fillWidth: true
                                        spacing: 8
                                        ZbIcon { iconName: "gauge"; px: 16; color: win.mutedColor }
                                        Label {
                                            text: qsTr("Latency")
                                            font.pixelSize: 11
                                            color: win.mutedColor
                                        }
                                        Item { Layout.fillWidth: true }
                                        Label {
                                            objectName: "latencyText"
                                            text: backend.exitLatencyMs >= 0 ? qsTr("%1 ms").arg(backend.exitLatencyMs) : "—"
                                            font.pixelSize: 13
                                            font.bold: true
                                            color: win.textColor
                                        }
                                    }

                                    RowLayout {
                                        Layout.fillWidth: true
                                        spacing: 8
                                        ZbIcon { iconName: "globe"; px: 16; color: win.mutedColor }
                                        Label {
                                            text: qsTr("Public IP")
                                            font.pixelSize: 11
                                            color: win.mutedColor
                                        }
                                        Item { Layout.fillWidth: true }
                                        Label {
                                            objectName: "exitIp"
                                            text: backend.exitIp.length > 0 ? backend.exitIp : "—"
                                            font.pixelSize: 13
                                            font.bold: true
                                            color: win.textColor
                                        }
                                        Label {
                                            visible: backend.exitCountry.length > 0 && backend.exitError.length === 0
                                            text: backend.exitCountry
                                            font.pixelSize: 11
                                            font.bold: true
                                            color: win.accentCyan
                                        }
                                    }

                                    RowLayout {
                                        Layout.fillWidth: true
                                        spacing: 8
                                        Item { Layout.fillWidth: true }
                                        Button {
                                            id: checkIpButton
                                            objectName: "checkIpButton"
                                            text: backend.ipChecking ? qsTr("Checking…") : qsTr("Check IP")
                                            enabled: backend.connected && !backend.ipChecking
                                            flat: true
                                            implicitHeight: 26
                                            topPadding: 0
                                            bottomPadding: 0
                                            leftPadding: 8
                                            rightPadding: 8
                                            font.pixelSize: 10
                                            focusPolicy: Qt.NoFocus
                                            background: Rectangle {
                                                radius: 8
                                                color: checkIpButton.hovered && checkIpButton.enabled ? win.panelHover : "transparent"
                                                opacity: checkIpButton.enabled ? 1.0 : 0.5
                                            }
                                            contentItem: RowLayout {
                                                spacing: 5
                                                ZbIcon {
                                                    iconName: "refresh"
                                                    px: 12
                                                    color: win.accentCyan
                                                }
                                                Label {
                                                    text: checkIpButton.text
                                                    font.pixelSize: 10
                                                    font.bold: true
                                                    color: win.accentCyan
                                                }
                                            }
                                        }
                                    }

                                    Label {
                                        visible: backend.exitError.length > 0
                                        Layout.fillWidth: true
                                        text: backend.exitError
                                        color: win.accentRed
                                        font.pixelSize: 10
                                        wrapMode: Text.Wrap
                                    }

                                    Button {
                                        id: serverAllLocationsButton
                                        objectName: "serverAllLocationsButton"
                                        Layout.fillWidth: true
                                        implicitHeight: 40
                                        padding: 0
                                        text: qsTr("All locations")
                                        focusPolicy: Qt.NoFocus
                                        onClicked: locationDialog.open()
                                        background: Rectangle {
                                            radius: 12
                                            color: serverAllLocationsButton.hovered ? win.panelHover : win.panelAlt
                                            border.width: 1
                                            border.color: win.borderColor
                                        }
                                        contentItem: Item {
                                            RowLayout {
                                                anchors.fill: parent
                                                anchors.leftMargin: 13
                                                anchors.rightMargin: 9
                                                spacing: 8
                                                ZbIcon { iconName: "globe"; px: 16; color: win.accentCyan }
                                                Label {
                                                    Layout.fillWidth: true
                                                    text: serverAllLocationsButton.text
                                                    font.pixelSize: 12
                                                    font.bold: true
                                                    color: win.textColor
                                                }
                                                Rectangle {
                                                    implicitWidth: locationCountLabel.implicitWidth + 14
                                                    implicitHeight: 22
                                                    radius: 11
                                                    color: win.accentTint
                                                    border.width: 1
                                                    border.color: win.borderColor
                                                    Label {
                                                        id: locationCountLabel
                                                        objectName: "locationCountLabel"
                                                        anchors.centerIn: parent
                                                        text: backend.countries.length
                                                        font.pixelSize: 10
                                                        font.bold: true
                                                        color: win.accentCyan
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // -------------------------------------------------------
                    // Quick countries + local proxy endpoints
                    GridLayout {
                        id: quickRow
                        Layout.fillWidth: true
                        columns: mainColumn.width >= 760 ? 2 : 1
                        columnSpacing: 12
                        rowSpacing: 14

                        Rectangle {
                            Layout.fillWidth: true
                            Layout.minimumWidth: 0
                            implicitHeight: quickColumn.implicitHeight + 36
                            radius: win.cardRadius
                            color: win.panelColor
                            border.width: 1
                            border.color: win.borderColor

                            ColumnLayout {
                                id: quickColumn
                                anchors.fill: parent
                                anchors.margins: 18
                                spacing: 12

                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 10
                                    Rectangle {
                                        width: 34
                                        height: 34
                                        radius: 11
                                        color: win.accentTint
                                        border.width: 1
                                        border.color: win.borderColor
                                        ZbIcon {
                                            anchors.centerIn: parent
                                            iconName: "bolt"
                                            px: 18
                                            color: win.accentCyan
                                        }
                                    }
                                    ColumnLayout {
                                        Layout.fillWidth: true
                                        spacing: 0
                                        Label {
                                            Layout.fillWidth: true
                                            text: qsTr("Quick connect")
                                            font.pixelSize: 14
                                            font.bold: true
                                            color: win.textColor
                                        }
                                        Label {
                                            Layout.fillWidth: true
                                            text: qsTr("Free plan includes %1 countries. Premium unlocks all %2.")
                                                  .arg(5).arg(backend.countries.length)
                                            font.pixelSize: 10
                                            color: win.mutedColor
                                            elide: Text.ElideRight
                                        }
                                    }
                                    ZbIcon { iconName: "shield"; px: 18; color: win.mutedColor }
                                }

                                GridLayout {
                                    id: quickCountryGrid
                                    Layout.fillWidth: true
                                    Layout.minimumWidth: 0
                                    columns: quickCountryGrid.width >= 430 ? 5
                                           : quickCountryGrid.width >= 300 ? 4
                                           : quickCountryGrid.width >= 220 ? 3 : 2
                                    columnSpacing: 6
                                    rowSpacing: 8

                                    Repeater {
                                        model: backend.quickCountries
                                        delegate: Button {
                                            id: countryButton
                                            required property var modelData
                                            objectName: "country_" + modelData.code
                                            Layout.fillWidth: true
                                            Layout.minimumWidth: 0
                                            implicitHeight: 132
                                            focusPolicy: Qt.NoFocus
                                            padding: 0
                                            onClicked: backend.setCountry(modelData.code)

                                            background: Rectangle {
                                                radius: 14
                                                color: countryButton.modelData.selected
                                                       ? Qt.rgba(win.accentBlue.r, win.accentBlue.g, win.accentBlue.b, 0.17)
                                                       : (countryButton.hovered ? win.panelHover : win.panelAlt)
                                                border.width: countryButton.modelData.selected ? 1.5 : 1
                                                border.color: countryButton.modelData.selected ? win.accentCyan : win.borderColor
                                                Behavior on color { ColorAnimation { duration: 120 } }
                                            }

                                            contentItem: Item {
                                                ColumnLayout {
                                                    anchors.fill: parent
                                                    anchors.leftMargin: 6
                                                    anchors.rightMargin: 6
                                                    anchors.topMargin: 8
                                                    anchors.bottomMargin: 7
                                                    spacing: 1

                                                    RowLayout {
                                                        Layout.fillWidth: true
                                                        spacing: 4
                                                        FlagImage {
                                                            code: countryButton.modelData.code
                                                            flagWidth: 36
                                                        }
                                                        Item { Layout.fillWidth: true }
                                                        Rectangle {
                                                            visible: countryButton.modelData.selected
                                                            width: 18
                                                            height: 18
                                                            radius: 9
                                                            color: win.accentBlue
                                                            ZbIcon {
                                                                anchors.centerIn: parent
                                                                iconName: "check"
                                                                px: 11
                                                                color: "#ffffff"
                                                            }
                                                        }
                                                    }
                                                    Label {
                                                        Layout.fillWidth: true
                                                        text: countryButton.modelData.code
                                                        font.pixelSize: 13
                                                        font.bold: true
                                                        color: countryButton.modelData.selected ? win.accentCyan : win.textColor
                                                    }
                                                    Label {
                                                        Layout.fillWidth: true
                                                        text: countryButton.modelData.name
                                                        font.pixelSize: 9
                                                        color: win.mutedColor
                                                        wrapMode: Text.Wrap
                                                        maximumLineCount: 2
                                                        elide: Text.ElideRight
                                                    }
                                                    Item { Layout.fillHeight: true }
                                                    RowLayout {
                                                        Layout.fillWidth: true
                                                        spacing: 3
                                                        Rectangle {
                                                            visible: countryButton.modelData.busy
                                                            implicitWidth: busyBadge.implicitWidth + 8
                                                            implicitHeight: 15
                                                            radius: 5
                                                            color: win.redTint
                                                            Label {
                                                                id: busyBadge
                                                                anchors.centerIn: parent
                                                                text: qsTr("Busy")
                                                                font.pixelSize: 9
                                                                color: win.accentRed
                                                            }
                                                        }
                                                        Rectangle {
                                                            visible: countryButton.modelData.slow
                                                            implicitWidth: slowBadge.implicitWidth + 8
                                                            implicitHeight: 15
                                                            radius: 5
                                                            color: win.yellowTint
                                                            Label {
                                                                id: slowBadge
                                                                anchors.centerIn: parent
                                                                text: qsTr("Slow")
                                                                font.pixelSize: 9
                                                                color: win.accentYellow
                                                            }
                                                        }
                                                        Label {
                                                            visible: !countryButton.modelData.busy && !countryButton.modelData.slow
                                                            Layout.fillWidth: true
                                                            text: backend.connected && backend.exitCountry === countryButton.modelData.code
                                                                  ? qsTr("Connected") : qsTr("Free plan")
                                                            font.pixelSize: 9
                                                            color: backend.connected && backend.exitCountry === countryButton.modelData.code
                                                                   ? win.accentGreen : win.mutedColor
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

                        Rectangle {
                            visible: backend.connectionMethod !== "tun"
                            Layout.fillWidth: quickRow.columns === 1
                            Layout.minimumWidth: 0
                            Layout.preferredWidth: quickRow.columns === 1 ? -1 : 236
                            Layout.maximumWidth: quickRow.columns === 1 ? 100000 : 236
                            implicitHeight: proxyColumn.implicitHeight + 36
                            radius: win.cardRadius
                            color: win.panelColor
                            border.width: 1
                            border.color: win.borderColor

                            ColumnLayout {
                                id: proxyColumn
                                anchors.fill: parent
                                anchors.margins: 18
                                spacing: 10

                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 8
                                    ZbIcon { iconName: "server"; px: 17; color: win.accentCyan }
                                    Label {
                                        Layout.fillWidth: true
                                        text: qsTr("Local proxy")
                                        font.pixelSize: 13
                                        font.bold: true
                                        color: win.textColor
                                    }
                                    Label {
                                        visible: win.proxyCopied
                                        text: qsTr("Copied")
                                        font.pixelSize: 10
                                        color: win.accentGreen
                                    }
                                    Button {
                                        id: copyProxyButton
                                        objectName: "copyProxyButton"
                                        text: qsTr("Copy")
                                        flat: true
                                        implicitHeight: 26
                                        topPadding: 0
                                        bottomPadding: 0
                                        leftPadding: 7
                                        rightPadding: 7
                                        font.pixelSize: 10
                                        focusPolicy: Qt.NoFocus
                                        background: Rectangle {
                                            radius: 8
                                            color: copyProxyButton.hovered ? win.panelHover : win.panelAlt
                                            border.width: 1
                                            border.color: win.borderColor
                                        }
                                        contentItem: RowLayout {
                                            spacing: 5
                                            ZbIcon { iconName: "copy"; px: 12; color: win.accentCyan }
                                            Label {
                                                text: copyProxyButton.text
                                                font.pixelSize: 10
                                                font.bold: true
                                                color: win.textColor
                                            }
                                        }
                                        onClicked: {
                                            backend.copyText(qsTr("HTTP %1 · SOCKS5 %2")
                                                             .arg(win.httpProxyAddress)
                                                             .arg(win.socksProxyAddress))
                                            win.proxyCopied = true
                                            copyResetTimer.restart()
                                        }
                                    }
                                }

                                Rectangle {
                                    Layout.fillWidth: true
                                    implicitHeight: 40
                                    radius: 11
                                    color: win.innerColor
                                    border.width: 1
                                    border.color: win.borderColor

                                    RowLayout {
                                        anchors.fill: parent
                                        anchors.leftMargin: 10
                                        anchors.rightMargin: 10
                                        spacing: 7
                                        Rectangle {
                                            implicitWidth: httpTag.implicitWidth + 10
                                            implicitHeight: 19
                                            radius: 6
                                            color: win.accentTint
                                            Label {
                                                id: httpTag
                                                anchors.centerIn: parent
                                                text: qsTr("HTTP")
                                                font.pixelSize: 9
                                                font.bold: true
                                                color: win.accentCyan
                                            }
                                        }
                                        Label {
                                            objectName: "proxyAddressLabel"
                                            Layout.fillWidth: true
                                            text: win.httpProxyAddress
                                            font.pixelSize: 11
                                            font.family: "monospace"
                                            color: win.textColor
                                            elide: Text.ElideRight
                                        }
                                    }
                                }

                                Rectangle {
                                    Layout.fillWidth: true
                                    implicitHeight: 40
                                    radius: 11
                                    color: win.innerColor
                                    border.width: 1
                                    border.color: win.borderColor

                                    RowLayout {
                                        anchors.fill: parent
                                        anchors.leftMargin: 10
                                        anchors.rightMargin: 10
                                        spacing: 7
                                        Rectangle {
                                            implicitWidth: socksTag.implicitWidth + 10
                                            implicitHeight: 19
                                            radius: 6
                                            color: win.accentTint
                                            Label {
                                                id: socksTag
                                                anchors.centerIn: parent
                                                text: qsTr("SOCKS5")
                                                font.pixelSize: 9
                                                font.bold: true
                                                color: win.accentCyan
                                            }
                                        }
                                        Label {
                                            objectName: "socksAddressLabel"
                                            Layout.fillWidth: true
                                            text: win.socksProxyAddress
                                            font.pixelSize: 11
                                            font.family: "monospace"
                                            color: win.textColor
                                            elide: Text.ElideMiddle
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // -------------------------------------------------------
                    // Device and VPN feature cards
                    GridLayout {
                        id: lowerCards
                        Layout.fillWidth: true
                        columns: mainColumn.width < 700 ? 1 : 2
                        columnSpacing: 14
                        rowSpacing: 14

                        Rectangle {
                            objectName: "deviceCard"
                            Layout.fillWidth: true
                            Layout.fillHeight: lowerCards.columns > 1
                            Layout.minimumWidth: 0
                            Layout.preferredWidth: 260
                            implicitHeight: deviceColumn.implicitHeight + 36
                            radius: win.cardRadius
                            color: win.panelColor
                            border.width: 1
                            border.color: win.borderColor

                            ColumnLayout {
                                id: deviceColumn
                                anchors.fill: parent
                                anchors.margins: 18
                                spacing: 5

                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 10
                                    Rectangle {
                                        width: 34
                                        height: 34
                                        radius: 11
                                        color: win.accentTint
                                        border.width: 1
                                        border.color: win.borderColor
                                        ZbIcon {
                                            anchors.centerIn: parent
                                            iconName: "user"
                                            px: 18
                                            color: win.accentCyan
                                        }
                                    }
                                    ColumnLayout {
                                        Layout.fillWidth: true
                                        spacing: 0
                                        Label {
                                            text: qsTr("This device")
                                            font.pixelSize: 14
                                            font.bold: true
                                            color: win.textColor
                                        }
                                        Label {
                                            Layout.fillWidth: true
                                            text: backend.signedIn ? qsTr("Registered by this app") : qsTr("No device yet")
                                            font.pixelSize: 10
                                            color: win.mutedColor
                                            elide: Text.ElideRight
                                        }
                                    }
                                    ZbIcon {
                                        visible: backend.signedIn
                                        iconName: "badge-check"
                                        px: 18
                                        color: win.accentGreen
                                    }
                                }

                                Label {
                                    objectName: "planDetail"
                                    text: backend.signedIn ? qsTr("%1 plan").arg(backend.planLabel) : qsTr("No device yet")
                                    font.pixelSize: 20
                                    font.bold: true
                                    color: backend.signedIn ? win.textColor : win.mutedColor
                                }
                                Label {
                                    Layout.fillWidth: true
                                    visible: backend.signedIn && backend.accountEmail.length === 0 && backend.sessionLabel.length > 0
                                    text: backend.sessionLabel
                                    font.pixelSize: 11
                                    color: win.mutedColor
                                    elide: Text.ElideRight
                                }
                                Label {
                                    Layout.fillWidth: true
                                    visible: backend.accountEmail.length > 0
                                    text: backend.accountEmail
                                    font.pixelSize: 11
                                    color: win.mutedColor
                                    elide: Text.ElideRight
                                }
                                RowLayout {
                                    Layout.fillWidth: true
                                    visible: backend.sessionExpiryText.length > 0
                                    spacing: 6
                                    ZbIcon { iconName: "clock"; px: 13; color: win.mutedColor }
                                    Label {
                                        Layout.fillWidth: true
                                        text: backend.sessionExpiryText
                                        font.pixelSize: 11
                                        color: win.mutedColor
                                        elide: Text.ElideRight
                                    }
                                }

                                Item { Layout.fillHeight: true; Layout.minimumHeight: 8 }

                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 8
                                    SoftButton {
                                        objectName: "accountAndDeviceButton"
                                        text: qsTr("Account and device")
                                        tone: win.accentCyan
                                        fillColor: win.accentTint
                                        lineColor: win.borderStrong
                                        hoverColor: win.panelHover
                                        onClicked: accountDialog.open()
                                    }
                                    Item { Layout.fillWidth: true }
                                    SoftButton {
                                        objectName: "refreshButton"
                                        visible: backend.signedIn
                                        text: qsTr("Refresh")
                                        tone: win.textColor
                                        fillColor: win.panelAlt
                                        lineColor: win.borderColor
                                        hoverColor: win.panelHover
                                        onClicked: backend.refreshStatus()
                                    }
                                }
                            }
                        }

                        Rectangle {
                            Layout.fillWidth: true
                            Layout.fillHeight: lowerCards.columns > 1
                            Layout.minimumWidth: 0
                            Layout.preferredWidth: 360
                            implicitHeight: featuresColumn.implicitHeight + 36
                            radius: win.cardRadius
                            color: win.panelColor
                            border.width: 1
                            border.color: win.borderColor

                            ColumnLayout {
                                id: featuresColumn
                                anchors.fill: parent
                                anchors.margins: 18
                                spacing: 11

                                RowLayout {
                                    Layout.fillWidth: true
                                    spacing: 10
                                    Rectangle {
                                        width: 34
                                        height: 34
                                        radius: 11
                                        color: win.accentTint
                                        border.width: 1
                                        border.color: win.borderColor
                                        ZbIcon {
                                            anchors.centerIn: parent
                                            iconName: "shield-check"
                                            px: 18
                                            color: win.accentCyan
                                        }
                                    }
                                    ColumnLayout {
                                        Layout.fillWidth: true
                                        spacing: 0
                                        Label {
                                            text: qsTr("VPN features")
                                            font.pixelSize: 14
                                            font.bold: true
                                            color: win.textColor
                                        }
                                        Label {
                                            Layout.fillWidth: true
                                            text: qsTr("Upstream chaining, split tunneling and leak protection")
                                            font.pixelSize: 10
                                            color: win.mutedColor
                                            elide: Text.ElideRight
                                        }
                                    }
                                    SoftButton {
                                        objectName: "featuresSettingsButton"
                                        text: qsTr("Settings")
                                        implicitHeight: 30
                                        tone: win.accentCyan
                                        fillColor: win.panelAlt
                                        lineColor: win.borderColor
                                        hoverColor: win.panelHover
                                        onClicked: settingsDialog.open()
                                    }
                                }

                                GridLayout {
                                    id: featuresGrid
                                    Layout.fillWidth: true
                                    Layout.minimumWidth: 0
                                    columns: featuresGrid.width < 320 ? 2 : 3
                                    columnSpacing: 8
                                    rowSpacing: 8

                                    Repeater {
                                        model: [
                                            { key: "upstream", icon: "link", label: qsTr("Upstream VPN"), value: backend.upstreamProxySummary },
                                            { key: "bypass", icon: "split", label: qsTr("Split tunneling"), value: backend.bypassRuleCount > 0 ? qsTr("%1 direct rules").arg(backend.bypassRuleCount) : qsTr("Off") },
                                            { key: "dns", icon: "globe", label: qsTr("VPN DNS"), value: backend.dnsProviderLabel },
                                            { key: "quic", icon: "block", label: qsTr("QUIC blocking"), value: backend.blockQuic ? qsTr("On") : qsTr("Off") },
                                            { key: "ipv6", icon: "network", label: qsTr("IPv6"), value: backend.blockIpv6 ? qsTr("Blocked") : qsTr("Allowed") },
                                            { key: "autoconnect", icon: "bolt", label: qsTr("Auto-connect"), value: backend.autoConnect ? qsTr("On") : qsTr("Off") }
                                        ]
                                        delegate: Button {
                                            id: featureButton
                                            required property var modelData
                                            objectName: "feature_" + modelData.key
                                            Layout.fillWidth: true
                                            Layout.minimumWidth: 0
                                            Layout.preferredWidth: 90
                                            Layout.preferredHeight: 66
                                            padding: 0
                                            focusPolicy: Qt.NoFocus
                                            onClicked: settingsDialog.open()
                                            background: Rectangle {
                                                radius: 12
                                                color: featureButton.hovered ? win.panelHover : win.innerColor
                                                border.color: win.borderColor
                                                border.width: 1
                                            }
                                            contentItem: Item {
                                                ColumnLayout {
                                                    anchors.fill: parent
                                                    anchors.leftMargin: 9
                                                    anchors.rightMargin: 9
                                                    anchors.topMargin: 8
                                                    anchors.bottomMargin: 7
                                                    spacing: 2
                                                    RowLayout {
                                                        Layout.fillWidth: true
                                                        spacing: 5
                                                        ZbIcon {
                                                            iconName: featureButton.modelData.icon
                                                            px: 14
                                                            color: win.accentCyan
                                                        }
                                                        Label {
                                                            Layout.fillWidth: true
                                                            text: featureButton.modelData.label
                                                            font.pixelSize: 10
                                                            color: win.mutedColor
                                                            elide: Text.ElideRight
                                                        }
                                                    }
                                                    Item { Layout.fillHeight: true }
                                                    Label {
                                                        objectName: "feature_" + featureButton.modelData.key + "_value"
                                                        Layout.fillWidth: true
                                                        text: featureButton.modelData.value
                                                        font.pixelSize: 12
                                                        font.bold: true
                                                        color: win.textColor
                                                        elide: Text.ElideMiddle
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    RowLayout {
                        objectName: "planFooter"
                        Layout.fillWidth: true
                        Layout.topMargin: 2
                        Layout.bottomMargin: 6
                        spacing: 8
                        Item { Layout.fillWidth: true }
                        ZbIcon { iconName: "crown"; px: 15; color: win.accentYellow }
                        Label {
                            Layout.maximumWidth: Math.max(160, mainColumn.width - 48)
                            horizontalAlignment: Text.AlignHCenter
                            text: qsTr("Free plan: %1 exit countries. Premium unlocks all %2.")
                                  .arg(5).arg(backend.countries.length)
                            font.pixelSize: 11
                            color: win.mutedColor
                            wrapMode: Text.Wrap
                        }
                        Item { Layout.fillWidth: true }
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // All locations picker
    Popup {
        id: locationDialog
        objectName: "locationDialog"
        anchors.centerIn: Overlay.overlay
        modal: true
        focus: true
        width: Math.min(win.width - 40, 720)
        height: Math.min(win.height - 56, 640)
        padding: 22
        closePolicy: Popup.CloseOnEscape
        Overlay.modal: Rectangle { color: win.overlayColor }
        property string query: ""
        property string notice: ""
        onAboutToShow: {
            query = ""
            notice = ""
            locationSearch.text = ""
        }
        background: Rectangle {
            radius: 22
            gradient: Gradient {
                GradientStop { position: 0.0; color: "#241014" }
                GradientStop { position: 1.0; color: "#100709" }
            }
            border.color: win.borderStrong
            border.width: 1
        }

        contentItem: ColumnLayout {
            LayoutMirroring.enabled: win.rightToLeft
            LayoutMirroring.childrenInherit: true
            spacing: 12

            RowLayout {
                Layout.fillWidth: true
                spacing: 10
                Rectangle {
                    width: 38
                    height: 38
                    radius: 12
                    color: win.accentTint
                    border.width: 1
                    border.color: win.borderColor
                    ZbIcon {
                        anchors.centerIn: parent
                        iconName: "globe"
                        px: 20
                        color: win.accentCyan
                    }
                }
                Label {
                    Layout.fillWidth: true
                    text: qsTr("Choose location")
                    font.pixelSize: 19
                    font.bold: true
                    color: win.textColor
                }
                IconButton {
                    objectName: "locationCloseButton"
                    iconName: "close"
                    iconColor: win.mutedColor
                    fillColor: win.panelAlt
                    hoverColor: win.panelHover
                    Accessible.name: qsTr("Close")
                    onClicked: locationDialog.close()
                }
            }

            TextField {
                id: locationSearch
                objectName: "locationSearch"
                Layout.fillWidth: true
                placeholderText: qsTr("Search country or code")
                font.pixelSize: 13
                color: win.textColor
                placeholderTextColor: win.mutedColor
                leftPadding: 38
                rightPadding: 12
                implicitHeight: 42
                selectByMouse: true
                onTextChanged: locationDialog.query = text
                background: Rectangle {
                    radius: 12
                    color: win.innerColor
                    border.width: 1
                    border.color: locationSearch.activeFocus ? win.accentBlue : win.borderColor
                    ZbIcon {
                        anchors.left: parent.left
                        anchors.leftMargin: 12
                        anchors.verticalCenter: parent.verticalCenter
                        iconName: "search"
                        px: 16
                        color: win.mutedColor
                    }
                }
            }

            Label {
                visible: backend.plan !== "premium"
                Layout.fillWidth: true
                text: qsTr("Free plan includes %1 countries. Premium unlocks all %2.").arg(5).arg(backend.countries.length)
                wrapMode: Text.Wrap
                font.pixelSize: 11
                color: win.mutedColor
            }

            ScrollView {
                id: locationScroll
                Layout.fillWidth: true
                Layout.fillHeight: true
                clip: true
                contentWidth: availableWidth
                ScrollBar.horizontal.policy: ScrollBar.AlwaysOff
                ScrollBar.vertical.policy: ScrollBar.AsNeeded

                Flow {
                    id: locationFlow
                    width: locationScroll.availableWidth
                    spacing: 8

                    Repeater {
                        model: {
                            var q = locationDialog.query.trim().toLowerCase()
                            var all = backend.countries
                            if (q.length === 0)
                                return all
                            var out = []
                            for (var i = 0; i < all.length; ++i) {
                                var c = all[i]
                                if (c.code.toLowerCase().indexOf(q) >= 0 || c.name.toLowerCase().indexOf(q) >= 0)
                                    out.push(c)
                            }
                            return out
                        }
                        delegate: Button {
                            id: pickButton
                            required property var modelData
                            objectName: "pick_" + modelData.code
                            width: Math.max(150, Math.floor((locationFlow.width - 16) / 3))
                            implicitHeight: 66
                            padding: 0
                            focusPolicy: Qt.NoFocus
                            onClicked: {
                                if (modelData.locked) {
                                    locationDialog.notice = qsTr("%1 needs Tomato VPN Premium. Choose a free country or link a Premium account.").arg(modelData.name)
                                } else {
                                    const code = modelData.code
                                    locationDialog.notice = ""
                                    locationDialog.close()
                                    backend.setCountry(code)
                                }
                            }
                            background: Rectangle {
                                radius: 12
                                color: pickButton.modelData.selected
                                       ? Qt.rgba(win.accentBlue.r, win.accentBlue.g, win.accentBlue.b, 0.17)
                                       : (pickButton.hovered ? win.panelHover : win.innerColor)
                                border.width: pickButton.modelData.selected ? 1.5 : 1
                                border.color: pickButton.modelData.selected ? win.accentBlue : win.borderColor
                                opacity: pickButton.modelData.locked ? 0.8 : 1.0
                            }
                            contentItem: Item {
                                ColumnLayout {
                                    anchors.fill: parent
                                    anchors.leftMargin: 11
                                    anchors.rightMargin: 10
                                    anchors.topMargin: 9
                                    anchors.bottomMargin: 8
                                    spacing: 4
                                    RowLayout {
                                        Layout.fillWidth: true
                                        spacing: 8
                                        FlagImage {
                                            code: pickButton.modelData.code
                                            flagWidth: 32
                                        }
                                        Label {
                                            text: pickButton.modelData.code
                                            font.pixelSize: 12
                                            font.bold: true
                                            color: pickButton.modelData.selected ? win.accentCyan : win.textColor
                                        }
                                        Label {
                                            Layout.fillWidth: true
                                            text: pickButton.modelData.name
                                            font.pixelSize: 11
                                            color: win.textColor
                                            elide: Text.ElideRight
                                        }
                                    }
                                    RowLayout {
                                        Layout.fillWidth: true
                                        spacing: 6
                                        Label {
                                            visible: pickButton.modelData.locked
                                            text: qsTr("Premium")
                                            font.pixelSize: 9
                                            font.bold: true
                                            color: win.accentYellow
                                        }
                                        Label {
                                            visible: !pickButton.modelData.locked
                                            text: qsTr("Free")
                                            font.pixelSize: 9
                                            color: win.mutedColor
                                        }
                                        Label {
                                            visible: pickButton.modelData.busy
                                            text: qsTr("Busy")
                                            font.pixelSize: 9
                                            color: win.accentRed
                                        }
                                        Label {
                                            visible: pickButton.modelData.slow
                                            text: qsTr("Slow")
                                            font.pixelSize: 9
                                            color: win.accentYellow
                                        }
                                        Item { Layout.fillWidth: true }
                                        ZbIcon {
                                            visible: pickButton.modelData.selected
                                            iconName: "check"
                                            px: 14
                                            color: win.accentCyan
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Label {
                objectName: "locationNotice"
                visible: text.length > 0
                Layout.fillWidth: true
                text: locationDialog.notice
                wrapMode: Text.Wrap
                font.pixelSize: 11
                color: win.accentYellow
            }
        }
    }

    // -----------------------------------------------------------------------
    // Account and device dialog
    Popup {
        id: accountDialog
        objectName: "accountDialog"
        anchors.centerIn: Overlay.overlay
        modal: true
        focus: true
        width: Math.min(win.width - 48, 620)
        height: Math.min(win.height - 72, Math.max(220, accountContent.implicitHeight + 48))
        padding: 22
        closePolicy: Popup.CloseOnEscape
        Overlay.modal: Rectangle { color: win.overlayColor }
        background: Rectangle {
            radius: 22
            gradient: Gradient {
                GradientStop { position: 0.0; color: "#241014" }
                GradientStop { position: 1.0; color: "#100709" }
            }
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
                    // Keep the close button clear of the ScrollView's overlay
                    // scrollbar so the whole button receives clicks.
                    Layout.leftMargin: win.rightToLeft ? 20 : 0
                    Layout.rightMargin: win.rightToLeft ? 0 : 20
                    spacing: 10
                    Rectangle {
                        width: 38
                        height: 38
                        radius: 12
                        color: win.accentTint
                        border.width: 1
                        border.color: win.borderColor
                        ZbIcon {
                            anchors.centerIn: parent
                            iconName: "user"
                            px: 20
                            color: win.accentCyan
                        }
                    }
                    Label {
                        Layout.fillWidth: true
                        text: backend.signedIn ? qsTr("Account and device") : qsTr("Connect this device")
                        font.pixelSize: 19
                        font.bold: true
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
                        Accessible.name: qsTr("Close")
                        onClicked: accountDialog.close()
                    }
                }

                RowLayout {
                    Layout.fillWidth: true
                    visible: backend.busy
                    spacing: 10
                    BusyIndicator {
                        running: backend.busy
                        implicitWidth: 26
                        implicitHeight: 26
                    }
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
                    color: win.accentRed
                    font.pixelSize: 12
                    wrapMode: Text.Wrap
                }

                // Not signed in yet: register this app's own device.
                ColumnLayout {
                    visible: !backend.signedIn
                    Layout.fillWidth: true
                    spacing: 12

                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: registerInfo.implicitHeight + 28
                        radius: 14
                        color: win.innerColor
                        border.width: 1
                        border.color: win.borderColor
                        RowLayout {
                            id: registerInfo
                            anchors.fill: parent
                            anchors.margins: 14
                            spacing: 10
                            ZbIcon {
                                Layout.alignment: Qt.AlignTop
                                iconName: "shield-lock"
                                px: 20
                                color: win.accentCyan
                            }
                            Label {
                                Layout.fillWidth: true
                                text: qsTr("Tomato VPN gives every installation a free device token. Register this device to get its own session, refreshed automatically. No browser, Chrome profile or linked account is needed.")
                                wrapMode: Text.Wrap
                                font.pixelSize: 12
                                color: win.mutedColor
                            }
                        }
                    }

                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 8
                        Button {
                            id: registerButton
                            objectName: "registerButton"
                            text: qsTr("Register this device")
                            highlighted: true
                            enabled: !backend.busy
                            focusPolicy: Qt.NoFocus
                            implicitHeight: 42
                            leftPadding: 16
                            rightPadding: 16
                            topPadding: 0
                            bottomPadding: 0
                            onClicked: backend.registerWithPuzzle()
                            background: Rectangle {
                                radius: 12
                                gradient: Gradient {
                                    GradientStop { position: 0.0; color: registerButton.enabled ? win.accentBlue : "#4A2A30" }
                                    GradientStop { position: 1.0; color: registerButton.enabled ? "#D92B3A" : "#2E181D" }
                                }
                                opacity: registerButton.down ? 0.85 : 1.0
                            }
                            contentItem: RowLayout {
                                spacing: 7
                                ZbIcon { iconName: "user-plus"; px: 16; color: "#ffffff" }
                                Label {
                                    text: registerButton.text
                                    font.pixelSize: 12
                                    font.bold: true
                                    color: "#ffffff"
                                }
                            }
                        }
                        Button {
                            id: humanCheckButton
                            objectName: "humanCheckButton"
                            text: qsTr("Verify I'm human")
                            enabled: !backend.busy && backend.humanCheckAvailable
                            focusPolicy: Qt.NoFocus
                            implicitHeight: 42
                            leftPadding: 14
                            rightPadding: 14
                            topPadding: 0
                            bottomPadding: 0
                            onClicked: win.openHumanCheck()
                            background: Rectangle {
                                radius: 12
                                color: humanCheckButton.hovered && humanCheckButton.enabled ? win.panelHover : win.panelAlt
                                border.width: 1
                                border.color: win.borderColor
                                opacity: humanCheckButton.enabled ? 1.0 : 0.5
                            }
                            contentItem: RowLayout {
                                spacing: 7
                                ZbIcon { iconName: "badge-check"; px: 16; color: win.accentCyan }
                                Label {
                                    text: humanCheckButton.text
                                    font.pixelSize: 12
                                    font.bold: true
                                    color: win.textColor
                                }
                            }
                        }
                        Item { Layout.fillWidth: true }
                    }

                    Label {
                        visible: !backend.humanCheckAvailable
                        Layout.fillWidth: true
                        text: qsTr("The human check needs Qt WebEngine, which is not installed.")
                        wrapMode: Text.Wrap
                        font.pixelSize: 11
                        color: win.mutedColor
                    }
                }

                // Signed in: device details, link code, sign-out.
                ColumnLayout {
                    visible: backend.signedIn
                    Layout.fillWidth: true
                    spacing: 10

                    Rectangle {
                        Layout.fillWidth: true
                        implicitHeight: deviceGrid.implicitHeight + 28
                        radius: 14
                        color: win.innerColor
                        border.width: 1
                        border.color: win.borderColor
                        GridLayout {
                            id: deviceGrid
                            anchors.fill: parent
                            anchors.margins: 14
                            columns: 2
                            columnSpacing: 14
                            rowSpacing: 7

                            Label { text: qsTr("Plan"); font.pixelSize: 12; color: win.mutedColor }
                            Label { text: backend.planLabel; font.pixelSize: 12; font.bold: true; color: win.textColor }

                            Label { text: qsTr("Device"); font.pixelSize: 12; color: win.mutedColor }
                            Label { Layout.fillWidth: true; text: backend.deviceId; font.pixelSize: 12; color: win.textColor; elide: Text.ElideMiddle }

                            Label { text: qsTr("Source"); font.pixelSize: 12; color: win.mutedColor }
                            Label {
                                Layout.fillWidth: true
                                text: qsTr("Registered by this app")
                                font.pixelSize: 12
                                color: win.textColor
                                elide: Text.ElideRight
                            }

                            Label { text: qsTr("Account"); font.pixelSize: 12; color: win.mutedColor }
                            Label {
                                Layout.fillWidth: true
                                text: backend.accountEmail.length > 0 ? backend.accountEmail : qsTr("Not linked")
                                font.pixelSize: 12
                                color: win.textColor
                                elide: Text.ElideRight
                            }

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
                            text: qsTr("Link account or Premium")
                            enabled: !backend.linkBusy
                            tone: win.accentCyan
                            fillColor: win.accentTint
                            lineColor: win.borderStrong
                            hoverColor: win.panelHover
                            onClicked: backend.requestLinkCode()
                        }
                        Button {
                            id: openLinkButton
                            objectName: "openLinkButton"
                            visible: backend.hasLink
                            text: qsTr("Open sign-in page")
                            focusPolicy: Qt.NoFocus
                            implicitHeight: 34
                            leftPadding: 12
                            rightPadding: 12
                            topPadding: 0
                            bottomPadding: 0
                            background: Rectangle {
                                radius: 10
                                color: openLinkButton.down ? Qt.darker(win.accentBlue, 1.15) : win.accentBlue
                            }
                            contentItem: Label {
                                text: openLinkButton.text
                                font.pixelSize: 12
                                font.bold: true
                                color: win.onAccent
                                horizontalAlignment: Text.AlignHCenter
                                verticalAlignment: Text.AlignVCenter
                            }
                            onClicked: backend.openLinkUrl()
                        }
                        SoftButton {
                            id: copyLinkButton
                            objectName: "copyLinkButton"
                            visible: backend.hasLink
                            text: qsTr("Copy code")
                            tone: win.textColor
                            fillColor: win.panelAlt
                            lineColor: win.borderColor
                            hoverColor: win.panelHover
                            onClicked: backend.copyText(backend.linkCode)
                        }
                        Item { Layout.fillWidth: true }
                    }

                    Rectangle {
                        visible: backend.hasLink
                        Layout.fillWidth: true
                        implicitHeight: 68
                        radius: 14
                        color: win.accentTint
                        border.width: 1
                        border.color: win.borderStrong
                        RowLayout {
                            anchors.fill: parent
                            anchors.leftMargin: 16
                            anchors.rightMargin: 16
                            spacing: 10
                            ZbIcon { iconName: "key"; px: 20; color: win.accentCyan }
                            ColumnLayout {
                                Layout.fillWidth: true
                                spacing: 0
                                Label {
                                    objectName: "linkCode"
                                    text: backend.linkCode
                                    font.pixelSize: 22
                                    font.bold: true
                                    color: win.accentBlue
                                    font.letterSpacing: 2
                                }
                            }
                            Label {
                                text: backend.linkExpiryText
                                font.pixelSize: 11
                                color: win.mutedColor
                                Layout.alignment: Qt.AlignBottom
                            }
                        }
                    }

                    Label {
                        Layout.fillWidth: true
                        text: qsTr("Sign in with the code to connect an account or activate Premium on this device.")
                        wrapMode: Text.Wrap
                        font.pixelSize: 11
                        color: win.mutedColor
                    }

                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 8
                        SoftButton {
                            objectName: "refreshStatusButton"
                            text: qsTr("Refresh status")
                            tone: win.textColor
                            fillColor: win.panelAlt
                            lineColor: win.borderColor
                            hoverColor: win.panelHover
                            onClicked: backend.refreshStatus()
                        }
                        Item { Layout.fillWidth: true }
                        Button {
                            id: signOutButton
                            objectName: "signOutButton"
                            text: qsTr("Sign out")
                            focusPolicy: Qt.NoFocus
                            implicitHeight: 34
                            leftPadding: 12
                            rightPadding: 12
                            topPadding: 0
                            bottomPadding: 0
                            background: Rectangle {
                                radius: 10
                                color: signOutButton.hovered ? win.redTint : "transparent"
                                border.width: 1
                                border.color: signOutButton.hovered ? win.accentRed : "transparent"
                            }
                            contentItem: RowLayout {
                                spacing: 6
                                ZbIcon { iconName: "logout"; px: 14; color: win.accentRed }
                                Label {
                                    text: signOutButton.text
                                    font.pixelSize: 12
                                    font.bold: true
                                    color: win.accentRed
                                }
                            }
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

    // -----------------------------------------------------------------------
    // Settings dialog
    Popup {
        id: settingsDialog
        objectName: "settingsDialog"
        anchors.centerIn: Overlay.overlay
        modal: true
        focus: true
        width: Math.min(win.width - 32, 720)
        height: Math.min(win.height - 32, 680)
        padding: 20
        closePolicy: Popup.CloseOnEscape
        Overlay.modal: Rectangle { color: win.overlayColor }
        background: Rectangle {
            color: win.bgNavy
            border.color: win.accentBlue
            border.width: 1
            radius: win.cardRadius
        }

        contentItem: ColumnLayout {
            LayoutMirroring.enabled: win.rightToLeft
            LayoutMirroring.childrenInherit: true
            spacing: 12

            RowLayout {
                Layout.fillWidth: true
                spacing: 8
                Label {
                    Layout.fillWidth: true
                    text: qsTr("Settings")
                    font.pixelSize: 18
                    font.bold: true
                    color: win.textColor
                }
                Button {
                    id: settingsDoneButton
                    objectName: "settingsDoneButton"
                    text: qsTr("Done")
                    flat: true
                    focusPolicy: Qt.NoFocus
                    onClicked: settingsDialog.close()
                }
            }

            ScrollView {
                id: settingsScroll
                Layout.fillWidth: true
                Layout.fillHeight: true
                clip: true
                contentWidth: availableWidth
                ScrollBar.horizontal.policy: ScrollBar.AlwaysOff
                ScrollBar.vertical: ScrollBar {
                    policy: ScrollBar.AsNeeded
                    contentItem: Rectangle {
                        implicitWidth: 6
                        radius: 3
                        color: win.mutedColor
                        opacity: 0.65
                    }
                    background: Item {}
                }

                ColumnLayout {
                    id: settingsContent
                    width: settingsScroll.availableWidth
                    spacing: 10

                // -----------------------------------------------------------
                // Connection method
                Label {
                    text: qsTr("Connection method")
                    font.pixelSize: 13
                    font.bold: true
                    color: win.textColor
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 8

                    Repeater {
                        model: [
                            { key: "proxy", objectName: "proxyModeButton", label: qsTr("Proxy server") },
                            { key: "system-proxy", objectName: "systemProxyModeButton", label: qsTr("System proxy") },
                            { key: "tun", objectName: "tunModeButton", label: qsTr("System tunnel") }
                        ]
                        delegate: Button {
                            id: settingsMethodButton
                            required property var modelData
                            objectName: modelData.objectName
                            text: modelData.label
                            Layout.fillWidth: true
                            implicitHeight: 38
                            highlighted: backend.connectionMethod === modelData.key
                            focusPolicy: Qt.NoFocus
                            onClicked: backend.setConnectionMethod(modelData.key)
                            background: Rectangle {
                                radius: 9
                                color: settingsMethodButton.highlighted
                                       ? win.accentTint
                                       : (settingsMethodButton.hovered ? Qt.rgba(win.textColor.r, win.textColor.g, win.textColor.b, 0.06)
                                                                       : win.innerColor)
                                border.width: settingsMethodButton.highlighted ? 2 : 1
                                border.color: settingsMethodButton.highlighted ? win.accentBlue : win.borderColor
                            }
                            contentItem: Label {
                                text: settingsMethodButton.text
                                font.pixelSize: 12
                                font.bold: settingsMethodButton.highlighted
                                color: settingsMethodButton.highlighted ? win.accentBlue : win.textColor
                                horizontalAlignment: Text.AlignHCenter
                                verticalAlignment: Text.AlignVCenter
                            }
                        }
                    }
                }

                Label {
                    Layout.fillWidth: true
                    text: qsTr("Proxy server opens local HTTP and SOCKS5 proxies for apps you configure. System proxy also points this computer's proxy settings at them. System tunnel routes all traffic through a TUN device and asks for administrator rights.")
                    wrapMode: Text.Wrap
                    font.pixelSize: 11
                    color: win.mutedColor
                }

                ColumnLayout {
                    Layout.fillWidth: true
                    visible: backend.connectionMethod !== "tun"
                    spacing: 8

                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 10

                        Label {
                            text: qsTr("HTTP port")
                            font.pixelSize: 12
                            color: win.textColor
                        }
                        TextField {
                            id: portField
                            objectName: "portField"
                            implicitWidth: 96
                            text: backend.configuredProxyPort
                            validator: IntValidator { bottom: 1024; top: 65535 }
                            inputMethodHints: Qt.ImhDigitsOnly
                            onEditingFinished: backend.setConfiguredProxyPort(parseInt(text))
                        }
                        Label {
                            text: qsTr("SOCKS5 port")
                            font.pixelSize: 12
                            color: win.textColor
                        }
                        TextField {
                            id: socksPortField
                            objectName: "socksPortField"
                            implicitWidth: 96
                            text: backend.configuredSocksPort
                            validator: IntValidator { bottom: 1024; top: 65535 }
                            inputMethodHints: Qt.ImhDigitsOnly
                            onEditingFinished: backend.setConfiguredSocksPort(parseInt(text))
                        }
                        Item { Layout.fillWidth: true }
                    }

                    Label {
                        visible: backend.connected && backend.localProxyAddress.length > 0 && backend.localSocksAddress.length > 0
                        text: qsTr("Listening on HTTP %1 and SOCKS5 %2").arg(backend.localProxyAddress).arg(backend.localSocksAddress)
                        font.pixelSize: 11
                        color: win.mutedColor
                    }
                }

                Label {
                    visible: backend.connectionMethod === "system-proxy"
                    Layout.fillWidth: true
                    text: qsTr("Works with GNOME-compatible desktops, Linux desktop sessions, macOS network services and Windows. Restart open apps after toggling it. On desktops without a system proxy setting, use System tunnel or point apps at the local address.")
                    wrapMode: Text.Wrap
                    font.pixelSize: 11
                    color: win.mutedColor
                }

                Rectangle {
                    Layout.fillWidth: true
                    height: 1
                    color: win.borderColor
                    Layout.topMargin: 2
                }

                // -----------------------------------------------------------
                // VPN features
                Label {
                    text: qsTr("VPN features")
                    font.pixelSize: 13
                    font.bold: true
                    color: win.textColor
                }

                Label {
                    text: qsTr("Upstream VPN")
                    font.pixelSize: 12
                    color: win.textColor
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 8
                    TextField {
                        id: upstreamField
                        objectName: "upstreamField"
                        Layout.fillWidth: true
                        placeholderText: "socks5://127.0.0.1:1080"
                        text: backend.upstreamProxy
                        font.pixelSize: 12
                        onEditingFinished: backend.setUpstreamProxy(text)
                    }
                    Button {
                        objectName: "applyUpstreamButton"
                        text: qsTr("Apply")
                        flat: true
                        focusPolicy: Qt.NoFocus
                        onClicked: backend.setUpstreamProxy(upstreamField.text)
                    }
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 8
                    Button {
                        objectName: "torUpstreamButton"
                        text: qsTr("Tor (9050)")
                        flat: true
                        font.pixelSize: 11
                        focusPolicy: Qt.NoFocus
                        onClicked: {
                            upstreamField.text = "socks5://127.0.0.1:9050"
                            backend.setUpstreamProxy(upstreamField.text)
                        }
                    }
                    Button {
                        objectName: "clearUpstreamButton"
                        text: qsTr("Clear")
                        flat: true
                        font.pixelSize: 11
                        focusPolicy: Qt.NoFocus
                        onClicked: {
                            upstreamField.text = ""
                            backend.setUpstreamProxy("")
                        }
                    }
                    Item { Layout.fillWidth: true }
                }

                Label {
                    objectName: "upstreamStatus"
                    Layout.fillWidth: true
                    text: backend.upstreamProxyStatus
                    color: backend.upstreamProxyValid ? win.mutedColor : win.accentRed
                    wrapMode: Text.Wrap
                    font.pixelSize: 11
                }

                Label {
                    Layout.fillWidth: true
                    horizontalAlignment: Text.AlignLeft
                    text: qsTr("Chain Tomato VPN through your own VPN or proxy client. Supports socks5://, http:// and https:// with optional user:password@.")
                    wrapMode: Text.Wrap
                    font.pixelSize: 10
                    color: win.mutedColor
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 10
                    Label {
                        Layout.fillWidth: true
                        text: qsTr("Auto-connect on launch")
                        font.pixelSize: 12
                        color: win.textColor
                        wrapMode: Text.Wrap
                    }
                    Switch {
                        id: autoConnectSwitch
                        objectName: "autoConnectSwitch"
                        checked: backend.autoConnect
                        focusPolicy: Qt.NoFocus
                        onToggled: {
                            if (checked !== backend.autoConnect)
                                backend.setAutoConnect(checked)
                        }
                    }
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 10
                    Label {
                        Layout.fillWidth: true
                        text: qsTr("Block QUIC (UDP 443)")
                        font.pixelSize: 12
                        color: win.textColor
                        wrapMode: Text.Wrap
                    }
                    Switch {
                        id: blockQuicSwitch
                        objectName: "blockQuicSwitch"
                        checked: backend.blockQuic
                        focusPolicy: Qt.NoFocus
                        onToggled: {
                            if (checked !== backend.blockQuic)
                                backend.setBlockQuic(checked)
                        }
                    }
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 10
                    Label {
                        Layout.fillWidth: true
                        text: qsTr("Block IPv6")
                        font.pixelSize: 12
                        color: win.textColor
                        wrapMode: Text.Wrap
                    }
                    Switch {
                        id: blockIpv6Switch
                        objectName: "blockIpv6Switch"
                        checked: backend.blockIpv6
                        focusPolicy: Qt.NoFocus
                        onToggled: {
                            if (checked !== backend.blockIpv6)
                                backend.setBlockIpv6(checked)
                        }
                    }
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 6

                    Label {
                        Layout.fillWidth: true
                        text: qsTr("VPN DNS")
                        font.pixelSize: 12
                        color: win.textColor
                    }
                    Repeater {
                        model: [
                            { key: "cloudflare", label: "Cloudflare" },
                            { key: "google", label: "Google" },
                            { key: "quad9", label: "Quad9" },
                            { key: "adguard", label: "AdGuard" }
                        ]
                        delegate: Button {
                            id: dnsButton
                            required property var modelData
                            objectName: "dns_" + modelData.key
                            text: modelData.label
                            highlighted: backend.dnsProvider === modelData.key
                            implicitHeight: 30
                            topPadding: 0
                            bottomPadding: 0
                            leftPadding: 8
                            rightPadding: 8
                            font.pixelSize: 11
                            focusPolicy: Qt.NoFocus
                            onClicked: backend.setDnsProvider(modelData.key)
                            background: Rectangle {
                                radius: 8
                                color: dnsButton.highlighted ? win.accentTint
                                       : (dnsButton.hovered ? Qt.rgba(win.textColor.r, win.textColor.g, win.textColor.b, 0.06)
                                                            : win.innerColor)
                                border.width: dnsButton.highlighted ? 2 : 1
                                border.color: dnsButton.highlighted ? win.accentBlue : win.borderColor
                            }
                            contentItem: Label {
                                text: dnsButton.text
                                font: dnsButton.font
                                color: dnsButton.highlighted ? win.accentBlue : win.textColor
                                horizontalAlignment: Text.AlignHCenter
                                verticalAlignment: Text.AlignVCenter
                            }
                        }
                    }
                }

                Label {
                    Layout.fillWidth: true
                    text: qsTr("Used in System tunnel mode to resolve names through the VPN.")
                    wrapMode: Text.Wrap
                    font.pixelSize: 10
                    color: win.mutedColor
                }

                Label {
                    text: qsTr("Split tunneling bypass list")
                    font.pixelSize: 12
                    color: win.textColor
                }

                TextArea {
                    id: bypassField
                    objectName: "bypassField"
                    Layout.fillWidth: true
                    Layout.preferredHeight: 62
                    placeholderText: qsTr("example.com, *.local, 192.168.0.0/16")
                    text: backend.bypassList
                    wrapMode: TextArea.Wrap
                    font.pixelSize: 12
                    color: win.textColor
                    placeholderTextColor: win.mutedColor
                    background: Rectangle {
                        color: win.innerColor
                        border.color: win.borderColor
                        border.width: 1
                        radius: 8
                    }
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 8
                    Button {
                        objectName: "applyBypassButton"
                        text: qsTr("Apply")
                        flat: true
                        focusPolicy: Qt.NoFocus
                        onClicked: backend.setBypassList(bypassField.text)
                    }
                    Button {
                        objectName: "clearBypassButton"
                        text: qsTr("Clear")
                        flat: true
                        focusPolicy: Qt.NoFocus
                        onClicked: {
                            bypassField.text = ""
                            backend.setBypassList("")
                        }
                    }
                    Label {
                        objectName: "bypassStatus"
                        Layout.fillWidth: true
                        horizontalAlignment: Text.AlignRight
                        text: backend.bypassStatus
                        font.pixelSize: 11
                        color: win.mutedColor
                        wrapMode: Text.Wrap
                    }
                }

                Label {
                    Layout.fillWidth: true
                    text: qsTr("Matching domains and IP ranges connect directly, outside the VPN.")
                    wrapMode: Text.Wrap
                    font.pixelSize: 10
                    color: win.mutedColor
                }

                Rectangle {
                    Layout.fillWidth: true
                    height: 1
                    color: win.borderColor
                    Layout.topMargin: 2
                }

                // -----------------------------------------------------------
                // Startup and recovery
                Label {
                    text: qsTr("Startup and recovery")
                    font.pixelSize: 13
                    font.bold: true
                    color: win.textColor
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 10
                    Label {
                        Layout.fillWidth: true
                        text: qsTr("Start Tomato VPN at login")
                        font.pixelSize: 12
                        color: win.textColor
                        wrapMode: Text.Wrap
                    }
                    Switch {
                        id: autoStartSwitch
                        objectName: "autoStartSwitch"
                        checked: backend.autoStart
                        focusPolicy: Qt.NoFocus
                        onToggled: {
                            if (checked !== backend.autoStart)
                                backend.setAutoStart(checked)
                        }
                    }
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 10
                    Label {
                        Layout.fillWidth: true
                        text: qsTr("Reconnect automatically if the tunnel drops")
                        font.pixelSize: 12
                        color: win.textColor
                        wrapMode: Text.Wrap
                    }
                    Switch {
                        id: autoReconnectSwitch
                        objectName: "autoReconnectSwitch"
                        checked: backend.autoReconnect
                        focusPolicy: Qt.NoFocus
                        onToggled: {
                            if (checked !== backend.autoReconnect)
                                backend.setAutoReconnect(checked)
                        }
                    }
                }

                Rectangle {
                    Layout.fillWidth: true
                    height: 1
                    color: win.borderColor
                    Layout.topMargin: 2
                }

                // -----------------------------------------------------------
                // Language
                Label {
                    text: qsTr("Language")
                    font.pixelSize: 13
                    font.bold: true
                    color: win.textColor
                }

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
                        delegate: Button {
                            id: languageButton
                            required property var modelData
                            readonly property bool active: modelData.key === "system"
                                                         ? translator.preference.length === 0
                                                         : translator.preference === modelData.key
                            objectName: "language_" + modelData.key
                            Layout.fillWidth: true
                            Layout.minimumWidth: 0
                            implicitHeight: 34
                            text: modelData.label
                            highlighted: active
                            focusPolicy: Qt.NoFocus
                            onClicked: translator.setLanguage(modelData.key)
                            background: Rectangle {
                                radius: 8
                                color: languageButton.highlighted ? win.accentTint
                                       : (languageButton.hovered ? win.panelHover : win.innerColor)
                                border.width: languageButton.highlighted ? 2 : 1
                                border.color: languageButton.highlighted ? win.accentBlue : win.borderColor
                            }
                            contentItem: Label {
                                Layout.fillWidth: true
                                text: languageButton.text
                                font.pixelSize: 12
                                font.bold: languageButton.highlighted
                                color: languageButton.highlighted ? win.accentBlue : win.textColor
                                horizontalAlignment: Text.AlignHCenter
                                verticalAlignment: Text.AlignVCenter
                                elide: Text.ElideRight
                            }
                        }
                    }
                }

                Label {
                    Layout.fillWidth: true
                    text: qsTr("Choose the app language. Right-to-left languages mirror the layout.")
                    wrapMode: Text.Wrap
                    font.pixelSize: 10
                    color: win.mutedColor
                }

                Rectangle {
                    Layout.fillWidth: true
                    height: 1
                    color: win.borderColor
                    Layout.topMargin: 2
                }

                // -----------------------------------------------------------
                // System tunnel tuning
                Label {
                    text: qsTr("System tunnel tuning")
                    font.pixelSize: 13
                    font.bold: true
                    color: win.textColor
                }

                Label {
                    text: qsTr("TUN stack")
                    font.pixelSize: 12
                    color: win.textColor
                }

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
                        delegate: Button {
                            id: stackButton
                            required property var modelData
                            objectName: "stack_" + modelData.key
                            Layout.fillWidth: true
                            implicitHeight: 32
                            text: modelData.label
                            highlighted: backend.tunStack === modelData.key
                            focusPolicy: Qt.NoFocus
                            onClicked: backend.setTunStack(modelData.key)
                            background: Rectangle {
                                radius: 8
                                color: stackButton.highlighted ? win.accentTint
                                       : (stackButton.hovered ? win.panelHover : win.innerColor)
                                border.width: stackButton.highlighted ? 2 : 1
                                border.color: stackButton.highlighted ? win.accentBlue : win.borderColor
                            }
                            contentItem: Label {
                                text: stackButton.text
                                font.pixelSize: 11
                                font.bold: stackButton.highlighted
                                color: stackButton.highlighted ? win.accentBlue : win.textColor
                                horizontalAlignment: Text.AlignHCenter
                                verticalAlignment: Text.AlignVCenter
                            }
                        }
                    }
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 10
                    Label {
                        text: qsTr("Interface MTU")
                        font.pixelSize: 12
                        color: win.textColor
                    }
                    TextField {
                        id: tunMtuField
                        objectName: "tunMtuField"
                        implicitWidth: 90
                        text: backend.tunMtu
                        validator: IntValidator { bottom: 1280; top: 1500 }
                        inputMethodHints: Qt.ImhDigitsOnly
                        onEditingFinished: backend.setTunMtu(parseInt(text))
                    }
                    Label {
                        text: qsTr("Connect timeout (s)")
                        font.pixelSize: 12
                        color: win.textColor
                    }
                    TextField {
                        id: connectTimeoutField
                        objectName: "connectTimeoutField"
                        implicitWidth: 80
                        text: backend.connectTimeoutSec
                        validator: IntValidator { bottom: 5; top: 60 }
                        inputMethodHints: Qt.ImhDigitsOnly
                        onEditingFinished: backend.setConnectTimeoutSec(parseInt(text))
                    }
                    Item { Layout.fillWidth: true }
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 10
                    Label {
                        Layout.fillWidth: true
                        text: qsTr("Strict route in System tunnel")
                        font.pixelSize: 12
                        color: win.textColor
                        wrapMode: Text.Wrap
                    }
                    Switch {
                        id: strictRouteSwitch
                        objectName: "strictRouteSwitch"
                        checked: backend.tunStrictRoute
                        focusPolicy: Qt.NoFocus
                        onToggled: {
                            if (checked !== backend.tunStrictRoute)
                                backend.setTunStrictRoute(checked)
                        }
                    }
                }

                Label {
                    Layout.fillWidth: true
                    text: qsTr("Tunnel options are written to the generated sing-box config and apply while System tunnel is connected.")
                    wrapMode: Text.Wrap
                    font.pixelSize: 10
                    color: win.mutedColor
                }

                Rectangle {
                    Layout.fillWidth: true
                    height: 1
                    color: win.borderColor
                    Layout.topMargin: 2
                }

                // -----------------------------------------------------------
                // Engine
                Label {
                    text: qsTr("sing-box")
                    font.pixelSize: 13
                    font.bold: true
                    color: win.textColor
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 8

                    TextField {
                        id: singBoxField
                        objectName: "singBoxField"
                        Layout.fillWidth: true
                        placeholderText: "/usr/bin/sing-box"
                        text: backend.singBoxPath
                        font.pixelSize: 12
                        onEditingFinished: backend.setSingBoxPath(text)
                    }
                    Button {
                        id: applySingBoxButton
                        objectName: "applySingBoxButton"
                        text: qsTr("Apply")
                        flat: true
                        focusPolicy: Qt.NoFocus
                        onClicked: backend.setSingBoxPath(singBoxField.text)
                    }
                    Button {
                        id: autoSingBoxButton
                        objectName: "autoSingBoxButton"
                        text: qsTr("Auto")
                        flat: true
                        focusPolicy: Qt.NoFocus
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
                    color: backend.singBoxAvailable ? win.mutedColor : win.accentRed
                    wrapMode: Text.Wrap
                    font.pixelSize: 11
                }

                Label {
                    Layout.fillWidth: true
                    text: qsTr("Tomato VPN Desktop runs sing-box as a local engine and talks to Tomato VPN's device API directly. No browser, Chrome profile or linked account is required.")
                    wrapMode: Text.Wrap
                    font.pixelSize: 11
                    color: win.mutedColor
                }

                Rectangle {
                    Layout.fillWidth: true
                    height: 1
                    color: win.borderColor
                    Layout.topMargin: 2
                }

                // -----------------------------------------------------------
                // Updates
                Label {
                    text: qsTr("Updates")
                    font.pixelSize: 13
                    font.bold: true
                    color: win.textColor
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: 10
                    ColumnLayout {
                        Layout.fillWidth: true
                        Layout.minimumWidth: 0
                        spacing: 3
                        Label {
                            objectName: "updateCurrentVersion"
                            Layout.fillWidth: true
                            text: qsTr("Current version: %1").arg(backend.updateCurrentVersion)
                            font.pixelSize: 12
                            color: win.textColor
                        }
                        Label {
                            objectName: "updateSettingsStatus"
                            Layout.fillWidth: true
                            visible: text.length > 0
                            text: backend.updateStatusText
                            wrapMode: Text.Wrap
                            font.pixelSize: 11
                            color: backend.updateStatus === "error" ? win.accentRed : win.mutedColor
                        }
                    }
                    SoftButton {
                        objectName: "checkUpdatesButton"
                        text: qsTr("Check for updates")
                        enabled: backend.updateStatus !== "checking" && backend.updateStatus !== "downloading"
                        onClicked: backend.checkForUpdates()
                    }
                    SoftButton {
                        objectName: "installUpdateButton"
                        visible: backend.updateReady
                        text: qsTr("Restart and update")
                        tone: win.accentCyan
                        fillColor: win.accentTint
                        lineColor: win.borderStrong
                        hoverColor: win.panelHover
                        onClicked: backend.applyUpdate()
                    }
                }

                Label {
                    Layout.fillWidth: true
                    text: qsTr("Tomato VPN checks GitHub Releases on every launch and downloads the latest version automatically.")
                    wrapMode: Text.Wrap
                    font.pixelSize: 10
                    color: win.mutedColor
                }
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Engine logs
    Popup {
        id: logDialog
        objectName: "logDialog"
        anchors.centerIn: Overlay.overlay
        modal: true
        focus: true
        width: Math.min(win.width - 48, 720)
        height: Math.min(win.height - 72, 520)
        padding: 20
        closePolicy: Popup.CloseOnEscape
        Overlay.modal: Rectangle { color: win.overlayColor }
        background: Rectangle {
            color: win.bgNavy
            border.color: win.accentBlue
            border.width: 1
            radius: win.cardRadius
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
                    font.pixelSize: 18
                    font.bold: true
                    color: win.textColor
                }
                Button {
                    objectName: "logCloseButton"
                    text: qsTr("Close")
                    flat: true
                    focusPolicy: Qt.NoFocus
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
                    font.family: "monospace"
                    font.pixelSize: 11
                    wrapMode: TextArea.Wrap
                    background: Rectangle {
                        color: win.bgDeep
                        border.color: win.borderColor
                        border.width: 1
                        radius: 10
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Human check dialog (Qt WebEngine popup; Windows uses the native WebView2
    // window in Backend.startHumanCheck()).
    Popup {
        id: humanPopup
        objectName: "humanPopup"
        anchors.centerIn: Overlay.overlay
        modal: true
        focus: true
        width: 460
        height: 340
        padding: 0
        closePolicy: Popup.CloseOnEscape
        Overlay.modal: Rectangle { color: win.overlayColor }
        background: Rectangle {
            color: win.bgNavy
            border.color: win.accentBlue
            border.width: 1
            radius: win.cardRadius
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
                anchors.margins: 24
                spacing: 12

                Label {
                    Layout.fillWidth: true
                    text: backend.humanCheckError.length > 0
                          ? qsTr("The human check could not start")
                          : qsTr("Human check is not available")
                    font.pixelSize: 17
                    font.bold: true
                    color: win.textColor
                }
                Label {
                    Layout.fillWidth: true
                    text: backend.humanCheckError.length > 0
                          ? backend.humanCheckError
                          : qsTr("This build has no Qt WebEngine. Install Qt WebEngine to register this device.")
                    wrapMode: Text.Wrap
                    font.pixelSize: 12
                    color: win.mutedColor
                }
                Item { Layout.fillHeight: true }
                RowLayout {
                    Layout.fillWidth: true
                    spacing: 8
                    Item { Layout.fillWidth: true }
                    Button {
                        objectName: "webView2DownloadButton"
                        visible: backend.nativeHumanCheck && backend.humanCheckError.length > 0
                        text: qsTr("Get WebView2 Runtime")
                        focusPolicy: Qt.NoFocus
                        onClicked: backend.openUrl("https://developer.microsoft.com/microsoft-edge/webview2/")
                    }
                    Button {
                        objectName: "humanRetryButton"
                        visible: backend.nativeHumanCheck && backend.humanCheckError.length > 0
                        text: qsTr("Try again")
                        focusPolicy: Qt.NoFocus
                        onClicked: {
                            humanPopup.close()
                            Qt.callLater(backend.startHumanCheck)
                        }
                    }
                    Button {
                        objectName: "humanCloseButton"
                        text: qsTr("Close")
                        focusPolicy: Qt.NoFocus
                        onClicked: humanPopup.close()
                    }
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Keyboard help
    Popup {
        id: help
        objectName: "help"
        anchors.centerIn: Overlay.overlay
        modal: true
        focus: true
        padding: 24
        closePolicy: Popup.CloseOnEscape
        Overlay.modal: Rectangle { color: win.overlayColor }
        background: Rectangle {
            color: win.bgNavy
            border.color: win.accentBlue
            border.width: 1
            radius: win.cardRadius
        }

        contentItem: ColumnLayout {
            LayoutMirroring.enabled: win.rightToLeft
            LayoutMirroring.childrenInherit: true
            spacing: 10

            Label {
                text: qsTr("Shortcuts")
                font.pixelSize: 16
                font.bold: true
                color: win.textColor
            }

            Repeater {
                model: [
                    { keys: "Space", action: qsTr("Connect or disconnect") },
                    { keys: "?", action: qsTr("Show or hide this help") },
                    { keys: "Ctrl+Q", action: qsTr("Quit") }
                ]
                delegate: RowLayout {
                    required property var modelData
                    spacing: 24
                    Label {
                        Layout.preferredWidth: 64
                        text: modelData.keys
                        color: win.accentBlue
                        font.bold: true
                    }
                    Label { text: modelData.action; color: win.textColor }
                }
            }

            Rectangle {
                Layout.fillWidth: true
                height: 1
                color: win.borderColor
                Layout.topMargin: 4
            }

            Label {
                Layout.fillWidth: true
                Layout.maximumWidth: 420
                horizontalAlignment: Text.AlignLeft
                text: qsTr("Tomato VPN routes traffic through a country of your choice. The device token belongs to this app; no browser, Chrome profile or linked account is needed. A linked account and Premium can be managed from Account and device.")
                wrapMode: Text.Wrap
                font.pixelSize: 12
                color: win.mutedColor
            }
        }
    }
}
