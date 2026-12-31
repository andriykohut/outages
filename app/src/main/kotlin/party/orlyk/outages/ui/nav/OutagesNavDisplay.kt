package party.orlyk.outages.ui.nav

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import party.orlyk.outages.R
import party.orlyk.outages.ui.components.ConfirmDialog
import party.orlyk.outages.ui.screens.GroupScreen
import party.orlyk.outages.ui.screens.HistoryScreen
import party.orlyk.outages.ui.screens.MainScreen
import party.orlyk.outages.ui.screens.PlaceEditorScreen
import party.orlyk.outages.ui.screens.PlaceScreen
import party.orlyk.outages.ui.screens.RegionScreen
import party.orlyk.outages.ui.screens.SettingsScreen
import party.orlyk.outages.ui.state.AndroidSystemPermissions
import party.orlyk.outages.ui.state.HistoryViewModel
import party.orlyk.outages.ui.state.MainViewModel
import party.orlyk.outages.ui.state.PlaceFlowState
import party.orlyk.outages.ui.state.PlaceFlowViewModel
import party.orlyk.outages.ui.state.SettingsViewModel

private fun NavKey.isOfPlaceFlow() = this is Key.Region || this is Key.Group || this is Key.Editor

/**
 * The app's screens over [backStack], each wired to its view model.
 *
 * A new place goes Main → Region → Group → Editor, and a saved one Main → Place → Editor, from where its group line
 * opens Group. Saving returns to where the flow began: Main for a new place, the place's screen for a saved one.
 * Deleting returns to Main. A place's history opens from its screen. Both leave the stack by themselves when the place
 * does not exist.
 *
 * [MainViewModel] and [PlaceFlowViewModel] live in the activity, so that every screen of a flow sees one draft;
 * [SettingsViewModel] and [HistoryViewModel] live as long as their screens are on the stack. The draft is not saved with the stack:
 * flow screens that a restored stack holds without a draft are dropped.
 *
 * On Android 13 and later the app asks for the notification permission right after the first place is saved. If the user
 * allows notifications and Android has not granted exact alarms, it then offers to open the system screen that does.
 */
