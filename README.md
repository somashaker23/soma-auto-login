# soma-auto-login

A tiny Android app that signs you in to a **Sophos / Cyberoam captive portal** automatically
when your phone joins a specific Wi-Fi network — no login page, no taps.

I got tired of typing my password into the "Sign in to Wi-Fi network" screen every morning.
Android's built-in captive portal screen is a bare WebView, so password managers can't autofill
it (Google's newer Custom Tabs flow fixes that, but only if the network supports the
[Captive Portal API, RFC 8908](https://source.android.com/docs/core/connect/android-custom-tabs-captive-portal),
and mine doesn't). So this app just sends the same request the portal's own page sends.

## How it works

The Sophos portal page (`httpclient.html`) is a form around one request:

```
POST http://<portal>:8090/login.xml
mode=191&username=<user>&password=<pass>&a=<epoch ms>&producttype=2
```

The reply is XML: `<status>LIVE</status>` means signed in, `LOGIN` means rejected.

The app:

1. Registers a `ConnectivityManager` network callback with a `PendingIntent`, so Android wakes
   it on Wi-Fi changes even when the app isn't running.
2. Checks the Wi-Fi name (SSID) matches the one you configured. If the SSID is hidden
   (location off), it can fall back to the network's DHCP search domain.
3. Sends the login request **bound to the Wi-Fi network** (`Network.openConnection`) — while the
   portal blocks the connection, Android routes normal traffic over mobile data.
4. Calls `reportNetworkConnectivity()` so Android re-validates and closes its sign-in screen.
5. Every ~15 minutes a `JobService` sends the portal's keep-alive (`GET /live?mode=192…`) and
   signs in again if the session was dropped.

The password is encrypted with an AES-GCM key kept in the Android Keystore, and it's only ever
sent to the portal address you configure.

## Build

No Gradle — just the SDK build tools (`aapt2`, `javac`, `d8`, `zipalign`, `apksigner`).

Requirements: JDK 17, Android SDK with `build-tools;37.0.0` and `platforms;android-36`.

```sh
cd app
./build.sh          # -> app/build/office-wifi-login.apk
```

`JAVA_HOME` defaults to `~/.local/opt/jdk17` and `ANDROID_HOME` to `~/.local/opt/android-sdk`.
The first build generates a signing key in `app/signing/` (git-ignored). Keep it — updates must
be signed with the same key.

## Install

```sh
adb install -r app/build/office-wifi-login.apk

# optional: grant permissions without tapping through dialogs
P=dev.autologin.portal
for perm in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION ACCESS_BACKGROUND_LOCATION POST_NOTIFICATIONS; do
  adb shell pm grant $P android.permission.$perm
done
adb shell dumpsys deviceidle whitelist +$P
```

Background location is needed because Android only tells apps the Wi-Fi name if they have
location access.

Then open the app, enter the Wi-Fi name, your username and password, tap **Save**, and
**Sign in now** to test.

On vivo / Xiaomi / Oppo phones also allow the app to **autostart** / run in the background in
the battery settings, otherwise the system may kill it and it won't be woken on Wi-Fi changes.

## Notes

- Tested on Android 16 (vivo) against a Sophos firewall portal on port 8090.
- The portal is plain HTTP, so — just like the portal's own page — the password goes over the
  local network unencrypted. That's the portal's design, not something the app can change.
- Only username/password login is supported (no SSO / `CHALLENGE` step).
