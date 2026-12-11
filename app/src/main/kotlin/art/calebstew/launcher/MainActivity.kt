package art.calebstew.launcher

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import art.calebstew.launcher.ui.HomeEvent
import art.calebstew.launcher.ui.HomeReveal
import art.calebstew.launcher.ui.HomeScreen
import art.calebstew.launcher.ui.PinDrags
import art.calebstew.launcher.ui.LauncherTheme
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.pendingOnCreate
import art.calebstew.launcher.safemode.CrashGuard
import art.calebstew.launcher.safemode.SafeModeScreen
import art.calebstew.launcher.safemode.showSafeMode
import art.calebstew.launcher.widgets.PendingWidget
import art.calebstew.launcher.widgets.Widgets
import art.calebstew.launcher.widgets.needsConfiguration
import art.calebstew.launcher.widgets.sizeOptions
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: LauncherViewModel by viewModels()
    private val events = MutableSharedFlow<HomeEvent>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Showing [SafeModeScreen] instead of home ([CrashGuard]). */
    private var safeMode = false

    /**
     * Stopped since the last start: the next start is home coming back after another app
     * (or the screen turning on), not this activity's first. A recreated activity starts afresh.
     */
    private var stopped = false

    /** Home's animation as it comes back from an app (#121). */
    internal val reveal = HomeReveal()

    /** The system's "Allow Hearth to create widgets and access their data?" dialog. */
    private val bindWidget = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        // A result restored into a safe-mode start must not load the view model.
        if (safeMode) return@registerForActivityResult
        val pending = vm.widgets.pending ?: return@registerForActivityResult
        if (result.resultCode == RESULT_OK) afterBind(pending) else vm.cancelAddWidget(pending)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // After repeated start-up crashes: a minimal screen that loads nothing of home
        // (no view model, layout or widgets). Every override below then does nothing.
        // Otherwise, crashes from here on count as start-up crashes.
        safeMode = CrashGuard.startHome(this)
        // Light system-bar icons: home content sits on the wallpaper, drawer on a dark/tinted scrim.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (safeMode) {
            showSafeMode(this)
            return
        }
        CrashGuard.debugCrashIfAsked(this, intent)
        // Before anything touches the view model: its start-up sweep must see a restored add.
        resumePendingWidget(savedInstanceState)
        setContent {
            LauncherTheme {
                HomeScreen(vm, events, onAddWidget = ::addWidget, onReAddWidget = ::reAddWidget, reveal = reveal)
            }
        }
        // Portrait unless "Allow home screen rotation" is on, following the setting live.
        // The manifest handles orientation changes itself, so rotating doesn't recreate home.
        lifecycleScope.launch { vm.settings.allowRotation.collect { applyOrientation() } }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (safeMode) return
        // Folding or unfolding changes the smallest width, which decides whether home rotates.
        applyOrientation()
    }

    private fun applyOrientation() {
        val wanted = homeOrientation(vm.settings.allowRotation.value, resources.configuration.smallestScreenWidthDp)
        if (requestedOrientation != wanted) requestedOrientation = wanted
    }

    /**
     * Carry on with a widget add from the picker that was waiting for the bind dialog or
     * the widget's setup screen when this activity was recreated: kept in memory if the
     * process survived, otherwise restored from [state] (the process was killed meanwhile;
     * the result still arrives here). A fresh start means the activity that started an add
     * is gone, and its result with it: that add is abandoned and its id freed.
     */
    private fun resumePendingWidget(state: Bundle?) {
        val widgets = Widgets.get(this)
        val next = pendingOnCreate(inMemory = widgets.pending, saved = widgets.restore(state), recreated = state != null)
        widgets.pending = next.keep
        next.abandon?.let {
            Log.i(TAG, "abandoning the add of widget ${it.appWidgetId}")
            widgets.delete(it.appWidgetId)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (safeMode) return
        Widgets.get(this).let { it.save(it.pending, outState) }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (safeMode) return
        // Finished (not recreated) with an add still waiting: its result will never arrive.
        if (isFinishing) vm.widgets.pending?.let(vm::cancelAddWidget)
    }

    override fun onStart() {
        super.onStart()
        if (safeMode) return
        // Widgets update only while home can be seen, as in Launcher3.
        vm.widgets.startListening()
        // Back from an app: home grows and fades in (HomeScreen decides whether it can).
        if (stopped) {
            stopped = false
            events.tryEmit(HomeEvent.Returned)
        }
    }

    override fun onResume() {
        super.onResume()
        if (safeMode) return
        vm.onHomeVisible()
    }

    override fun onStop() {
        super.onStop()
        if (safeMode) return
        vm.widgets.stopListening()
        stopped = true
        // Coming back from an app should land on the home screen, not the drawer.
        events.tryEmit(HomeEvent.Hidden)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (safeMode) return
        // Home pressed while already visible (activities are paused, not stopped, before
        // onNewIntent): animate back to the home screen. From another app we were stopped,
        // and onStop already reset the drawer.
        // Not when the pin sheet brings home forward for a drag from it (#124): that would
        // cancel the drag.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
            intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME) &&
            !isPinDrag(intent)
        ) {
            events.tryEmit(HomeEvent.HomePressed)
        }
    }

    /**
     * Add the widget picked in the picker: allocate an id, bind it (asking the user the
     * first time, through the system dialog), configure it if the provider wants that, then
     * place it: near [target] if it was dragged there, otherwise in the first home area it
     * fits. Backing out of any step frees the id.
     */
    private fun addWidget(info: AppWidgetProviderInfo, target: ItemPos?) {
        bind(vm.beginAddWidget(info, target) ?: return toast(R.string.add_widget_failed))
    }

    /**
     * Add again the widget of the *Re-add widget* placeholder at [pos] (from a restored or
     * imported layout), as [addWidget] does, into the placeholder's place.
     */
    private fun reAddWidget(pos: ItemPos) {
        bind(vm.beginReAddWidget(pos) ?: return toast(R.string.add_widget_failed))
    }

    private fun bind(pending: PendingWidget) {
        val options = sizeOptions(pending.span, vm.gridCells())
        val bound = runCatching {
            vm.widgets.manager.bindAppWidgetIdIfAllowed(pending.appWidgetId, pending.user, pending.provider, options)
        }.onFailure { Log.w(TAG, "binding ${pending.provider} failed", it) }.getOrDefault(false)
        if (bound) {
            afterBind(pending)
            return
        }
        val ask = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pending.appWidgetId)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, pending.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, pending.user)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, options)
        runCatching { bindWidget.launch(ask) }.onFailure {
            Log.w(TAG, "can't ask to bind ${pending.provider}", it)
            vm.cancelAddWidget(pending)
            toast(R.string.add_widget_failed)
        }
    }

    private fun afterBind(pending: PendingWidget) {
        // As bound, from the system: also right for an add restored after the process died
        // (and null if the id isn't bound after all, or its provider went meanwhile).
        val info = vm.widgets.info(pending.appWidgetId)
        if (info == null) {
            Log.w(TAG, "widget ${pending.appWidgetId} (${pending.provider}) isn't bound")
            vm.cancelAddWidget(pending)
            toast(R.string.add_widget_failed)
            return
        }
        if (!info.needsConfiguration) {
            place(pending)
            return
        }
        // Started through the host, since the configure activity may be in the work profile.
        // The result arrives in onActivityResult.
        runCatching { vm.widgets.startConfigure(this, pending.appWidgetId, REQUEST_CONFIGURE_WIDGET) }.onFailure {
            Log.w(TAG, "configuring ${pending.provider} failed", it)
            vm.cancelAddWidget(pending)
            toast(R.string.configure_widget_failed)
        }
    }

    private fun place(pending: PendingWidget) {
        val page = vm.finishAddWidget(pending) ?: return toast(R.string.add_widget_failed)
        events.tryEmit(HomeEvent.ShowPage(page))
    }

    // AppWidgetHost.startAppWidgetConfigureActivityForResult only reports back here: it
    // starts the activity through an IntentSender the Activity Result API can't wrap.
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (safeMode || requestCode != REQUEST_CONFIGURE_WIDGET) return
        val pending = vm.widgets.pending ?: return
        if (resultCode == RESULT_OK) place(pending) else vm.cancelAddWidget(pending)
    }

    private fun toast(@StringRes message: Int) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    companion object {
        private const val TAG = "MainActivity"
        private const val REQUEST_CONFIGURE_WIDGET = 0x4ea9

        /** Set on the intent that brings home forward for a drag from the pin sheet (#124). */
        const val EXTRA_PIN_DRAG = "art.calebstew.launcher.extra.PIN_DRAG"

        /** Never throws: anyone can send home an intent, with extras that can't be read. */
        /**
         * The pin sheet's home intent for a drag from it. Anyone can send home an intent, so
         * the extra counts only while a pin drag has just begun in this process.
         */
        private fun isPinDrag(intent: Intent): Boolean =
            PinDrags.starting && runCatching { intent.getBooleanExtra(EXTRA_PIN_DRAG, false) }.getOrDefault(false)
    }
}
