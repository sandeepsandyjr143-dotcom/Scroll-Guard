# MinuteMine 1.0: Google Play Console submission guide

- App: MinuteMine, package `com.sahix.minutemine`, versionCode 1, versionName 1.0, minSdk 26, targetSdk 36.
- Developer shown on the website: SAHIX Systems Engineering, info@sahix.in.
- Source: branch `main` (see MINUTEMINE_FINAL_RELEASE_AUDIT.md for the commit).
- Prepared 2026-12-28.

Each status means one of the following:
- **VERIFIED**: checked against the release build or the code.
- **NEEDS OWNER CONFIRMATION**: a legal or business choice that only the owner can make.
- **NEEDS DEVICE TEST**: needs evidence from a real phone.
- **NOT APPLICABLE**: does not apply to this app.

This guide gives recommended answers. It is not a promise that Google will approve the app. The owner enters every answer and is responsible for it.

Official sources were read on 2026-12-28:
- Data safety: https://support.google.com/googleplay/android-developer/answer/10787469
- Accessibility API: https://support.google.com/googleplay/android-developer/answer/10964491
- Foreground services: https://support.google.com/googleplay/android-developer/answer/13392821
- Health apps declaration: https://support.google.com/googleplay/android-developer/answer/14738291
- Target API: https://support.google.com/googleplay/android-developer/answer/11926878

Other Play Console Help pages are linked by topic. They were not re-read for this guide.

---

## A. Privacy Policy

| | |
|---|---|
| Field | Privacy policy URL (App content › Privacy policy, and the store listing) |
| Answer | `https://minutemine.sahix.in/privacy` |
| Evidence | On 2027-01-02 the flat routes returned HTTP 200 on a staged (preview) deployment, and every old `/minutemine/...` route returned a permanent 308 redirect to them. The production site still served the old `/minutemine/...` routes, so `/privacy` returned 404 on minutemine.sahix.in until the production deploy. This is the same URL the app opens, from `ui_privacy_policy_url` in `app/src/main/res/values/strings.xml`. `PublicLinksTest` checks that the app link and the website page match. |
| Note | Enter this URL only after the production deploy, once `https://minutemine.sahix.in/privacy` returns 200 publicly. `https://sahix.in/minutemine/...` is a different site (another Vercel account) and is not used. |
| Status | Routes VERIFIED on the staged deployment. **Production deploy pending owner approval.** |

## B. App access (sign-in details)

| | |
|---|---|
| Question | Is all or part of the app restricted (login, membership…)? |
| Answer | **All functionality is available without special access.** |
| Evidence | There is no login, account or paywall anywhere in the code. The release manifest has no INTERNET permission, so the app cannot sign anyone in. |
| Reviewer note (optional) | "No account needed. To see blocking, grant Accessibility after the in-app disclosure, add an app limit, then open that app." |
| Status | VERIFIED |

## C. Ads

| | |
|---|---|
| Question | Does your app contain ads? |
| Answer | **No** |
| Evidence | The release dependency tree has no ad SDKs. `AD_ID` is removed with `tools:node="remove"` in `AndroidManifest.xml`. The app has no INTERNET permission. |
| Status | VERIFIED |

## D. Content rating (IARC questionnaire)

| | |
|---|---|
| Category to pick | **Utility, Productivity, Communication, or Other** |
| Recommended answers | No violence, sexual content, profanity, drugs, gambling or simulated gambling. No user-to-user communication or user-generated content shared with others. Tasks and promises stay on the phone and are never shared. No sharing of the user's location. No digital purchases. |
| Evidence | There is no chat, social or sharing feature, and no network access. The block-screen messages are motivational text bundled in the app. |
| Status | NEEDS OWNER CONFIRMATION. The owner must answer the IARC questionnaire personally. The expected outcome is the lowest rating band, but the questionnaire decides the rating. Help: https://support.google.com/googleplay/android-developer/answer/9898843 |

## E. Target audience and content

| | |
|---|---|
| Question | Target age groups |
| Recommended | **18 and over** (optionally also 16–17). Do **not** select any age group under 13. |
| Why | The Privacy Policy says MinuteMine is "a general-audience self-management app and is not directed at children". Choosing under-13 groups would bring in the Families policy, which this release has not been assessed against. The commitment challenge is not designed for children, and the app is not a parental-control product. |
| Note | The Accessibility disclosure string `intro_why_not_collected` contains "If you are a child, ask a parent or trusted adult to help." It is harmless for an 18+ audience; the owner may remove it. |
| Status | NEEDS OWNER CONFIRMATION. This is the owner's decision; nothing here was guessed for them. Help: https://support.google.com/googleplay/android-developer/answer/9867159 |

