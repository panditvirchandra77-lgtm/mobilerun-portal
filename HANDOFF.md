# HANDOFF — Portal (Glasswing) fork

> Repo: `panditvirchandra77-lgtm/mobilerun-portal` (fork of droidrun/mobilerun Portal, Kotlin Android).
> Ye file har finished item ke baad update hoti hai. **No secrets here** — keys/tokens sirf phone pe (EncryptedSharedPreferences / Keystore) ya GitHub Secrets me.
> Last update: 2026-12-28 (IST), fix pass 2

## 1. Project layout (key files)

| Path | Kya hai |
|---|---|
| `app/build.gradle.kts` | applicationId `com.mobilerun.portal.vilas`, versionName/versionCode `gradle.properties` se |
| `gradle.properties` | `versionName`, `versionCode` (bump yahin) |
| `gradle/libs.versions.toml` | dependency versions |
| `app/src/main/AndroidManifest.xml` | services, activities, deep links |
| `app/src/main/java/com/mobilerun/portal/ui/MainActivity.kt` | main screen; cards attach yahan hote hain (`customProviderContainer`, `skydiveContainer*`) |
| `app/src/main/res/layout/activity_main.xml` | containers for cards |
| `app/src/main/java/com/mobilerun/portal/nebula/` | Nebula card + sign-in (1.1.3) |
| `app/src/main/java/com/mobilerun/portal/skydive/` | upstream "ChatGPT Skydive" (realtime ChatGPT voice). `ChatGptAccount.kt` = ChatGPT OAuth sign-in |
| `app/src/main/java/com/mobilerun/portal/service/MobilerunAccessibilityService.kt` | a11y tree, `getVisibleElements()`, `getPhoneState()`, screenshot, `ActionDispatcher` |

### Glasswing brain loop ("Custom Provider / own brain")
`app/src/main/java/com/mobilerun/portal/customprovider/`
- `CustomProviderAgentService.kt` — foreground service; on-phone agent loop: a11y screen → OpenAI-compatible `/chat/completions` (OpenClaw gateway) → JSON action → `ActionDispatcher`.
- `CustomProviderClient.kt` — OkHttp client (`/models`, `/chat/completions`).
- `CustomProviderConfig.kt` — base URL / model / goal in prefs; API key in EncryptedSharedPreferences.
- `CustomProviderCard.kt` — UI card (Base URL, API key, Model, Goal, Run/Stop/Clear log).
- `CustomProviderAgentState.kt` — shared run state + log.
- Models on gateway: `openclaw`, `openclaw/default`, `openclaw/main`, `openclaw/talk`.

## 2. Build / release (CI)
- Workflow: `.github/workflows/glasswing-build.yml` — har push to `main` pe `assembleDebug`, phir GitHub Release `v<versionName>-gw-<run_number>` with asset `portal-glasswing-<tag>-debug.apk`.
- `HANDOFF.md`-only commits CI skip karte hain (paths-ignore) taaki faltu release na bane.
- Local build: JDK 17 + Android SDK 34, `./gradlew assembleDebug`. (Hark sandbox me JDK/SDK nahi hai → yahan compile-check nahi hota; CI hi compiler hai.)
- Standing rule: push karke STOP — CI ka wait / APK download nahi.

## 3. Status — items 1-5

| # | Item | Status |
|---|---|---|
| 1 | Skydive (ChatGPT) card → **Nebula** card (`nebula/NebulaCard.kt`, `NebulaConnect.kt`, `NebulaAuthCallbackActivity.kt`): "Sign in with Nebula" = Custom Tab → https://www.nebula.gg/login (fallback external browser), deep link `nebulaportal://auth?token=…` capture, else manual "Nebula connected?" button; token in EncryptedSharedPreferences (`nebula_connect_secure`); Disconnect. "Talk (Glasswing brain)" runs the OpenClaw brain with the saved goal. ChatGPT path hidden: `MainActivity.SHOW_CHATGPT_SKYDIVE = false`, SkydiveTile + SkydiveAssist `enabled=false` in manifest (code untouched). Dependency `androidx.browser:1.8.0` added | ✅ done (CI compile pending) |
| 2 | Brain loop speed: compact elements (max 60, short kinds, 1-letter flags, dup labels dropped), history 6 steps, fixed 1.5 s sleep → settle-on-change (250 ms min, 1.5 s cap), unchanged screen → reuse screenshot + NOTE to model, batch up to 5 actions (`{"t","a":[..]}`), `max_tokens` 300 (ab 800, see 3b) + `reasoning_effort: low` (auto-dropped on HTTP 400), shared keep-alive OkHttp + warm-up, per-step `⏱ model ms · device ms` log, `⚡ Pick` model picker (times each model; Test auto-selects fastest until user picks) | ✅ done (CI compile pending) |
| 3 | Version bump → versionName 1.1.3 / versionCode 113 (CI tag `v1.1.3-gw-N`, asset `portal-glasswing-v1.1.3-gw-N-debug.apk`), README Hinglish note | ✅ done |
| 4 | Push to main, stop | ongoing (har item ke baad push) |
| 5 | **Kore voice** (`kore/`): port of nebula-one `KoreSpeaker`, `KoreAudioRoute`, `live/LiveClient|LiveProtocol|LiveEvent` + new `KoreSession` (threads, no coroutines), `KoreMic` (VOICE_COMMUNICATION → MIC, AEC+NS+AGC), `KoreVault` (Gemini key, Keystore AES-GCM), `KoreSettings` (Live model default `gemini-4-live`, echo gate ON, barge 6000, tail 300 ms), `KoreService` (FGS microphone), `KoreControls` ("🎤 Kore se bolo" + key field + model field, inside Nebula card). Tools: `run_goal{goal}` → `CustomProviderAgentService.start`, `stop_goal`, `goal_status`. Brain result → `CustomProviderAgentState.ResultListener` → Kore speaks one line; progress every ≥12 s / 3 steps. MODE_IN_COMMUNICATION + speaker, `MODIFY_AUDIO_SETTINGS` permission | ✅ done (CI compile pending, not device-tested) |

