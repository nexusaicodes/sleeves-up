package com.checkin.app.ui.sync

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.buttons.Primary
import com.adevinta.spark.components.buttons.Secondary
import com.adevinta.spark.components.buttons.Tertiary
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.R
import com.checkin.app.sync.CodeWait
import com.checkin.app.sync.ServerMessage
import com.checkin.app.sync.SignInCode
import com.checkin.app.ui.about.ExternalLinks
import com.checkin.app.ui.components.EMPHASIS
import com.checkin.app.ui.components.FullScreenAction
import com.checkin.app.ui.components.FullScreenMessage
import com.checkin.app.ui.components.HAIRLINE
import com.checkin.app.ui.components.LocalRowInset
import com.checkin.app.ui.components.MESSAGE_BODY_TO_ACTION_GAP
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.MessageIcon
import com.checkin.app.ui.components.ROW_VERTICAL_PADDING
import com.checkin.app.ui.components.RowGroup
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.dismissKeyboardOnTap
import com.checkin.app.ui.components.screenContentPadding
import com.checkin.app.ui.presence.hasScreenLock
import com.checkin.app.ui.presence.rememberDeviceUnlock
import com.checkin.app.ui.sync.SyncViewModel.Action
import com.checkin.app.ui.sync.SyncViewModel.Problem
import com.checkin.app.ui.theme.LocalAppTypography
import com.checkin.app.ui.theme.LocalTimePatterns
import com.checkin.app.util.TimeFormat
import kotlinx.coroutines.flow.drop
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The Sync screen: the introduction ([SyncIntro]), the moment after paying ([PaidMoment]), then one step
 * of the setup flow at a time, then where sync stands. The steps that need no answer (reading the account,
 * the first upload, a join with nothing to preview) show [SetupStep.WORKING]'s line while they run. The
 * email and code steps are full-screen pages in the naming page's layout, their action pinned at the foot;
 * the steps after them, and sync once on, scroll as a list.
 *
 * Before setup finishes, **Cancel** on the purchase and merge steps leaves it, signed out. Once it has
 * finished there is no way out: sync stays on, and the page shows when it last synced, what waits to
 * sync, any problem with its way on, and the account's devices, each but this one removable. **Delete
 * sync account** is offered from sign-in on ([DeletionPart]).
 */
@Composable
fun SyncScreen(innerPadding: PaddingValues, viewModel: SyncViewModel = viewModel(factory = SyncViewModel.Factory)) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.onResumed()
        onPauseOrDispose { }
    }
    if (!state.loaded) return
    // Passed once each time the screen opens, unless `skipsIntro`. The code step counts as past it, so
    // that Use another email leads to the email page.
    var introDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.progress.step) { if (state.progress.step == SetupStep.CODE) introDone = true }
    val email = rememberTextFieldState()
    val page = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .consumeWindowInsets(innerPadding)
        .imePadding()
    when (state.progress.step) {
        SetupStep.EMAIL -> when {
            // Only from the introduction: on the email page it would cut in on someone typing.
            !introDone && state.justPaid && state.paidAwaitingAccount -> PaidMoment(viewModel::endPaidMoment, page)
            introDone || state.skipsIntro -> EmailPage(state, email, viewModel::submitEmail, page)
            else -> SyncIntro(
                state = state,
                onBuy = viewModel::buy,
                onSignIn = {
                    viewModel.beginSignIn()
                    introDone = true
                },
                modifier = page,
            )
        }
        SetupStep.CODE -> CodePage(state, viewModel::submitCode, viewModel::resendCode, viewModel::changeEmail, page)
        else -> Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(screenContentPadding(innerPadding)),
            verticalArrangement = Arrangement.spacedBy(Spacing.L),
        ) {
            when (state.progress.step) {
                SetupStep.PURCHASE -> PurchaseStep(state, viewModel::buy, viewModel::restore)
                SetupStep.MERGE_PREVIEW -> MergeStep(state, viewModel::confirmMerge)
                SetupStep.WORKING -> Title(stringResource(R.string.sync_setup_title))
                else -> OnStep(state, viewModel)
            }
            if (state.progress.step != SetupStep.DONE) {
                state.problem?.let { Problem(it, state.message) }
                val cancelling = state.working == Action.CANCEL
                Button.Tertiary(
                    onClick = viewModel::cancelSetup,
                    text = stringResource(if (cancelling) R.string.sync_cancelling else R.string.action_cancel),
                    enabled = !cancelling,
                )
                if (state.offersDeletion) DeletionPart(state, viewModel)
            }
        }
    }
}

