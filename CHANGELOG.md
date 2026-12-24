# Changelog

## 2.1.0 - 2026-12-23

- Release the v2.1 changes with a non-beta app version and a higher Android version code.
- Add experimental iCloud support, cross-calendar copying, expanded event timing, setup and view preferences, and encrypted Google credentials.
- Add reusable text or emoji event tags and hide Feed alerts when no iCal feeds are configured.
- iCloud remains experimental; keep another copy of important calendars and verify remote changes.
- Validation: 261 unit tests passed; four optional previews were skipped. Signed release build and release vital lint passed. No on-device upgrade was tested.

## 2.1.0-beta.4 - 2026-12-23

- Add reusable text tags alongside emoji tags; select either to prefix event titles.
- Display existing text tags as text, while preserving compatibility with older exported event titles.
- Hide Feed alerts in notification settings when no iCal feeds are configured.
- Validation: 261 unit tests passed; four optional previews were skipped. Signed release build and release vital lint passed. No on-device upgrade was tested.

## 2.1.0-beta.3 - 2026-12-20

### Customization and first launch

- Add View > Preferences for default view, themes, hiding future events, and agenda preferences. Keep source visibility/diagnostics under View without duplicating options.
- Choose Day, Week, Month, or Agenda as the starting view. Preserve the previous default-agenda setting until a new default is chosen.
- Replace the general first-launch experience with a compact four-page guide. Skip the entire guide or individual customization/calendar steps; accounts are optional.
- Show the guide only on a fresh installation, not when upgrading. Persist dismissal before opening it, retain progress through screen recreation, and allow manual reopening under Settings > About > Help > Setup guide.
- Keep Google setup focused on Google credentials instead of repeating general calendar/account navigation.

### Credential protection

- Encrypt Google OAuth client values and access/refresh tokens with AES-GCM using a device-local Android Keystore key.
- Migrate existing plaintext credentials together before use. Never use plaintext as a fallback when encryption/decryption fails; report the problem and allow reconnection.
- Update Google sign-in, background/API sync, and event editing to read/write encrypted credentials. Forgetting Google credentials also removes the encryption key.
- Protect Google credential entry from screenshots, autofill/keyboard learning, and saved form state, matching the existing iCloud entry safeguards.
- Preserve iCloud's existing encryption key/format and all Android cloud-backup/device-transfer exclusions.
- No developer cloud storage, telemetry, or personal-data repository uploads are added. Provider sync still sends calendar data to Apple/Google over HTTPS.
- Calendar databases, caches, and feed URLs remain app-private rather than app-level encrypted; this release's encryption scope is account credentials/tokens.
- Validation: 257 unit tests passed; four optional previews were skipped. Release vital lint and signed release/instrumentation APK builds passed. No phone was connected for an on-device upgrade check.

## 2.1.0-beta.2 - 2026-12-20

### Independent app identity

- Change the Android application ID and code namespace to `com.walleye001.flipcal2`, including test packages and source layout.
- This installs separately from beta.1 and older releases. Export/import device events and reconnect accounts/feeds; existing app-private data does not migrate automatically. Keep the old installation until the new one is verified.
- Preserve all historical tags, releases, and signed APKs in the standalone `walleye001/flipcal2` repository.
- Keep stable/beta update checks and installed-version changelogs pointed at that repository. Reject downloaded APKs that do not match the installed app's package.
- Use MPL-2.0 for ongoing development, preserving original MIT notices and previous MIT grants. Bundle the current license and attribution notices in new APKs.
- Validation: 247 unit tests passed; four optional preview tests were skipped. Debug and instrumentation APK builds, the signed non-debuggable release build, and release vital lint passed. No device was connected for real-account or on-device checks.

## 2.1.0-beta.1 - 2026-12-19

Prerelease compared with **v2.0.0**. iCloud remains experimental; keep another copy of important calendars.

### Major additions

- Experimental iCloud Calendar integration using CalDAV: connect with an Apple app-specific password, discover calendars and write permissions, and select one calendar.
- Add, edit, and delete supported iCloud events. Changes are queued locally, use conditional server writes, and expose conflicts and uncertain writes rather than silently overwriting or repeatedly creating events.
- Persistent iCloud occurrence caching: show saved events while refreshing, reuse unchanged resources, and retain previously prepared date ranges across navigation and app restarts.
- Background Auto-sync now includes the selected iCloud calendar alongside enabled iCal feeds and Google calendars. Supported iCloud reminders and opt-in new-item notifications integrate with the existing notification system.
- Create new Google and iCloud calendars, or select existing calendars, from Manage feeds > Add.
- Copy/convert an individual event from Share to available writable calendars of a different type: Device, Google, or iCloud. Ask Delete/Keep only after destination confirmation and only when the original can be safely deleted.
- Shared multi-day, overnight, all-day, and second-precision timing across event editing, display, import/export, provider payloads, and reminders. Upgrade device-event storage without discarding calendars or exclusions.

