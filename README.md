<div align="center">

<img src="docs/icon.svg" width="112" alt="app icon" />

# soma-auto-login

**Join the Wi-Fi. You're online. No login page, no taps.**

An Android app that signs you in to a **Sophos / Cyberoam captive portal** automatically.

![Android](https://img.shields.io/badge/Android-12%E2%80%9316-3DDC84?logo=android&logoColor=white)
![Java](https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white)
![No Gradle](https://img.shields.io/badge/build-no%20Gradle-1E6FD9)
![APK size](https://img.shields.io/badge/APK-25%20KB-success)
![Dependencies](https://img.shields.io/badge/dependencies-0-brightgreen)

<br/>

[![Download APK](https://img.shields.io/github/v/release/somashaker23/soma-auto-login?label=Download%20APK&logo=android&logoColor=white&color=3DDC84&style=for-the-badge)](https://github.com/somashaker23/soma-auto-login/releases/latest)

<br/>

| ⚡ | 🔁 | 🔋 | 🔒 | 🪶 | 🧩 |
|:---:|:---:|:---:|:---:|:---:|:---:|
| **Zero taps** | **Auto re-login** | **Battery friendly** | **Encrypted password** | **25 KB** | **Open source** |

</div>

---

## 💡 Why I built this

> **Me:** Hi! Could you whitelist my device so I don't have to log in every day? 🙏
>
> **IT:** For whitelisting we need approval from the Competent Authority. 📜
>
> **Me:** …who is the Competent Authority?
>
> **IT:** The Competent Authority. 🧘
>
> **Me:** 🫠

Fair enough. Rules are rules, and somebody has to keep the network safe. 🫡
So instead of asking for an exception, I taught my phone to type faster than me.

No whitelisting, no loopholes, no Competent Authority was harmed:

- 🔐 **Still uses the portal:** the app signs in with **your own account**, the same way the login page does
- 📋 **Same accountability:** the firewall sees the same login it would from you tapping **Sign in**
- 🛑 **Easy to stop:** change your password or disable your account and the app stops working too

It's a shortcut for your own sign-in, not a way around it. IT, if you're reading this: you're doing great. ❤️

---

## 😩 The problem

Every morning:

```
📶 Connect to Wi-Fi  →  🪟 "Sign in to network" pops up  →  ⌨️ type username  →  ⌨️ type password  →  👆 Sign in
```

And **autofill doesn't work** there. Android's sign-in screen is a bare WebView with no access
to your saved passwords. Google's newer Custom Tabs flow fixes that, but only if the network
supports the [Captive Portal API (RFC 8908)](https://source.android.com/docs/core/connect/android-custom-tabs-captive-portal),
and most Sophos setups don't.

## ✨ The fix

```
📶 Connect to Wi-Fi  →  ✅ "Signed in ✓"
```

| | Before | With this app |
|---|:---:|:---:|
| Taps per day | 5+ | **0** |
| Typing your password | every day | **once** |
| Sign-in screen | pops up | **closes by itself** |
| Session dropped mid-day | sign in again by hand | **re-login in the background** |

---

## ⚙️ How it works

```mermaid
sequenceDiagram
    autonumber
    participant W as 📶 Wi-Fi
    participant A as 🤖 Android
    participant App as 📱 soma-auto-login
    participant P as 🔥 Sophos portal

    W->>A: Connected (portal blocks traffic)
    A->>App: Wake up! (network callback)
    App->>App: Is this the configured SSID?
    App->>P: POST /login.xml  (mode=191, user, pass)
    P-->>App: status = LIVE
    App->>A: reportNetworkConnectivity()
    A-->>W: ✅ Validated: sign-in screen closes
    loop every ~15 min
        App->>P: GET /live?mode=192
        P-->>App: ack, or nack → sign in again
    end
```

### What happens when Wi-Fi changes

```mermaid
flowchart TD
    E([📶 Wi-Fi event]) --> S{Wi-Fi name matches?}
    S -- no --> X([🙈 ignore network])
    S -- "can't read name" --> D{DHCP domain matches?}
    D -- no --> X
    D -- yes --> V
    S -- yes --> V{Already online?}
    V -- yes --> OK([😴 nothing to do])
    V -- no --> L[🔐 POST /login.xml<br/>bound to the Wi-Fi network]
    L --> R{Portal reply}
    R -- LIVE --> N1([✅ notify: signed in])
    R -- LOGIN --> N2([❌ notify: wrong password?])
    R -- no reply --> N3([⚠️ notify: portal unreachable])
```

### The portal "API"

The Sophos login page is just a form around one request:

| Action | Request | Reply |
|---|---|---|
| 🔐 Sign in | `POST /login.xml`<br/>`mode=191&username=…&password=…&a=<ms>&producttype=2` | `<status>LIVE</status>` ✅<br/>`<status>LOGIN</status>` ❌ |
| 💓 Keep-alive | `GET /live?mode=192&username=…&a=<ms>&producttype=2` | `<ack>ack</ack>` ✅<br/>`nack` / `login_again` 🔁 |
| 🚪 Sign out | `POST /logout.xml`<br/>`mode=193&username=…&a=<ms>` | `<status>LOGIN</status>` |

---

## 🧩 What's inside

```
app/
├── AndroidManifest.xml
├── build.sh                    🛠️  aapt2 → javac → d8 → zipalign → apksigner
├── res/drawable/ic_launcher.xml
└── src/dev/autologin/portal/
    ├── PortalClient.java       🔥  talks to the portal (login / keep-alive)
    ├── AutoLogin.java          🧠  detect Wi-Fi, decide, sign in, notify
    ├── NetReceiver.java        📡  woken by Android on Wi-Fi changes
    ├── KeepAliveJob.java       💓  checks every ~15 min, re-login if dropped
    ├── Prefs.java              🔒  settings + Keystore-encrypted password
    └── MainActivity.java       📱  the one settings screen
```

| Piece | Android API | Why |
|---|---|---|
| 📡 Wake on Wi-Fi | `registerNetworkCallback(…, PendingIntent)` | works even when the app isn't running |
| 🛣️ Reach the portal | `Network.openConnection()` | stops Android routing the request over mobile data |
| ✅ Close sign-in screen | `reportNetworkConnectivity()` | Android checks the network again right away |
| 💓 Keep-alive | `JobScheduler` (periodic) | uses almost no battery |
| 🔒 Password | AES-GCM key in **Android Keystore** | encrypted on the device, `allowBackup=false` |

---

## 🚀 Quick start

### 1️⃣ Build

> Needs **JDK 17** and the Android SDK (`build-tools;37.0.0`, `platforms;android-36`). No Gradle.

```sh
cd app
./build.sh        # → app/build/office-wifi-login.apk
```

<sub>`JAVA_HOME` defaults to `~/.local/opt/jdk17`, `ANDROID_HOME` to `~/.local/opt/android-sdk`.
The first build creates a signing key in `app/signing/` (git-ignored). **Keep it**: updates must be signed with the same key.</sub>

### 2️⃣ Install

```sh
adb install -r app/build/office-wifi-login.apk

# optional: grant permissions without tapping through dialogs
P=dev.autologin.portal
for perm in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION ACCESS_BACKGROUND_LOCATION POST_NOTIFICATIONS; do
  adb shell pm grant $P android.permission.$perm
done
adb shell dumpsys deviceidle whitelist +$P
```

### 3️⃣ Set up (once)

| Field | Example |
|---|---|
| 📶 Wi-Fi name (SSID) | `Office-WiFi` |
| 👤 Username | your portal username |
| 🔑 Password | stored encrypted, never shown again |
| 🌐 Portal address | `http://172.16.16.16:8090` *(Sophos default)* |

Tap **Save**, then **Sign in now** to test. Done. 🎉

---

## 🔐 Permissions

| Permission | Why it's needed |
|---|---|
| 📍 Location (incl. background) | Android only reveals the **Wi-Fi name** to apps with location access |
| 🔔 Notifications | "Signed in ✓" / "Sign-in failed" |
| 🌐 Internet, network state | to talk to the portal |
| 🔁 Boot completed | to re-arm the Wi-Fi listener after a restart |

> [!IMPORTANT]
> On **vivo / Xiaomi / Oppo / Realme**, also allow the app to **autostart / run in background**
> in the battery settings. Otherwise the system may kill it and it won't wake up on Wi-Fi changes.

---

## 📝 Notes

> [!NOTE]
> Tested on **Android 16 (vivo)** with a **Sophos firewall** portal on port `8090`.

> [!WARNING]
> The portal uses plain **HTTP**, so, just like the portal's own page, the password crosses the
> local network unencrypted. That's how the portal works; the app can't change it. The app only ever
> sends it to the portal address you configure, and only on the Wi-Fi you named.

- Only username/password login is supported (no SSO or `CHALLENGE` step).
- The app does nothing on any other network.

---

<div align="center">

Made with ❤️ at **[IIIT Dharwad](https://iiitdwd.ac.in/)**

</div>
