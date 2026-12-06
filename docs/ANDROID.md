# OpenCircuit for Android — developer notes

The Android port lives in [`android/`](../android). Start with its
[`README.md`](../android/README.md) (what it is, how to build and test) and
[`PORTING.md`](../android/PORTING.md) (which upstream file each Kotlin file comes from, and every
deliberate difference). This page collects the notes about the Android code that the rest of the
project should know.

## The on-device store (`:store`)

Everything the app keeps lives in one SQLite database on the phone, opened through Room with the
bundled SQLite driver (the same SQLite build on the phone and in the JVM tests). It never leaves
the phone.

**What is stored.** Schema version 1 has eleven tables:

- the ring's raw samples (heart rate, HRV, SpO₂, temperature, steps and the rest), kept for good,
  and the per-metric sync position, which is written in the same transaction as the samples
  so a sync that fails part-way stores nothing and is simply repeated;
- daily step totals and their step samples, and daytime skin-temperature readings;
- sleep summaries and naps, including the edits a person makes to a night or a nap and naps they
  add by hand. A night is filed under the day it ends; a later sync replaces it only with a fuller
  staging and never overwrites a person's edit (only the edit's allowed window widens). An edit
  writes the night, its undo history and its edited sleep onset in one transaction, so a failure
  leaves all three as they were. A nap the ring detects never replaces one a person added or
  edited, and the automatic naps a saved night covers are removed in the night's own transaction;
- what a person logs: periods and headaches (an edit that only changes the notes keeps the entry's
  health-store state; a moved entry keeps its health-store sample ids), and the frozen daily
  headache-risk rows, written once per day;
- small stored values in one key-value table: the sync and alert ledgers, the ring alarm, workout
  recovery state, the energy ledger and the sleep epoch archive (which keeps every night not yet
  staged, up to 14 days). The same table holds the **history journal** — each history page the
  ring sends, stored raw before the ring is told it may drop it, until a sync's commit has moved
  its records into the samples — the **raw-page store**, older firmware's `0x40` history pages
  kept byte for byte so a later version can decode them (up to 5,000 per ring, the oldest dropped
  first) — and the **sync log**, the last 50 syncs per ring (when, how each channel went, what was
  stored or held back, and the measurements Connection details shows).
  A value that cannot be read loads as empty or unknown, never as a wrong value; an alarm that
  cannot be read is kept as stored until the person saves a new one.

The store keeps every ring reading for good: from 0.4.0 nothing is deleted because of its age,
whether or not Health Connect has received it (0.3.0 and earlier removed samples, step samples and
daytime readings older than 30 days; updating deletes nothing). The only readings the store deletes
on its own are those of a one-time clean-up of raw samples that fail the import checks (heart rates
outside 30–220 bpm, and times before the ring's clock epoch or more than a day ahead); the repairs
run at every app launch, off the main thread. Nothing a person entered is removed. Connection
details' Storage row shows the store's size on disk and its rows per table and per kind, so its
growth can be read on the phone. At launch the store also repairs sleep history: once, it moves nights
an older build filed under the day they started onto the day they ended — with everything kept
under the night's key, in one transaction (two nights that would land on one day stop the move and
change nothing); it fills in the measured-versus-estimated breakdown of unedited nights that lack
it (a night with no timeline stays unknown); and it restores sleep scores an edit had withheld.
Each step's outcome is reported, and a failing step does not stop the next.

**No destructive fallback, ever.** The store is never deleted or recreated to get past a problem.
If the database cannot be opened (a damaged file, a schema with no migration path, a newer schema
than the app knows), the open fails in front of the caller and the file is left exactly as it was.
No source file or build script in `android/` may use Room's destructive-migration fallback; a test
scans the whole tree for it.

**Changing the schema.** A change to what is stored is a new schema version with its own exported
JSON under `android/store/schemas/`, a migration, and a test in `StoreMigrationTest` named after
the version (`version2…`) that creates the old version from its JSON, fills it with realistic and
hand-made rows, reopens it through the app's own open path and checks that every row is still
there with every value unchanged. Guard tests fail when a committed version has no such test, when
the database version is not the highest committed one, and when a released schema file changes:
each released file is pinned by its SHA-256 in `android/store/schemas/RELEASED.sha256`. Until the
first GitHub Release, version 1 may still be re-pinned.

**Gate A.** Before shipping any schema change, run the migration test class on its own and check
that every test it declares actually ran:

```sh
cd android
scripts/store-gate-a.sh
```

It must end with `GATE A: declared N, executed N, failed 0 — PASS`. Any other line (a failure, a
skipped test, or a test that never ran) is a `FAIL` with exit status 1, and the change does not
ship. The count matters because a test can drop out without failing: JUnit 5 silently ignores a
test function that returns a value, and Gradle reports a skipped test as a success.

## Bluetooth link (`:ble`)