/**
 * The email step, a full-screen page: the mark, the title, the line under it, then the field with its
 * problem beneath; **Send code** pinned at the foot, saying so while the code is on its way, and held
 * while a new code must wait. Once paid for ([SyncViewModel.UiState.paidAwaitingAccount]), the page is
 * shorter: the title, [PaidSymbols] under it, and under the field what the email is for, until a problem
 * takes that line; it arrives a part at a time. The caller holds [email], so that Use another
 * email finds it as it was typed.
 */
@Composable
internal fun EmailPage(
    state: SyncViewModel.UiState,
    email: TextFieldState,
    onSubmit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val address = email.text.toString()
    val wait = state.codeWaitFor(address)
    val ready = !state.busy && '@' in address && wait == 0
    val paid = state.paidAwaitingAccount
    // An address already typed is someone back from the code page, who has seen it arrive.
    val part = rememberPaidArrival(parts = PAID_PARTS, plays = paid && address.isEmpty())
    FullScreenStep(
        icon = if (paid) null else SparkIcon.Vector(Icons.Outlined.Email),
        title = stringResource(if (paid) R.string.sync_email_title_paid else R.string.sync_email_title),
        body = if (paid) null else stringResource(R.string.sync_email_body),
        action = when {
            state.working == Action.SEND_CODE -> stringResource(R.string.sync_sending_code)
            wait > 0 -> codeWaitText(wait)
            else -> stringResource(R.string.sync_send_code)
        },
        actionEnabled = ready,
        onAction = { onSubmit(address) },
        modifier = modifier,
        titleModifier = part(0),
        actionModifier = part(PAID_PARTS - 1),
    ) {
        if (paid) {
            PaidSymbols(modifier = part(1))
            Spacer(modifier = Modifier.height(Spacing.L))
        }
        LineField(
            text = email,
            label = stringResource(if (paid) R.string.sync_email_label_paid else R.string.sync_email_label),
            problem = state.problem?.textWith(state.message),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Send),
            onKeyboardAction = { if (ready) onSubmit(address) },
            autofill = ContentType.EmailAddress,
            modifier = part(2),
        )
        FieldNote(
            problem = state.problem ?: state.note,
            message = state.message,
            hint = if (paid) stringResource(R.string.sync_email_hint_paid) else null,
            modifier = part(2),
        )
    }
}

/**
 * The code step, a full-screen page as the email's: the code signs in by itself once its sixth digit
 * is in, pasted or typed, and **Sign in** at the foot does the same. **Send a new code** counts down
 * its [CodeWait]; **Use another email** goes back a step.
 */
@Composable
internal fun CodePage(
    state: SyncViewModel.UiState,
    onSubmit: (String) -> Unit,
    onResend: () -> Unit,
    onChangeEmail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val code = rememberTextFieldState()
    val complete = code.text.length == SignInCode.LENGTH
    val wait = state.codeWaitFor(state.progress.email.orEmpty())
    val submit by rememberUpdatedState(onSubmit)
    // Sent as the sixth digit arrives, typed or pasted: a wrong code goes again only once it is edited,
    // and a page recreated with a code in it sends nothing.
    LaunchedEffect(code) {
        snapshotFlow { code.text.toString() }.drop(1).collect { if (it.length == SignInCode.LENGTH) submit(it) }
    }
    FullScreenStep(
        icon = SparkIcon.Vector(Icons.Outlined.MarkEmailRead),
        title = stringResource(R.string.sync_code_title),
        body = stringResource(R.string.sync_code_body, state.progress.email.orEmpty()),
        action = stringResource(
            if (state.working == Action.SIGN_IN) R.string.sync_signing_in else R.string.sync_sign_in,
        ),
        actionEnabled = !state.busy && complete,
        onAction = { onSubmit(code.text.toString()) },
        modifier = modifier,
    ) {
        LineField(
            text = code,
            label = stringResource(R.string.sync_code_label),
            problem = state.problem?.textWith(state.message),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
            onKeyboardAction = { if (complete && !state.busy) onSubmit(code.text.toString()) },
            inputTransformation = CodeDigits,
            autofill = ContentType.SmsOtpCode,
        )
        FieldNote(state.problem, state.message)
        Spacer(modifier = Modifier.height(Spacing.S))
        Button.Ghost(
            onClick = onResend,
            text = when {
                state.working == Action.RESEND_CODE -> stringResource(R.string.sync_sending_code)
                wait > 0 -> codeWaitText(wait)
                else -> stringResource(R.string.sync_resend)
            },
            enabled = !state.busy && wait == 0,
        )
        Button.Ghost(
            onClick = {
                code.clearText()
                onChangeEmail()
            },
            text = stringResource(R.string.sync_change_email),
            enabled = !state.busy,
        )
    }
}

