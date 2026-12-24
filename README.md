<h1 align="center">flipcal2</h1>

<p align="center">
  <strong>Your calendars. Your flip phone.</strong><br>
  A D-pad-first calendar for Android flip phones. Keep your plans close without reaching for a smartphone.
</p>

<p align="center">
  <a href="https://github.com/walleye001/flipcal2/releases/latest"><strong>Download latest release</strong></a>
  &nbsp;&middot;&nbsp;
  <a href="https://github.com/walleye001/flipcal2/releases/tag/v2.0.0"><strong>Previous v2.0.0</strong></a>
  &nbsp;&middot;&nbsp;
  <a href="#calendar-sources">Find your calendar</a>
  &nbsp;&middot;&nbsp;
  <a href="CHANGELOG.md">What's new</a>
</p>

## More calendar. Less phone.

- **See what matters.** Choose your default day, week, month, or agenda view, with all-day events first and appointments in time order.
- **Use the keys you already have.** Navigate with the D-pad, OK, and contextual soft keys. No touchscreen required.
- **Bring your calendars together.** Follow iCal feeds, connect Google Calendar, add experimental iCloud, or keep everything local.
- **Make plans on the go.** Create supported events and set reminders, including overnight and multi-day events.
- **Keep useful information offline.** Device calendars need no account; saved iCloud events remain visible while the app refreshes.
- **Take your plans with you.** Import and export `.ics` files, send them with built-in LocalSend, or copy events between calendar types.

<p align="center">
  <img src="docs/images/beta-icloud-calendar.png" alt="Your day at a glance: Dark theme with all-day and timed iCloud events in chronological order" width="210">
  &nbsp;
  <img src="docs/images/beta-event-timing.png" alt="Plans that last more than a day: Miami theme with separate start and end dates" width="210">
</p>

<p align="center"><sub>Actual app views with fictional data, in Dark and Miami. Screens show v2.1 beta; appearance varies by device.</sub></p>

**Compatibility:** Android 10 or later. TCL FLIP 2 users need a compatible AOSP setup. **Not for KaiOS.**