`:ble` is the conversation with the ring over Bluetooth LE: it finds the ring, bonds with it,
proves who it is on every connection, acknowledges the ring's data pages and reconnects when the
link drops. It uses Android's own Bluetooth APIs only (no third-party BLE library) and runs its
whole state machine on the JVM in tests, against a scripted ring. The protocol itself (frames,
auth, decoding) is `:ringkit`'s; `:ble` routes frames by their first byte and passes them on
unchanged.

**The link.** The app builds one `RingLink` per remembered ring with `RingLink(context, ring)` and
keeps it for every connection to that ring. `connect()` and `disconnect()` start and stop it;
`state` (a `LinkState`) and `info` (a `LinkInfo`) are `StateFlow`s; `frames` delivers every frame
the ring sends except the auth challenge the link answers itself; `send(command)` writes a
command. A `RememberedRing` is the ring's upper-case address, its address type and its advertised
name; the app stores it. When the app is done with a link for good (the ring is forgotten or
replaced), it ends it with `(link as? AutoCloseable)?.close()`, which closes the connection and
unregisters the link's Bluetooth receivers; a connection open at the time publishes one
`LinkTeardown` (`USER_DISCONNECTED`, with the frames nobody took counted); a closed link shows
`Idle`, answers every `send()` with `Failed(LINK_LOST)` and ignores `connect()`. A link dropped without `close()` keeps its
receivers registered for the life of the process.

**Bring-up order.** Each connection goes connect → service discovery → bond → ATT MTU exchange
(517 asked for) → notifications on, waiting until the descriptor write is confirmed → Device
Information reads (System ID, firmware, manufacturer, hardware) → `01 00 00` → the answer to the
ring's `81 00 <challenge>`, computed from the ring's MAC → the first frame other than `0x81`. The
link shows `Connecting`, `Discovering`, `PairingNeeded` (while a bond is being made), `Preparing`,
`Authenticating` and then `Authenticated`. Auth starts only once notifications are confirmed, and
a challenge that arrives before the MAC is known waits for it. Android runs one GATT operation at
a time, so every operation waits for the previous one's answer, each with its own timeout (35 s
for a direct connect, 10 s for discovery, 40 s for the bond, 5 s for the rest).

**Bonding.** The ring ignores data from a phone it is not bonded to, so the link bonds after
discovery: an already bonded ring goes on, a ring already bonding is waited for, and otherwise the
link calls `createBond()` once and waits while Android shows its pairing prompt. A bond that is
refused, falls back to "not bonded" or is not made in 40 s shows `PairingFailed(reason)` and is
not retried until the next `connect()`; at 40 s the link reads the bond state once more first, so
a bond made while its broadcast was lost lets the bring-up go on (if that read fails too, the
bond counts as not made). If Android cannot report the bond state when the link first checks it,
the connection fails and reconnects as below; a bond broadcast with a missing or unrecognised
state is ignored. Bond changes on a live connection keep `LinkInfo.bonded` current. Ten seconds with only `0x81` frames after notifications are on shows `NotStreaming` (the
ring has not accepted this phone); the first data frame clears it. Three connections in a row to
a bonded ring that Android drops within 2 s or before discovery is done show
`BondLostSuspected`: the user should forget the ring in Settings and pair again. Only drops that
Android reports count, never the link's own timeouts, and the link keeps reconnecting meanwhile.
The app never removes a bond.

**Sending.** `send()` never throws; it answers `Sent`, `Failed(reason)` or `Refused(reason)` and
writes nothing when it refuses: before `Authenticated` (`NOT_AUTHENTICATED`); the link's own auth
commands `01 00 00` and `01 01 …` (`AUTH_COMMAND_RESERVED`); any command outside the `0x01` status
family without a bond (`NOT_BONDED`); a history sync open while the ATT MTU is below 246, too small
for a whole history frame (`HISTORY_UNSAFE`, the MTU gate; `LinkInfo.historySafe`).
The link answers the ring's heartbeat (`0x11`, with `91 00 00`) by itself. A history page (`0x47`,
`0x4C`, `0x4D`) is acknowledged only when the app asks (`acknowledge(page)`), after it has stored
the page: the ring drops a page once it has the acknowledgement, so a page the phone could not
store is never acknowledged and the ring offers it again. The link writes the acknowledgement only
for a page this connection delivered and has not acknowledged yet, ahead of any waiting `send()`.
`reauthenticate()` runs the ring's auth again on an open connection (the link writes `01 00 00`
and answers the challenge itself; the app never writes it). If the coroutine calling `send()` is
cancelled while its write still waits its turn, the write is dropped and never reaches the ring; a
write already under way completes.

**One collector at a time.** `frames` and `teardowns` each take one collector at a time: a second
collection while one runs throws `IllegalStateException`. Frames wait in order while nobody
collects, and a collector that stops or is cancelled leaves what it did not take for the next.
The app should collect `frames` once and hand each frame on from there. When a connection is torn
down, the frames still waiting are dropped and counted in the `LinkTeardown` it publishes.

