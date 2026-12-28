# HANDOFF — Portal (Glasswing) fork

> Repo: `panditvirchandra77-lgtm/mobilerun-portal` (fork of droidrun/mobilerun Portal, Kotlin Android).
> Ye file har finished item ke baad update hoti hai. **No secrets here** — keys/tokens sirf phone pe (EncryptedSharedPreferences / Keystore) ya GitHub Secrets me.
> Last update: 2026-12-28 (IST)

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
| 2 | Brain loop speed: compact elements (max 60, short kinds, 1-letter flags, dup labels dropped), history 6 steps, fixed 1.5 s sleep → settle-on-change (250 ms min, 1.5 s cap), unchanged screen → reuse screenshot + NOTE to model, batch up to 5 actions (`{"t","a":[..]}`), `max_tokens` 300 + `reasoning_effort: low` (auto-dropped on HTTP 400), shared keep-alive OkHttp + warm-up, per-step `⏱ model ms · device ms` log, `⚡ Pick` model picker (times each model; Test auto-selects fastest until user picks) | ✅ done (CI compile pending) |
| 3 | Version bump → versionName 1.1.3 / versionCode 113 (CI tag `v1.1.3-gw-N`, asset `portal-glasswing-v1.1.3-gw-N-debug.apk`), README Hinglish note | ✅ done |
| 4 | Push to main, stop | ongoing (har item ke baad push) |
| 5 | **Kore voice** ("Kore se bolo"): Gemini Live voice Kore (port of nebula-one `kore/`: KoreSession, KoreMic, KoreSpeaker, KoreAudioRoute, echo gate) → tools `run_goal{goal}` / `stop_goal` → Glasswing brain loop; VOICE_COMMUNICATION mic + AEC/NS/AGC + MODE_IN_COMMUNICATION; Gemini key settings field (Keystore) | ⏳ pending |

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
- Gemini Live model name nebula-one jaisa (`gemini-4-live`) — agar Gemini reject kare to Kore card me model field badlo.

## 6. Next steps
1. CI run green hai ya nahi dekho (Actions tab). Fail ho to compile error fix karo.
2. Phone pe: Nebula sign-in → Glasswing card me model pick → Goal Run → log me `model Xms / device Yms` dekho.
3. Kore: Gemini key daalo → "Kore se bolo" → bolo goal → Kore brain ko deta hai.