### Calendar and D-pad improvements

- Sort event rows by date, all-day first, then actual start timestamp, including cached events and newly added iCloud events.
- Keep one-minute time-picker adjustment. Holding up/down on the minute control for two seconds steps to a quarter-hour; continued holding steps every half-second, with normal hour rollover.
- Group optional seconds behind an expandable control; hiding them preserves values.
- Keep the gear opening Settings. OK on the date navigator refreshes enabled sources without moving to another day.
- Show brief disappearing refresh feedback only after successful all-source work; report incomplete refreshes explicitly.
- Add separate Google, iCal, iCloud, and device load-diagnostic switches under View, all off by default. Multiple diagnostics rotate in one compact label.
- Replace the generic iCloud letter marker with a transparent-background source icon.

### Settings and documentation

- Put account configuration under Accounts and calendar management under Calendars > Manage feeds.
- Order Calendars as Auto-sync, Manage feeds, Notifications, Import / Export.
- Add expandable Google, iCloud, iCal, and device-calendar groups and broader source-management/sync feedback.
- Explain iCloud read-only restrictions without weakening editing safeguards.
- Shorten About and provide topic-based help.
- Update README with all four sources, setup/navigation, transfers, security boundaries, known limits, code layout, and fictional-data previews.
- Include the feature/theme galleries and illustrated setup, LocalSend, and companion-phone iCal guides added since v2.0.0.

### Safety and reliability

- Store iCloud credentials encrypted with a per-install Android Keystore key; keep iCloud caches in app-private no-backup storage.
- Recheck account identity and source snapshots before deleting originals. Google transfers use event ETags and captured settings generation.
- Do not treat a queued or uncertain iCloud create as a confirmed copy. Preserve originals after interrupted transfers and advise checking the destination before retrying.
- Preserve caches and existing reminder schedules on failed/incomplete refreshes.
- Classify Google connection/DNS failures without logging hostnames, tokens, or calendar URLs in the new diagnostics.
- Public builds no longer read OAuth values from a local secrets file into BuildConfig; remove the obsolete build-time credentials template.
- Publish a non-debuggable release-mode beta with the same signing certificate as v2.0.0 for in-place updates; no private signing key is included.
- Exclude preferences and private files from Android cloud backup and device transfer, preventing Google tokens, feed URLs, and cached remote data from being copied. Keep local device-event database backup available.

### Known limits

- iCloud uses one selected calendar and polling, not push sync. Initial uncached ranges still require preparation; Android may delay background checks and notifications.
- iCloud invitations, recurrence exceptions, complex recurrence, unsupported alarms/time zones, and some daylight-saving times remain view-only. Existing iCloud series edits/deletions affect the whole series; series timing, tags, and alarms cannot be changed here. Event spans are limited to 366 days.
- Google transfers copy the selected occurrence, not an entire remote series. iCloud whole-series creation is not offered when exclusions cannot be preserved; single-occurrence iCloud series deletion is not supported.
- iCal subscriptions are read-only. Device calendars do not automatically sync.
- Unconfirmed copies can still arrive later; verify the destination before retrying to avoid duplicates.
- Google Calendar permissions are not supported by Google's documented google.com/device flow. Browser OAuth remains necessary for Google Calendar.
- This beta is not a guarantee against compromise of a rooted phone, malicious apps with elevated access, or provider failures. Do not clear app data or uninstall without exporting important device events.

### Release verification

- 245 unit tests passed; the four optional fictional-data preview cases were run separately and rendered in Dark/Miami themes.
- Android API 29/31 backup-rule tests cover legacy backup, cloud backup, and device transfer while preserving device-database eligibility.
- The signed, non-debuggable release APK matches v2.0.0's signing certificate; release vital lint passes.
- Source/history and APK checks found no account credentials or installation encryption/signing keys. Binary private-key-shaped hits were traced to unused public Google API Client test fixtures, not app secrets.
- Full debug lint remains blocked by a pre-existing machine-local SDK-path property escaping error. This beta is not security-certified.
