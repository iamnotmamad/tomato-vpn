import QtQuick
import QtQuick.Controls
import QtQuick.Controls.impl
import QtQuick.Layouts
import QtWebEngine

// Loaded only when the user needs Cloudflare's human check. It renders the
// Turnstile widget on zoneblade.com's own origin (the same site key the
// extension uses) and hands the token back to the backend.
Item {
    id: root

    signal tokenFound(string token)
    signal cancelled()

    property string phase: "loading" // loading | checking | interactive | token | error
    property string errorText: ""
    property string statusText: qsTr("Loading the human check…")
    property bool handedOff: false
    // Captcha route chain for unstable networks, evidence order. WARP/MASQUE
    // failed on the user's network and the bootstrap relay is not deployed,
    // so neither is claimed as an active route.
    property var routeNames: ["مستقیم", "مستقیم با کش تازه", "SNI حروف‌قاطی", "اسکریپت کپچا با کش تازه"]
    property int routeIndex: 0
    property var triedRoutes: []

    function routeUrl() {
        if (routeIndex === 1)
            return "https://zoneblade.com/human-check?theme=dark&fresh=" + Date.now()
        if (routeIndex === 2)
            return "https://ZoneBlade.Com/human-check?theme=dark"
        return "https://zoneblade.com/human-check?theme=dark"
    }
    function scriptUrl() {
        if (routeIndex === 2)
            return "https://Challenges.Cloudflare.Com/turnstile/v0/api.js?render=explicit"
        if (routeIndex === 3)
            return "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit&fresh=" + Date.now()
        return "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit"
    }
    function startRoute(index) {
        routeIndex = Math.max(0, Math.min(index, routeNames.length - 1))
        var route = routeNames[routeIndex]
        if (triedRoutes.indexOf(route) < 0)
            triedRoutes = triedRoutes.concat([route])
        console.log("در حال استفاده از راه " + route + " برای وصل شدن به سرویس کپچا")
        phase = "loading"
        errorText = ""
        statusText = qsTr("Trying route %1 to reach the captcha service…").arg(route)
        routeDeadline.restart()
        view.url = routeUrl()
    }
    function failRoute(message) {
        if (handedOff)
            return
        console.log("نتیجه راه " + routeNames[routeIndex] + " برای سرویس کپچا: خطا")
        routeDeadline.stop()
        if (routeIndex < routeNames.length - 1) {
            startRoute(routeIndex + 1)
        } else {
            phase = "error"
            errorText = message + "\n" + qsTr("Routes tried: %1").arg(triedRoutes.join("، "))
        }
    }
    property bool rightToLeft: Qt.application.layoutDirection === Qt.RightToLeft

    readonly property color bgColor: "#100709"
    readonly property color cardColor: "#1B0D11"
    readonly property color panelColor: "#261217"
    readonly property color innerColor: "#150A0D"
    readonly property color accentColor: "#FF4B4B"
    readonly property color softColor: "#FF8C7D"
    readonly property color dangerColor: "#FF6B75"
    readonly property color textColor: "#FFF4F2"
    readonly property color mutedColor: "#C99BA0"
    readonly property color faintColor: "#8E6C70"
    readonly property color borderColor: "#3A2026"

    LayoutMirroring.enabled: rightToLeft
    LayoutMirroring.childrenInherit: true

    function reloadCheck() {
        root.phase = "loading"
        root.errorText = ""
        root.statusText = qsTr("Loading the human check…")
        root.handedOff = false
        view.reload()
    }

    function injectCode() {
        var bg = "#100709";
        var wt = "dark";
        return `(function(bg, wt) {
            if (window.__zbInjected) return;
            window.__zbInjected = true;
            window.__zbHumanState = "checking";
            window.__zbHumanToken = "";
            window.__zbHumanError = "";
            try {
                document.documentElement.style.background = bg;
                if (document.body) document.body.style.background = bg;
                var main = document.querySelector("main");
                if (main) main.style.display = "none";
            } catch (e) {}
            var overlay = document.createElement("div");
            overlay.id = "__zbOverlay";
            overlay.style.cssText = "position:fixed;top:0;left:0;right:0;bottom:0;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:18px;background:" + bg + ";z-index:2147483647;";
            var brand = document.createElement("div");
            brand.textContent = "Tomato VPN";
            brand.style.cssText = "font-family:Vazirmatn,Segoe UI,system-ui,sans-serif;font-size:20px;font-weight:700;color:#FFF4F2;letter-spacing:0.3px;";
            var box = document.createElement("div");
            box.id = "__zbTurnstile";
            overlay.appendChild(brand);
            overlay.appendChild(box);
            document.body.appendChild(overlay);
            var widgetId = null;
            var retries = 0;
            function setError(code) {
                window.__zbHumanState = "error";
                window.__zbHumanError = "Cloudflare Turnstile could not verify this browser" +
                    (code ? " (" + code + ")." : ".");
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
                    if (widgetId !== null) {
                        try { window.turnstile.remove(widgetId); } catch (e) {}
                        widgetId = null;
                    }
                    box.innerHTML = "";
                    window.__zbHumanState = "checking";
                    window.__zbHumanToken = "";
                    window.__zbHumanError = "";
                    widgetId = window.turnstile.render(box, {
                        sitekey: "0x4AAAAAAFaX3dUK3SJwjAPF",
                        action: "register",
                        appearance: "interaction-only",
                        theme: wt,
                        retry: "never",
                        callback: function(token) {
                            if (token) {
                                window.__zbHumanState = "token";
                                window.__zbHumanToken = token;
                                window.__zbHumanError = "";
                            }
                        },
                        "error-callback": function(code) {
                            if (isRetryable(code) && retries < 3) {
                                retries += 1;
                                window.__zbHumanState = "checking";
                                window.__zbHumanError = "";
                                setTimeout(function() {
                                    try {
                                        if (widgetId !== null) window.turnstile.reset(widgetId);
                                        else render();
                                    } catch (e) { render(); }
                                }, 800 * retries);
                                return true;
                            }
                            setError(code);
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
                    setError(e && e.message ? e.message : "error");
                }
            }
            var s = document.createElement("script");
            s.src = root.scriptUrl();
            s.async = true;
            s.onload = function() { render(); };
            s.onerror = function() {
                window.__zbHumanState = "error";
                window.__zbHumanError = "Could not load Cloudflare Turnstile.";
            };
            var nonceEl = document.querySelector("script[nonce]");
            if (nonceEl && nonceEl.nonce) s.nonce = nonceEl.nonce;
            document.head.appendChild(s);
            setTimeout(function() {
                if (!window.turnstile && window.__zbHumanState !== "error") {
                    window.__zbHumanState = "error";
                    window.__zbHumanError = "The human check did not load in time.";
                }
            }, 20000);
        })(${JSON.stringify(bg)}, ${JSON.stringify(wt)});`;
    }

    Rectangle {
        anchors.fill: parent
        color: root.bgColor
    }

    // Header: shield tile, title, subtitle and close button.
    RowLayout {
        id: header
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.top: parent.top
        anchors.leftMargin: 18
        anchors.rightMargin: 18
        anchors.topMargin: 16
        spacing: 10

        Rectangle {
            id: titleTile
            Layout.preferredWidth: 42
            Layout.preferredHeight: 42
            Layout.alignment: Qt.AlignTop
            radius: 13
            color: root.cardColor
            border.width: 1
            border.color: root.borderColor
            ZbHumanIcon {
                anchors.centerIn: parent
                iconName: "shield-check"
                px: 23
                color: root.softColor
            }
        }

        ColumnLayout {
            Layout.fillWidth: true
            Layout.minimumWidth: 0
            spacing: 1
            Label {
                Layout.fillWidth: true
                text: qsTr("Security check")
                font.pixelSize: 23
                font.weight: Font.ExtraBold
                color: root.textColor
                elide: Text.ElideRight
            }
            RowLayout {
                Layout.fillWidth: true
                spacing: 6
                ZbHumanIcon {
                    iconName: "user"
                    px: 13
                    color: root.mutedColor
                }
                Label {
                    Layout.fillWidth: true
                    text: qsTr("Complete the check to continue")
                    font.pixelSize: 12
                    color: root.mutedColor
                    elide: Text.ElideRight
                }
            }
        }

        Button {
            id: closeButton
            objectName: "humanCancelButton"
            Layout.preferredWidth: 40
            Layout.preferredHeight: 40
            Layout.alignment: Qt.AlignTop
            focusPolicy: Qt.NoFocus
            onClicked: root.cancelled()
            Accessible.name: qsTr("Close")
            background: Rectangle {
                radius: 20
                color: root.cardColor
                border.width: 1
                border.color: root.borderColor
            }
            contentItem: Item {
                ZbHumanIcon {
                    anchors.centerIn: parent
                    iconName: "close"
                    px: 16
                    color: root.mutedColor
                }
            }
        }
    }

    // Centered body: loading spinner, Turnstile-style card and error card.
    ColumnLayout {
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.top: header.bottom
        anchors.topMargin: 26
        anchors.bottom: privacy.top
        anchors.bottomMargin: 18
        anchors.leftMargin: 24
        anchors.rightMargin: 24
        spacing: 20

        ColumnLayout {
            Layout.alignment: Qt.AlignHCenter
            spacing: 10
            visible: root.phase === "loading" || root.phase === "checking" || root.phase === "interactive"
            Item {
                Layout.alignment: Qt.AlignHCenter
                width: 72
                height: 72
                Rectangle {
                    anchors.centerIn: parent
                    width: 68
                    height: 68
                    radius: 34
                    color: "transparent"
                    border.width: 5
                    border.color: root.panelColor
                }
                Canvas {
                    id: spinnerArc
                    anchors.centerIn: parent
                    width: 68
                    height: 68
                    property color tint: root.accentColor
                    onTintChanged: requestPaint()
                    onPaint: {
                        var ctx = getContext("2d")
                        ctx.clearRect(0, 0, width, height)
                        ctx.strokeStyle = tint
                        ctx.lineWidth = 5
                        ctx.lineCap = "round"
                        ctx.beginPath()
                        ctx.arc(width / 2, height / 2, 31.5, -Math.PI / 2, Math.PI * 0.7)
                        ctx.stroke()
                    }
                }
                RotationAnimator {
                    target: spinnerArc
                    from: 0
                    to: 360
                    duration: 1400
                    loops: Animation.Infinite
                    running: root.phase === "loading" || root.phase === "checking"
                }
                ZbHumanIcon {
                    anchors.centerIn: parent
                    iconName: "shield"
                    px: 26
                    color: root.softColor
                }
            }
            Label {
                Layout.alignment: Qt.AlignHCenter
                Layout.fillWidth: true
                horizontalAlignment: Text.AlignHCenter
                text: root.statusText
                font.pixelSize: 15
                font.weight: Font.Medium
                color: root.mutedColor
                wrapMode: Text.Wrap
            }
        }

        // Turnstile-style card. While the page is interactive the real
        // WebEngine widget is shown in this card so the user can finish it.
        Rectangle {
            id: turnstileCard
            Layout.alignment: Qt.AlignHCenter
            Layout.preferredWidth: Math.min(316, root.width - 48)
            Layout.preferredHeight: root.phase === "interactive" ? 238 : 96
            radius: 16
            color: root.cardColor
            border.width: 1
            border.color: root.borderColor
            clip: true
            visible: root.phase !== "error" && root.phase !== "token"

            // Skeleton widget, hidden while the interactive WebEngine widget is shown.
            Item {
                anchors.fill: parent
                visible: root.phase !== "interactive"
                Rectangle {
                    anchors.left: parent.left
                    anchors.leftMargin: 16
                    anchors.verticalCenter: parent.verticalCenter
                    width: 48
                    height: 48
                    radius: 24
                    color: "transparent"
                    ZbHumanIcon {
                        anchors.centerIn: parent
                        iconName: "shield"
                        px: 28
                        color: root.softColor
                    }
                    Label {
                        anchors.horizontalCenter: parent.horizontalCenter
                        anchors.top: parent.bottom
                        anchors.topMargin: 2
                        text: "Tomato"
                        font.pixelSize: 10
                        font.weight: Font.Bold
                        color: root.mutedColor
                    }
                }
                Rectangle {
                    anchors.left: parent.left
                    anchors.leftMargin: 78
                    anchors.verticalCenter: parent.verticalCenter
                    width: 26
                    height: 26
                    radius: 7
                    color: root.innerColor
                    border.width: 1.5
                    border.color: root.faintColor
                }
                Label {
                    anchors.left: parent.left
                    anchors.leftMargin: 114
                    anchors.verticalCenter: parent.verticalCenter
                    text: qsTr("I'm not a robot")
                    font.pixelSize: 15
                    font.weight: Font.Medium
                    color: root.textColor
                }
                RowLayout {
                    anchors.left: parent.left
                    anchors.leftMargin: 78
                    anchors.bottom: parent.bottom
                    anchors.bottomMargin: 12
                    spacing: 5
                    ZbHumanIcon {
                        iconName: "shield-check"
                        px: 13
                        color: root.faintColor
                    }
                    Label {
                        text: qsTr("Automatic and secure check")
                        font.pixelSize: 11
                        color: root.faintColor
                    }
                }
            }

            WebEngineView {
                id: view
                anchors.centerIn: parent
                width: turnstileCard.width - 2
                height: turnstileCard.height - 2
                opacity: root.phase === "interactive" ? 1 : 0
                enabled: root.phase === "interactive"
                backgroundColor: root.bgColor
                url: "https://zoneblade.com/human-check?theme=dark"

                onLoadingChanged: function(loadRequest) {
                    if (loadRequest.status === WebEngineView.LoadFailedStatus) {
                        root.failRoute(loadRequest.errorString ? loadRequest.errorString : qsTr("The page could not be loaded."))
                    } else if (loadRequest.status === WebEngineView.LoadSucceededStatus) {
                        console.log("نتیجه راه " + root.routeNames[root.routeIndex] + " برای سرویس کپچا: صفحه بارگذاری شد")
                        root.phase = "checking"
                        root.statusText = qsTr("Checking you're human…")
                        view.runJavaScript(root.injectCode(), function() {})
                    }
                }
            }
        }

        // Error / retry card.
        Rectangle {
            visible: root.phase === "error"
            Layout.fillWidth: true
            Layout.preferredHeight: 92
            radius: 18
            color: root.innerColor
            border.width: 1
            border.color: root.borderColor
            RowLayout {
                anchors.fill: parent
                anchors.margins: 14
                spacing: 12
                Rectangle {
                    Layout.preferredWidth: 42
                    Layout.preferredHeight: 42
                    radius: 12
                    color: root.panelColor
                    ZbHumanIcon {
                        anchors.centerIn: parent
                        iconName: "block"
                        px: 21
                        color: root.dangerColor
                    }
                }
                ColumnLayout {
                    Layout.fillWidth: true
                    spacing: 2
                    Label {
                        Layout.fillWidth: true
                        text: qsTr("The check took too long")
                        font.pixelSize: 15
                        font.weight: Font.Bold
                        color: root.textColor
                    }
                    Label {
                        Layout.fillWidth: true
                        text: root.errorText.length > 0 ? root.errorText : qsTr("Check your internet connection and try again.")
                        font.pixelSize: 12
                        color: root.mutedColor
                        wrapMode: Text.Wrap
                        maximumLineCount: 2
                        elide: Text.ElideRight
                    }
                }
            }
        }

        Item { Layout.fillHeight: true }

        Button {
            id: retryButton
            objectName: "humanCheckRetryButton"
            visible: root.phase === "error"
            Layout.fillWidth: true
            Layout.preferredHeight: 56
            focusPolicy: Qt.NoFocus
            onClicked: root.reloadCheck()
            background: Rectangle {
                radius: 16
                color: retryButton.down ? "#D92B3A" : root.accentColor
            }
            contentItem: Item {
                Label {
                    anchors.centerIn: parent
                    anchors.horizontalCenterOffset: 12
                    text: qsTr("Try again")
                    font.pixelSize: 16
                    font.weight: Font.Bold
                    color: "#FFFFFF"
                }
                ZbHumanIcon {
                    anchors.verticalCenter: parent.verticalCenter
                    anchors.left: parent.horizontalCenter
                    anchors.leftMargin: 34
                    iconName: "refresh"
                    px: 18
                    color: "#FFFFFF"
                }
            }
        }
    }

    RowLayout {
        id: privacy
        anchors.horizontalCenter: parent.horizontalCenter
        anchors.bottom: parent.bottom
        anchors.bottomMargin: 34
        spacing: 6
        ZbHumanIcon {
            iconName: "shield-check"
            px: 14
            color: root.faintColor
        }
        Label {
            text: qsTr("This check only prevents abuse.")
            font.pixelSize: 12
            color: root.faintColor
        }
    }

    Timer {
        id: routeDeadline
        interval: 45000
        repeat: false
        running: true
        onTriggered: root.failRoute(qsTr("The human check did not load in time."))
    }

    Component.onCompleted: {
        triedRoutes = [routeNames[0]]
        console.log("در حال استفاده از راه " + routeNames[0] + " برای وصل شدن به سرویس کپچا")
        statusText = qsTr("Trying route %1 to reach the captcha service…").arg(routeNames[0])
    }

    Timer {
        interval: 350
        repeat: true
        running: root.phase === "checking" || root.phase === "interactive" || root.phase === "token"
        onTriggered: {
            if (root.handedOff)
                return
            view.runJavaScript(
                "JSON.stringify([window.__zbHumanState || '', window.__zbHumanToken || '', window.__zbHumanError || ''])",
                function(result) {
                    if (root.handedOff || typeof result !== "string" || result.length === 0)
                        return
                    try {
                        var data = JSON.parse(result)
                        var state = data[0]
                        var token = data[1]
                        var error = data[2]
                        if (token && token.length > 10) {
                            root.phase = "token"
                            root.statusText = qsTr("Verified. Continuing…")
                            root.handedOff = true
                            console.log("نتیجه راه " + root.routeNames[root.routeIndex] + " برای سرویس کپچا: موفق، توکن گرفته شد")
                            root.tokenFound(token)
                        } else if (state === "error") {
                            root.failRoute(error.length > 0 ? error : qsTr("The human check failed."))
                        } else if (state === "interactive") {
                            if (root.phase !== "interactive") {
                                root.phase = "interactive"
                                root.statusText = qsTr("Complete the check in the widget.")
                            }
                        } else if (state === "checking" && root.phase !== "checking") {
                            root.phase = "checking"
                        }
                    } catch (e) {
                    }
                })
        }
    }

    component ZbHumanIcon: Item {
        id: humanIcon
        property string iconName: ""
        property int px: 18
        property color color: "#C99BA0"
        width: px
        height: px
        IconImage {
            anchors.fill: parent
            source: humanIcon.iconName.length > 0 ? "qrc:/icons/" + humanIcon.iconName + ".svg" : ""
            sourceSize: Qt.size(humanIcon.px, humanIcon.px)
            fillMode: Image.PreserveAspectFit
            smooth: true
            color: humanIcon.color
        }
    }
}
