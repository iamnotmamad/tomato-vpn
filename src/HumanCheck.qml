import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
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

    // Fixed Tomato VPN palette: the human check always renders dark and red,
    // independent of the desktop's Omarchy theme.
    readonly property color bgColor: "#100709"
    readonly property color panelColor: "#150A0D"
    readonly property color accentColor: "#FF4B4B"
    readonly property color accentPressedColor: "#D92B3A"
    readonly property color textColor: "#FFF4F2"
    readonly property color mutedColor: "#C99BA0"
    readonly property color borderColor: Qt.rgba(1.0, 0.46, 0.44, 0.18)
    readonly property int cornerRadius: 14

    Material.theme: Material.Dark
    Material.accent: root.accentColor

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
            s.src = "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit";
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

    ColumnLayout {
        anchors.fill: parent
        spacing: 0

        Item {
            Layout.fillWidth: true
            Layout.fillHeight: true

            WebEngineView {
                id: view
                anchors.fill: parent
                backgroundColor: root.bgColor
                url: "https://zoneblade.com/human-check?theme=dark"

                onLoadingChanged: function(loadRequest) {
                    if (loadRequest.status === WebEngineView.LoadFailedStatus) {
                        root.phase = "error"
                        root.errorText = loadRequest.errorString ? loadRequest.errorString : qsTr("The page could not be loaded.")
                    } else if (loadRequest.status === WebEngineView.LoadSucceededStatus) {
                        root.phase = "checking"
                        root.statusText = qsTr("Checking you're human…")
                        view.runJavaScript(root.injectCode(), function() {})
                    }
                }
            }

            Column {
                anchors.horizontalCenter: parent.horizontalCenter
                anchors.top: parent.top
                anchors.topMargin: 46
                spacing: 10
                z: 5
                visible: root.phase === "loading" || root.phase === "checking"

                BusyIndicator {
                    anchors.horizontalCenter: parent.horizontalCenter
                    running: parent.visible
                    implicitWidth: 36
                    implicitHeight: 36
                }
                Label {
                    anchors.horizontalCenter: parent.horizontalCenter
                    text: root.phase === "loading" ? qsTr("Opening the check…") : qsTr("Please wait…")
                    font.pixelSize: 11
                    color: root.mutedColor
                }
            }

            Rectangle {
                anchors.fill: parent
                visible: root.phase === "error"
                color: root.bgColor
                z: 10

                ColumnLayout {
                    anchors.centerIn: parent
                    width: parent.width - 48
                    spacing: 12

                    Label {
                        Layout.fillWidth: true
                        text: qsTr("The human check could not load.")
                        font.pixelSize: 15
                        font.bold: true
                        color: root.textColor
                        horizontalAlignment: Text.AlignHCenter
                    }
                    Label {
                        Layout.fillWidth: true
                        text: root.errorText
                        font.pixelSize: 12
                        color: root.mutedColor
                        wrapMode: Text.Wrap
                        horizontalAlignment: Text.AlignHCenter
                    }
                    Button {
                        id: retryButton
                        Layout.alignment: Qt.AlignHCenter
                        text: qsTr("Try again")
                        highlighted: true
                        focusPolicy: Qt.NoFocus
                        onClicked: {
                            root.phase = "loading"
                            root.errorText = ""
                            root.statusText = qsTr("Loading the human check…")
                            view.reload()
                        }
                        background: Rectangle {
                            radius: root.cornerRadius
                            color: retryButton.down ? root.accentPressedColor : root.accentColor
                        }
                        contentItem: Label {
                            text: retryButton.text
                            font: retryButton.font
                            color: "#FFFFFF"
                            horizontalAlignment: Text.AlignHCenter
                            verticalAlignment: Text.AlignVCenter
                        }
                    }
                }
            }
        }

        Rectangle {
            Layout.fillWidth: true
            implicitHeight: 46
            color: root.panelColor
            border.color: root.borderColor
            border.width: 1

            RowLayout {
                anchors.fill: parent
                anchors.leftMargin: 14
                anchors.rightMargin: 8
                spacing: 8

                Label {
                    Layout.fillWidth: true
                    text: root.statusText
                    font.pixelSize: 11
                    color: root.mutedColor
                    elide: Text.ElideRight
                }
                Button {
                    objectName: "humanCancelButton"
                    text: qsTr("Cancel")
                    flat: true
                    focusPolicy: Qt.NoFocus
                    onClicked: root.cancelled()
                    contentItem: Label {
                        text: parent.text
                        font: parent.font
                        color: root.textColor
                        horizontalAlignment: Text.AlignHCenter
                        verticalAlignment: Text.AlignVCenter
                    }
                }
            }
        }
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
                            root.statusText = qsTr("Verified, registering this device…")
                            root.handedOff = true
                            root.tokenFound(token)
                        } else if (state === "error") {
                            root.phase = "error"
                            root.errorText = error.length > 0 ? error : qsTr("The human check failed.")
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
}