@Composable
fun OutagesNavDisplay(backStack: NavBackStack<NavKey>) {
    val activity = LocalActivity.current as ComponentActivity
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val main = metroViewModel<MainViewModel>(viewModelStoreOwner = activity)
    val flow = metroViewModel<PlaceFlowViewModel>(viewModelStoreOwner = activity)
    val mainState by main.state.collectAsStateWithLifecycle()
    val flowState by flow.state.collectAsStateWithLifecycle()
    var offerExactAlarms by rememberSaveable { mutableStateOf(false) }
    val askForNotifications =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            offerExactAlarms = granted && !AndroidSystemPermissions(context).canScheduleExactAlarms()
        }

    LaunchedEffect(flow) {
        if (flow.state.first { !it.loading }.draft == null) backStack.removeAll { it.isOfPlaceFlow() }
    }

    // A key that is pressed twice before the screen has changed must not open a screen twice, or close two.
    fun open(key: Key) {
        if (backStack.lastOrNull() != key) backStack.add(key)
    }

    fun close(key: Key) {
        if (backStack.lastOrNull() == key) backStack.removeAt(backStack.lastIndex)
    }

    NavDisplay(
        backStack = backStack,
        onBack = { backStack.removeLastOrNull() },
        entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        popTransitionSpec = { fadeIn() togetherWith fadeOut() },
        entryProvider =
            entryProvider {
                entry<Key.Main> {
                    MainScreen(
                        mainState,
                        onPlace = { open(Key.Place(it)) },
                        onReorder = main::reorder,
                        onAddPlace = {
                            flow.startNew()
                            open(Key.Region)
                        },
                        onSettings = { open(Key.Settings) },
                    )
                }
                entry<Key.Place> { key ->
                    val card = mainState.places.firstOrNull { it.placeId == key.placeId }
                    if (card != null) {
                        PlaceScreen(
                            card,
                            onBack = { close(key) },
                            onEdit = {
                                flow.startEdit(key.placeId)
                                open(Key.Editor)
                            },
                            onShowPossible = main::setShowPossible,
                            onHistory = { open(Key.History(key.placeId)) },
                        )
                    } else if (mainState.loaded) {
                        LaunchedEffect(key) { backStack.remove(key) }
                    }
                }
                entry<Key.History> { key ->
                    val history = metroViewModel<HistoryViewModel>()
                    val state by history.state.collectAsStateWithLifecycle()
                    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { history.load(key.placeId) }
                    val card = mainState.places.firstOrNull { it.placeId == key.placeId }
                    if (card != null) {
                        HistoryScreen(
                            stringResource(R.string.place_label, card.name, card.group),
                            state,
                            onBack = { close(key) },
                            onRetry = { history.load(key.placeId) },
                        )
                    } else if (mainState.loaded) {
                        LaunchedEffect(key) { backStack.remove(key) }
                    }
                }
                entry<Key.Region> { key ->
                    RegionScreen(
                        // A region that is picked before the draft has loaded would not be kept.
                        regions = if (flowState.draft != null) flowState.regions else emptyList(),
                        onBack = { close(key) },
                        onRegion = {
                            flow.chooseRegion(it)
                            open(Key.Group(it))
                        },
                    )
                }
                entry<Key.Group> { key ->
                    GroupScreen(
                        flowState,
                        onBack = { close(key) },
                        onGroup = flow::chooseGroup,
                        // Opened from the editor, the screen returns to it; in a new place's flow the editor is the next step.
                        onNext = { if (Key.Editor in backStack) close(key) else open(Key.Editor) },
                    )
                }
                entry<Key.Editor> { key ->
                    // What the screen shows from the press of «Готово» on: the key does not respond again, and a new
                    // place that the save has just stored does not turn into a saved one that offers to be deleted.
                    var saving by remember { mutableStateOf<PlaceFlowState?>(null) }
                    val editedId = flowState.draft?.placeId
                    val placeGone =
                        saving == null &&
                            (
                                (flowState.draft == null && !flowState.loading) ||
                                    (editedId != null && mainState.loaded && mainState.places.none { it.placeId == editedId })
                            )
                    if (placeGone) {
                        LaunchedEffect(key) { backStack.removeAll { it.isOfPlaceFlow() } }
                    }
                    PlaceEditorScreen(
                        saving ?: flowState,
                        onBack = { close(key) },
                        onDone = {
                            val isFirstPlace = flowState.isNew && mainState.loaded && mainState.places.isEmpty()
                            saving = flowState.copy(canSave = false)
                            scope.launch {
                                flow.save()
                                backStack.removeAll { it.isOfPlaceFlow() }
                                if (isFirstPlace && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }
                        },
                        onName = flow::setName,
                        onGroupClick = {
                            // A new place's flow came through the group screen, which is one step back.
                            if (backStack.any { it is Key.Group }) close(key) else flowState.draft?.sourceId?.let { open(Key.Group(it)) }
                        },
                        onChangeAlerts = flow::setChangeAlerts,
                        onCountdown = flow::setCountdown,
                        onDecrease = flow::decreaseLead,
                        onIncrease = flow::increaseLead,
                        onPowerBackAlerts = flow::setPowerBackAlerts,
                        onDelete = {
                            saving = flowState.copy(canSave = false)
                            scope.launch {
                                flow.delete()
                                backStack.removeAll { it != Key.Main }
                            }
                        },
                    )
                }
                entry<Key.Settings> { key ->
                    val settings = metroViewModel<SettingsViewModel>()
                    val state by settings.state.collectAsStateWithLifecycle()
                    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { settings.refreshPermissions() }
                    // A request that fails with no dialog due before it and none after was refused without one: Android
                    // has stopped asking, and only its settings can allow notifications.
                    var dialogWasDue by remember { mutableStateOf(false) }
                    val askForNotificationsAgain =
                        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                            if (!granted && !dialogWasDue && !activity.notificationDialogIsDue()) context.openNotificationSettings()
                        }
                    SettingsScreen(
                        state,
                        onBack = { close(key) },
                        onQuietHours = settings::setQuietHours,
                        onQuietStart = settings::setQuietStart,
                        onQuietEnd = settings::setQuietEnd,
                        onSummary = settings::setSummary,
                        onTheme = settings::setTheme,
                        onLanguage = settings::setLanguage,
                        onNotificationCategories = { context.openNotificationSettings() },
                        onAllowExactAlarms = { context.openExactAlarmSettings() },
                        onAllowNotifications = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                dialogWasDue = activity.notificationDialogIsDue()
                                askForNotificationsAgain.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                context.openNotificationSettings()
                            }
                        },
                        onRepository = { context.open(Intent(Intent.ACTION_VIEW, state.repositoryUrl.toUri())) },
                        onPrivacy = { context.open(Intent(Intent.ACTION_VIEW, state.privacyUrl.toUri())) },
                    )
                }
            },
    )
    if (offerExactAlarms) {
        ExactAlarmsDialog(
            onAllow = {
                offerExactAlarms = false
                context.openExactAlarmSettings()
            },
            onDismiss = { offerExactAlarms = false },
        )
    }
}

/** Explains what exact alarms are for before the user is sent to the system screen that allows them. */
@Composable
internal fun ExactAlarmsDialog(
    onAllow: () -> Unit,
    onDismiss: () -> Unit,
) = ConfirmDialog(
    title = stringResource(R.string.exact_alarms_title),
    text = stringResource(R.string.exact_alarms_offer),
    confirm = stringResource(R.string.exact_alarms_allow),
    dismiss = stringResource(R.string.exact_alarms_later),
    onConfirm = onAllow,
    onDismiss = onDismiss,
)

/**
 * Whether Android would show its dialog for the notification permission again, which it does only after the user
 * has refused it exactly once: not before the first request, and not after the second refusal.
 */
private fun Activity.notificationDialogIsDue() =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)

private fun Context.openNotificationSettings() =
    open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))

/** Opens the system screen where the user allows the app exact alarms; before Android 12 there is none, and none is needed. */
private fun Context.openExactAlarmSettings() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:$packageName".toUri()))
    }
}

/** Starts [intent]; nothing happens on a device that has no app for it. */
private fun Context.open(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
    }
}