**Reconnecting.** A failure (a timeout, an error status, a refused call, or an unexpected error
inside the link itself) or a drop closes the connection and tries again by the ring's address, never by scanning: `Reconnecting(attempt,
delay)` after 1 s, 5 s, then 30 s, and after three failed attempts (or once the ring is plainly out
of reach) a standing connection that waits for the ring to come back (`WaitingForRing`). The count
resets once a connection has stayed up 6 s and delivered a frame. Bluetooth turning off shows
`BluetoothOff` and closes everything; turning on connects again if a connection was wanted.
Callbacks from a closed connection change nothing. An unexpected error never stops the link or
crashes the app: it fails the current connection, which then reconnects as above.

**Scanning.** `RingScanner(context).scan()` is a cold flow of `ScanUpdate`s: each collection starts
one scan and cancelling it stops the scan (Android throttles apps that start more than five scans
in 30 s). A ring matches by its name prefix or by advertising its data service. Each new ring is
reported with `Found(rings)`; 2.5 s after the latest new ring, one ring gives `Selected(ring)` and
the scan ends, several give `Choose(rings)` and the scan goes on until the app cancels it; 15 s
with no ring gives `NoRingFound`; a scan error gives `Failed(errorCode)`, and `-1` means Android
refused to start the scan. The address type comes from the scan result on Android 15 and later,
else from the address's top two bits.

**Availability.** `BTAvailability.of(permission, adapterState)` tells the connect screen what to
offer: `READY`, `POWERED_OFF` ("Turn on Bluetooth"), `DENIED` ("Allow in Settings") or
`NOT_DETERMINED` (ask for the permission). The app maps Android's permission state to
`BluetoothPermission` and the adapter's state to `AdapterState` (`null` when not read yet).

**Permissions.** The `:ble` library declares none. The app declares `BLUETOOTH_SCAN` (with
`neverForLocation`) and `BLUETOOTH_CONNECT` and holds them before scanning or connecting; a
missing or revoked permission fails the operation and never crashes the link. The link listens
for Bluetooth power and bond changes with receivers registered at run time and not exported.

**Diagnostics.** The phone is never on a cable, so a connection-details screen reads what the link
and the scanner record: `(link as? LinkDiagnostics)?.diagnostics` (the last 64 steps of the link,
with times) and `(scanner as? ScanDiagnostics)?.lastMatch` (the last matched advertisement's bytes,
address type and signal strength). Neither holds the ring's address or frame contents; the
advertisement's bytes do carry the ring's name, which ends with two bytes of its MAC, so they are
shown on the user's own screen and never logged or stored. The text form of a `RememberedRing`
or a `LinkInfo` shows neither the address nor the MAC.
They are outside the `RingLink` and `RingScanner` interfaces and may grow.

**Tests.** `:ble` publishes its test doubles as test fixtures: `FakeRingLink`, a link the test
drives by hand (states, info, frames, teardowns, scripted `send()` answers and diagnostics, with
the same one-collector rule), and `FakeGatt`, a scripted ring that fails a test the moment a
second GATT operation is started before the first one's answer. Another module's tests use them
with:

```kotlin
testImplementation(testFixtures(project(":ble")))
```

## Installing the app

The app (`:app`, package `io.github.opencircuit.android`) is published as a signed APK on this
fork's GitHub Releases, as a **pre-release** while it is in early development. The first is
`android-v0.1.0`: onboarding, finding and pairing the ring, the connection card (battery,
charging, the ring's state) and a live heart-rate or SpO₂ reading. From `android-v0.2.0` the app
also syncs the ring's history onto the phone (see "Syncing your ring"), and from `android-v0.3.0`
it writes it to Health Connect (see "Health Connect"). From 0.4.0 the app opens on a Today
screen (see "Today"), keeps every reading on the phone for good, and makes Health Connect writing a
switch you turn on yourself. Release 0.5.0 adds a Sleep tab (see "Sleep"), a dark theme and the
Today polish listed under "Today". Each release carries one APK, `OpenCircuit-Android-<version>.apk`,
and its SHA-256 checksum file, and the release notes give the signing certificate's digest.

> **0.3.0 was built from `eca6a006`.** Everything this page marks as 0.4.0 — Today, the day
> browser, every reading kept, the Health Connect switch — has landed on the branch since, together
> with four fixes made right after 0.3.0: a settled-sleep write that read a long-standing install's night marks one night at a time
> (slow on an install with years of history); a sleep record Health Connect refused clearing the
> queued edit for good (a path the app cannot reach until it can edit a night); the guard that stops
> a reading saved *while* a write is running from being counted as already written, which used to be
> optional and is now required of every store — the phone checks for 0.3.0 were made before that
> became mandatory, so this one rule rests on the app's tests rather than on those checks; and a
> screen title TalkBack could not read as a heading. All of it shipped in the
> 0.4.0 release; the 0.3.0 APK does not contain any of it.

> **Not affiliated with, authorized, or endorsed by RingConn or JZ_Tech. Not a medical device.**
> Readings are estimates from a consumer ring and are not for diagnosis or treatment.

**With Obtainium.** Add the app with these settings, so updates come straight from GitHub:

| Setting | Value |
|---|---|
| Source | GitHub, `https://github.com/7sumCreations/OpenCircuit` |
| Include prereleases | **On** (every Android release is a pre-release for now) |
| Fallback to older releases | **On** (the default) |
| Filter release titles / Filter APKs by regular expression | **leave both empty** (each release carries exactly one APK; on the first real install a filter made Obtainium report "could not find a suitable release") |
| Verify the 'latest' tag | **Off** (GitHub's "latest" never points at a pre-release) |
| Version detection | the default |
| Expected signing certificate hashes | the SHA-256 digest from [`android/README.md`](../android/README.md), "Release signing certificate": `1f7bbb872897491c55dbd91da28de488dc89db21b335c1bb59c556c8425fe69f` |

With the expected hash set, Obtainium refuses an APK signed with any other key. Android refuses
an update signed with a different key anyway, so a first install from the wrong source cannot
later be updated from this one.

**By hand.** Download the APK and its `.sha256` file from the release, then check both before
installing:

```sh
shasum -a 256 -c OpenCircuit-Android-0.1.0.apk.sha256
apksigner verify --verbose --print-certs OpenCircuit-Android-0.1.0.apk
```

The first must print `OK`; the second's "Signer #1 certificate SHA-256 digest" must match the
README. At the APK's minimum Android version `apksigner` reports `v3 … true` and `v2 … false`:
it checks only the strongest scheme needed there (add `--min-sdk-version 24` to see v2 checked
too).

**What it asks for.** Android 14 or later. "Nearby devices"
(`BLUETOOTH_SCAN`, declared never to be used for location, and `BLUETOOTH_CONNECT`), asked the
first time you tap Scan & connect, never at install or during onboarding. From 0.3.0, Health
Connect's 12 write permissions (no read permission), asked only when you tap Connect Health
Connect — and from 0.4.0 that button appears only after you turn on **Send to Health Connect** in
Settings. The app declares no
`INTERNET` permission, so it cannot reach any server. When it finds a ring, the app first explains
Android's companion-device sheet ("Allow OpenCircuit to access …?"), whose wording is Android's
generic text for any companion device. On the first real phone (GrapheneOS) the 0.1.0 sheet stayed
on "Looking for a device" and never found the ring, although the app's own scan had; from 0.1.1 the
sheet looks for the ring by its address alone. You can skip the sheet altogether: "Pair without the
system sheet" sits on the "Pair with …" card next to Continue, and on the "Pairing cancelled" card
if you cancel a sheet that keeps looking. That path connects anyway, and Android shows its standard pairing dialog (tap "Pair"; the contacts/phone access toggle
can stay off). Pairing again later, after "Stop reconnecting", asks nothing: the bond is kept. "Stop reconnecting" forgets the ring in the app; the phone's own
Bluetooth pairing is left alone.

## Using the app

**First run.** Four short onboarding pages explain what the app does (no account, no subscription,
no cloud; every reading stays on the phone, and nothing goes to Health Connect unless you turn that
on in Settings), what it needs (Nearby devices; Health Connect only if you turn on **Send to Health
Connect** in Settings and then tap **Connect Health Connect**) and what it is not (not affiliated
with RingConn, not a medical device). Nothing is requested during onboarding. The app then opens on
**Today**, and opens there every time after.

**The four tabs.** **Today** (your day), **Sleep** (each night, in detail), **Ring** (pairing, the
connection, syncing and Measure) and **Settings** (Appearance, your sleep schedule, Health Connect
and where your data lives). Back from Sleep, Ring or Settings returns to Today; back on Today leaves
the app. The ring reconnects and syncs whichever tab is open.

**Light and dark.** Settings → **Appearance** offers **System** (follows your phone), **Light** and
**Dark**. The choice applies at once and is kept after a restart.

**Today.** Today reads only the app's own store on the phone (never Health Connect) and shows what
is stored the moment the app opens; it never blanks while the ring syncs.

- **The hero.** Your latest stored heart rate and SpO₂, each with when it was taken ("as of 14:02 ·
  3 h ago"), and the ring's state. With no ring paired it says so and offers **Open Ring**. While
  heart rate is live a small heart beats beside the number (it stands still when your phone is set
  to reduce motion, and is not drawn at all when heart rate is not live). At a large text size
  (from about 130 %) the heart-rate and SpO₂ columns stack, one under the other, so each
  **Measure** label stays readable.
- **Measure heart rate.** Beside **Measure** under SpO₂ there is a **Measure** under heart rate
  (and the same button inside the heart-rate and SpO₂ details). Tapping it while the app's own live
  heart rate is running takes it over with a fresh warm-up; while you are measuring, the button reads
  **Stop**. It is off, with the reason shown, during a sync or when the ring is not connected.
  **Stop on a heart-rate measure you started holds the automatic live heart rate off until the next
  sync** — the hero says "Live heart rate off until the next sync (you stopped it)" and Connection
  details has a line for it. Stopping an SpO₂ measure still lets live heart rate come back.
- **Live heart rate, by itself.** Once a sync ends while Today is on screen (or the ring connects
  and no sync is due because the last one was minutes ago), heart rate goes live: "Live · warming
  up" until the ring locks on, then "Live now" with the number updating. It runs in 90-second
  measures, one after another, while Today is on screen; leaving Today stops it and coming back
  starts it again. Stopping it yourself, a dropped connection or the ring refusing the request
  ends it until the next sync finishes. It never runs during a sync or during your night (the same window
  the automatic syncs keep out of). If the ring seems to be off your finger, the next try waits
  longer each time, up to 10 minutes. While a sync runs the hero says "Live heart rate after sync".
- **SpO₂ by tap.** **Measure** under SpO₂ measures it (up to 45 seconds; **Stop** ends it early).
  Live heart rate steps aside for it and starts again afterwards. Measure is off, with the reason
  shown, while a sync runs or the ring is not connected.
- **The sync strip.** While a sync runs, a line and a slim bar show its progress; new data drops
  into the screen as each part lands. "Last synced …" is always shown. Pull down to sync now.
- **The overdue warning.** When the ring has gone too long without a sync, an amber or red chip
  shows the Ring data card's own warning with **Sync now** (see "The overdue warning" below). A
  paired ring that has never synced shows a line saying so instead.
- **Readiness.** A ring with a score from 0 to 100 and its word — Excellent, Good or Needs
  improvement, with a mark beside it so the colour is never the only cue — and a bar for each
  factor that went in (sleep, overnight recovery, vitals, activity). It needs a night of sleep with
  the ring on; until then it says why there is none. Under it on today, one sentence reads how today
  compares with your usual. The card has **1 day / 14 days / 30 days** buttons: on 14 or 30 it shows
  the range's average score, a trend line through the days (a day with no score is bridged by a
  dashed line, never counted as 0) and one sentence comparing the range with your usual; the factor
  bars show on 1 day only.
- **Goals first.** The four goal rings now sit right under readiness, above the tiles. If you had
  never changed the order, it moves to this one; an order you had customised is kept.
- **Eight tiles.** Heart rate (the day's average and range), HRV, resting heart rate, SpO₂,
  breathing rate, skin temperature, sleep (time asleep and the sleep score; from 0.5.0 also bed →
  wake, and a tap opens the night the tile shows on the Sleep tab, or the sleep trend when the tile has no night) and steps. Each shows
  its value, how it compares with your own usual range, and a small chart of recent days over that
  range; "Learning your usual · n/N days" until enough days are stored. Steps compare *yesterday*
  with your usual (today is still growing), and count only the time the ring was connected; a day
  with no step total says "Steps not recorded", never 0.
- **A tile's trend.** Tap a tile for its **1 day**, 14-day or 30-day view. 14 and 30 days draw the
  chart with your usual range as a band, the lowest, average and highest, how many days have a
  value, what the number is, and the values as a table on request. A day with a reading is an
  outlined dot, the latest day a filled dot, and a **dashed line** bridges two days that have a
  reading with days between that don't (never before the first or after the last). **1 day** draws
  the day through the hours: readings over the day for heart rate, HRV, SpO₂, breathing and skin
  temperature, hourly bars for steps, and the night's stages for sleep. Steps count only the time
  the ring was connected to this phone, and the detail says so on every range. Touch or drag the
  chart to read a day. The heart-rate and SpO₂ details each have their own **Measure**. Back
  returns to the same place on Today.
- **Calories and goals.** The selected day's estimated calories (resting and active) and four goal
  rings: steps, active calories, active minutes and sleep. A ring with nothing to show says so
  instead of drawing 0 %.
- **Edit dashboard.** **Edit dashboard** lists the hero ("Always shown", its switch can't be turned
  off), each section (readiness, the tiles, calories, goals) and each tile. Every row has a **Show**
  switch to hide or bring it back, and **Move up** / **Move down** buttons (one tap moves it one
  place; no dragging), plus **Reset to default order**; **Done** goes back. Hiding a card only stops
  it drawing; nothing is deleted. When anything is hidden, the bottom of Today says "N hidden · Edit
  dashboard" so a missing tile is never a mystery, and a tap opens it. The layout is saved and
  survives a restart.

**Sleep.** The second tab shows one night at a time, from the app's own store (never Health
Connect), and keeps what it shows while a sync runs. It opens on the latest night, or on the night
you tapped on Today's sleep tile.

- **The night.** The headline gives the time asleep, the time in bed with its bed → wake range, and
  the sleep score with its word (Excellent, Good or Needs improvement, never colour alone). Under it
  is the **hypnogram**, the night drawn as stages (awake, REM, light, deep): tap a block to read its
  stage and time, tap it again to clear it. **Show the stage list** lists every block as a line of
  text, for a screen reader or anyone who wants the numbers; a block you entered yourself says
  "entered by you" in words, not only a fainter fill. Then the share of the night in each
  stage, the asleep window with how long it took to fall asleep, overnight heart rate, HRV, SpO₂ and
  breathing averages, heart rate per stage, an overnight stress estimate, skin temperature against
  your usual, a movement strip, efficiency and any naps that day. A row with nothing stored says so
  in words instead of showing 0. The **sleep-apnea** card is experimental and not a diagnosis; it is
  only drawn when the night has a valid measurement window.
- **Notes under the night.** The app says so when a night looks incomplete or isn't last night: nights
  waiting to be saved after a sync, "No sleep recorded for last night" (a sync ran after your usual
  wake time and no night ended today), "Not synced yet" (no sync since then), a night that started
  late because the ring's memory overwrote the front of it ("Synced only from …", needs your sleep
  schedule to be on), and caveats when nothing was recorded before bedtime or after waking. A night
  you edited is tagged **Edited** and says what part is yours.
