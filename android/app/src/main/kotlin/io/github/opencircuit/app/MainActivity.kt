package io.github.opencircuit.app

import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.opencircuit.app.connect.AndroidPermissionReader
import io.github.opencircuit.app.connect.ConnectFlowController
import io.github.opencircuit.app.connect.IntentSenderSheet
import io.github.opencircuit.app.connect.PairingSheet
import io.github.opencircuit.app.connect.ScanStep
import io.github.opencircuit.app.health.HealthCardSources
import io.github.opencircuit.app.health.HealthSettingsLink
import io.github.opencircuit.app.onboarding.AppNavigation
import io.github.opencircuit.app.onboarding.Destination
import io.github.opencircuit.app.onboarding.LaunchFlow
import io.github.opencircuit.app.onboarding.OnboardingScreen
import io.github.opencircuit.app.ring.LinkAction
import io.github.opencircuit.app.ring.RingAction
import io.github.opencircuit.app.ring.RingScreen
import io.github.opencircuit.app.ring.RingViewModel
import io.github.opencircuit.app.sleep.SleepAction
import io.github.opencircuit.app.sleep.SleepScreen
import io.github.opencircuit.app.sleep.SleepViewModel
import io.github.opencircuit.app.settings.SettingsAction
import io.github.opencircuit.app.settings.SettingsScreen
import io.github.opencircuit.app.settings.SettingsViewModel
import io.github.opencircuit.app.today.TodayAction
import io.github.opencircuit.app.today.TodayScreen
import io.github.opencircuit.app.today.TodayViewModel
import io.github.opencircuit.app.today.todayCommands
import io.github.opencircuit.app.today.todaySession
import io.github.opencircuit.app.ui.AppShell
import io.github.opencircuit.app.ui.OpenCircuitTheme
import io.github.opencircuit.health.HealthPermission
import io.github.opencircuit.health.JetpackHealthConnect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The single activity. It owns what only an activity can do: the Nearby-devices dialog, Android's
 * turn-Bluetooth-on dialog, and opening Settings, each only behind the user's own tap. It reads
 * the permission afresh on every resume and hands it to the view model.
 */
class MainActivity : ComponentActivity() {

    private val container: AppContainer get() = (application as OpenCircuitApp).container

    private val permissionReader by lazy { AndroidPermissionReader(this) }

    private val ringViewModel: RingViewModel by viewModels {
        viewModelFactory {
            initializer {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
                val connectFlow = ConnectFlowController(
                    prefs = container.appPrefs,
                    rings = container.rememberedRings,
                    scanners = container.ringScannerFactory,
                    connector = container.ringSessions,
                    adapterState = container.adapterStates.state,
                    scope = scope,
                    log = container.log,
                    pairing = container.companionPairing,
                    monotonicMillis = container.monotonicMillis,
                )
                RingViewModel(
                    container.ringSessions,
                    container.ringTitle,
                    scope,
                    connectFlow,
                    container.adapterStates.state,
                    container.detailsSources,
                    prefs = container.appPrefs,
                    wallClock = { java.time.Instant.ofEpochMilli(container.clock.nowMillis()) },
                )
            }
        }
    }

    private val settingsViewModel: SettingsViewModel by viewModels {
        viewModelFactory {
            initializer {
                SettingsViewModel(
                    switch = container.healthSwitch,
                    health = HealthCardSources(container.healthAccess.state, container.healthFlush.state, writeNow = container.healthFlush::request),
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
                    wallClock = { java.time.Instant.ofEpochMilli(container.clock.nowMillis()) },
                    schedule = container.sleepSchedule,
                    appearance = container.appearance,
                )
            }
        }
    }

    private val todayViewModel: TodayViewModel by viewModels {
        viewModelFactory {
            initializer {
                TodayViewModel(
                    source = container.todaySource,
                    session = todaySession(container.ringSessions),
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
                    wallClock = { java.time.Instant.ofEpochMilli(container.clock.nowMillis()) },
                    log = container.log,
                    commands = todayCommands(container.ringSessions, refused = container::recordLiveEvent),
                    saved = createSavedStateHandle(),
                    prefs = container.appPrefs,
                    healthNotice = container.healthNotice,
                )
            }
        }
    }

