# flipcal2

A D-pad-friendly, multi-calendar app for Android flip phones. Combine read-only iCalendar subscription feeds, experimental iCloud Calendar (CalDAV), Google Calendar, and offline device calendars. Add and edit supported events in writable calendars.

This is a maintained fork of [jevdemon/flip2calendar](https://github.com/jevdemon/flip2calendar), originally built for a jailbroken **TCL FLIP 2** running AOSP 11. The fork's iCalendar and local-calendar features are independent of upstream. Android 10 or later is required; KaiOS is not supported.

[Download an APK](https://github.com/walleye001/flipcal2/releases) · [Changelog](CHANGELOG.md) · [Getting started](#getting-started) · [Calendar sources](#calendar-sources) · [Security and privacy](#security-and-privacy) · [Code layout](#code-layout)

## v2.1 beta

**v2.1.0-beta.1 is a prerelease**, not a replacement for the latest stable v2.0.0 release. Major additions are experimental iCloud CalDAV sync and persistent caches, cross-source event copying, cloud-calendar creation, multi-day/second-precision editing, clearer Accounts/Calendars settings, and held-D-pad minute acceleration. See the [complete changes since v2.0.0](CHANGELOG.md).

### New-feature previews

Dark and Miami themes with fictional sample data rendered from the app in an isolated test environment, not screenshots of a real account. Appearance varies by theme and device.

| Cached iCloud events, all-day first | Multi-day event timing |
| --- | --- |
| ![iCloud calendar with fictional events in chronological order](docs/images/beta-icloud-calendar.png) | ![Event editor showing separate start and end dates](docs/images/beta-event-timing.png) |

| Separate account settings | Copy an iCloud event to another type |
| --- | --- |
| ![Accounts menu with Google and iCloud](docs/images/beta-accounts.png) | ![Share menu showing available device and Google destinations for an iCloud event](docs/images/beta-event-transfer.png) |

## At a glance

![Feature previews showing day and week views, calendar sources, event editing, import and export, and themes](docs/images/feature-preview.png)

Rendered app views use sample events; appearance may vary by device and theme.

## Prerequisites

- An Android 10 (API 29) or newer device; the TCL FLIP 2 requires AOSP and was originally used jailbroken. KaiOS is not supported.
- An internet connection for iCal feeds, Google Calendar, iCloud, and app updates. Device calendars work offline.
- **Optional Google Calendar:** a Google account, a web OAuth client, and a browser on the phone for Google sign-in and consent. The browser is not needed for routine sync after authorization and can be disabled if the phone allows it; enable it again if reauthorization is needed. The app does not install or disable a browser.
- **Experimental iCloud Calendar:** an Apple Account with two-factor authentication and an [app-specific password](https://support.apple.com/en-us/102654). Generate that password on Apple's account website, using another device if needed. The flip phone itself does not need a browser for iCloud setup.
- To receive a Google credentials JSON file or calendar files via LocalSend, connect the phone and sending device to the same Wi-Fi.

## Themes

Make flipcal2 your own with 13 themes. Choose one under **Settings > View > Theme**. These previews are rendered app views with sample events; actual appearance may vary by device.
<details>
   <summary>See all themes in day view</summary>

![Day view previews of all 13 flipcal2 themes](docs/images/theme-previews-day.png)
</details>
<details>
<summary>See all themes in week view</summary>

![Week view previews of all 13 flipcal2 themes](docs/images/theme-previews-week.png)

</details>

## Getting started

1. Download an APK from [this fork's releases](https://github.com/walleye001/flipcal2/releases). Stable and prerelease builds are labeled on the release page.
2. Install it on a compatible Android phone. For example, with USB debugging and ADB:
   ```text
   adb install -r flipcal2-v2.1.0-beta.1.apk
   ```
   Use the downloaded APK's actual filename. If installing on the phone, allow installation from the chosen source when Android asks.
3. Open flipcal2. Use **+New** to create a device event. Configure [iCal](#icalendar-feeds) under **Settings > Calendars > Manage feeds**, or connect [Google Calendar](#google-calendar) and [iCloud](#icloud-calendar-experimental) under **Settings > Accounts**.
4. Choose your preferred view and theme under **Settings > View**.

An APK signed with a different key cannot update an existing installation. Back up local events before uninstalling: uninstalling or clearing app data can remove them.

## Phone controls

![Simplified TCL FLIP 2 control diagram: soft keys, D-pad and OK, star and hash](docs/images/tcl-flip-2-controls.svg)

The diagram is an original, simplified guide, not a scale drawing. For the actual handset, see the [TCL FLIP 2 product image from Tracfone](https://www.tracfone.com/content/dam/tracfone/en/images/e-commerce/phones/tcl/flip2/604x368_TCL_Flip_2_OPN_FRONT_BACK.png).

| Button | What it does |
| --- | --- |
| **D-pad** | Move the highlight through buttons, dates, events, and menus. |
| **OK / center** | Select the highlighted item. |
| **Left soft key** | Follow the bottom-left screen label. On the calendar, **+New** creates an event. |
| **Right soft key** | Follow the bottom-right screen label. On the calendar, cycle Day → Week → Month → Today/day. In Settings, it is **Back**. |
| **\*** | Return to today in the current calendar view. |
| **#** | Focus the top navigation from the calendar. |

Soft keys are contextual: for example, the event editor uses left **Back** and right **Save**. Always check the labels on the screen.

### Views and navigation

- **Day:** Select an event for its details. With the day panel or event list focused, press **left/right** to move between days.
- **Week:** Select a date and browse its events; left/right from the day panel or event list moves between days.
- **Month:** Move through the grid and press **OK** on a date to open its day.
- **Agenda view:** Open **Settings > View > Agenda view** to open the agenda or make it the default view. Configure 0–30 days of history and 1–60 days ahead.
- Use the top navigation buttons to switch views. The gear opens **Settings** directly. Press **OK** while focused on the date navigator (the date between the arrows) to refresh local events, enabled iCal feeds, Google calendars, and the selected iCloud calendar without changing the selected day or view. The arrows still navigate dates. Press **\*** to return to today, or **#** to reach the top navigation.

### Themes and view settings

Choose **Settings > View > Theme** for dark and light palettes including Ice, Stormtrooper, SicEm, Ember, and Miami. Changes apply immediately. Local and iCal event markers use theme-matched colors; Google-provided calendar colors are preserved when available. Palette colors can repeat.

The View menu groups agenda options and independent Google, iCal, and iCloud visibility settings. Hiding a source does **not** disable its sync or notifications. Each source (Google, iCal, iCloud, and device) has optional load diagnostics, **off by default**. When several are enabled, one compact two-line message rotates every four seconds, independently of the calendar's empty-state message. Rotation stops when the main screen is paused.

Account setup lives in **Settings > Accounts**. Calendar management lives in **Settings > Calendars**, ordered **Auto-sync**, **Manage feeds**, **Notifications**, then **Import / Export**. **Manage feeds** has expandable Google, iCloud, iCal, and device-calendar groups; account credentials and alert preferences are not duplicated there.

To add calendars, open **Calendars > Manage feeds > Add** and choose **iCal feed**, **Device calendar**, **Google calendar**, or **iCloud calendar**. A disconnected cloud source opens its account setup. Once connected, choose **Use existing calendars** or **Create calendar**. Google supports multiple enabled calendars; iCloud currently uses one selected calendar. Creating a new cloud calendar requires a network connection and provider permission. If creation is not confirmed, refresh the calendar list before retrying because it may already exist.

The event editor has separate start and end dates and optional seconds (0–59). In either time picker, focus the minutes and tap **up/down** for one-minute adjustment. Hold for **two seconds** to move to the previous/next quarter-hour; continued holding steps every half-second. Hour rollover works normally. Releasing restores one-minute taps; hours and AM/PM retain their normal controls. Press **OK** to accept the time. **Seconds** expands the grouped controls; hiding them preserves their values, and existing nonzero seconds are shown on initial editing. All-day events hide the seconds controls. For all-day events, end date is the **last included day**; provider exports use an exclusive end date. For overnight events choose a later end date. Multi-day events appear on each covered day, without creating extra events or reminders. Device-event storage is upgraded without discarding existing calendars, events, or recurrence exclusions. **About** is compact, with detailed help available by topic.

Events are sorted by day, with all-day events first and timed events ordered by their actual start timestamps (including seconds), across all sources. Sorting runs each time the event list is rendered, including cached loads, refreshes, and newly added events. Timed items without a known start timestamp follow timed items with known starts.

## Calendar sources

| Source | Create and edit on the phone? | Sync |
| --- | --- | --- |
| [iCalendar feed](#icalendar-feeds) | No; feeds are read-only | Periodic or manual refresh |
| [iCloud Calendar (experimental)](#icloud-calendar-experimental) | Yes, for supported events in a writable selected calendar | On launch/resume, manually, every 15 minutes while in use, and through background Auto-sync |
| [Google Calendar](#google-calendar) | Yes, for writable calendars | Manual and periodic Google Calendar API refresh |
| [Device calendar](#device-calendars) | Yes | Stored locally; export to transfer |

### iCalendar feeds

Use an iCal subscription URL from your calendar provider; no Google account or Google services are needed.

1. Open **Settings > Calendars > Manage feeds**.
2. Choose **Add > iCal feed**, enter the feed URL and, optionally, a name.
3. Expand **iCal feeds** and select a feed row for on/off and edit/delete actions, or **Sync** to refresh enabled calendars.
4. Set the background refresh interval between 15 minutes and 24 hours, or turn automatic checks off.

![iCal setup: open Manage feeds, choose Add and iCal feed, then enter the URL and save](docs/images/guide-ical.png)

To make a long URL easier to enter, text it to your phone and copy it if your phone supports copying, or use a smartphone-to-text-field app supported by your phone. You can also type the link as you only have to do it once.

`http://`, `https://`, `webcal://`, and `webcals://` URLs are supported; `webcal` and `webcals` are normalized to HTTPS. Feed status reports invalid URLs, network/HTTP errors, invalid responses, and parsing failures. Cached events remain available after a failed refresh, and the next scheduled check retries it.

Android schedules background checks, so battery and network restrictions can delay them. The schedule persists across reboots; open the updated app once after installation to enable checks for existing feeds.

Feeds are **read-only**: changes made on the phone do not write back to the provider. For a shared iCloud calendar, try the [experimental iCloud account](#icloud-calendar-experimental) or use the [iCal workaround](#ical-workaround-for-shared-calendars). The parser supports timed and all-day events, IANA/fixed-offset/UTC time zones, and daily, weekly, monthly, and yearly recurrence expansion.

### iCloud Calendar (experimental)

**Included in v2.1 beta, but still experimental. It is not included in stable v2.0.0. Keep another copy of important events and verify writes with your provider; do not rely on the beta as your only calendar copy.**

1. Generate an [Apple app-specific password](https://support.apple.com/en-us/102654). Do not use your normal Apple Account password or share the app-specific password.
2. Open **Settings > Accounts > iCloud**, enter your Apple Account email and app-specific password, and connect. Use the up/down keys to navigate the scrollable form and reach **Connect**. Later calendar selection is managed under **Calendars > Manage feeds > iCloud** rather than duplicating account setup there.
3. Select a discovered calendar. Its entry says whether it is writable. A shared calendar must grant **your connected account** write access; the app does not write to a different calendar when access is missing. Only one iCloud calendar is selected at a time.
4. Choose that calendar when creating an event. Supported events can be edited or deleted from their details. Edits are queued on the phone and synced when online. Open **Accounts > iCloud > Review sync issues** to inspect a conflict or a read-only pending change; discarding local changes uses the last refreshed server version.
5. To remove the account, open **Accounts > iCloud > Disconnect**. If changes are pending, confirm explicitly before they are discarded. Disconnect deletes the locally stored credentials, encryption key, cached events, and scheduled iCloud reminders; revoke the app-specific password separately in your Apple Account if desired.

Credentials are encrypted using Android Keystore and stored only on this device. The CalDAV connection uses HTTPS. Existing read-only iCal subscriptions are separate; subscribing to the same calendar as well may show duplicates. iCloud sync runs on launch/resume, manually, and every 15 minutes while the main screen is active. **Settings > Calendars > Auto-sync** also schedules the selected iCloud calendar alongside enabled iCal feeds and Google calendars while the app is closed; **Off** disables periodic network work. Android controls background timing and may delay checks for battery savings or connectivity. This is **not push sync**. Pending changes are kept locally, but uninstalling or clearing app data removes them.

Saved iCloud events can be read while network sync is running. If a calendar listing omits a previously saved event, sync checks its resource directly before removing it; network failures preserve the cache. **Sync now** reports the number of saved calendar items, while **Check next 30 days** reports occurrence and unsupported-item counts without exposing event details.

Optional iCloud diagnostics report saved items, occurrences in the loaded range, and events actually shown after filters. Saved items are not the same as occurrences on a particular day. Displayed occurrences are saved in the account's app-private, no-backup SQLite database, so cached events appear before revalidation even after an app-process restart. A resource fingerprint lets unchanged events reuse their saved display data instead of reparsing the whole calendar. Edits, deletions, changed permissions, account changes, and display time zones are handled separately; a failed refresh does not erase the last displayed cache. The first load of an uncached range still needs preparation. Successful syncs prepare a rolling window from 30 days ago to 60 days ahead for upcoming views and reminders. Ordinary events use a lightweight streaming reader; recurrence and embedded time zones use the full iCalendar model, retained in memory across date ranges. Recurring series may continue indefinitely, so occurrences are expanded for bounded date ranges rather than attempting an unlimited load. **View-only** means an event can be displayed but cannot safely be edited here. Event details now explain whether read-only behavior comes from calendar permissions, a sync conflict, or an editor limitation. Event rows label iCloud and iCal sources separately.

Pressing **OK** on the main calendar's date navigator and the **Sync** button in **Manage feeds** refresh enabled iCal feeds, enabled/connected Google calendars, and the selected iCloud calendar. iCloud refreshes only the selected calendar, not every calendar in the account.

Both controls use the same all-source refresh flow, including device events. The date navigator shows subtle **Feeds refreshed** feedback only after enabled-source work succeeds, then fades it away. Failures get an incomplete-refresh message instead; existing caches are retained. Manage feeds uses a broad source-management hint and an aggregate refresh summary, rather than an iCloud-only result.

When discovery reports that write access was removed or the selected calendar is no longer available, the app stops accepting new changes for it and keeps pending changes. Restore access and sync again; permissions cannot be rechecked while offline.

If sync fails, the status shows the failed step and a sanitized reason. Share only that status when asking for help, not your credentials, calendar URLs, or event details.

The editor supports single-day, multi-day, overnight, and second-precision events and simple weekly, monthly, or yearly series. iCloud's existing display limit remains a 366-day event span. Series edits and deletions apply to the **whole series**; existing recurring times cannot be changed here. Existing tags and reminders are preserved but cannot be edited. Meeting invitations, recurrence exceptions, additional recurrence dates, non-simple recurrence rules, foreign-timezone recurring events, and unsupported alarm patterns may make an event view-only. These restrictions avoid rewriting details the editor cannot represent; they do not necessarily mean the iCloud calendar itself is read-only. Some dense recurrence rules, custom time zones, event times within a daylight-saving gap, and recurring times that cross one cannot be displayed. Enable iCloud popup reminders under **Calendars > Notifications**; alerts are off by default. Supported event alarms use the app's normal reminder notifications; events without alarms use the same default times as iCal feeds. Unsupported alarm patterns are not replaced with invented reminder times. New-item notifications use the same opt-in alerts and do not announce the initial import or ordinary edits. Cached reminders can be restored after reboot without a network request, and incomplete or failed refreshes preserve the existing schedule. A sync conflict is never silently overwritten; an uncertain create is not automatically repeated unless the app knows it was not sent.

For manual verification with an account you are authorized to use: connect and check the calendar's permissions; create, edit, and delete a disposable event and verify each change on an iPhone; test an offline edit and reconnect; test a conflicting edit on both devices; and confirm disconnect removes the account. Use a disposable test calendar and avoid putting credentials or real calendar data in logs, screenshots, tests, or repository files.

### Google Calendar

Google is optional; the app communicates with the Calendar REST API without Google Play Services. To connect an account, open **Settings > Accounts > Google > Google setup** and follow the setup flow.

![Google setup: open Google settings, choose setup, and save credentials before browser sign-in](docs/images/guide-google.png)

For credentials and authorization details, see:

- [Google OAuth setup](https://github.com/jevdemon/flip2calendar/blob/main/README.md#google-oauth-setup-required)
- [How OAuth works on AOSP](https://github.com/jevdemon/flip2calendar#how-oauth-works-on-aosp)

In Google setup, choose **Receive JSON via LocalSend** to receive the downloaded web OAuth credentials file from a device on the same Wi-Fi. Accept the sender on the phone; the client ID and secret populate the fields. Review them and choose **Save and Continue** when ready. Receiving the file does not itself save credentials or start sign-in. The authorized redirect URI must exactly match the app's `http://localhost` (without a trailing slash).

Saving credentials opens a browser for Google sign-in. If no browser is available, install or enable one, then return to **Google setup** and save the credentials again. Once connected, routine synchronization and token refresh do not require a browser; if your phone permits it, you can disable the browser afterward and re-enable it if Google asks you to sign in again. Do not clear app data or uninstall to retry; that can remove local events.

Google's [limited-input device flow](https://developers.google.com/identity/protocols/oauth2/limited-input-device#allowedscopes) does not include Calendar scopes, so a browser-free device-code sign-in is not available for this integration. The documented allowed scopes cover basic identity, selected Drive access, and YouTube, not Calendar. A code at google.com/device can sign in to supported services, but does not grant this app Calendar access; authorization and the Calendar REST API are separate concerns. The token-refresh examples mentioning Calendar do not expand the device flow's allowed scopes.

The app does not install or disable a browser for you. The existing Google setup uses a web OAuth client and localhost redirect; it has not been verified on every device or account and may require different credentials or future changes to meet Google's current Android guidance. Do not paste account tokens into third-party pairing websites. An off-phone authorization relay would introduce a separately trusted service and is not implemented in this beta.

Create and edit events in calendars where your account has write access. Google event reminders use event overrides or calendar defaults; Google calendar colors are retained when provided. Manage display visibility under **Settings > View > Google Calendar**.

Under **Settings > Calendars > Manage feeds**, expand the Google group and select an individual calendar row to enable or disable it. Account-wide sync, setup, and forgetting credentials are available only under **Settings > Accounts > Google**. Forgetting credentials does not revoke access in your Google account. Press **OK** on the calendar date navigator to refresh enabled Google calendars, iCal feeds, and the selected iCloud calendar; **Settings > Calendars > Auto-sync** schedules these sources. Android may delay background checks. Google caches a window from 30 days ago to 60 days ahead; other dates are fetched when viewed.

A Google hostname-lookup failure indicates a network/DNS problem, not a reason to clear app data. Check Wi-Fi/mobile connectivity and retry; cached events are retained. Connection failures are classified in logs without credentials, calendar URLs, or event contents.

### Device calendars

The built-in Device calendar works offline, without an account. Open **Settings > Calendars > Manage feeds** and choose **Add > Device calendar** to create one; expand the device-calendar group and select a calendar row to rename or export it, or delete an added calendar and its events.

Use **+New**, choose a device calendar, enter event details, and press **Save**. Local events support reminders, emoji tags, and weekly, monthly, or yearly recurrence. A single recurring occurrence can be edited or deleted without changing the others. Timed device events use floating local time.

![Create a device event: press New, enter details, and press Save](docs/images/guide-local-events.png)

Device calendars live in the app on this phone: they do not automatically sync. **Uninstalling or clearing app data can remove them.** Export important events before doing either. A live subscription link for a device calendar is not included.

## Notifications and reminders

Open **Settings > Calendars > Notifications > Feed alerts** to control alerts for individual iCal feeds. Feed alerts are on by default:

- Supported event `VALARM` triggers take precedence. Without one, timed events alert 10 minutes before, and all-day events at 6 PM the previous day.
- Relative start/end triggers, absolute date-time triggers, and repeated alarms are supported. Unsupported triggers are logged and do not receive a default alert.
- Feed alarms are scheduled from cached events up to 60 days ahead and restored after reboot. Refresh the feed or open the app to schedule later events, especially if automatic sync is off.
- After a refresh, newly added feed event IDs can generate a notification when the app is not visible and feed alerts are enabled. The first successful refresh establishes a baseline without notifying; edits to existing events do not count as new events. This notification applies to iCal feeds, not Google Calendar.

Google popup reminders are refreshed when the app loads or an event is saved and need network access. On Android 15 and later, open the app after reboot to restore them. After upgrading from an earlier version, reboot and reopen the app to clear Google reminders scheduled by the old version.

Android notification and exact-alarm permissions, battery restrictions, and device settings can affect delivery. Reminders may arrive late when exact alarms are unavailable.

## Import and export

**Settings > Calendars > Import / Export** contains file and LocalSend import options, export guidance, and the iCal workaround. You can also export an individual event from its details or a whole device calendar from its calendar menu.

### Send an event or calendar

For an individual event, choose **Share > Copy / convert to Device, Google, or iCloud**. Only different provider types with an available destination are offered: device calendars, enabled writable Google calendars, or the selected writable iCloud calendar. Read-only iCal feeds cannot receive events. The editor's Share button uses the last saved device event, not unsaved edits.

Confirm the destination first. Timing (including multi-day spans and seconds), title, location, description, tags, and supported popup reminders are preserved. The copy is independent and uses the destination calendar's visibility; unsupported invitations, special Google events, email/unsupported reminders, sub-second timing, and ambiguous daylight-saving timing are rejected rather than silently changed.

Supported device and iCloud series offer **This occurrence** or **Entire series**. Google transfers currently copy only the selected occurrence because the full exception set cannot safely be represented. Entire-series creation in iCloud is not offered when exclusions cannot be preserved. Read-only originals are kept, and a single occurrence of an iCloud series cannot be deleted here.

After a confirmed destination copy, choose **Delete** or **Keep** for a safely deletable original. Device deletion checks the saved snapshot; Google deletion uses the captured account generation and event ETag; iCloud deletion checks its snapshot and retains its normal conflict handling. An iCloud queued or uncertain create is **not** confirmation. Interrupted/unconfirmed copies never offer deletion; check the destination before retrying to avoid duplicates. An iCloud deletion can remain queued until sync succeeds.

Whole-calendar migration is not part of this event Share feature. Existing device-calendar **Export to Google** remains under **Calendars > Manage feeds**, including its event selection and post-copy deletion confirmation.

1. Select an event and choose **Share > Export .ics**, or open **Settings > Calendars > Manage feeds** and choose a device calendar's export option.
2. For a recurring local event, choose a single occurrence or the whole series. Emoji tags appear before exported event titles.
3. Choose LocalSend, save a file, or try a compatible sharing app.
4. Verify the file arrives and can be imported before removing local events. Saving or a successful transfer can offer a deletion prompt; the app never deletes the events automatically. Canceling or an unconfirmed share keeps them.

**Share file with more apps** may offer messaging or Bluetooth apps that accept attachments; availability and delivery depend on the app and carrier. **Share calendar text** and **Text message** send calendar contents as text, not an `.ics` attachment; long calendars may require many messages. To send a file instead, save it and attach it in a compatible app. Android Bluetooth file transfer may work with Android devices, but iPhone AirDrop is not ordinary Android Bluetooth file transfer.

### LocalSend

Sending and receiving are built into flipcal2; **no additional APK is needed on the flip phone**. Install and open [LocalSend](https://localsend.org/) on the other device, such as an iPhone, and connect both devices to the same Wi-Fi.

1. On the flip phone, export an event or device calendar and choose **LocalSend**.
2. Start searching on the phone. On the receiver, open LocalSend's **Send** tab and tap refresh to help discovery. Alternatively, enter the receiver's IPv4 address and port (default `53317`) shown in its LocalSend receive information.
3. Check the recipient, accept the transfer on the receiving device, and import the received `.ics` file in a compatible calendar app. Confirm that the event appears in the intended calendar.
4. Only then decide whether to confirm the optional removal of the local events.

Only encrypted LocalSend receivers are supported. Discovery is unauthenticated: check the receiver's name and IP before sending private information, especially on shared networks. The receiver certificate is pinned for the transfer, but initial discovery does not prove device identity. Networks can block discovery or connections; manual IP entry can help when multicast is blocked. Canceled, rejected, or failed transfers keep local events.

### iCal workaround for shared calendars

iCal subscriptions are **read-only**: flipcal2 cannot write an event back through an iCal feed. For example, suppose you subscribe to a shared iPhone/iCloud calendar and take your flip phone out as a companion while your iPhone stays behind. You can save an event on the flip phone, then transfer it to your iPhone when the phones are together again.

![iCal workaround steps 1 to 3: save a local event, reconnect the phones to the same Wi-Fi, and export the event as an iCalendar file](docs/images/guide-ical-workaround-1.png)

1. **While away:** On the flip phone, press **+New**, choose a **device calendar**, and save the event. It is stored locally, even offline; it has not yet been added to the shared calendar.
2. **When together again:** Connect both phones to the same Wi-Fi. Install and open [LocalSend](https://localsend.org/) on the iPhone; flipcal2 already includes LocalSend on the flip phone.
3. **Export:** On the flip phone, select the saved event and choose **Share > Export .ics**. For a recurring event, choose an occurrence or the whole series.

![iCal workaround steps 4 to 6: send to the iPhone, import into a shared calendar, then verify before removing the local event](docs/images/guide-ical-workaround-2.png)

4. **Transfer:** Choose **LocalSend**, find the iPhone or enter its IP, verify the receiver, and accept the file on the iPhone. If discovery fails, open LocalSend's **Send** tab on the iPhone and tap refresh during the search.
5. **Import:** Open the received `.ics` on the iPhone and use a compatible calendar app to import it into the intended **writable shared calendar**. Import and calendar selection depend on the receiving app and provider; receiving a file alone does not add the event.
6. **Verify, then remove:** After the file is sent, flipcal2 offers **Keep** or **Delete** for the exported local event. Leave that prompt open while you confirm the event was imported into the shared calendar and synced. Only then choose **Delete** to remove the local event and avoid a duplicate. If you cannot verify it yet, choose **Keep**; you can delete the local event later from its **Edit** screen.

The deletion removes the event stored in flipcal2, not the `.ics` file on the iPhone. After the provider publishes the updated calendar, refresh the subscribed feed on the flip phone; the event appears there only if that feed includes it. This workaround is for read-only iCal feeds, not writable Google calendars.

### Import an `.ics` file

1. Open **Settings > Calendars > Import / Export**.
2. Choose **Import from file** and select an `.ics` file with the device's file manager, or choose **Receive via LocalSend** and keep the receive screen open for the transfer.
3. Pick a device calendar and confirm the import.

![Receive via LocalSend: open Import / Export, select Receive via LocalSend and a device calendar, then accept the sender and confirm the import](docs/images/guide-localsend.png)

Imports create local copies; importing the same file twice creates duplicates. Multi-day events and seconds are preserved. Unsupported recurrence rules, recurrence exceptions, duration properties, and other unsupported details are rejected rather than silently converted. LocalSend devices must be on the same local network; accept transfers only from devices you trust.

## App updates

Open **Settings > Updates > Check for updates** for stable releases, or hold the control to check for beta releases. View the current version's notes with **Installed changelog**. When an update is available, choose **Update changelog** or use the left soft key for its notes.

Release notes require internet access. Beta checks only offer newer, versioned prereleases. Android still requires confirmation and permission to install APKs; replacing an APK under an unchanged tag is not detected. Older v1.5-beta installations must first install a newer APK manually because their built-in updater is disabled.

## Build from source

Requirements: JDK 17, Android Studio or a compatible Android SDK toolchain, Android SDK Platform 36, and an Android API 29+ target device. Google credentials are only needed for the optional Google integration.

```text
git clone https://github.com/walleye001/flipcal2.git
cd flipcal2
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows, use `gradlew.bat assembleDebug` instead. For device compatibility, jailbreak guidance, troubleshooting, and upstream architecture, see the [original project](https://github.com/jevdemon/flip2calendar).

Public builds embed no Google OAuth client values. Configure optional Google access on the phone under Accounts; do not add credentials to source or build artifacts.

The published beta is a **non-debuggable release build**, signed with the same locally held certificate as v2.0.0 for in-place updates. Maintainer builds can opt into that existing debug signing configuration using `.\gradlew.bat :app:assembleRelease -PsignBetaWithExistingKey`; unsigned release builds remain the default. This is a compatibility choice for the beta, not a production signing-key-management solution. Never commit signing keys or share them with the APK.

To regenerate the beta's fictional-data app previews on Windows:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "*ReleasePreviewTest" -PrenderReleasePreviews
```

The renderer is skipped during normal tests and never connects to real accounts or reads phone data.

## Security and privacy

- The app has no developer-operated account relay, telemetry, or credential-upload service. Authentication necessarily sends credentials/tokens to the selected provider over HTTPS; this is different from publishing them in GitHub or an APK.
- iCloud passwords are encrypted locally using AES-GCM and a key generated in Android Keystore. Keys are not shipped in the repository or APK. Encryption/decryption source code and a key alias are not secret keys and cannot decrypt another installation without access to that installation's key.
- Calendar caches and queued changes are sensitive local data. A rooted, compromised, or unlocked phone can weaken Android's protections; encryption is not a promise of safety against elevated access or a compromised running app.
- Google OAuth values and iCal feed data remain in app-private preferences, not Keystore-encrypted storage. Preferences and private files are excluded from Android cloud backup and device transfer; iCloud data uses no-backup storage. Local device-event database backup remains enabled. After a restore, reconnect accounts, re-add feeds, and configure preferences.
- Use an Apple app-specific password, never your normal Apple Account password. Disconnect/revoke access through the app and provider when appropriate.
- No real credentials, account exports, private calendar URLs, or device logs belong in contributions, screenshots, issue reports, or release assets. Automated fixtures/previews use fictional data.
- Google's API dependency bundles public certificate-test fixtures and a CA truststore. These are not account credentials or this installation's encryption/signing keys; they are not used by the app's account flows.
- Source snapshots, account checks, ETags, and conflict handling reduce accidental overwrites. They do not eliminate provider outages, races on other devices, or all possible duplicate-copy outcomes. Verify transferred events before deleting originals.
- Exported calendar files and LocalSend transfers deliberately contain event data. Send only to trusted recipients and review sharing destinations. Never use exports as a way to share credentials.
- Prefer HTTPS iCal feeds. HTTP remains supported for compatible/local feeds and LocalSend, but HTTP feed URLs and contents are not encrypted in transit. Provider sync uses HTTPS. CalDAV redirects are restricted to allowed iCloud hosts, not only the original host.
- This beta received a source security review and synthetic regression tests, not a formal penetration test or security certification. See [known limits](#known-limits).

## Known limits

- One iCloud calendar at a time; bounded occurrence loading rather than expanding infinite series. New ranges can take longer than cached ones. Background sync is polling and subject to Android network/battery restrictions.
- iCloud editing remains limited to safely representable events; invitations, exceptions, complex recurrence, unsupported alarms/time zones, and certain daylight-saving times can be view-only. Existing series edits/deletions apply to the whole series. Maximum event span: 366 days.
- Individual-event transfers only. Google remote series copy as selected occurrences. iCloud series with exclusions cannot be created as complete series here; individual iCloud recurring occurrences cannot be deleted.
- Unsupported invitations, special provider events, reminders, sub-second timing, and ambiguous timing are rejected rather than silently converted. An interrupted copy may still arrive; inspect the destination before retrying.
- iCal is read-only, device calendars are local, and Google Calendar still needs browser-based OAuth. Neither KaiOS nor Android below API 29 is supported.
- Android permissions, exact-alarm restrictions, and battery management can delay notifications. Uninstalling or clearing data removes local events and pending changes; export first.

## Code layout

Sources below are under `app/src/main/java/com/evdeman/flip2calendar/`.

| Area | Main files | Responsibility |
| --- | --- | --- |
| Calendar UI | `MainActivity.kt`, `CalendarMarkerColors.kt` | Day/week/month/agenda, chronological sorting, source markers, details and refresh |
| Event editing | `EventEditActivity.kt`, `LocalCalendarStore.kt` | Shared timing, recurrence, device SQLite storage, D-pad minute controls |
| Account/setup UI | `SetupActivity.kt`, `AuthActivity.kt`, `OptionsActivity.kt` | Google browser authorization, Accounts, settings and help |
| Calendar management | `IcsFeedManagerActivity.kt`, `ICloudManagerUi.kt` | Expandable source groups, selection, calendar creation and sync issues |
| iCloud account/transport | `ICloudAccount.kt`, `ICloudCredentials.kt`, `CalDavClient.kt` | Device credential encryption, CalDAV discovery and HTTPS requests |
| iCloud persistence/sync | `ICloudStore.kt`, `ICloudSync.kt` | Resource snapshots, queued writes, ETags, conflict/uncertain handling |
| iCloud display | `ICloudDisplay.kt`, `ICloudDisplayPersistence.kt`, `ICloudEventReader.kt`, `ICalendarCodec.kt` | Persistent occurrence caches, parsing and safe event representation |
| Google | `GoogleCalendarRepository.kt`, `GoogleCredentials.kt`, `GoogleExportFlow.kt` | Calendar REST API, cached windows, client-file parsing and calendar export |
| iCal | `IcsFeedRepository.kt`, `IcsParser.kt`, `IcsExport.kt` | Read-only subscriptions, recurrence expansion, imports/exports |
| Transfers | `EventTransferFlow.kt`, `IcsExportController.kt`, `IcsImportController.kt` | Available destinations, confirmed-copy prompts and file workflows |
| Refresh | `CalendarSyncFeedback.kt`, `IcsFeedRefreshService.kt`, `BootReceiver.kt` | All-source feedback and Android-scheduled background work |
| Reminders | `LocalReminders.kt`, `ICloudReminders.kt`, `ReminderSchedulerService.kt`, `IcsFeedReminderScheduler.kt`, `ReminderAlarmStore.kt`, `ReminderReceiver.kt` | Scheduling, restoring and delivering notifications |
| LocalSend | `LocalSend*.kt` | Trusted local-network file transfer |
| D-pad/themes/updates | `SoftKeyBar.kt`, `DpadFocusHighlight.kt`, `CalendarSettings.kt`, `ReleaseVersion.kt` | Navigation, theme preferences and version handling |
| Layouts/assets | `app/src/main/res/` | Small-screen layouts, 13 themes and source icons |
| Verification | `app/src/test/`, `app/src/androidTest/` | Synthetic provider/UI tests and isolated Android compatibility checks |
| Documentation | `README.md`, `CHANGELOG.md`, `docs/images/` | Usage, release changes and fictional-data illustrations |

## Support

Optional support helps maintain flipcal2 and improve multi-calendar syncing. Testing and contributions are always welcome.

## Contributing and license

Please direct fork-specific issues and pull requests to [walleye001/flipcal2](https://github.com/walleye001/flipcal2). Upstream bug reports and fixes may also be useful to the original project.

Maintained and extended by [walleye001](https://github.com/walleye001), building on [jevdemon's original app](https://github.com/jevdemon/flip2calendar).

MIT — see [LICENSE](LICENSE). This beta keeps the existing license and original copyright notice; third-party dependency licenses apply separately. Accurate copyright notices for fork contributions can be added without removing the upstream notice. MIT already requires retaining applicable copyright and permission notices in copies; it does not require prominent app-screen credits or contacting the authors before reuse.

For future releases, [MPL-2.0](https://www.mozilla.org/en-US/MPL/2.0/FAQ/) is an option for file-level openness, while GPLv3 gives stronger openness requirements for distributed derivatives. A permission-from-both-authors requirement would generally be a custom restrictive license, not normal open source; existing MIT grants cannot be revoked. Check contributor and dependency rights before changing terms. Fork status does not change licensing obligations, and a standalone repository is not required. GitHub [detachment](https://docs.github.com/en/pull-requests/how-tos/work-with-forks/detaching-a-fork) can lose repository metadata. This is general guidance, not legal advice.