- **Browsing nights.** A strip of recent nights (a bar of hours asleep each; a dashed stub for a day
  with no night, still tappable) with previous / next arrows; **Pick a night** opens a calendar that
  reaches back to any stored night.
- **Edit night.** **Edit night** opens a sheet with three times to change (in bed, fell asleep,
  woke); each opens Android's date and time pickers. The sheet says the window you can edit within;
  an invalid time says why in words under the pickers and **Save** stays off until it is valid. An
  edited night is recomputed from what the ring recorded when it has that, and otherwise from the
  stored stages, and the original recording is never lost, so editing again starts from the same
  limits. With **Send to Health Connect** on, saving **replaces** that night in Health Connect (one
  session, not two); with it off the edit is queued and written when you turn it on.
- **Naps.** **Add a nap** (15 minutes to 6 hours, during the day, not in the future, not overlapping
  your main sleep or another nap) and a tap on a nap row edits it. With the switch on, **adding**
  records the nap as sleep in Health Connect and **editing replaces** that nap there; with it off
  the nap stays in OpenCircuit until you turn the switch on.
- **How did you sleep?** Nine dots, 1 to 9 (each a full-size target; a screen reader says "7 of 9").
  Your rating is kept on the phone.
- **Trends.** Eight cards — sleep score, overnight stress, duration, skin temperature (only when a
  night has one), sleep heart rate, HRV, SpO₂ and breathing rate — each with **1 day / 14 days / 30
  days**. 1 day is that night's figure and whether it is above, within or below your usual; 14 and 30
  draw the chart, with dashed bridges across days without a reading and a dot per night, and a
  description in words.