    private val sleepViewModel: SleepViewModel by viewModels {
        viewModelFactory {
            initializer {
                SleepViewModel(
                    source = container.sleepSource,
                    session = todaySession(container.ringSessions),
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
                    wallClock = { java.time.Instant.ofEpochMilli(container.clock.nowMillis()) },
                    log = container.log,
                    saved = createSavedStateHandle(),
                    schedule = container.sleepSchedule.schedule,
                    writesSleepToHealthConnect = container::writesSleepToHealthConnect,
                    editing = container.sleepEditor,
                    healthSwitchOn = container.healthSwitch::isOn,
                )
            }
        }
    }

    // Registered before the activity starts, as the result API requires.
    private val nearbyDevicesRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        ringViewModel.onPermissionResult(permissionReader.read())
    }

    private val bluetoothEnableRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) ringViewModel.onBluetoothEnabled(permissionReader.read())
    }

    // Health Connect's own permission screen. On Android 14 and later its request is handled only
    // through the activity result registry; whatever the user chose is read back from Health Connect.
    private val healthPermissionRequest = registerForActivityResult(JetpackHealthConnect.permissionRequestContract()) {
        container.healthAccess.permissionScreenAnswered()
    }

    // Android's companion-device sheet; its result code is the pairing's answer.
    private val pairingSheetRequest = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        ringViewModel.onPairingSheetResult(result.resultCode)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Read synchronously, before the first frame, so onboarding never flashes.
        val launch = LaunchFlow(container.appPrefs, container.log)
        setContent {
            // The chosen appearance applies at once, everywhere; System follows the phone.
            val appearance by container.appearance.appearance.collectAsStateWithLifecycle()
            val dark = appearance.isDark(systemDark = isSystemInDarkTheme())
            // The bars' icons follow the app, not the phone, when the two differ.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(Color.argb(0xe6, 0xFF, 0xFF, 0xFF), Color.argb(0x80, 0x1b, 0x1b, 0x1b)) { dark },
                )
                onDispose { }
            }
            OpenCircuitTheme(dark = dark) {
                var destination by rememberSaveable { mutableStateOf(launch.start) }
                if (!AppNavigation.runsSession(destination)) {
                    OnboardingScreen(onDone = { destination = launch.finishOnboarding() })
                } else {
                    // The ring session starts here, whatever tab is open: the first composition after
                    // onboarding builds the Ring view model, whose start reconnects the remembered ring.
                    val sheet by ringViewModel.pairingSheet.collectAsStateWithLifecycle()
                    LaunchedEffect(sheet) { sheet?.let(::showPairingSheet) }
                    // A grant or refusal made in Settings has no callback: read it on every resume.
                    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                        ringViewModel.onResume(permissionReader.read())
                        // A grant or revoke made in Health Connect's settings has no callback either.
                        container.healthAccess.refresh()
                    }
                    val back = AppNavigation.back(destination)
                    BackHandler(enabled = back != null) { back?.let { destination = it } }
                    AppShell(
                        current = destination,
                        onSelect = {
                            // Tapping the Sleep tab opens the latest night; a night picked from Today's tile is only for that visit.
                            if (it == Destination.Sleep && destination != Destination.Sleep) sleepViewModel.onAction(SleepAction.ShowLatest)
                            destination = it
                        },
                    ) { inner ->
                        when (destination) {
                            Destination.Today -> {
                                // Live heart rate after a sync runs only while Today is resumed (AutoLive).
                                // A rotation is not leaving Today: the live measure runs on through it.
                                LifecycleResumeEffect(Unit) {
                                    container.todayVisible.value = true
                                    onPauseOrDispose { if (!isChangingConfigurations) container.todayVisible.value = false }
                                }
                                val state by todayViewModel.uiState.collectAsStateWithLifecycle()
                                // Composed after the tabs' handler, so back closes an open trend first.
                                BackHandler(enabled = state.detail != null) { todayViewModel.onAction(TodayAction.CloseDetail) }
                                TodayScreen(
                                    state = state,
                                    onAction = {
                                        when (it) {
                                            TodayAction.OpenRing -> destination = Destination.Ring
                                            // The sleep tile: the Sleep tab opens on the night that ended on the shown day.
                                            is TodayAction.OpenSleep -> {
                                                sleepViewModel.onAction(SleepAction.SelectNight(it.day))
                                                destination = Destination.Sleep
                                            }
                                            // The notice's Open Settings: the tab opens, and the notice is dismissed.
                                            TodayAction.OpenSettings -> {
                                                todayViewModel.onAction(it)
                                                destination = Destination.Settings
                                            }
                                            else -> todayViewModel.onAction(it)
                                        }
                                    },
                                    modifier = inner,
                                    animate = !reducedMotion(),
                                )
                            }
                            Destination.Sleep -> {
                                val state by sleepViewModel.uiState.collectAsStateWithLifecycle()
                                SleepScreen(state = state, onAction = sleepViewModel::onAction, modifier = inner)
                            }
                            Destination.Ring -> {
                                val state by ringViewModel.uiState.collectAsStateWithLifecycle()
                                RingScreen(
                                    state = state,
                                    onAction = ::onRingAction,
                                    modifier = inner,
                                    pulse = !reducedMotion(),
                                    detailsTools = VariantLinks.detailsTools,
                                )
                            }
                            Destination.Settings -> {
                                val state by settingsViewModel.uiState.collectAsStateWithLifecycle()
                                SettingsScreen(state = state, onAction = ::onSettingsAction, modifier = inner)
                            }
                            Destination.Onboarding -> Unit
                        }
                    }
                }
            }
        }
    }

    // A sync is paused when the user leaves the app and resumed on return (SyncLifecycle decides;
    // no foreground service in this version). Through the session, never through the view model:
    // before onboarding ends there is none.
    override fun onStart() {
        super.onStart()
        container.appInForeground.value = true
        container.adapterStates.start()
        container.ringSessions.current.value?.sync?.onAppStarted()
        // A link the switch closed when the user left comes back with them.
        container.ringSessions.current.value?.onAppReturned()
    }

    // Out of front first, so a sync this stop pauses closes the link at its end when the switch says
    // so; then an idle held link closes too ("Disconnect after syncing" acts only once the user left).
    override fun onStop() {
        if (!isChangingConfigurations) container.appInForeground.value = false
        container.ringSessions.current.value?.sync?.onAppStopped(isChangingConfigurations)
        container.ringSessions.current.value?.onAppLeft(container.appPrefs.disconnectAfterSync, isChangingConfigurations)
        container.adapterStates.stop()
        super.onStop()
    }

    /** The Health Connect card's permission screen and settings page are the activity's; the rest is the view model's. */
    private fun onSettingsAction(action: SettingsAction) {
        when (action) {
            SettingsAction.ConnectHealth -> askForHealthConnect()
            SettingsAction.OpenHealthSettings -> openHealthConnectSettings()
            else -> settingsViewModel.onAction(action)
        }
    }

    private fun onRingAction(action: RingAction) {
        if (action == RingAction.CopyDetails) {
            copyConnectionDetails()
            return
        }
        if (action !is RingAction.Link) {
            ringViewModel.onAction(action)
            return
        }
        when (action.action) {
            LinkAction.SCAN_AND_CONNECT, LinkAction.SEARCH_AGAIN, LinkAction.ALLOW_NEARBY ->
                if (ringViewModel.requestScan(permissionReader.read()) == ScanStep.ASK_PERMISSION) askForNearbyDevices()
            LinkAction.ASK_AGAIN -> askForNearbyDevices()
            LinkAction.TURN_ON_BLUETOOTH -> askToTurnOnBluetooth()
            LinkAction.BLUETOOTH_SETTINGS -> openBluetoothSettings()
            LinkAction.OPEN_APP_SETTINGS -> openAppSettings()
            LinkAction.CANCEL_SCAN, LinkAction.CONTINUE_PAIRING, LinkAction.TRY_AGAIN, LinkAction.CANCEL,
            LinkAction.STOP_RECONNECTING, LinkAction.DISCONNECT, LinkAction.PAIR_WITHOUT_SHEET,
            -> ringViewModel.onAction(action)
        }
    }

    /**
     * Shows Android's companion-device sheet ("Allow OpenCircuit to access …?"). If it cannot be
     * shown, the pairing goes on without it (Android's own pairing prompt follows).
     */
    private fun showPairingSheet(sheet: PairingSheet) {
        val sender = (sheet as? IntentSenderSheet)?.intentSender
        if (sender == null) {
            ringViewModel.onPairingSheetFailed()
            return
        }
        try {
            pairingSheetRequest.launch(IntentSenderRequest.Builder(sender).build())
            ringViewModel.onPairingSheetShown()
        } catch (_: ActivityNotFoundException) {
            ringViewModel.onPairingSheetFailed()
        }
    }

    /**
     * Puts Connection details on the clipboard, at the user's tap only. The text already has the
     * ring's address and name masked; nothing leaves the phone unless the user pastes it.
     */
    private fun copyConnectionDetails() {
        // The Storage row needs a count even when the card is collapsed: the view model takes one
        // (waiting a few seconds at most) and the text is put on the clipboard once it is ready.
        lifecycleScope.launch {
            // Null: an earlier tap's copy is still counting and will put its text on the clipboard.
            val text = ringViewModel.copyDetailsText() ?: return@launch
            getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("OpenCircuit connection details", text))
        }
    }

    /**
     * Health Connect's own permission screen for the WRITE permissions the app asks for (the
     * twelve, less skin temperature on a phone without it), at the user's tap only (never at
     * launch), and only while "Send to Health Connect" is ON (the card is not drawn while it is OFF;
     * asked here anyway). If Health Connect cannot show it, the card stays as it is.
     */
    private fun askForHealthConnect() {
        if (!container.healthSwitch.isOn()) return
        try {
            healthPermissionRequest.launch(container.healthAccess.requested().map(HealthPermission::permission).toSet())
        } catch (_: ActivityNotFoundException) {
            container.log("Health Connect's permission screen could not be shown")
            container.healthAccess.refresh()
        }
    }

    /**
     * Health Connect's own permission page for this app, at the user's tap only. What changed there
     * is read back when the screen resumes. If nothing on the phone takes the link, the card stays
     * as it is. Only while "Send to Health Connect" is ON, like the permission screen.
     */
    private fun openHealthConnectSettings() {
        if (!container.healthSwitch.isOn()) return
        try {
            startActivity(HealthSettingsLink.intent(packageName))
        } catch (_: ActivityNotFoundException) {
            container.log("Health Connect's settings could not be opened")
            container.healthAccess.refresh()
        }
    }

    /** Android's "Nearby devices" dialog for both permissions; it answers at once if refused for good. */
    private fun askForNearbyDevices() {
        nearbyDevicesRequest.launch(AndroidPermissionReader.NEARBY_DEVICES)
    }

    /**
     * Android's own "turn on Bluetooth?" dialog (apps targeting API 33+ cannot turn it on
     * themselves). If no screen handles the request, or Android refuses it, Bluetooth settings
     * open instead.
     */
    private fun askToTurnOnBluetooth() {
        try {
            bluetoothEnableRequest.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } catch (_: ActivityNotFoundException) {
            openBluetoothSettings()
        } catch (_: SecurityException) {
            openBluetoothSettings()
        }
    }

    /** Android's Bluetooth settings: where a ring that forgot this phone is forgotten in turn. */
    private fun openBluetoothSettings() {
        startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }

    /** This app's page in Android's settings, where a permission refused for good can be granted. */
    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }
}

/**
 * True when the system asks for less motion: "Remove animations" sets the animator duration scale
 * to 0 (the same switch Android's own animations follow).
 */
private fun ComponentActivity.reducedMotion(): Boolean =
    Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
