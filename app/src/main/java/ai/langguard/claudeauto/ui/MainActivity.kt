package ai.langguard.claudeauto.ui

import ai.langguard.claudeauto.ClaudeAutoApp
import ai.langguard.claudeauto.DiagLog
import ai.langguard.claudeauto.R
import ai.langguard.claudeauto.assistant.AssistantMode
import ai.langguard.claudeauto.assistant.ClaudeAssistant
import ai.langguard.claudeauto.assistant.WakeMessages
import ai.langguard.claudeauto.assistant.WakeMethod
import ai.langguard.claudeauto.assistant.WakeState
import ai.langguard.claudeauto.assistant.WakeTest
import ai.langguard.claudeauto.resume.ResumeHelperService
import ai.langguard.claudeauto.settings.Settings
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings as SystemSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Phone-side setup: checks that everything Claude Voice needs is in place and lets you test it. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ClaudeTheme { SetupScreen() } }
    }
}

@Composable
private fun ClaudeTheme(content: @Composable () -> Unit) {
    val clay = Color(0xFFC96442)
    val colors = if (isSystemInDarkTheme()) {
        darkColorScheme(primary = Color(0xFFE08A6B), secondary = clay)
    } else {
        lightColorScheme(primary = clay, secondary = Color(0xFF8A4A33))
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetupScreen() {
    val context = LocalContext.current
    val settings = ClaudeAutoApp.from(context).settings
    var status by remember { mutableStateOf(ClaudeAssistant.status(context)) }
    var refresh by remember { mutableIntStateOf(0) }
    // Permissions and defaults change in system settings, so re-check whenever we come back.
    LifecycleResumeEffect(refresh) {
        status = ClaudeAssistant.status(context)
        onPauseOrDispose { }
    }

    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.app_name)) }) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.setup_intro), style = MaterialTheme.typography.bodyLarge)
            ChecklistCard(status)
            WakeMethodCard(status.available, settings) { refresh++ }
            EndCard(settings)
            HelperCard(refresh)
            OptionsCard(settings)
            AndroidAutoCard()
            DiagnosticsCard()
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun ChecklistCard(status: ClaudeAssistant.Status) {
    val context = LocalContext.current
    Section(stringResource(R.string.setup_checklist_title)) {
        CheckRow(
            ok = status.installed,
            title = stringResource(R.string.check_installed_title),
            detail = if (status.installed) {
                stringResource(R.string.check_installed_ok, status.versionName.orEmpty())
            } else {
                stringResource(R.string.check_installed_missing)
            },
            action = stringResource(R.string.check_installed_action).takeIf { !status.installed },
            onAction = { context.open(Intent(Intent.ACTION_VIEW, "market://details?id=${ClaudeAssistant.PACKAGE}".toUri())) },
        )
        CheckRow(
            ok = status.claudeIsAssistant,
            title = stringResource(R.string.check_assistant_title),
            detail = when (status.claudeIsAssistant) {
                true -> stringResource(
                    when (status.assistant.mode) {
                        AssistantMode.SESSION -> R.string.check_assistant_ok_session
                        AssistantMode.ACTIVITY -> R.string.check_assistant_ok_activity
                        else -> R.string.check_assistant_ok_unknown
                    }
                )
                false -> status.assistant.component?.let { stringResource(R.string.check_assistant_other, it.packageName) }
                    ?: stringResource(R.string.check_assistant_none)
                null -> stringResource(R.string.check_assistant_unknown)
            },
            action = stringResource(R.string.check_assistant_action).takeIf { status.claudeIsAssistant != true },
            onAction = { context.open(Intent(SystemSettings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) },
        )
        Text(stringResource(R.string.check_assistant_gemini_note), style = MaterialTheme.typography.bodySmall)
        val restricted = !status.canWakeFromBackground && context.mayNeedRestrictedSettings()
        CheckRow(
            ok = status.canWakeFromBackground,
            title = stringResource(R.string.check_overlay_title),
            detail = when {
                status.canWakeFromBackground -> stringResource(R.string.check_overlay_ok)
                restricted -> stringResource(R.string.check_overlay_missing) + "\n\n" + stringResource(R.string.check_overlay_restricted)
                else -> stringResource(R.string.check_overlay_missing)
            },
            action = stringResource(R.string.check_overlay_action).takeIf { !status.canWakeFromBackground },
            onAction = {
                context.open(
                    Intent(SystemSettings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri())
                )
            },
            secondaryAction = stringResource(R.string.check_overlay_app_info).takeIf { restricted },
            onSecondaryAction = {
                context.open(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
            },
        )
        if (XiaomiPermissions.apply) {
            // For Claude Voice only: Android doesn't show other apps' permissions. Not part of [status],
            // so read again here whenever we come back from Xiaomi's settings.
            var granted by remember { mutableStateOf(XiaomiPermissions.granted(context)) }
            LifecycleResumeEffect(Unit) {
                granted = XiaomiPermissions.granted(context)
                onPauseOrDispose { }
            }
            CheckRow(
                ok = granted,
                title = stringResource(R.string.check_xiaomi_title),
                detail = stringResource(R.string.check_xiaomi_detail),
                action = stringResource(R.string.app_name),
                onAction = { context.openXiaomiPermissions(context.packageName) },
                secondaryAction = stringResource(R.string.check_xiaomi_claude).takeIf { status.installed },
                onSecondaryAction = { context.openXiaomiPermissions(ClaudeAssistant.PACKAGE) },
            )
        }
        CheckRow(
            ok = null,
            title = stringResource(R.string.check_unlock_title),
            detail = stringResource(R.string.check_unlock_detail),
            action = stringResource(R.string.check_unlock_action),
            onAction = { context.open(Intent(SystemSettings.ACTION_SECURITY_SETTINGS)) },
        )
    }
}

/** [ok]: true = done, false = needs fixing, null = can't check / advice. */
@Composable
private fun CheckRow(
    ok: Boolean?,
    title: String,
    detail: String,
    action: String?,
    onAction: () -> Unit,
    secondaryAction: String? = null,
    onSecondaryAction: () -> Unit = {},
) {
    Row(verticalAlignment = Alignment.Top) {
        Text(
            text = when (ok) {
                true -> "✓"
                false -> "✗"
                null -> "•"
            },
            color = when (ok) {
                true -> Color(0xFF2E7D32)
                false -> MaterialTheme.colorScheme.error
                null -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.width(28.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (secondaryAction != null) OutlinedButton(onClick = onSecondaryAction) { Text(secondaryAction) }
                if (action != null) OutlinedButton(onClick = onAction) { Text(action) }
            }
        }
    }
}

@Composable
private fun WakeMethodCard(available: Set<WakeMethod>, settings: Settings, onChanged: () -> Unit) {
    val context = LocalContext.current
    var pinned by remember { mutableStateOf(settings.wakeMethod) }
    var failed by remember { mutableStateOf(settings.failedMethods) }
    val secondsLeft by WakeTest.secondsLeft.collectAsStateWithLifecycle()
    val testKind by WakeTest.kind.collectAsStateWithLifecycle()
    val testResult by WakeTest.result.collectAsStateWithLifecycle()
    val ours = testKind == WakeTest.Kind.WAKE

    fun pin(method: WakeMethod?) {
        pinned = method
        settings.wakeMethod = method
        onChanged()
    }

    fun markFailed(method: WakeMethod) {
        failed = failed + method
        settings.failedMethods = failed
        if (pinned == method) pin(null) else onChanged()
    }

    val plan = WakeMethod.plan(pinned, available, failed)
    // What automatic mode would try, whatever is pinned now.
    val automatic = WakeMethod.plan(null, available, failed)

    Section(stringResource(R.string.method_title)) {
        Text(stringResource(R.string.method_intro), style = MaterialTheme.typography.bodyMedium)
        MethodRow(
            selected = pinned == null,
            title = stringResource(R.string.method_auto),
            detail = if (automatic.isEmpty()) stringResource(if (failed.isEmpty() || available.none { it.automatic }) R.string.method_auto_none else R.string.method_auto_all_failed)
            else stringResource(R.string.method_auto_detail, automatic.first().title),
            enabled = true,
            onClick = { pin(null) },
        )
        WakeMethod.entries.forEach { method ->
            val usable = method in available
            val note = when {
                !usable -> stringResource(R.string.method_unavailable)
                method in failed -> stringResource(R.string.method_failed)
                !method.automatic -> stringResource(R.string.method_manual_only)
                else -> stringResource(R.string.method_available)
            }
            MethodRow(
                selected = pinned == method,
                title = method.title,
                detail = method.detail + "\n" + note,
                enabled = usable,
                onClick = { pin(method) },
            )
        }

        Button(
            enabled = secondsLeft == 0 && plan.isNotEmpty(),
            onClick = { WakeTest.start(context, TEST_DELAY_SECONDS, WakeTest.Kind.WAKE) },
        ) {
            Text(
                if (secondsLeft > 0 && ours) stringResource(R.string.method_test_countdown, secondsLeft)
                else pluralStringResource(R.plurals.method_test, TEST_DELAY_SECONDS, TEST_DELAY_SECONDS)
            )
        }
        Text(stringResource(R.string.method_test_hint), style = MaterialTheme.typography.bodySmall)

        // The test's own result, kept until answered (never some later, unrelated wake).
        testResult?.takeIf { ours }?.let { result ->
            Text(WakeMessages.title(context, result) + " — " + WakeMessages.detail(context, result), style = MaterialTheme.typography.bodyMedium)
            result.method?.let { Text(stringResource(R.string.method_used, it.title), style = MaterialTheme.typography.bodySmall) }
            val tested = result.method
            if (tested != null && (result.state.isHandedOff || result.state == WakeState.NOT_LISTENING)) {
                Text(stringResource(R.string.method_did_it_work), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        failed = failed - tested
                        settings.failedMethods = failed
                        pin(tested)
                        WakeTest.answered()
                    }) { Text(stringResource(R.string.method_yes_keep)) }
                    OutlinedButton(onClick = {
                        markFailed(tested)
                        WakeTest.answered()
                    }) { Text(stringResource(R.string.method_no_next)) }
                }
            } else {
                TextButton(onClick = { WakeTest.answered() }) { Text(stringResource(R.string.method_dismiss)) }
            }
        }
        if (failed.isNotEmpty()) {
            TextButton(onClick = {
                failed = emptySet()
                settings.failedMethods = emptySet()
                onChanged()
            }) { Text(stringResource(R.string.method_reset)) }
        }
    }
}

@Composable
private fun MethodRow(selected: Boolean, title: String, detail: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun EndCard(settings: Settings) {
    val context = LocalContext.current
    var autoEnd by remember { mutableIntStateOf(settings.autoEndSeconds) }
    val secondsLeft by WakeTest.secondsLeft.collectAsStateWithLifecycle()
    val testKind by WakeTest.kind.collectAsStateWithLifecycle()
    val testResult by WakeTest.result.collectAsStateWithLifecycle()
    val ours = testKind == WakeTest.Kind.END

    Section(stringResource(R.string.end_title)) {
        Text(stringResource(R.string.end_intro), style = MaterialTheme.typography.bodyMedium)

        Text(stringResource(R.string.end_auto_title), style = MaterialTheme.typography.titleSmall)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val choices = Settings.AUTO_END_CHOICES
            choices.forEachIndexed { index, seconds ->
                SegmentedButton(
                    selected = autoEnd == seconds,
                    onClick = {
                        autoEnd = seconds
                        settings.autoEndSeconds = seconds
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = choices.size),
                    icon = {},
                ) {
                    Text(
                        when {
                            seconds == 0 -> stringResource(R.string.end_auto_off)
                            seconds < 60 -> stringResource(R.string.end_auto_seconds, seconds)
                            else -> stringResource(R.string.end_auto_minutes, seconds / 60)
                        },
                        maxLines = 1,
                    )
                }
            }
        }
        Text(stringResource(R.string.end_auto_detail), style = MaterialTheme.typography.bodySmall)

        Toggle(stringResource(R.string.end_on_disconnect), settings.endOnCarDisconnect) { settings.endOnCarDisconnect = it }
        Toggle(stringResource(R.string.end_home), settings.homeOnEnd) { settings.homeOnEnd = it }
        Toggle(stringResource(R.string.end_resume_music), settings.resumeMusicAfterEnd) { settings.resumeMusicAfterEnd = it }

        Button(
            enabled = secondsLeft == 0,
            onClick = { WakeTest.start(context, END_TEST_DELAY_SECONDS, WakeTest.Kind.END) },
        ) {
            Text(
                if (secondsLeft > 0 && ours) stringResource(R.string.end_test_countdown, secondsLeft)
                else pluralStringResource(R.plurals.end_test, END_TEST_DELAY_SECONDS, END_TEST_DELAY_SECONDS)
            )
        }
        Text(stringResource(R.string.end_test_hint), style = MaterialTheme.typography.bodySmall)
        testResult?.takeIf { ours }?.let { result ->
            Text(WakeMessages.title(context, result) + " — " + WakeMessages.detail(context, result), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { WakeTest.answered() }) { Text(stringResource(R.string.method_dismiss)) }
        }
    }
}

/** Optional. Says what the permission allows before sending the owner to Android's settings. */
@Composable
private fun HelperCard(refresh: Int) {
    val context = LocalContext.current
    var turnedOn by remember { mutableStateOf(ResumeHelperService.isTurnedOn(context)) }
    var running by remember { mutableStateOf(ResumeHelperService.instance != null) }
    LifecycleResumeEffect(refresh) {
        turnedOn = ResumeHelperService.isTurnedOn(context)
        running = ResumeHelperService.instance != null
        onPauseOrDispose { }
    }
    Section(stringResource(R.string.helper_title)) {
        Text(stringResource(R.string.helper_intro), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.helper_privacy), style = MaterialTheme.typography.bodyMedium)
        CheckRow(
            // Null: optional, so off is not a mistake.
            ok = if (turnedOn) running else null,
            title = stringResource(R.string.helper_label),
            detail = stringResource(
                when {
                    turnedOn && running -> R.string.helper_on
                    turnedOn -> R.string.helper_not_running
                    else -> R.string.helper_off
                }
            ),
            action = stringResource(R.string.helper_action),
            onAction = { context.open(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)) },
        )
    }
}