/**
 * A full-screen step: [FullScreenMessage] anchored as the naming page's, [fields] 24 below its text,
 * and the one action pinned at the foot, carried above the keyboard by the caller's `imePadding`.
 */
@Composable
private fun FullScreenStep(
    icon: SparkIcon?,
    title: String,
    body: String?,
    action: String,
    actionEnabled: Boolean,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    actionModifier: Modifier = Modifier,
    fields: @Composable () -> Unit,
) {
    Column(modifier = modifier.dismissKeyboardOnTap()) {
        Box(modifier = Modifier.weight(1f)) {
            FullScreenMessage(
                icon = icon?.let { { MessageIcon(it) } },
                title = title,
                message = body,
                anchorTop = true,
                titleModifier = titleModifier,
                actions = {
                    Spacer(modifier = Modifier.height(MESSAGE_BODY_TO_ACTION_GAP))
                    fields()
                    // Keeps the last link clear of the pinned action when the keyboard leaves little room.
                    Spacer(modifier = Modifier.height(Spacing.M))
                },
            )
        }
        FullScreenAction(text = action, onClick = onAction, modifier = actionModifier, enabled = actionEnabled)
    }
}

/**
 * The naming page's field at body size, as iOS's sign-in draws it: the text centred over a rule, a
 * [HAIRLINE] in `outline` at rest, an [EMPHASIS] line in `main` while focused, in `error` while a
 * problem shows. It takes focus on arrival.
 */
@Composable
private fun LineField(
    text: TextFieldState,
    label: String,
    problem: String?,
    keyboardOptions: KeyboardOptions,
    onKeyboardAction: KeyboardActionHandler,
    autofill: ContentType,
    modifier: Modifier = Modifier,
    inputTransformation: InputTransformation? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val lineColor = when {
        problem != null -> SparkTheme.colors.error
        focused -> SparkTheme.colors.main
        else -> SparkTheme.colors.outline
    }
    val lineWidth = if (focused || problem != null) EMPHASIS else HAIRLINE
    val textStyle = SparkTheme.typography.body1.copy(textAlign = TextAlign.Center, color = SparkTheme.colors.onSurface)
    BasicTextField(
        state = text,
        inputTransformation = inputTransformation,
        textStyle = textStyle,
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = keyboardOptions,
        onKeyboardAction = onKeyboardAction,
        interactionSource = interactionSource,
        cursorBrush = SolidColor(SparkTheme.colors.main),
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focus)
            .semantics {
                contentDescription = label
                contentType = autofill
                if (problem != null) error(problem)
            },
        decorator = { input ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val y = size.height - lineWidth.toPx() / 2
                        drawLine(lineColor, Offset(0f, y), Offset(size.width, y), lineWidth.toPx())
                    }
                    .padding(Spacing.L),
                contentAlignment = Alignment.Center,
            ) {
                if (text.text.isEmpty()) {
                    Text(
                        text = label,
                        style = textStyle.copy(color = SparkTheme.colors.onBackgroundVariant),
                        maxLines = 1,
                        modifier = Modifier.clearAndSetSemantics { },
                    )
                }
                input()
            }
        },
    )
}

/** The paid email page's parts as they arrive: the title, the symbols, the field, the action. */
private const val PAID_PARTS = 4

/** Keeps what [SignInCode] takes as the code's digits, so a pasted "123 456" is the code. */
private val CodeDigits = InputTransformation {
    val digits = SignInCode.digitsOf(asCharSequence().toString())
    if (!asCharSequence().contentEquals(digits)) replace(0, length, digits)
}

/** The wait before a code may be asked for, in minutes while it is over one. */
@Composable
private fun codeWaitText(seconds: Int): String = CodeWait.minutes(seconds)
    ?.let { pluralStringResource(R.plurals.sync_resend_wait_minutes, it, it) }
    ?: pluralStringResource(R.plurals.sync_resend_wait, seconds, seconds)

