# Gheychi Lite contributor guidelines

These rules apply to AI-assisted changes and pull requests across the repository. Gheychi Lite is an SMS app for Android 6.0 (API 23) and newer. Protect message delivery and data first. Keep the app fast and make every visible action work end to end.

## Before changing code

- Identify the user flow, the expected result, and the behavior that existing users rely on. Trace the relevant code and reproduce reported bugs through the normal app entry point when possible.
- Compare practical approaches before choosing one. Check how the change could fail during startup, interruption, retry, or upgrade, and account for older data and Android versions where relevant. Keep the diff tied to the requested outcome.
- Fix the source of crashes, stalls, or inconsistent state. Keep immediate feedback on taps and make slow work visible while it runs. Expose a control only when the action behind it is ready to use.

## Verify Android behavior through ADB

- Use **ADB for all Android runtime testing**. Select the authorized test device, check its Android version and ABI, and install the exact APK you intend to verify. Drive the app with ADB input or instrumentation and inspect relevant logs or captures through ADB. Use a test device or profile with synthetic data. If a required device or test condition is unavailable, record the missing check and keep the PR in draft until it is verified.
- Build and run the repository's Core and Infrastructure tests for code changes. See the [build instructions](README.en.md#build-from-source) and [CI workflow](.github/workflows/test-build.yml). Host tests and CI build checks supplement ADB verification. For documentation-only changes, verify the text, links, and any changed examples. Keep shared claims consistent across the English and Persian docs.
- On the installed build, exercise every changed user flow and its relevant edge cases. Smoke-test adjacent flows when sharing code, data, navigation, or lifecycle behavior. For a major rewrite or release candidate, run the SMS and UI checks below across both interfaces wherever the features exist. Include Android 6 through ADB for changes affecting platform APIs, packaging, startup, or other compatibility-sensitive behavior. Test release builds for performance and release verification. Use physical hardware for device-specific claims such as multi-SIM behavior and responsiveness.
- Reproduce the original failure before a fix when practical, then verify that it is gone with the same steps. Reuse valid evidence for an unchanged build and scenario. Repeat a test when the build or conditions change, or when diagnosing an intermittent failure or measuring variability.
- Run real carrier SMS tests only with explicit authorization on controlled numbers. State which scenarios were exercised with synthetic inputs and which were verified over the carrier.

## Exercise the affected SMS and UI paths

- **Message lifecycle.** Verify that incoming SMS can be received and surfaced when the UI is closed or after ordinary background process death. Android's force-stop has different delivery rules. Check notification delivery and tap routing, send-status changes, multi-SIM selection and replies, and persistence after relaunch or upgrade as applicable. Verify what happens on failure and retry, including duplicate callbacks where relevant.
- **Inbox and navigation.** Exercise the first tap of changed features, opening a conversation, unread badges, and Back behavior. Search, compose, and Spam belong in the Minimal UI. The Full UI button is the sole entry to Full UI from the Minimal UI. Keep ordinary navigation within Full UI until the app task is cleared from Recents. SMS notification taps should open the relevant Minimal UI conversation. For changes to text entry, open the keyboard and check layout, focus, and scrolling.
- **Spam and important messages.** Test protected senders, OTPs, important alerts, genuine discount codes, and misleading promotions with fictional examples. Verify that protected senders bypass spam filtering and reporting. Check false positives and false negatives, verify unread Spam counts and live updates affected by the change, and make sure misclassified messages can be found and restored.
- **Readability and dates.** Check both Persian and English where affected, including right-to-left alignment, mixed Persian and Latin text, and both digit sets. Check sent and received message layout, SIM labels, and Solar Hijri and Gregorian dates. Verify that **Copy code** copies exactly the intended code and shows feedback. For timestamp changes, trace the timestamp source and test ordering and date groups across clock or time zone changes.

## Measure performance on the device

- Keep work that can wait off the startup path and main UI thread. Check launch, scrolling, and first-use responsiveness for the paths you change. A delay on the first tap still counts when later taps are fast.
- Compare before and after on the same device, build configuration, and representative synthetic inbox. Record cold and warm conditions, time to interactive content, and visible stalls as applicable. The cold-launch target is under **500 ms to a usable inbox** on representative hardware, including a low-end Android 6 device. `adb shell am start -W` can report activity launch timing. Confirm that the first inbox rows are visible and the app responds to input before using a measurement to claim the target was met.

## Protect privacy and prepare the PR

- Keep real SMS, contacts, phone numbers, OTPs, protected-sender configuration and hashes, private training data or models, database exports, and credentials out of Git, PRs, and release artifacts. Keep signing keys outside the repo. Inspect the diff and outgoing artifacts before sharing. Use fictional SMS in fixtures and in any optional screenshots or recordings. Share only logs checked for private data. Keep personal device serials and workstation paths out of shared scripts and docs.
- Review touched permissions, exported Android components, storage, and network requests for unintended access or SMS disclosure. Preserve users' messages and settings when testing. Get authorization before changing the default SMS app or taking a destructive action on an existing device or install.
- Describe the user-visible change and provide concise verification evidence in the PR. Include the tested build or commit, device class and Android version, relevant ADB steps, expected and observed outcomes, and which checks passed, failed, or could not be run. Request independent review for substantial changes, such as SMS delivery, navigation, spam rules, or Android compatibility changes. Share the build and privacy-safe UI evidence when it helps the reviewer reproduce the behavior.