**Current release:** The v2.1.0-beta.4 build is promoted as the latest release. Its tag, APK filename, and in-app version still say beta.4; the APK is unchanged. iCloud remains experimental: keep another copy of important calendars and verify remote changes. [v2.0.0](https://github.com/walleye001/flipcal2/releases/tag/v2.0.0) remains available.

## Getting started

1. **Download and install** the release APK above. Android may ask you to allow installation from your browser or file manager.
2. **Start without an account.** Open flipcal2, choose **+New**, and save an event in a device calendar.
3. **Make it yours.** Choose your default view and theme under **Settings > View > Preferences**, then add the calendars you want to follow.

The app offers a short setup guide on a fresh installation. Skip the entire guide or individual customization/calendar steps; no account is required. Updates do not reopen it. Run it again under **Settings > About > Help > Setup guide**.

**Switching from beta.1 or an older release?** Beta.2 starts the independent app identity, `com.walleye001.flipcal2`, and installs separately from the original `com.evdeman.flip2calendar`. Export important device events from the old app, import them into the new app, reconnect accounts/feeds, and restore your preferences. Keep the old app until you verify the transfer. If Google sign-in offers an app chooser, select the new installation.

Later releases with the same app identity can update in place. **Export important device events before uninstalling or clearing app data.**

<details>
<summary>Installation help and device requirements</summary>

- Internet access is needed for subscriptions, cloud sync, and app updates, not for device calendars.
- Google setup needs a browser on the phone and your own web OAuth client. Routine sync does not need the browser after sign-in.
- iCloud setup needs an Apple Account with two-factor authentication and an [app-specific password](https://support.apple.com/en-us/102654). You can generate it on another device.
- LocalSend needs both devices on the same Wi-Fi.
- For TCL FLIP 2/AOSP setup and device guidance, see the [original project](https://github.com/jevdemon/flip2calendar).

With USB debugging enabled, you can install using ADB:

```powershell
adb install -r flipcal2-v2.1.0-beta.4.apk
```

Use your downloaded APK's actual filename. An APK with a different signing certificate cannot update the existing app; do not uninstall to work around this without exporting local events first.

</details>

## Calendar sources

Use one source or combine several. A Google account is not required to use the app.

| Source | What you can do | What you need |
| --- | --- | --- |
| **[Device](#device-calendars)** | Create and edit events offline inside flipcal2 | No account |
| **[iCal feed](#icalendar-feeds)** | Follow a subscribed calendar; refresh automatically or manually | A subscription URL; feeds are read-only |
| **[Google Calendar](#google-calendar)** | Create and edit events in writable calendars | Google account, OAuth client, and browser for setup |
| **[iCloud / experimental](#icloud-calendar)** | View, create, and edit supported events in one selected calendar | Apple app-specific password and calendar permission |

**Looking for another provider?** If it offers an iCal/ICS subscription URL, use the [iCal feed setup](#icalendar-feeds). This can cover shared, work, school, and other calendars, depending on the provider and your account's sharing permissions; it is **read-only**, not a native account connection. Look for **Subscribe**, **iCal**, **ICS**, or **webcal** in the provider's calendar settings. Keep private subscription links private.

There is no native Outlook/Microsoft 365 account sign-in. For those and other providers, use an available subscription URL or an exported `.ics` file instead.

**Already have an `.ics` file?** [Import it into a device calendar](#import-and-export-files). Importing a file makes a local copy; it does not subscribe to future changes.

**Using Apple Calendar?** Connect the account that actually stores your events: [iCloud setup](#icloud-calendar) for iCloud-backed calendars, or [Google setup](#google-calendar) for Google-backed calendars. For a read-only subscription, use an iCal URL instead. Calendars stored only on another device need an export/transfer first.

**Accounts** connects Google and iCloud. **Calendars > Manage feeds** adds, selects, and organizes calendars. Its expandable groups keep sources together without mixing account setup with calendar preferences.

<a id="device-calendars"></a>

<details>
<summary>Set up an offline device calendar</summary>

The built-in Device calendar is ready to use. For another calendar, open **Settings > Calendars > Manage feeds > Add > Device calendar**.

Expand the device group and select a calendar to rename or export it, or delete an added calendar and its events. These calendars live inside flipcal2; they do not automatically sync with another phone or provider.

</details>

<a id="icalendar-feeds"></a>

<details>
<summary>Set up an iCal subscription from your provider</summary>

1. Open **Settings > Calendars > Manage feeds > Add > iCal feed**.
2. Enter the subscription URL and an optional name.
3. Expand the iCal group to enable, edit, or remove a feed.
4. Choose **Calendars > Auto-sync** for periodic checks, or use **Sync** for a manual refresh.

Prefer HTTPS feeds. `webcal` and `webcals` links are converted to HTTPS; HTTP is also supported but is not encrypted in transit. If typing a long link is difficult, transfer or copy it using a method your phone supports.

Subscriptions are read-only. To add something to a shared calendar, use a writable cloud account or the file-transfer workflow below. Subscribing to a calendar you already connected through another source can show the same event twice.

</details>

<a id="google-calendar"></a>

<details>
<summary>Connect Google Calendar</summary>

1. Open **Settings > Accounts > Google > Google setup**.
2. Enter your web OAuth client credentials, or choose **Receive JSON via LocalSend** to receive your downloaded credentials file.
3. Review the fields and choose **Save and Continue** to sign in through the browser.
4. Expand Google under **Calendars > Manage feeds** to select enabled calendars.

Receiving a credentials file does not automatically save it or start sign-in. The authorized redirect URI must exactly match `http://localhost`, without a trailing slash. See the upstream [Google OAuth setup guide](https://github.com/jevdemon/flip2calendar/blob/main/README.md#google-oauth-setup-required) for creating the client.

Routine synchronization uses the Calendar API without requiring Google Play Services or an open browser. Re-enable the browser if Google asks you to sign in again. Google's [device-code flow](https://developers.google.com/identity/protocols/oauth2/limited-input-device#allowedscopes) does **not** support Calendar permissions, so google.com/device cannot replace this setup.

</details>

<a id="icloud-calendar"></a>

<details>
<summary>Connect iCloud Calendar / experimental</summary>

1. Generate an [Apple app-specific password](https://support.apple.com/en-us/102654), not your normal Apple Account password.
2. Open **Settings > Accounts > iCloud**, enter your account email and app-specific password, and connect.
3. Select a discovered calendar under **Calendars > Manage feeds > iCloud**. Only one iCloud calendar is selected at a time.
4. Choose that calendar when creating an event. Remote changes are queued locally and synced when online.

A shared calendar must grant your connected account write access. Event details explain whether an item is read-only because of permissions, a conflict, or an editor limitation.

Use **Accounts > iCloud > Review sync issues** for conflicts or pending changes. Disconnecting removes the account's local credentials, encryption key, cache, and reminders; confirm before discarding pending changes. Revoke the app-specific password separately in your Apple Account when appropriate.

</details>

<details>
<summary>Add an existing cloud calendar or create a new one</summary>

Choose **Calendars > Manage feeds > Add > Google calendar / iCloud calendar**. Connect the account if prompted, then use an existing calendar or create a new one.

Creation requires connectivity and permission. If confirmation fails, refresh the calendar list before retrying: the calendar may already have been created.

</details>

## Made for the D-pad

**OK** selects. **Left/right** moves between days when the day panel or event list is focused. The bottom labels tell you what the soft keys do.

Press **OK on the date between the arrows** to refresh enabled sources without losing your place. The gear opens Settings.

<details>
<summary>Controls, views, themes, and event editing</summary>

| Control | Action |
| --- | --- |
| **D-pad** | Move through buttons, dates, events, and menus |
| **OK** | Select the highlighted item |
| **Left soft key** | Follow the bottom-left label; **+New** on the calendar |
| **Right soft key** | Follow the bottom-right label; cycle views on the calendar, **Back** in Settings |
| **\*** | Return to today in the current view |
| **#** | Focus the top navigation |

Soft keys change with the screen. The event editor uses left **Back** and right **Save**.

### Find the right view

- **Day:** Open an event for its details.
- **Week:** Select a date and browse its events.
- **Month:** Move through the grid and press OK to open a day.
- **Agenda:** Open **Settings > View > Preferences > Agenda preferences**. Configure 0-30 days of history and 1-60 days ahead.

### Choose your look

Open **Settings > View > Preferences** to choose the default Day, Week, Month, or Agenda view, hide future events, and select one of 13 themes, including Dark, Miami, Ember, and high-contrast yellow. Your chosen view is used on the next launch; an existing "start in agenda" preference is preserved until you change it. [Browse the theme gallery](docs/images/theme-previews-day.png).

Source visibility is separate from sync: hiding Google, iCal, or iCloud events does not turn off their background work or reminders. Optional source diagnostics are off by default; multiple enabled diagnostics rotate in one compact label.

### Make an event

Choose **+New**, select a writable calendar, enter the details, and save. Supported events can include a location, description, a reusable text or emoji tag, and reminders. The selected tag prefixes the event title in flipcal2; existing text tags now display as text. Device calendars also support weekly, monthly, or yearly recurrence and individual-occurrence edits.

Start and end dates are separate. For an all-day event, the end date is the **last included day**; for an overnight event, select a later end date.

In either time picker, focus the minutes:

- **Tap up/down** for one-minute adjustment.
- **Hold for two seconds** to step to the previous/next quarter-hour.
- **Keep holding** to step every half-second; release to return to normal taps.

Press OK to accept. **Seconds** expands optional precision controls; hiding them preserves their values. Existing nonzero seconds are shown when editing.

</details>

## Stay up to date

**Settings > Calendars > Auto-sync** schedules enabled iCal feeds, Google calendars, and the selected iCloud calendar. Manual refresh is available from the date navigator or **Manage feeds > Sync**.

Saved events remain available when a refresh fails. Successful manual refreshes show brief **Feeds refreshed** feedback; incomplete refreshes are reported rather than presented as success.

Set alerts under **Settings > Calendars > Notifications**. Android permissions and battery management can affect when sync and reminders run.
The **Feed alerts** control appears only when at least one iCal feed is configured.

<details>
<summary>Background sync, reminders, and app updates</summary>

- Auto-sync intervals range from 15 minutes to 24 hours; **Off** disables periodic network checks. Open the updated app once to enable scheduling for existing sources.
- iCloud also checks on launch/resume and every 15 minutes while the main screen is active. This is polling, not push sync.
- Google and iCloud prepare a rolling window around today, from 30 days ago to 60 days ahead. Other ranges may need loading; infinite recurring series are not expanded all at once.
- Cached iCloud occurrences survive app restarts and stay visible during revalidation. An initial uncached range still takes time to prepare.
- iCal alerts are on by default. Supported event alarms take precedence; otherwise timed events default to 10 minutes before, and all-day events to 6 PM the previous day.
- iCloud alerts are opt-in. Supported alarms use the normal reminder system; unsupported alarms are not replaced with invented times.
- Opt-in new-item notifications do not announce the initial iCal/iCloud import or ordinary edits.
- Google popup reminders follow event overrides or calendar defaults and need network access to refresh. On Android 15+, reopen the app after reboot to restore them.
- Android notification/exact-alarm permissions and network/battery restrictions can delay delivery. Cached iCal/iCloud reminders can be restored after reboot.

For app updates, open **Settings > Updates > Check for updates**. Hold the control to check betas. **Installed changelog** and **Update changelog** open release notes.

Android requires confirmation to install updates. An APK replaced under an unchanged tag is not detected as a new version. Older v1.5-beta installations need a manual update first.
Promoting beta.4 does not change its version or APK, so installations already on beta.4 will not receive another update.

</details>

## Move plans between phones and calendars

Export an event, import an `.ics` file, or send a calendar to another device with **LocalSend built in**. An event's **Share** menu can also copy it to an available calendar of a different type.

**Copy first. Verify the destination. Then decide whether to keep or delete the original.**

<a id="import-and-export-files"></a>

<details>
<summary>Copy events, import/export files, and use LocalSend</summary>

### Copy an event to another calendar type

Open an event and choose **Share > Copy / convert to Device, Google, or iCloud**. Only different types with an available writable destination are offered; iCal feeds cannot receive events.

<img src="docs/images/beta-event-transfer.png" alt="Dark Share menu offering available Device and Google destinations for an iCloud event" width="220">

Supported timing, title, location, description, tags, and popup reminders are preserved. The editor's Share button uses the last saved event, not unsaved changes.

After a confirmed copy, the app offers **Delete / Keep** when the original can be safely deleted. Queued or uncertain iCloud creates are not confirmed copies. If a transfer is interrupted, keep the original and check the destination before retrying.

This is individual-event copying, not whole-calendar migration. Supported device/iCloud series can offer occurrence or series copying; Google transfers copy the selected occurrence. See the limitations below.

### Export or import a file

- **Export an event:** event details > **Share > Export .ics**.
- **Export a device calendar:** **Calendars > Manage feeds**, then its calendar menu.
- **Import:** **Calendars > Import / Export > Import from file**, then choose a device calendar and confirm.
- **Receive:** **Import / Export > Receive via LocalSend**.

For recurring device events, export one occurrence or the whole series. Verify files arrive and import correctly before removing local events. Importing the same file twice creates additional copies.

Compatible Android sharing apps may accept `.ics` attachments. Text-message sharing sends text, not a calendar file. iPhone AirDrop is not ordinary Android Bluetooth file transfer.

### Send with LocalSend

1. Open [LocalSend](https://localsend.org/) on the other device; no extra APK is needed on the flip phone.
2. Connect both devices to the same Wi-Fi.
3. Export from flipcal2 and choose **LocalSend**. Search for the receiver, or enter its IPv4 address and port (default `53317`).
4. Verify the recipient and accept the transfer on the receiver.
5. Import into the intended calendar and verify the event before deleting the original.

If discovery fails, refresh LocalSend's **Send** tab on the other device during the search, or use manual IP entry. Only encrypted receivers are supported, but initial discovery does not prove identity: check the recipient, especially on shared networks.

### Companion-phone workflow for a read-only iCal feed

Save a device event while away from your smartphone. When both phones are together, export it with LocalSend, import it into the writable shared calendar on the smartphone, and verify provider sync. Then decide whether to remove the device copy.

Refreshing the iCal subscription will show the provider's event only if that feed includes it. Receiving a file alone does not add it to a calendar.

</details>

## Before you rely on it

The app is not a replacement for a backup of important events. iCloud remains experimental; calendar permissions, provider support, and Android's background restrictions still apply.

<details>
<summary>Known limits and troubleshooting</summary>

- **Read-only events:** Invitations, complex recurrence, exceptions, unsupported alarms/time zones, and some daylight-saving times cannot safely be edited or converted. Details explain the restriction.
- **iCloud series:** Existing series edits/deletions affect the whole series. Existing series timing, tags, and reminders cannot be changed here. Single-occurrence deletion and whole-series copying with unsupported exclusions are not offered. Maximum event span: 366 days.
- **Google series:** Cross-calendar transfers copy a selected occurrence, not the entire remote exception set.
- **Loading and sync:** One iCloud calendar at a time; bounded occurrence ranges and polling. Uncached ranges can take longer. Background work and notifications may be delayed by Android.
- **Interrupted copies:** An unconfirmed copy may arrive later. Inspect the destination before retrying to avoid duplicates; originals are kept until safe deletion is available.
- **Local data:** Device calendars do not automatically sync. Uninstalling or clearing data removes local events and pending changes; export first.
- **Connectivity:** Check Wi-Fi/mobile data and retry after a Google hostname-lookup failure. Do not clear app data to fix a network problem.
- **Sync conflicts:** Review iCloud issues instead of repeatedly retrying a write. Lost write permission stops new changes while preserving pending work.

When reporting a problem, share the sanitized status and steps to reproduce, not credentials, calendar URLs, private event details, or broad device logs.

</details>

## Privacy

There is no developer-operated account relay or credential-upload service. Provider authentication uses HTTPS. iCloud credentials and, starting in beta.3, Google OAuth credentials/tokens are encrypted locally with device-generated Android Keystore keys. The app excludes account preferences and private files from Android backup and device transfer.

<details>
<summary>Credential storage and security boundaries</summary>

- iCloud uses AES-GCM with a key generated in Android Keystore and no-backup account storage. Public encryption/decryption code and a key alias are not the device's secret key.
- Beta.3 encrypts Google client values and access/refresh tokens with AES-GCM, including an atomic migration of existing plaintext values on first credential access. Unavailable/corrupt credentials are reported rather than used through a plaintext fallback. Forgetting the account removes its credentials and encryption key.
- Google and iCloud credential entry screens block screenshots and avoid saving sensitive field state or requesting autofill/keyboard learning.
- Feed URLs, cached events, and local event databases remain app-private, not app-level encrypted. Backup exclusions do not erase older backups or original credentials files saved elsewhere.
- Local device-event database backup remains available. After a restore, reconnect accounts, re-add feeds, and configure preferences.
- Apple/Google must receive authentication credentials or tokens over HTTPS. This is different from publishing them in GitHub or an APK.
- Rooted, compromised, or unlocked phones can weaken Android's protections. This release is not security-certified.
- Use an Apple app-specific password; disconnect/revoke provider access when appropriate.
- Prefer HTTPS feeds. HTTP feeds are not encrypted in transit. CalDAV redirects are restricted to allowed iCloud hosts.
- Exports intentionally contain event data. Send only to trusted recipients and review sharing destinations.
- Source snapshots, account checks, and conditional writes help avoid accidental overwrites, but do not eliminate provider outages or concurrent edits on other devices.

</details>

## Contribute

Found a rough edge on your flip phone? [Report an issue](https://github.com/walleye001/flipcal2/issues) with the device, app version, and steps to reproduce. Fixes, testing, and focused pull requests are welcome.

<details>
<summary>For developers: build, tests, architecture, and release details</summary>

### Build and verify

Requirements: JDK 17, Android SDK Platform 36, and an Android API 29+ device. Google credentials are only needed for optional Google access, configured on the phone.

```powershell
git clone https://github.com/walleye001/flipcal2.git
Set-Location flipcal2
.\gradlew.bat :app:assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

On macOS/Linux, replace `Set-Location` with `cd`, use `./gradlew`, and use `/` in the APK path.

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:lintDebug
```

### Code layout

Kotlin sources live under [`app/src/main/java/com/walleye001/flipcal2/`](app/src/main/java/com/walleye001/flipcal2/). The Android namespace and application ID are `com.walleye001.flipcal2`.

| Area | Entry points | Responsibility |
| --- | --- | --- |
| Calendar UI | `MainActivity.kt`, `CalendarMarkerColors.kt` | Views, ordering, markers, event details, refresh |
| Editing and local storage | `EventEditActivity.kt`, `LocalCalendarStore.kt` | Timing, recurrence, D-pad controls, device SQLite data |
| Accounts and settings | `OnboardingActivity.kt`, `SetupActivity.kt`, `AuthActivity.kt`, `OptionsActivity.kt` | Skippable first-install guide, Google authorization, account setup, view preferences |
| Calendar management | `IcsFeedManagerActivity.kt`, `ICloudManagerUi.kt` | Source groups, selection, calendar creation, sync issues |
| iCloud | `ICloudAccount.kt`, `ICloudCredentials.kt`, `CalDavClient.kt` | Account encryption, discovery, HTTPS transport |
| iCloud data and sync | `ICloudStore.kt`, `ICloudSync.kt`, `ICloudDisplay*.kt`, `ICloudEventReader.kt`, `ICalendarCodec.kt` | Queued writes, conflicts, persistent occurrences, parsing |
| Google and iCal | `GoogleCredentialStore.kt`, `GoogleCalendarRepository.kt`, `GoogleCredentials.kt`, `IcsFeedRepository.kt`, `IcsParser.kt` | Encrypted Google credentials, provider API, subscription/cache handling |
| Transfers | `EventTransferFlow.kt`, `IcsImportController.kt`, `IcsExportController.kt`, `LocalSend*.kt` | Copy/delete safeguards, files, local-network transfer |
| Background and reminders | `CalendarSyncFeedback.kt`, `IcsFeedRefreshService.kt`, `BootReceiver.kt`, `ICloudReminders.kt`, `LocalReminders.kt`, `ReminderReceiver.kt` | Scheduled refresh and notifications |
| Resources and verification | [`app/src/main/res/`](app/src/main/res/), [`app/src/test/`](app/src/test/), [`app/src/androidTest/`](app/src/androidTest/) | Small-screen layouts, themes, synthetic tests, Android checks |

### Release build and preview rendering

Public builds embed no Google OAuth client values. Never commit credentials, account exports, private calendar URLs, or signing keys.

The published beta.4 APK is non-debuggable and retains the existing locally held signing certificate. Maintainers can opt into that configuration with:

```powershell
.\gradlew.bat :app:assembleRelease -PsignBetaWithExistingKey
```

Unsigned release builds remain the default. This beta compatibility flag is not a production signing-key-management solution.

Beta.2 and later use the new application ID, so the signing certificate alone does not make them in-place updates of older releases. Stable/beta update checks and installed-version changelogs use this standalone repository. Downloaded updates must match the installed app's package before installation is offered.

Regenerate the fictional-data app previews with:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*ReleasePreviewTest" -PrenderReleasePreviews
```

The renderer is skipped during normal tests and does not use real accounts or phone data. Google's API dependency bundles unused public certificate-test fixtures and a certificate-only truststore; these are not the app's account, encryption, or signing secrets.

### License and project history

Independently maintained and extended by [walleye001](https://github.com/walleye001), building on [jevdemon/flip2calendar](https://github.com/jevdemon/flip2calendar).

Ongoing development uses **MPL-2.0**; see [LICENSE](LICENSE). The original MIT copyright/permission notice and project attribution are preserved in [NOTICE](NOTICE). Third-party dependency licenses apply separately.

Previously published MIT code and historical releases through v2.1.0-beta.1 retain their original permissions. All migrated release tags and APKs are unchanged.

When distributing modifications to MPL-covered files, make their source available under MPL-2.0 and preserve applicable notices. APK distributions must tell recipients where to obtain the corresponding covered source. New contributions use MPL-2.0 unless explicitly identified otherwise; include the MPL source notice or a reference to the project license.

Builds bundle the project `LICENSE` and `NOTICE` in APK assets. Keep the corresponding source available when publishing a new APK.

MPL-2.0 allows commercial use and AI-assisted development. It does not require advance permission from either maintainer and does not prohibit AI training.

</details>

## Support

Optional support helps keep flipcal2 maintained. Testing and contributions are always welcome.

---

Maintained by <img src="app/src/main/res/drawable-nodpi/walleye.png" alt="Walleye fish" width="40" height="20"> [walleye001](https://github.com/walleye001) &middot; Based on [jevdemon's original app](https://github.com/jevdemon/flip2calendar) &middot; [MPL-2.0](LICENSE) &middot; [Upstream MIT notice](NOTICE)