- **Your sleep schedule.** Settings → **Sleep schedule** (off by default; bedtime 22:30 and wake
  06:30 until you change them; the rows are visible but unavailable while it's off). When on, it is
  used for the "missed night" and "started late" notes above. It is kept after a restart.
- **What gets logged.** Each save (a night edit, a nap, a rating, a schedule change) leaves one line
  in Connection details, with its kind and local time and never a value.

**Browsing past days.** Swipe Today sideways, tap a date in the strip under the title, use the
previous / next arrows, or **Pick a day** (it offers only the days the app has stored) to go back
through every stored day. A past day shows that day's heart-rate range (lowest–highest, average and
resting) in place of the live hero, "Readiness that day", its tiles, calories and goals; the
**Today** chip returns. A sync can run while you browse: data that lands for another day marks
that date with a dot, and you stay on the day you are on.

**Pairing.** Tap **Scan & connect** on the Ring tab (Today's **Open Ring** takes you there while no
ring is paired). Android asks for "Nearby devices" the first time. If several
rings are found you pick one. The "Pair with …" card then offers **Continue** (Android's
companion-device sheet), **Pair without the system sheet**, or **Cancel**. Hold the ring close and
tap Allow when Android asks. A ring you have paired before reconnects automatically once it is back
in range.

**The connection card.** Shows the ring's battery (and whether it is charging) and its state, with
**Measure**, **Disconnect** and **Stop reconnecting**. Measure is unavailable while the ring is on
the charger. Disconnect ends this connection; **Stop reconnecting** makes the app forget the ring.