/** Under a field: its problem, else [hint], else a line's space so what is below does not move. */
@Composable
private fun FieldNote(
    problem: Problem?,
    message: ServerMessage?,
    modifier: Modifier = Modifier,
    hint: String? = null,
) {
    Box(modifier = modifier.fillMaxWidth().padding(top = Spacing.S), contentAlignment = Alignment.TopCenter) {
        when {
            problem != null -> Problem(problem, message, centred = true)
            hint != null -> Text(
                text = hint,
                style = SparkTheme.typography.body2,
                color = SparkTheme.colors.onBackgroundVariant,
                textAlign = TextAlign.Center,
            )
            else -> Text(" ", style = SparkTheme.typography.body2, modifier = Modifier.clearAndSetSemantics { })
        }
    }
}

/**
 * The purchase, with Restore under it. As a step of setup it names the email signed in with, so that
 * someone who paid under another one notices before paying again; the finished page already names it.
 * A purchase the store already holds is never sold again: Restore alone is offered, to register it.
 */
@Composable
internal fun PurchaseStep(state: SyncViewModel.UiState, onBuy: (android.app.Activity) -> Unit, onRestore: () -> Unit) {
    val activity = LocalActivity.current
    Title(stringResource(R.string.sync_purchase_title))
    Body(stringResource(R.string.sync_purchase_body))
    if (state.progress.step == SetupStep.PURCHASE) {
        state.progress.email?.let { Body(stringResource(R.string.sync_on_body, it)) }
    }
    if (state.pending) Body(stringResource(R.string.sync_pending))
    if (!state.held) {
        Button.Primary(
            onClick = { activity?.let(onBuy) },
            text = when {
                state.working == Action.BUY -> stringResource(R.string.sync_buying)
                state.price != null -> stringResource(R.string.sync_buy, state.price)
                else -> stringResource(R.string.sync_buy_unpriced)
            },
            enabled = !state.busy && activity != null,
        )
    }
    Button.Secondary(
        onClick = onRestore,
        text = stringResource(if (state.working == Action.RESTORE) R.string.sync_checking else R.string.sync_restore),
        enabled = !state.busy,
    )
}

@Composable
private fun MergeStep(state: SyncViewModel.UiState, onMerge: () -> Unit) {
    Title(stringResource(R.string.sync_preview_title))
    state.preview?.let { preview ->
        Body(
            stringResource(
                R.string.sync_preview_body,
                pluralStringResource(R.plurals.sync_preview_sessions, preview.newSessions, preview.newSessions),
                pluralStringResource(R.plurals.sync_preview_habits, preview.newHabits, preview.newHabits),
            ),
        )
    }
    Button.Primary(
        onClick = onMerge,
        text = stringResource(if (state.working == Action.MERGE) R.string.sync_merging else R.string.sync_merge),
        enabled = !state.busy,
    )
}

/**
 * Sync once on: who is signed in; a group stating when this device last synced, whether changes made
 * here wait on a push, and why the last round failed with its way on, the purchase again when the
 * account has lost its own; **Sync now**, which says so while any round runs; then the account's devices, when the server can list them.
 */
@Composable
private fun OnStep(state: SyncViewModel.UiState, viewModel: SyncViewModel) {
    val today = LocalDate.now()
    Title(stringResource(R.string.sync_on_title))
    state.progress.email?.let { Body(stringResource(R.string.sync_on_body, it)) }
    if (state.paidTwice) {
        Body(stringResource(R.string.sync_paid_twice))
        Button.Tertiary(onClick = viewModel::dismissPaidTwice, text = stringResource(R.string.presence_dismiss))
    }
    val status = state.status
    RowGroup {
        row {
            InfoRow(
                text = when (val at = status?.lastSyncedAt) {
                    null -> stringResource(R.string.sync_status_never)
                    else -> moment(at, today, R.string.sync_last_synced_today, R.string.sync_last_synced)
                },
            )
        }
        if (status?.owesPush == true) row { InfoRow(text = stringResource(R.string.sync_owed)) }
    }
    // A problem from this screen's own call shows over the last round's.
    (state.problem ?: status?.problem)?.let { Problem(it, state.message) }
    if (state.offersPurchase) PurchaseStep(state, viewModel::buy, viewModel::restore)
    Button.Secondary(
        onClick = viewModel::syncNow,
        text = stringResource(
            if (state.syncing ||
                state.working == Action.SYNC
            ) {
                R.string.sync_syncing
            } else {
                R.string.sync_now
            },
        ),
        enabled = !state.busy && !state.syncing,
    )
    state.devices?.takeIf { it.isNotEmpty() }?.let { devices ->
        RowGroup(modifier = Modifier.padding(top = Spacing.S), label = stringResource(R.string.sync_devices_title)) {
            devices.forEach { device ->
                row { DeviceInfoRow(device, today, state, onRemove = { viewModel.removeDevice(device) }) }
            }
        }
    }
    DeletionPart(state, viewModel)
}