## F. Data safety

See section 16 below for the full reasoning.

| Form question | Answer |
|---|---|
| Does your app collect or share any of the required user data types? | **No** |
| (If the form still asks) Is all user data encrypted in transit? | Not applicable: no data is transmitted. |
| Do you provide a way for users to request that their data is deleted? | Optional to answer when nothing is collected. If answered: **Yes**, with in-app deletion and the URL `https://minutemine.sahix.in/data-deletion` |

**Status:** VERIFIED from code and the build:
- The merged release manifest has no INTERNET permission. An Android app without INTERNET cannot open network sockets.
- The release dependency tree has 0 matches for firebase, gms, analytics, crash-reporting, ads or okhttp.
- `allowBackup=false`, and `data_extraction_rules.xml` excludes every domain from cloud backup and device transfer.
- The app has no exported content providers and shares no data with other apps.

**NEEDS DEVICE TEST** for runtime confirmation (no traffic from the app's UID). See the audit, item D-09.

## G. Account creation

**Answer:** The app does not let users create accounts. The account-deletion URL requirement does not apply.

**Status:** VERIFIED. There are no account classes, auth SDK or sign-in screens. Help: https://support.google.com/googleplay/android-developer/answer/13327111

## H. Account deletion

**Answer:** NOT APPLICABLE, because there are no accounts.

## I. Data deletion

**URL:** `https://minutemine.sahix.in/data-deletion` (live after the production deploy).

In-app deletion:
- Settings › Privacy & your data › **Delete all app data** (`DeleteAllDataFlow`, `LocalDataEraser.Scope.ALL`).
- Privacy Centre › Clear local history.
- Privacy Centre › Clear personal promise.
- Tasks › Delete task.
- Tasks › Clear completed history.

The Android options (Clear storage, Uninstall) are never blocked.

**Status:** VERIFIED in code and unit tests (`DeleteAllAppDataTest`). **NEEDS DEVICE TEST**: run the end-to-end check that deleted data stays deleted after reboot.

## J. Government apps

**Answer:** No. **Status:** NEEDS OWNER CONFIRMATION, a factual question about the developer. Nothing suggests a government affiliation.

## K. Financial features

**Answer:** "My app doesn't provide any financial features." **Status:** VERIFIED: there are no payments, loans, banking or crypto features, and no billing library.

## L. Health apps declaration

The form is required for all apps, including apps with no health features (answer/14738291).

| | |
|---|---|
| Relevant listed feature | Health and fitness › **Sleep Management**, defined by Google as "Apps dedicated to improving and tracking sleep patterns and quality". |
| What MinuteMine Sleep Mode does | A user-set bedtime and wake time. At night it restricts non-allowed apps, with an optional free-time allowance and reminders. A morning report shows **phone use** during the night. It reads no sensors and does not measure sleep, sleep stages or any health data. It has no Health Connect or body-sensor permissions. |
| Recommendation | **Declare "Sleep Management".** Do not automatically answer "no health features". Sleep Mode is presented as helping people keep a calmer bedtime, which is close to "improving sleep patterns". Declaring a feature that is marginal is lower risk than leaving out one a reviewer thinks applies. If the owner prefers "My app doesn't provide any health features", the store listing must not describe Sleep Mode as improving or tracking sleep, only as limiting phone use at night. |
| Constraint either way | Do not claim any medical benefit. The Terms (§1) already say MinuteMine is "not medical or mental-health treatment". |
| Status | NEEDS OWNER CONFIRMATION |

## M. Trader status (EU Digital Services Act)

| | |
|---|---|
| Question | Are you a trader? |
| Recommendation | Not chosen here. Google defines a trader as someone acting for purposes relating to their trade, business, craft or profession. If the owner declares as a trader, Google shows the trader's verified contact details (such as address, phone and email) publicly to EU users. |
| Evidence | The app is free with no monetisation. The developer name "SAHIX Systems Engineering" suggests business activity. No registration number or address has been given or verified. |
| Status | NEEDS OWNER CONFIRMATION. This is a legal status. The official Help page could not be fetched on 2026-12-28 (the tried URL returned 404), so use the link Play Console shows on the form. |

## N. App category

**Recommendation:** Category **Productivity**, app type **App**. Optional tags: time management, digital wellbeing.

**Status:** VERIFIED that the scope fits: app limits, focus sessions, tasks and a bedtime routine. The owner makes the final choice.

## O. Accessibility API declaration

Play Console: App content › Sensitive permissions and APIs › Accessibility API.

| Field | Recommended answer |
|---|---|
| Is the app an accessibility tool? | **No.** `isAccessibilityTool` is not set in `res/xml/accessibility_service_config.xml`. |
| Core feature using the API | "MinuteMine is a digital-wellbeing app. The user chooses apps to limit. The Accessibility service detects which app's window is in the foreground, and where it is on screen, so MinuteMine can show its own block screen over a limited app once the user's time limit, cooldown, Focus session or Sleep Mode schedule applies." |
| What the service reads | Window state and window-list change events (`typeWindowStateChanged`, `typeWindowsChanged`). For each window it reads the window bounds (`getBoundsInScreen`), the window type, and the root node's **package name**. It reads no node text, child nodes, view IDs, content descriptions or password fields. It performs no actions (no `performAction` or `dispatchGesture`) and takes no screenshots. |
| Why `canRetrieveWindowContent="true"` is needed | `AccessibilityWindowInfo.getRoot()` and `rootInActiveWindow` return null without it. They are the only reliable way to get each window's package name for multi-window, split-screen, pop-up and Recents covers (`BlockerAccessibilityService.snapshotWindows`). `flagRetrieveInteractiveWindows` is needed to list windows. Narrowing either would break per-window blocking, so they are kept, and the code reads only `packageName` from the root node. |
| Personal or sensitive data collected or shared? | **No.** Everything is processed on the device. There is no INTERNET permission. Only package names and usage times for apps the user limits are stored locally. |
| Prominent disclosure | `AccessibilityIntroActivity` stage 1 ("Why Accessibility?"). It appears before every route to Accessibility settings: SetupGuide › AccessibilityIntro stage 1 is the only entry, and the walkthrough is reachable only after stage 1. It explains what is read (app name and window position), why (to show the block screen), where it is stored (on this phone only), that nothing is shared (no internet permission), what is not read (screen text, messages, passwords, typing, screenshots), how to revoke it, and what happens on decline (limits are saved but not enforced). Consent is the affirmative button **"Agree and open settings"**; **"Not now"** declines. It is separate from other disclosures. |
| Video | Required. See the checklist below. |
| Status | VERIFIED in code. Device-recorded video: NEEDS DEVICE TEST. |

**Accessibility video checklist** (one continuous screen recording, about 1–2 minutes, release build installed from the Play internal testing track):
1. Launch MinuteMine from the launcher, starting with Accessibility off.
2. Reach the disclosure: Setup guide › Accessibility › choose phone › **"Why Accessibility?"**. Hold until the full text is readable.
3. **Decline flow:** tap **Not now** and show the toast "You can turn it on later…". Show that the limits are saved but not enforced.
4. **Consent flow:** open the disclosure again and tap **Agree and open settings**. In Android Settings › Accessibility › MinuteMine Blocker, turn it on and accept Android's own dialog.
5. Return to MinuteMine and show the live status reporting it active.
6. **Core feature:** add a 1-minute limit to a test app, open that app, use up the limit, and show the MinuteMine block screen appearing.
7. Show that Settings, the phone dialer and the home screen still open while the block is active.
8. Show how to revoke: Android Settings › Accessibility › MinuteMine Blocker › Off.

## P. Foreground service declaration (special use)

Play Console: App content › Foreground service permissions.

| Field | Recommended answer |
|---|---|
| Service | `com.scrollguard.TimerService`, type `specialUse`, with the subtype property "App usage timer and blocker" in `AndroidManifest.xml` |
| Feature name | Focus session timer |
| Description | "When the user starts a Focus session, MinuteMine runs a foreground service that counts the session down every second, enforces the session's app restrictions in real time, and shows an ongoing notification with the remaining time and protection status. The service runs only while a session the user started is active." |
| User initiation | The user taps Start Focus session (`MainActivity` → `TimerService` action `START`). After a reboot or app update it resumes only if a session was already running (`BootReceiver`, action `RESUME`). |
| User-visible behaviour | An ongoing notification shows the phase, the time remaining, and a warning if Accessibility protection stops. Tapping it opens MinuteMine. |
| Impact if deferred or interrupted | "A deferred or killed timer stops counting the session and stops enforcing it, so restricted apps become usable during a session the user asked to keep, and the remaining time shown would be wrong. This is user-perceptible and time-critical; WorkManager or alarms cannot provide second-by-second enforcement." |
| How the user stops it | End the session in MinuteMine (`FocusSessionController` → `RESET`, which calls `stopForeground` and `stopSelf`). It also stops automatically when the session ends (`tickRunnable` → `stopSelf`) or when the user deletes all app data. If commitment verification is on, ending early first asks for the challenge the user chose; verification can be turned off in Settings. |
| Why no other service type fits | The service is not media, location, health, data sync, a phone call or connected-device work. It is a user-started countdown with on-device enforcement, which matches the `specialUse` description. |
| Video | Start a Focus session, show the notification, open a restricted app (blocked), end the session, and show that the notification is gone. |
| Status | VERIFIED in code. Battery impact: NEEDS DEVICE TEST (no measurements were made, so none are claimed). |

## Q. Other declarations triggered by the final AAB

| Item | Answer | Status |
|---|---|---|
| `SCHEDULE_EXACT_ALARM` | Not auto-granted from Android 14. The app requests it through the system settings screen for task and bedtime reminders the user schedules. Android currently asks for **no Play Console declaration** for SCHEDULE_EXACT_ALARM, unlike USE_EXACT_ALARM, which is **not** requested. | VERIFIED (manifest) |
| `SYSTEM_ALERT_WINDOW` | Used only so a due **attention** task reminder can bring its own reminder screen to the front (owner decision 2026-12-27). The app never adds `TYPE_APPLICATION_OVERLAY` windows (`ManifestPermissionsTest`). Play has no separate form for it; describe it in review notes if asked. | VERIFIED |
| `PACKAGE_USAGE_STATS` | A special app-access permission, granted by the user in Settings. No Play form; covered by the Privacy Policy. | VERIFIED |
| `USE_FULL_SCREEN_INTENT` | **Not requested.** Removed with `tools:node="remove"`; a test fails if it returns. No FSI declaration is needed. | VERIFIED |
| `QUERY_ALL_PACKAGES` | **Not requested.** Narrow `<queries>` are used for LAUNCHER, HOME and alarm intents. No declaration is needed. | VERIFIED |
| Advertising ID | Removed (`AD_ID` `tools:node="remove"`). Answer **"No"** to "Does your app use advertising ID?". | VERIFIED |
| Target API | 36. Google's page says that from 31 Aug 2026 new apps must target API 36. | VERIFIED |
| News, COVID-19, gambling, VPN, background location | Not applicable. | NOT APPLICABLE |

---

## 16. Data safety: detailed verification

Google's definitions (answer/10787469):
- "'Collect' means transmitting data from your app off a user's device."
- "User data accessed by your app that is only processed locally on the user's device and not sent off device does not need to be disclosed."
- Handing data to another app on the device counts as sharing.

| Claim | Verdict | Evidence |
|---|---|---|
| Collects user data: **No** | Correct | No INTERNET permission in the merged release manifest, so the app process cannot open sockets. No SDK that sends data. Backup and device transfer are disabled for every domain. |
| Shares user data: **No** | Correct | No exported providers. Intents leaving the app open the browser with a fixed public URL, Android Settings screens, or App info; none carry user data. |
| Users can create accounts: **No** | Correct | No account code. |

These answers would stop being true if a future build adds INTERNET, Firebase, crash reporting, analytics or backup. `ManifestPermissionsTest` fails the build if INTERNET or the other forbidden permissions return.

**Sensitive data accessed on the device but not "collected":**
- the installed app list (launchable apps only);
- foreground-app identity and window positions, through Accessibility;
- per-app usage time, through Usage Access;
- task titles and notes;
- Sleep schedules and the nightly phone-use summary;
- the personal promise text;
- commitment history.

All of it is in private app storage, protected by the Android sandbox. The Privacy Policy section 2 discloses each item, why it is used, and how long it is kept.

**Not counted as app collection:** the browser loading a Sahix page; Google Play installing and updating the app; Android system services. The Privacy Policy part B describes the website hosting (Vercel request data) separately.