## 3b. Fix pass 2026-12-28 (after phone test of v1.1.3-gw-6)

| # | Problem (phone) | Fix |
|---|---|---|
| 1 | "🎤 Kore se bolo" kuch nahi karta, "Kore off" | Tap pe turant "Starting…" + button orange. RECORD_AUDIO + POST_NOTIFICATIONS runtime request (`ActivityCompat`), grant ke baad auto-start (`MainActivity.onRequestPermissionsResult` → `KoreControls.onPermissionResult`). Har failure status line me "Kore error: …" (service start exception, `startForeground` microphone refusal — pehle silently swallow hota tha, start crash, mic open fail, Gemini close/HTTP error). 5 s watchdog agar service ne kuch report na kiya. Live model default → `gemini-live-1` (GA, BidiGenerateContent), purana default `gemini-4-live` (bhi GA) auto-fallback: model refuse ho to ek baar dusra model try, jo chale woh save. Key ab documented `?key=` query param me (error text se scrub). Endpoint same: `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent` (source: ai.google.dev/gemini-api/docs/live, 2026-12-28). Button = start/stop toggle |
| 2 | Talk purana goal chala deta tha | Talk ab sirf goal field ka CURRENT text use karta hai (`NebulaCard.goalProvider` → `CustomProviderCard.currentGoal()`); field khali → Kore voice start. Goal field har edit pe prefs me mirror hota hai. "Clear log" → "Clear" = log + goal field + saved goal + lastResult saaf. Service START_NOT_STICKY, koi auto-replay nahi |
| 3 | `could not parse reply … reached the length limit` | `max_tokens` default 300 → 800 (saved 300 ek baar auto-migrate). `ReplyParser.kt`: full JSON, warna cut-off reply se complete actions salvage; dono fail → ek retry "ONE short JSON only" nudge ke saath. `finish_reason` read hota hai. Speed settings same (no fixed sleep, 60 el, 6-step history) |
| 4 | Buttons pe feedback nahi | `ui/PressFeedback.kt`: visible white ripple + 0.94 press scale on Talk, Kore, Run, Stop, Clear, Test, Save, ⚡ Pick, Sign in, Disconnect. Running state orange: "Running… tap to stop" (Run + Talk), Kore: "Connecting/🎙 Listening/🔊/⚙ … tap to stop". Test → grey "Testing…", Save → "Saved ✓" |
| 5 | Black background | `PortalApplication`: `AppCompatDelegate.MODE_NIGHT_NO` → hamesha light theme (Settings bhi). Log box light grey `#EEF0F3` + dark monospace text |
| 6 | Settings help | "Connect to Host" + "Developer Mode" ke neeche 11sp help line (strings `glasswing_help_*`) |

Untested on device (sandbox me SDK nahi): sab changes sirf CI compile se verified.

## 4. Latency causes found (brain loop, v1.1.2-gw-1)
- Har step ke baad fixed `SETTLE_MS = 1500` sleep.
- Poora system prompt + 12 history lines + up to 150 elements har step bheje jaate hain; `max_tokens` set nahi → model lamba "thought" likhta hai.
- Ek step = ek action (koi batch nahi) → har chhote kaam pe ek full model round-trip.
- Screen unchanged ho tab bhi naya snapshot + model call.
- Default model `openclaw/main` (agent-style, slow); koi model picker nahi.
- Timing log nahi tha (model ms vs device ms pata nahi chalta).

## 5. Known issues / gaps
- Koi bhi change device pe test nahi hua (sandbox me Android SDK nahi). CI compile hi pehla check hai.
- nebula.gg login token ko `nebulaportal://auth` pe redirect karta hai ya nahi — **unknown**; isliye manual "Nebula connected?" confirm fallback hai.
- Gemini Live model default `gemini-live-1`, fallback `gemini-4-live` (dono GA as of 2026-12-28). Reject ho to status line me exact error dikhega; "Live model" field me badlo.
- Brain service ko Kore background se start karta hai: Android 12+ `startForegroundService` mana kare to `startService` fallback (Kore ka mic FGS process ko foreground rakhta hai); us case me brain ki apni notification nahi dikhegi.
- `reasoning_effort` param gateway reject (HTTP 400) kare to client process-lifetime ke liye extras band kar deta hai.
- Settle: screen na badle to ~0.7 s, badle to settle hote hi; cap 1.5 s.

## 6. Next steps
1. CI run green hai ya nahi dekho (Actions tab). Fail ho to compile error fix karo.
2. Phone pe: Nebula sign-in → Glasswing card me model pick → Goal Run → log me `model Xms / device Yms` dekho.
3. Kore: Gemini key daalo → "Kore se bolo" → bolo goal → Kore brain ko deta hai.