/** One of the account's devices: its name over "This device" or when it was last active, and **Remove** at its end. */
@Composable
private fun DeviceInfoRow(
    device: SyncViewModel.DeviceRow,
    today: LocalDate,
    state: SyncViewModel.UiState,
    onRemove: () -> Unit,
) {
    val removable = !device.isThisDevice && device.device.remove != null
    InfoRow(
        icon = deviceIcon(device.platform),
        text = device.name ?: deviceFallbackName(device.platform),
        detail = when {
            device.isThisDevice -> stringResource(R.string.sync_this_device)
            device.lastSeenAt == null -> null
            else -> moment(device.lastSeenAt, today, R.string.sync_device_active_today, R.string.sync_device_active)
        },
        trailing = if (removable) {
            {
                val removing = state.removing == device.device.id
                Button.Ghost(
                    onClick = onRemove,
                    text = stringResource(if (removing) R.string.sync_removing else R.string.sync_remove_device),
                    enabled = !state.busy,
                )
            }
        } else {
            null
        },
    )
}

/**
 * The account's deletion: under way, its day and **Keep my account**; otherwise what deleting does,
 * and **Delete sync account** behind device unlock. A device with no screen lock deletes at the tap: the
 * seven days and **Keep my account** are its way back. A lock that fails to answer never does.
 * It stands [Spacing.Xl] below the column's part above, [Spacing.S] of it here.
 */
@Composable
internal fun DeletionPart(state: SyncViewModel.UiState, viewModel: SyncViewModel) = Column(
    modifier = Modifier.padding(top = Spacing.S),
    verticalArrangement = Arrangement.spacedBy(Spacing.L),
) {
    val context = LocalContext.current
    val due = state.deletionDueAt
    if (due != null) {
        val day = Instant.ofEpochMilli(due).atZone(ZoneId.systemDefault()).toLocalDate()
        Body(stringResource(R.string.sync_deletion_pending, TimeFormat.dateWithYear(day, LocalTimePatterns.current)))
        val keeping = state.working == Action.KEEP
        Button.Secondary(
            onClick = viewModel::keepAccount,
            text = stringResource(if (keeping) R.string.sync_keeping else R.string.sync_deletion_keep),
            enabled = !state.busy,
        )
        return@Column
    }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    val unlock = rememberDeviceUnlock(
        activity = LocalActivity.current as? FragmentActivity,
        promptTitle = stringResource(R.string.sync_delete_prompt_title),
        promptSubtitle = stringResource(R.string.sync_delete_prompt_subtitle),
        unavailableMessage = stringResource(R.string.biometric_unavailable),
        onSucceeded = viewModel::deleteAccount,
        onRaised = { problem = null },
        onEnded = {},
        onError = { problem = it },
    )
    Body(stringResource(R.string.sync_delete_body))
    Button.Tertiary(
        onClick = { if (hasScreenLock(context)) unlock() else viewModel.deleteAccount() },
        text = stringResource(
            if (state.working == Action.DELETE) R.string.sync_deleting else R.string.sync_delete_account,
        ),
        enabled = !state.busy,
    )
    problem?.let {
        Text(
            it,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = SparkTheme.typography.body2,
            color = SparkTheme.colors.error,
        )
    }
}

/** [epochMillis] in [todayRes] ("at 14:05") on [today], else in [otherDayRes] ("18 Dec 2026 at 14:05"). */
@Composable
private fun moment(epochMillis: Long, today: LocalDate, todayRes: Int, otherDayRes: Int): String {
    val patterns = LocalTimePatterns.current
    val day = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDate()
    val clock = TimeFormat.clock(epochMillis, patterns)
    return if (day == today) {
        stringResource(todayRes, clock)
    } else {
        stringResource(otherDayRes, TimeFormat.dateWithYear(day, patterns), clock)
    }
}

private fun deviceIcon(platform: String?): SparkIcon = SparkIcon.Vector(
    when (platform) {
        PLATFORM_ANDROID -> Icons.Outlined.PhoneAndroid
        PLATFORM_IOS -> Icons.Outlined.PhoneIphone
        else -> Icons.Outlined.Smartphone
    },
)