**Measuring.** Measure starts a live heart-rate or SpO₂ reading ("Hold still" while the ring
settles) with a chart; stop it at any time. The app asks the ring to start, reads the ring's answer,
and stops the ring's mode again afterwards. If the ring refuses or stops answering, the card says so.
A reading you stopped is kept on the phone — the settled heart rate, or the last SpO₂ — and, with
**Send to Health Connect** on, written there like any other reading; a heart rate that never settled
is not kept.

**Syncing your ring.** The **Ring data** card, under the connection card, keeps the ring's history
on the phone. **Sync now** connects to the ring, downloads everything it recorded since the last
sync — heart rate, HRV, blood oxygen, breathing and every night's sleep, from both of the ring's
history channels — and saves it. With **Disconnect after syncing** on (the default) the ring stays
connected while the app is open (that is what lets Today's heart rate go live) and the connection
closes once you leave the app, after any sync that is running. So you can sync once a day, or every
few days, without keeping the ring connected. The card then shows when you last synced, what is stored on the phone (date
range, nights, last night's sleep) and the last sync's result. From 0.4.1 the last night
reads "Asleep 7 h 21 m · est. 23:41 → 07:02": the time actually asleep, then an estimated window.
Sleep is always an estimate from the ring's readings; from 0.4.1 a still, calm evening
before the ring starts measuring sleep is no longer counted as sleep.

- **When it syncs by itself.** Each time the ring connects (opening the app reconnects it), unless
  the last complete sync was under 5 minutes ago — but not during your night: the app learns your
  usual sleep window from the nights it has stored (21:30 to 10:00 until it has three), waits, and
  syncs once you are up (the very first sync runs at any hour). While the ring stays connected —
  the app is open, or **Disconnect after syncing** is off — it syncs about every hour. **Sync now**
  always syncs, at any hour.
- **Why an automatic sync didn't run.** Connection details lists "Auto-sync skipped" rows, each with
  the trigger it held back (link-up, catch-up after the night, hourly) and the reason: too soon after
  the last complete sync, during your night, a sync already running, or a measurement running. With
  **Disconnect after syncing** on and the app no longer on screen, a skipped automatic sync (too
  soon, or during your night) closes the connection, so the app never holds an idle link behind
  your back; the sync after the night connects the ring itself while the app is still running. A connection you started yourself (Scan & connect, Try
  again, Sync now) or one a measurement is using is never closed.
- **A ring that is slow to answer.** Some rings do not answer the app's first request and send their
  first data frame on their own timer, up to about two minutes after connecting. A sync waits up to
  2 minutes for it before reporting "Couldn't reach the ring".
- **Older firmware.** A ring on older Gen 2 firmware (seen on FR02.013) sends history this version
  can't read. The card says so; the pages are kept on the phone for a later version, and updating
  the ring's firmware in the RingConn app fixes it now.
- **Keep the app open.** The screen stays on while a sync runs. Leaving the app pauses it ("Sync
  paused — open OpenCircuit to finish"); what was already received is saved, and coming back
  finishes it. Nothing is lost by a pause, a dropped connection or Bluetooth turned off: each page
  is saved on the phone before the ring is told it may drop it, so the ring sends anything not
  saved again next time. Measure is unavailable during a sync.
- **"N records waiting — the all-day channel didn't answer".** A sync stores a record only once
  every channel has been drained past it, so nothing older is ever skipped; when a channel did not
  answer, did not finish or was not reached, newer records wait on the phone for the next sync.
- **The overdue warning.** A ring holds only a limited stretch of history. The warning's own words
  give each model's nominal figure, but how much a ring really keeps has not yet been measured on a
  real ring, so treat it as a guide. The card (and Today) warns in amber at 4 days (Gen 3: 7)
  and in red at 5 days (Gen 3: 9), counted from the oldest record the ring may still hold — a sync
  that left a channel unfinished does not reset it. Sync before then.
- **Steps and skin temperature are only recorded while the ring is connected.** They are not in
  the ring's history (PROTOCOL.md §5.4): the ring sends them only live, and the app stores them
  (and, with sending on, writes them to Health Connect) only for the time it was connected. A ring
  that syncs and disconnects has no steps or skin temperature for the time it was disconnected,
  and nothing fills that gap later. The ring stays connected while the app is open; turning
  **Disconnect after syncing** off keeps it connected after you leave too, for as long as the app
  is running, so they are recorded for that time only. Each reading is stored as it
  arrives, so closing the app does not lose what was already measured, and the next write sends it.

**Health Connect.** Writing to Health Connect is a switch you turn on yourself: Settings → **Send
to Health Connect**, OFF on a fresh install and after updating from 0.3.0. While it is OFF the app
makes no Health Connect call at all — it writes nothing, reads nothing (not even what it is
allowed) and shows no Health Connect prompt; your readings stay only in the app. Turning it ON
never opens a permission screen by itself: the **Health Connect** card appears under the switch
(only while it is ON), first says "Checking Health Connect…" and then shows what is already
allowed. Turning it OFF stops writing straight away: a write that is under way stops at its next
call to Health Connect (a batch already sent still lands); what was already
written stays in Health Connect until you remove it there. An install that had tapped **Connect
Health Connect** before 0.4.0 sees a one-time notice on Today, "Health Connect export is now off", with **Dismiss**
and **Open Settings**; using the switch dismisses it too.

The card writes the ring's data to Health Connect on the phone — heart rate, resting heart rate,
HRV, SpO₂, respiratory rate, skin temperature, steps, distance, active calories, basal metabolic
rate and sleep (nights and naps). Nothing leaves the phone. What it writes is whatever the phone
holds: what a sync stored, what the ring measured live while it was connected, and what **Measure**
found. Tap **Connect Health Connect** and choose what to allow; the app asks only for write
permissions. After that, while the switch is ON, it writes after every sync that stored something,
and **Write to Health Connect now** writes at once. The card shows when it last wrote and how many
records ("Written this sync"); amber names types you did not allow ("Not allowed: …", with
**Change in Health Connect**) or whose write failed ("Could not write …", retried on the next
sync); "Catching up" means Health Connect asked the app to slow down and the rest follows on the
next sync. If you allowed nothing, the card offers **Open Health Connect settings**. Health
Connect is unavailable when Android reports it missing or disabled. It may also be unavailable in a GrapheneOS private space or another profile that has no Health
Connect of its own. From 0.4.1 the card then says "Health Connect isn't available here",
explains that, offers no button and suggests installing OpenCircuit in your main profile (0.4.0 says
only "Health Connect is not available"). Writing the same data again never makes duplicates. What goes where:
[`HEALTH_CONNECT_MAPPING.md`](HEALTH_CONNECT_MAPPING.md).

Health Connect can also ask why OpenCircuit wants these permissions. The app answers with one
short page, "How OpenCircuit uses Health Connect": write-only, never reads other apps' data,
nothing leaves the phone. It has no internet access to show anything else, and Android 14 and later
refuse every health permission to an app that cannot show it.

> **A Health Connect quirk, not a bug in OpenCircuit.** Health Connect's own setup banner can say
> "no compatible apps installed" even though OpenCircuit is connected and writing. That banner lists
> apps that *read* Health Connect; OpenCircuit only *writes*, so it does not appear there. Its data
> is all present under Health Connect → **Data and access**, and in any app that reads from Health
> Connect. If the banner worries you, check Data and access — that is where the ring's data shows.

**Connection details.** Expand the card to see the ring's facts (firmware, address type, ATT MTU,
whether it is history-safe) and **Link diagnostics**: the last steps of the connection with times,
the pairing prompt, and a **Last measure** row with what the ring answered to the last live
request. **Last sync continuity** says whether the last sync's records joined the one before ("No
gap since last sync", or how long is missing on which channel), and **Ring capacity** what the syncs
so far say about how much the ring keeps (a lower bound, whether it overwrites its oldest records
or stops when full, or why it cannot tell yet). Under **Show all**, **Storage** shows how much space
the app's data takes on the phone and how many readings it holds, since every reading is kept. **Copy connection details** always carries a real
Storage count from 0.4.1: it counts first, and the row reads "counting…" or "couldn't
count the store (reason)" if it cannot. The
**Sync log** lists the last syncs, newest
first, with what each channel did. A single record the ring did not send reads "1 record (2 min 30 s)
not sent by the ring" rather than a time "missing" (from 0.4.1). With **Disconnect after syncing**
on, a **Closed on leaving** row shows when the app closed the link after you left, and the link stays
closed for as long as you are away (from 0.4.1). **Copy connection details** puts the text on the clipboard with
the ring's address and name masked, so it is safe to paste into a bug report.

**Privacy.** The app has no internet permission and sends nothing anywhere. Its data is excluded
from both cloud backup and device-to-device transfer. Every reading stays in its own store on the
phone, which is all Today and the trends read. The one place it can write to outside that store is
Health Connect on the same phone — only with **Send to Health Connect** on, and only the types you
allow there; it asks for write permissions only and reads no health data back out of Health Connect. It is not a medical device; talk
to a clinician about any health concern.

## Troubleshooting

- **"No ring found".** Take the ring out of its charging case and put it on, keep it within a few
  feet of the phone, and force-stop the official RingConn app if it is installed: it can hold the
  Bluetooth connection.
- **The Android sheet stays on "Looking for a device".** Cancel it and use "Pair without the system
  sheet".
- **"Ring isn't streaming".** The ring has not accepted this phone. Forget the ring in Android's
  Bluetooth settings, then pair again from the app.
- **A measure fails.** Open Connection details and read "Last measure": it shows what the ring sent.
- **"Couldn't reach the ring — try again".** A sync now waits up to 2 minutes for the ring's first
  data frame, because some rings only start talking on their own timer. Keep the ring close, and tap
  Sync now again.
- **"The ring didn't answer the sync request".** Force-stop the official RingConn app if it is
  installed and tap Sync now again; the connection is kept, so it can be retried at once.
- **The same records stay "waiting" sync after sync.** Open Connection details and copy the Sync
  log: it shows which channel did not finish and how each open went, which is what a bug report
  needs.
- **"This ring's firmware sends history this version can't read yet".** The ring is on older
  firmware (seen on FR02.013), which sends its history in a format this version can't read yet.
  The pages are kept on your phone. Update the ring's firmware in the RingConn app and sync again.
- **Health Connect's step total is another app's, not the ring's.** Where several apps' steps
  overlap, Health Connect counts the app highest in its priority list, not the sum. Change it in Health
  Connect → Data and access → Steps → App priority.
- **Everything is in Health Connect except skin temperature.** A night's skin temperature is written
  only once at least 3 earlier nights give it a baseline, only if the ring was connected overnight,
  and only on a phone whose Health Connect offers the type (the card then says "Not supported on
  this phone"). Nothing is wrong; it appears on its own once those are met.

## FAQ

See [`ANDROID_FAQ.md`](ANDROID_FAQ.md): what the app can and can't do today, and common questions.
