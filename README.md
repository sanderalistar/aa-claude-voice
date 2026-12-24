# Claude Voice for Android Auto

Puts **Claude** in Android Auto. Tap it in the car and it wakes Claude, your phone's digital assistant, through the same system request the power button uses where the phone allows it. You talk, and Claude answers. Tap **End** (or ■ stop) when you're done, or let Claude Voice end it once nobody has spoken for a while. Claude's voice mode otherwise keeps listening until someone taps Stop on the phone.

Android Auto's voice button and "Hey Google" always go to Google's assistant, so even with Claude set as your phone's assistant there's no way to reach it from the car. This app adds that missing button.

**Claude Voice never talks to Anthropic.** It has no API key, no login, and doesn't even request internet access. The official Claude app does all the talking, with your account, your subscription and everything Claude knows about you. Claude Voice only asks Android to start it.

> [!IMPORTANT]
> **Keep your phone unlocked in the car.** Claude Voice only works reliably when your phone is unlocked. Add your car as a **trusted device** (Android's *Extend Unlock*, formerly *Smart Lock*) so the phone stays unlocked while it's connected to the car. See [Install, step 3](#3-keep-your-phone-unlocked-in-the-car).

## What you get in the car

| Entry | Where it shows up | Install |
|---|---|---|
| **Claude Voice** media tile | Android Auto's app launcher, with the media apps. Press ▶ (or choose **Talk to Claude**) to wake Claude. While Claude is awake the button is ■ stop, which ends Claude. The steering-wheel play/pause button does the same. | Sideload the APK and turn on Android Auto's **Unknown sources** ([Install](#install)) |
| **Claude** car screen | Android Auto's app launcher: **Talk to Claude** and **End** buttons, plus **Open Claude** at the top, which works only while parked | From Google Play: an [Internal App Sharing](https://play.google.com/console/about/internalappsharing/) link is enough (no review). Android Auto doesn't load sideloaded car-screen apps ([how](#optional-the-car-screen-version-google-play)). |

The player's button follows Claude:

| Claude is… | The player shows | Pressing it |
|---|---|---|
| not running | ▶ play | wakes Claude |
| being woken, microphone not on yet | ■ stop, with a spinner | cancels the wake, or ends Claude if it was already handed the conversation |
| awake (listening or speaking) | ■ stop | ends Claude |
| being ended | a spinner, no button | – |

Android Auto (its *Start music automatically* setting) or the car can press play by itself when a drive starts. So the first ▶ (or steering-wheel play) in the first 5 seconds after the phone connects to the car is set aside, once, and the player says *"Press play again to talk to Claude"*; the next press always works. If Claude Voice wasn't running when you opened it in the car, that window starts when it opens. Choosing **Talk to Claude** from the list is never set aside. Steering-wheel presses less than 1.5 seconds apart count as one, so a double press can't wake Claude and end it again.

"Hey Google, play Claude Voice" might also work while Google's voice still works in your car, but see the Gemini caveat under Limitations. It's untested.

## Install

You need an Android phone (Android 10 or later) with the [Claude app](https://play.google.com/store/apps/details?id=com.anthropic.claude) and Android Auto, and a car (or head unit) with Android Auto.

### 1. Get the APK

Download the newest `claude-voice-X.Y.Z.apk` from this fork's [releases](https://github.com/sanderalistar/aa-claude-voice/releases), or build it yourself (see [Build](#build)).

### 2. Install it on your phone

**On the phone (simplest)**

1. Open the release page in the phone's browser and tap `claude-voice-X.Y.Z.apk` to download it. Open it from the download notification or from **Files → Downloads**.
2. If Android says *"For your security, your phone currently isn't allowed to install unknown apps from this source"*, tap **Settings**, turn on **Allow from this source**, go back and tap **Install**.
3. Google Play Protect may say *"App scan recommended"* or *"Send app for security check"*, because it hasn't seen this app before. Choose **Scan app** (or **Send this time**), then install.

On Samsung phones, if *Install unknown apps* is greyed out, turn off **Settings → Security and privacy → Auto Blocker** first. On Android 16 and later, Android won't allow installs from unknown sources during a call with a number that isn't in your contacts, or while **Advanced Protection** is on.

**From a computer with adb**

This also skips the "restricted settings" step in 4.

1. On the phone, turn on Developer options: **Settings → About phone → Build number**, tap it 7 times (Samsung: **About phone → Software information → Build number**). Then turn on **Settings → System → Developer options → USB debugging**.
2. Connect the phone by USB and tap **Allow** on *"Allow USB debugging?"*.
3. Install [Android platform tools](https://developer.android.com/tools/releases/platform-tools) on the computer and run:
   ```bash
   adb install -r claude-voice-X.Y.Z.apk
   ```

**Updating, or "App not installed"**

*"App not installed as package conflicts with an existing package"* (adb: `INSTALL_FAILED_UPDATE_INCOMPATIBLE`) means the copy already on the phone was signed with a different key: 0.2.0, a build from another computer, or a Google Play install. Uninstall Claude Voice (or run `adb uninstall ai.langguard.claudeauto`) and install again. You'll need to redo the permissions in step 4.

### 3. Keep your phone unlocked in the car

**This matters more than any other setting.** On a phone locked with a PIN, pattern or fingerprint, Claude Voice can't reliably start Claude:
- Android won't let Claude Voice bring up the PIN pad for you.
- Claude's assistant can't fully run over the lock screen.

The car then says *"Unlock your phone"*. The fix is to make your car a **trusted device**, so the phone stays unlocked while it's connected to the car:

1. Pair the phone with the car's Bluetooth. Most phones do this when you first set up Android Auto.
2. Add the car as a trusted device:
   - **Pixel and most Android 14+ phones:** Settings → Security & privacy → More security & privacy → **Extend Unlock** (enter your PIN) → **Trusted devices** → **Add trusted device**, then choose your car.
   - **Samsung:** Settings → Lock screen and AOD → **Extend Unlock** → **Trusted devices** → **Add trusted device**, then choose your car.
   - **Android 13 and older:** it's called **Smart Lock** (Settings → Security, sometimes under *Advanced settings*).
   - Can't find it? Search Settings for "Extend Unlock" or "Smart Lock".

How it behaves:
- **It keeps an unlocked phone unlocked; it doesn't unlock a locked one.** When you get in, let the phone connect to the car, then unlock it once. Fingerprint or face is fine. After that it stays unlocked while it's connected.
- **It lasts up to about 4 hours at a time.** You'll also have to unlock again after the phone restarts, after the Bluetooth connection drops, or if you haven't entered your PIN for 72 hours.
- **An open padlock on the lock screen** means the phone is being kept unlocked.
- **It needs the car's Bluetooth to be connected**, not the USB cable, so keep Bluetooth on with wired Android Auto too.

Anyone who has your phone near your car can open it. To lock it on purpose, choose **Lockdown** from the phone's power menu.

### 4. Set it up on the phone

Open **Claude Voice** and go down the checklist:

- **Claude app**: installed.
- **Claude is your digital assistant**: if not, tap **Open default apps** → **Digital assistant app** → **Claude**. Some phones don't reveal this setting to apps, in which case the row says so.
- **Allowed to wake and end Claude from the car**: tap **Allow** and turn on **Display over other apps** for Claude Voice. Both waking and ending Claude need it.
  On Android 15 and later, for an app installed from a file, the switch is blocked at first:
  1. Tap the switch anyway. Android shows *"App was denied access"* (or *"Restricted setting"*). Tap **OK**. The next step's option only appears after you've seen this once.
  2. Open **App info** (the button on the setup screen, or long-press the Claude Voice icon → **App info**), tap **⋮** (top right) → **Allow restricted settings**, and confirm with your PIN or fingerprint. Some Samsung phones show **Allow restricted settings** directly on the App info screen.
  3. Go back and turn on **Display over other apps**.
- **Phone stays unlocked in the car**: make your car a trusted device, as in [step 3](#3-keep-your-phone-unlocked-in-the-car). This row is a reminder: Android doesn't let apps check it.

Then try the two tests on the same screen:

- **How to wake Claude**: tap **Test: wake Claude in 10 seconds**, then go to the home screen and keep the phone unlocked. That copies the car, where Claude Voice is in the background when you tap. Answer **Did Claude start listening?**: "Yes, keep this" remembers the method, and "No, skip it" makes automatic mode skip it next time.
- **Ending Claude**: tap **Test: end Claude in 20 seconds**, go to the home screen, hold the power button to start Claude, and leave Claude's screen alone until the countdown ends. The result says whether Claude's microphone closed. Pick the auto-end time here too (it only acts in the car).

### 5. Turn on Android Auto's developer mode and "Unknown sources"

Android Auto only shows media apps installed from Google Play unless you allow unknown sources. You only do this once.

1. Open Android Auto's settings on the phone: **Settings → Connected devices → Connection preferences → Android Auto**. On Samsung: **Settings → Apps → Android Auto → Configure in Android Auto**. On any phone, you can also search Settings for "Android Auto".
2. Scroll to the bottom, tap **Version** to expand it, then tap **Version and permission info** 10 times. Tap **OK** on *"Allow development settings?"*.
3. Tap **⋮** (top right) → **Developer settings**.
4. Turn on **Unknown sources** (near the bottom of the list).

"Unknown sources" covers the media tile. It doesn't cover the car-screen version, which Android Auto only loads from Google Play (see [the car-screen version](#optional-the-car-screen-version-google-play)).

### 6. Find it in the car

1. Disconnect from the car and reconnect: unplug the cable, or for wireless Android Auto, exit Android Auto and connect again.
2. Open the app launcher on the car's screen. **Claude Voice** is listed with the other apps.
3. Tap **Claude Voice**, then press ▶ (or choose **Talk to Claude**). Once Claude is awake the button turns into ■ stop, which ends Claude.

Not there?

- On the phone, open Android Auto's settings → **Customize launcher**, make sure **Claude Voice** is checked, then reconnect.
- On Samsung, Android may hide apps it put to sleep: open Claude Voice once on the phone, or exempt it from **Put unused apps to sleep** in the battery settings.
- Still missing: check that **Unknown sources** is still on, then restart the car's infotainment system.

Before your first drive, try a quick check while parked: connect to Android Auto, hold the power button to wake Claude, and ask something. Does the answer come out of the car speakers, and does Claude hear you with the phone in its mount? Where Claude's voice plays and which microphone it uses are up to the Claude app and Android Auto, not Claude Voice.

### Optional: the car-screen version (Google Play)

The **Claude** car screen, with **Talk to Claude** and **End** buttons and **Open Claude** when parked, is built with the Car App Library. In a real car, Android Auto only loads those apps when they come from Google Play, even with Unknown sources on. You don't need Play review for this:

1. In [Play Console](https://play.google.com/console) (a Google Play developer account is required), create the app, add the **Android Auto** form factor (**Advanced settings → Form factors**), and upload the APK or bundle to [Internal App Sharing](https://support.google.com/googleplay/android-developer/answer/9844679) or an internal testing track.
2. On the phone: **Play Store → profile → Settings → About**, tap **Play Store version** 7 times, then turn on **Internal app sharing**. Open the sharing link to install.

Google re-signs Play installs, so uninstall the sideloaded copy first. Internal App Sharing links expire after 60 days.

### Optional: try it without a car (Desktop Head Unit)

Developers can run Android Auto in a window on a computer with Google's [Desktop Head Unit](https://developer.android.com/training/cars/testing/dhu). It shows the car-screen version too, even when sideloaded.

1. Install **Android Auto Desktop Head Unit Emulator** in Android Studio's SDK Manager (**SDK Tools** tab), or run `sdkmanager "extras;google;auto"`.
2. On the phone: turn on Android Auto's developer mode and **Unknown sources** (step 5), then **⋮ → Start head unit server**.
3. Connect the phone by USB, keep it unlocked, and run:
   ```bash
   adb forward tcp:5277 tcp:5277
   cd "$ANDROID_HOME/extras/google/auto" && ./desktop-head-unit
   ```
   With DHU 2.x you can use `./desktop-head-unit --usb` instead (no head unit server, no `adb forward`). Press **M** (or type `mic begin`) to talk.

## How a tap reaches Claude

```
tap in the car
  │
  ├─ "Power-button assist" is the method in use (automatic mode tries it first), the screen is on,
  │  and the phone is unlocked (or Claude is an overlay assistant, which shows above the lock
  │  screen) → asks Android's system UI to start the default assistant
  │  (SearchManager.launchAssist, the path the power button uses). No extra permission needed.
  │
  └─ otherwise, or (in automatic mode) if the phone doesn't allow that call → invisible wake
     screen on the phone's display
        • Android only lets a background app bring up a screen if you allowed Claude Voice to
          "Display over other apps"
        • turns the screen on and shows over the lock screen
        • lock screen: dismissed only if that needs no PIN (swipe, or Extend Unlock near your car).
          With a PIN/pattern/fingerprint lock it never pops up the PIN pad: it only tries methods
          that open Claude as an overlay above the lock screen, or tells you to unlock when parked
        • tries the wake methods in order until one is accepted:
            Power-button assist   SearchManager.launchAssist (system UI)
            Assistant session     Activity.showAssist
            Assistant screen      ACTION_ASSIST → Claude's assistant activity
            Voice session         Activity.startLocalVoiceInteraction
            Voice command         ACTION_VOICE_COMMAND → Claude app
            Hands-free search     ACTION_VOICE_SEARCH_HANDS_FREE → Claude app
  │
  ▼
Claude listens and answers. The car first says "Sent to Claude", then "Claude is listening" once it
sees a microphone recording start. Claude's voice reaches the car through Android Auto's normal
phone-audio routing.
```

Automatic mode only uses the first two of these and *Voice session*. The others are reported to open Claude's text chat, or do nothing, so they only run if you choose them by hand. If no microphone comes on within 8 seconds, the car says *"Claude isn't listening"*. The setup screen's log shows what was tried.

Anthropic doesn't document how other apps can start Claude's voice, so the setup screen shows which of these your phone and Claude version support, lets you test them, and remembers the one that works. Opening the full Claude app is never automatic. It's only available as the car screen's parked-only **Open Claude** button.

After the hand-off, Claude Voice follows the conversation using what Android shows every app: which microphone recordings are running (anonymized, but each has an audio session id) and whether anything is playing. A recording that wasn't there before the hand-off means Claude is listening. After a wake, Claude gets 30 seconds to turn its microphone on, or the wake is taken to have failed. Once Claude has listened, 20 seconds with nothing recording or playing means the conversation is probably over, so the player goes back to ▶. Claude Voice keeps watching for 3 more minutes in case Claude was only thinking quietly, and picks the conversation up again if Claude starts listening.

## How End stops Claude

Claude's voice mode listens until its Stop button is tapped, and Anthropic offers no way for other apps to stop it. So **End** (or ■ on the player, or auto-end) uses only things Android offers every app:

```
End in the car
  │
  ├─ invisible end screen on the phone (needs "Display over other apps"; shows over the lock screen)
  │     1. closes the assistant session that's showing (Activity.stopLocalVoiceInteraction, which Android
  │        applies to the current assistant session, like the home key)
  │     2. takes audio focus for half a second (permanent AUDIOFOCUS_GAIN). Claude loses focus for good,
  │        which voice apps usually treat as "stop". Android only gives audio focus to the top app on an
  │        awake display, so for this step the end screen turns the phone's screen on.
  │        Not on the player's first stop (or pause): Android Auto also sends those by itself when you switch
  │        to another media app, and that app's music would stop too. If Claude is still listening
  │        afterwards, the car says so, and the next stop does take audio focus.
  │     3. goes to the home screen, so Claude's own screen closes too (option, on by default)
  │
  └─ without the permission: only step 2, which Android 15 and later usually refuse to a background app
  │
  ▼
1.5 s later: is Claude's microphone still on? The car says "Claude stopped", or "Claude may still be
listening", or "Claude may still be listening… finish setup" if the permission is missing. With no
conversation going on at all, it says "Claude isn't running" and does nothing. If only voice-like
sound is playing (Claude speaking with its microphone off, or a podcast), it only closes the assistant
session, without taking audio focus or going home. It says "Claude stopped" if that sound stops, and
"Asked Claude to stop" if it goes on (tap End again once Claude has finished talking).
```

**Auto-end** (setup screen, *Ending Claude*): Off, 30 s, 45 s, **1 min** (default) or 2 min. Claude Voice ends Claude once Claude has been listening that long since it last spoke or started listening, with nothing playing: Claude finished answering and nobody spoke. Anything voice-like playing on the phone, including Claude speaking or a navigation prompt, restarts the count, and so does Claude opening its microphone for a new turn. Music doesn't count. Auto-end only acts while the phone is connected to Android Auto, so it never cuts you off when you use Claude on the phone.

If an end doesn't stop Claude ("Claude may still be listening"), Claude Voice keeps following the conversation, so ■ on the player can try again, this time with audio focus. Auto-end retries once.

The other end options are **Go to the home screen when ending** (on by default) and **Resume music after ending** (on by default). The second resumes the music that was playing when Claude woke, also when you closed Claude on the phone yourself: then about 20 seconds after Claude goes quiet, since a shorter silence may just be Claude thinking. It also comes back if Claude couldn't be started. With *Pause music before waking Claude* turned off, Claude Voice always resumes it: Claude paused it, and ending takes audio focus for good, so it would otherwise stay paused. Android sends "play" to the app that most recently played audio and has a media player, so if Claude has one, "play" could go to Claude.

Ending stops music only to bring it back: if music was playing when the end began (by its content type), Claude Voice sends "play" once it lets go of the audio. Auto-end leaves the audio alone while music plays: that app has taken it from Claude already.

The steering-wheel play/pause button works while Claude Voice is the car's media app. Android Auto also pauses or stops apps on its own (switching to another media app, the car turning off); those only end Claude while it is being woken or is awake.

## If Claude starts paused (optional helper)

Claude pauses its voice mode when another app uses the audio, and only a press on its screen ("Tap to resume") gets it going again. In the car that can happen just as Claude starts. Claude Voice first waits a moment before starting Claude. If that isn't enough, turn on **Claude Voice: resume Claude** in Android's accessibility settings (the setup screen has a button for it). It is off by default.

It then presses "Tap to resume" for you, and keeps the phone's screen on during the conversation. That also works if you opened Claude with the phone's power button while connected to Android Auto. It doesn't press after you or Claude Voice ended the conversation, after you chose something else in the car, or during a phone call or a spoken direction, and it tries not to during an internet call. After six presses that don't last, it gives up. Music you start mid-conversation wins. It recognizes Claude's English text only.

Accessibility access is powerful. The helper only acts on the Claude app's events, and only asks for the content of Claude's own windows. It stores no text from them: the log only says whether Claude was open and paused. The app has no internet permission. The recognition is adapted from [Talk to Claude](https://github.com/joshunrau/talk-to-claude) (MIT, see `THIRD_PARTY_NOTICES.md`).

## Limitations

- **Gemini in the car:** Google says [Gemini in Android Auto needs Gemini set as your phone's digital assistant](https://support.google.com/gemini/answer/16735982). With Claude as your assistant, "Hey Google", the steering-wheel voice button and voice replies to messages may stop working in the car. You can switch back under Settings → Apps → Default apps.
- **Xiaomi, Redmi and Poco phones** (MIUI, HyperOS) need two extra permissions, for both Claude Voice and Claude: *Show on Lock screen* and *Open new windows while running in the background*. The setup screen has buttons for them. They don't replace step 3.
- **A locked phone:** if the phone isn't kept unlocked (see [step 3](#3-keep-your-phone-unlocked-in-the-car)) and is locked with a PIN, pattern or fingerprint, Claude can only start where it can show over the lock screen, if at all. The car then says *"Unlock your phone"*, and you have to unlock it when you're parked.
- **Not tested on real hardware yet.** Which wake method Claude responds to, how it behaves on a locked phone, and how Android Auto treats the media tile are only known once you try it.
- **"Power-button assist" uses a system call** (reached by reflection) that some phones may block. The other methods are standard Android calls.
- **Whether Claude stops on End is up to Claude, and untested.** Closing the assistant session relies on Android not checking which app started it (`VoiceInteractionManagerServiceImpl.finishLocked` skips that check), which Google could change. Whether Claude's voice mode stops when it loses audio focus or goes to the background isn't documented. Claude Voice checks the microphone afterwards and says so in the car if Claude is still listening.
- **Auto-end can't hear.** It only sees whether something is recording and whether anything is playing. If Claude keeps an audio stream playing even in silence, Claude Voice never sees "quiet", and auto-end never triggers. If you talk (or Claude thinks silently) for longer than the auto-end time without anything playing, Claude is ended mid-question. Pick a longer time or Off if that happens.
- **The media tile shows as "playing" while Claude is awake**, so Android Auto offers its stop button, which can appear on the dashboard's media card too. It never plays audio itself.
- **Following Claude is a guess from anonymized audio state.** Claude Voice assumes recordings that start after the hand-off are Claude's (Android shows each recording's session id, not its app). If another app starts recording at the same time, "Claude is listening" and "Claude stopped" can be wrong. When Claude Voice isn't following a conversation, End assumes any live recording is Claude's.
- **Sideloading from 2027:** Google plans to require apps on certified Android phones to come from registered developers, worldwide from 2027. Unregistered apps will then install only through adb, or after a one-time "advanced flow" in Developer options. Installing with adb (step 2) keeps working. See [Android developer verification](https://developer.android.com/developer-verification).
- **Leaving the car:** a conversation started in the car is ended about 5 seconds after the phone disconnects (setup screen, on by default). A longer dropout of wireless Android Auto counts as leaving. While it follows such a conversation, Claude Voice runs a small foreground service so Android doesn't freeze it; the phone may show a notification for it.
- **Play review:** the car-screen version uses the generic `IOT` category, because Android Auto has no category for assistants. That's fine for private installs but unlikely to pass Play review for a public release.
- **Signing:** without your own key, release builds are signed with the local debug key, which is fine for sideloading on your own phone. To use your own key, set `releaseStoreFile`, `releaseStorePassword`, `releaseKeyAlias` and `releaseKeyPassword` in `local.properties`, or the `CLAUDE_VOICE_*` environment variables. Keep using the same key afterwards, because Android only installs updates signed with the same key.

## Security

Only trusted callers can use the media tile: the system, preinstalled apps such as Android Auto and the Google app, and Android Auto verified by its signing certificate. Without that check, other apps could borrow Claude Voice's "Display over other apps" permission. The same check applies to every command, including play and stop. The car screen only accepts Android Auto as a host. The wake and end screens aren't exported, so other apps can't start Claude through Claude Voice.

## Build

Needs JDK 17+ and the Android SDK with platform 37.2 (`compileSdk` 37.2, `targetSdk` 37, `minSdk` 29); point `local.properties` at it (`sdk.dir=...`). The Android Gradle plugin downloads missing SDK packages once their licenses are accepted.

```bash
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk (~2 MB)
./gradlew testDebugUnitTest lint
./gradlew installDebug      # build and install on a phone connected with adb
```

With Android Studio (Rabbit 2 or newer, for Android Gradle plugin 9.5), open the folder that contains `settings.gradle.kts`, let it sync and install any SDK parts it asks for. Then choose **Build → Generate Bundle(s) / APK(s) → Generate APK(s)**; the APK lands in `app/build/outputs/apk/`. Android Studio's ▶ Run button builds a test-only APK that installs only through adb.

| File | Role |
|---|---|
| `assistant/ClaudeAssistant.kt` | Detects the Claude app, the default assistant and the supported wake methods; starts a wake |
| `assistant/WakeActivity.kt` | Invisible wake screen: lock-screen handling, then the hand-off with fallbacks, a watchdog and a safety net |
| `assistant/WakeMethod.kt`, `AssistantInfo.kt` | Wake methods and their order; parsing the assistant settings |
| `assistant/ClaudeSession.kt`, `ConversationTracker.kt`, `Microphones.kt` | Follows a conversation after the hand-off: listening, over, auto-end |
| `assistant/CarState.kt` | Whether the phone is connected to Android Auto (auto-end only acts in the car) |
| `assistant/ClaudeEnder.kt`, `EndActivity.kt` | Ends Claude: invisible end screen, closing the session, audio focus, home, the microphone check |
| `assistant/WakeReporter.kt`, `WakeMessages.kt`, `WakeTest.kt` | Shared status, driver-facing messages, the setup test countdowns |
| `media/ClaudeMediaService.kt`, `TrustedCallers.kt` | The sideload-friendly Android Auto media tile and its caller allowlist |
| `car/ClaudeCarAppService.kt`, `TalkScreen.kt` | The car screen and its buttons: Talk, End, Open Claude (Car App Library) |
| `ui/MainActivity.kt` | Phone setup checklist, method tests, options |

Research notes: `docs/ending-claude-research.md` covers what other apps can do to end the assistant's session (AOSP-verified), audio-focus rules by Android version, and the Android Auto media and car-screen constraints.

To see what happens on a phone, connected over USB with debugging on:

```bash
adb logcat -s ClaudeEnder EndActivity WakeActivity ClaudeAssistant MediaSessionService:I
adb shell dumpsys audio            # focus stack, recorders, "AudioHardening" refusals
adb shell dumpsys voiceinteraction # Claude's assistant session
adb shell dumpsys activity processes ai.langguard.claudeauto   # process state and capabilities
```

"Claude" is a trademark of Anthropic. This is an unofficial personal project, not affiliated with or endorsed by Anthropic.

Released under the MIT License (see `LICENSE`).