@Composable
private fun deviceFallbackName(platform: String?): String = stringResource(
    when (platform) {
        PLATFORM_ANDROID -> R.string.sync_device_android
        PLATFORM_IOS -> R.string.sync_device_ios
        else -> R.string.sync_device_unknown
    },
)

/**
 * A row that states something and takes no tap: an optional leading icon, [text] in `body2`, [detail]
 * under it in `caption` and `onBackgroundVariant`, and [trailing] centred at its end, which the text
 * wraps before. [MIN_TOUCH_TARGET] tall at least, padded as an `ActionRow` of its shape is.
 */
@Composable
internal fun InfoRow(
    text: String,
    icon: SparkIcon? = null,
    detail: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val verticalPadding = if (icon != null && detail == null) Spacing.M else ROW_VERTICAL_PADDING
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MIN_TOUCH_TARGET)
            .padding(
                start = LocalRowInset.current,
                end = if (trailing != null) Spacing.S else LocalRowInset.current,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(sparkIcon = icon, contentDescription = null, tint = SparkTheme.colors.onSurface)
            Spacer(modifier = Modifier.width(Spacing.M))
        }
        Column(modifier = Modifier.weight(1f).padding(vertical = verticalPadding)) {
            Text(text = text, style = SparkTheme.typography.body2)
            if (detail != null) {
                Text(
                    text = detail,
                    style = SparkTheme.typography.caption,
                    color = SparkTheme.colors.onBackgroundVariant,
                )
            }
        }
        trailing?.invoke()
    }
}

@Composable
private fun Title(text: String) = Text(
    text,
    modifier = Modifier.semantics { heading() },
    style = LocalAppTypography.current.headlineSmall,
)

@Composable
private fun Body(text: String) = Text(text, style = SparkTheme.typography.body1)

/**
 * A problem in `error`, and its way on when retrying the step's own button is not it: **Update the
 * app** for a newer record format, **Send feedback** where nothing the user does would clear it
 * ([offersFeedback], copying the address when no mail app answers).
 */
@Composable
internal fun Problem(problem: Problem, message: ServerMessage?, centred: Boolean = false) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(Spacing.S),
    ) {
        Text(
            problem.textWith(message),
            style = SparkTheme.typography.body2,
            color = SparkTheme.colors.error,
            textAlign = if (centred) TextAlign.Center else TextAlign.Start,
        )
        when (problem) {
            Problem.UPDATE_NEEDED -> Button.Secondary(
                onClick = { ExternalLinks.openPlayListing(context) },
                text = stringResource(R.string.sync_update),
            )
            else -> if (problem.offersFeedback) SendFeedbackButton(centred)
        }
    }
}

/** Trying again is no way on from these, so the problem brings its own **Send feedback**. */
internal val Problem.offersFeedback: Boolean
    get() = this == Problem.PURCHASE_FAILED || this == Problem.UNREADABLE

/** The server's words stand in only for a code this build does not know. */
@Composable
private fun Problem.textWith(message: ServerMessage?): String =
    message?.textIn(stringResource(R.string.language_code)) ?: stringResource(text)

/** The app's own words for each [Problem]. */
internal val Problem.text: Int
    get() = when (this) {
        Problem.OFFLINE -> R.string.sync_problem_unreachable
        Problem.TIMEOUT -> R.string.sync_problem_timeout
        Problem.SERVER -> R.string.sync_problem_server
        Problem.RATE_LIMITED -> R.string.sync_problem_rate_limited
        Problem.BAD_CODE -> R.string.sync_problem_bad_code
        Problem.CODE_EXPIRED -> R.string.sync_problem_code_expired
        Problem.NOT_PAID -> R.string.sync_problem_not_paid
        Problem.PURCHASE_FAILED -> R.string.sync_problem_purchase_failed
        Problem.UPDATE_NEEDED -> R.string.sync_problem_update_needed
        Problem.SIGNED_OUT -> R.string.sync_problem_signed_out
        Problem.DEVICE -> R.string.sync_problem_device
        Problem.PURCHASE_CLAIMED -> R.string.sync_problem_purchase_claimed
        Problem.UNREADABLE -> R.string.sync_problem_unreadable
        Problem.TOO_LARGE -> R.string.sync_problem_too_large
        Problem.ACCOUNT_DELETED -> R.string.sync_problem_account_deleted
    }

private const val PLATFORM_ANDROID = "android"
private const val PLATFORM_IOS = "ios"