@Composable
private fun OptionsCard(settings: Settings) {
    Section(stringResource(R.string.options_title)) {
        Toggle(stringResource(R.string.option_pause_music), settings.pauseMusicFirst) { settings.pauseMusicFirst = it }
    }
}

@Composable
private fun Toggle(label: String, initial: Boolean, onChange: (Boolean) -> Unit) {
    var checked by remember { mutableStateOf(initial) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = {
            checked = it
            onChange(it)
        })
    }
}

@Composable
private fun AndroidAutoCard() {
    Section(stringResource(R.string.aa_title)) {
        listOf(R.string.aa_step_1, R.string.aa_step_2, R.string.aa_step_3, R.string.aa_step_4).forEach {
            Text(stringResource(it), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** The log is shown in full before it can be shared, so the owner sees exactly what they send. */
@Composable
private fun DiagnosticsCard() {
    val context = LocalContext.current
    var report by remember { mutableStateOf<String?>(null) }
    Section(stringResource(R.string.diag_title)) {
        Text(stringResource(R.string.diag_intro), style = MaterialTheme.typography.bodyMedium)
        val shown = report
        if (shown == null) {
            Button(onClick = { report = DiagLog.report(context) }) { Text(stringResource(R.string.diag_show)) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shown)
                    context.startActivity(Intent.createChooser(send, null))
                }) { Text(stringResource(R.string.diag_share)) }
                OutlinedButton(onClick = {
                    DiagLog.clear()
                    report = null
                }) { Text(stringResource(R.string.diag_clear)) }
                TextButton(onClick = { report = null }) { Text(stringResource(R.string.diag_hide)) }
            }
            Text(shown, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * Android 15+ guards "Display over other apps" for apps installed from a file ("restricted
 * settings"). App stores, including Google Play's Internal App Sharing, aren't affected.
 */
private fun Context.mayNeedRestrictedSettings(): Boolean {
    if (Build.VERSION.SDK_INT < 35) return false
    val installer = runCatching { packageManager.getInstallSourceInfo(packageName).installingPackageName }.getOrNull()
    return installer != "com.android.vending"
}

private fun Context.open(intent: Intent) {
    try {
        startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        startActivity(Intent(SystemSettings.ACTION_SETTINGS))
    }
}

/** Falls back to Android's page of the app when Xiaomi's own can't be opened. */
private fun Context.openXiaomiPermissions(packageName: String) {
    try {
        startActivity(XiaomiPermissions.editor(packageName))
    } catch (e: ActivityNotFoundException) {
        open(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
    } catch (e: SecurityException) {
        open(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
    }
}

private const val TEST_DELAY_SECONDS = 10

/** Time to go home, start Claude and let it listen before the end test fires. */
private const val END_TEST_DELAY_SECONDS = 20
