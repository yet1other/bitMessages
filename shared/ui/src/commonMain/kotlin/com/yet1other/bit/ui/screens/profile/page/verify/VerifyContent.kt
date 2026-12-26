package com.yet1other.bit.ui.screens.profile.page.verify

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.feature.profile.page.verify.PreviewVerifyComponent
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Camera
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.CameraAccess
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Method
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.SafetyNumberState
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.ShownCode
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Step
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.VerifyAction
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.VerifyResult
import com.yet1other.bit.feature.verify.PersonToVerify
import com.yet1other.bit.resources.*
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.action_open_settings_android
import com.yet1other.bit.resources.action_open_settings_ios
import com.yet1other.bit.resources.ic_info
import com.yet1other.bit.resources.profile_verify_blocked_body
import com.yet1other.bit.resources.profile_verify_blocked_title
import com.yet1other.bit.resources.profile_verify_camera_failed
import com.yet1other.bit.resources.profile_verify_different_stays_body
import com.yet1other.bit.resources.profile_verify_late_body
import com.yet1other.bit.resources.profile_verify_late_title
import com.yet1other.bit.resources.profile_verify_no_answer_body
import com.yet1other.bit.resources.profile_verify_no_answer_title
import com.yet1other.bit.resources.profile_verify_no_keys
import com.yet1other.bit.resources.profile_verify_not_a_code_body
import com.yet1other.bit.resources.profile_verify_not_a_code_title
import com.yet1other.bit.resources.profile_verify_not_near_body
import com.yet1other.bit.resources.profile_verify_not_near_title
import com.yet1other.bit.resources.profile_verify_not_stored_body
import com.yet1other.bit.resources.profile_verify_not_stored_title
import com.yet1other.bit.resources.profile_verify_other_person_body
import com.yet1other.bit.resources.profile_verify_too_old_body
import com.yet1other.bit.resources.profile_verify_too_old_title
import com.yet1other.bit.resources.profile_verify_yours_body
import com.yet1other.bit.resources.profile_verify_yours_title
import com.yet1other.bit.ui.common.AppLoadingIndicator
import com.yet1other.bit.ui.common.CameraPermission
import com.yet1other.bit.ui.common.CircleIconButton
import com.yet1other.bit.ui.common.FloatingTopBar
import com.yet1other.bit.ui.common.NotSavedSnackbar
import com.yet1other.bit.ui.common.QrScanner
import com.yet1other.bit.ui.common.isApplePlatform
import com.yet1other.bit.ui.common.peerNameText
import com.yet1other.bit.ui.common.peerNameWithCode
import com.yet1other.bit.ui.common.rememberAppMotion
import com.yet1other.bit.ui.common.rememberCameraPermission
import com.yet1other.bit.ui.screens.verify.CheckCodeBox
import com.yet1other.bit.ui.screens.verify.ConfirmCodeDialog
import com.yet1other.bit.ui.screens.verify.RotatingQrCode
import com.yet1other.bit.ui.screens.verify.VerifyPeerRow
import com.yet1other.bit.ui.screens.verify.mono
import com.yet1other.bit.ui.screens.verify.spelledGroups
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Verify a peer (Profile.dc.html scan states, Flow-verify), full screen over the profile: Close and the step's title,
 * then the step: Scan code / My code (connected toggle buttons) with the camera frame or your rotating QR code,
 * the safety number to compare, the check code while waiting for the peer, or the result. The actions sit at the
 * bottom, the first one filled (unless it is Cancel), Block in the error colour. [VerifyComponent.dialogSlot] shows
 * the confirm dialog on the scanned phone.
 *
 * The camera is asked for when the page first scans. The page then follows the permission, also when it changes in the system settings.
 */
@Composable
internal fun VerifyContent(component: VerifyComponent, modifier: Modifier = Modifier) {
    val model by component.model.subscribeAsState()
    val dialogSlot by component.dialogSlot.subscribeAsState()
    val withCodes = (model.step as? Step.Result)?.withCodes == true
    val name = if (withCodes) peerNameWithCode(model.peer.name) else peerNameText(model.peer.name)
    val camera = rememberCameraPermission()
    CameraAccessEffect(camera, scanning = model.step is Step.Scan, onChanged = component::onCameraChanged)
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize()) {
            FloatingTopBar(
                navigationIcon = {
                    CircleIconButton(
                        painter = painterResource(Res.drawable.ic_close),
                        contentDescription = stringResource(Res.string.common_close),
                        onClick = component::onCloseClicked,
                    )
                },
                title = {
                    val title = stepTitle(model.step, name)
                    if (title != null) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(start = 8.dp).semantics { heading() },
                        )
                    }
                },
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(start = 32.dp, end = 32.dp, top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (val step = model.step) {
                    is Step.Scan -> {
                        if (model.canScan) MethodToggle(mine = false, onSelect = component::onMethodSelected)
                        ScanStep(
                            camera = step.camera,
                            name = name,
                            onText = component::onCodeScanned,
                            onFailed = { component.onCameraChanged(CameraAccess.Failed) },
                            onTryAgain = { component.onCameraChanged(CameraAccess.Allowed) },
                            onOpenSettings = camera::openSettings,
                            onCompare = component::onCompareClicked,
                        )
                    }
                    is Step.MyCode -> {
                        if (model.canScan) MethodToggle(mine = true, onSelect = component::onMethodSelected)
                        MyCodeStep(step.code)
                        if (!model.canScan) CompareInstead(component::onCompareClicked)
                    }
                    is Step.Compare -> CompareStep(step.number, name)
                    is Step.Waiting -> WaitingStep(model.peer, step.checkCode, name)
                    is Step.Result -> ResultStep(step, name)
                }
            }
            Actions(model.actions, name, onClick = component::onActionClicked)
        }
        NotSavedSnackbar(component.notSaved, Modifier.wrapContentSize(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing))
    }
    when (val dialog = dialogSlot.child?.instance) {
        is VerifyComponent.Dialog.ConfirmCode -> key(dialog.component) { ConfirmCodeDialog(dialog.component) }
        null -> Unit
    }
}

/**
 * Asks once in the life of the page, and once more when the system took the answer back ("Only this time") and the page came back in a new
 * process; else it only looks, each time the app comes to the front.
 */
@Composable
internal fun CameraAccessEffect(camera: CameraPermission, scanning: Boolean, onChanged: (CameraAccess) -> Unit) {
    if (LocalInspectionMode.current) return
    val scope = rememberCoroutineScope()
    var asked by rememberSaveable { mutableStateOf(false) }
    // Before the look below, which then knows that the question is up.
    LaunchedEffect(camera, scanning) {
        if (scanning && (!asked || camera.current() == CameraPermission.State.NotAsked)) {
            asked = true
            camera.request().toAccess()?.let(onChanged)
        }
    }
    LifecycleResumeEffect(camera) {
        val look = scope.launch { camera.current().toAccess()?.let(onChanged) }
        onPauseOrDispose { look.cancel() }
    }
}

private fun CameraPermission.State.toAccess(): CameraAccess? = when (this) {
    CameraPermission.State.NotAsked -> null
    CameraPermission.State.Allowed -> CameraAccess.Allowed
    CameraPermission.State.Refused -> CameraAccess.Refused
    CameraPermission.State.Missing -> CameraAccess.Missing
}

/** "Verify Sam" (scan, waiting), "My QR code", "Compare safety number"; none on a result. */
@Composable
private fun stepTitle(step: Step, name: String): String? = when (step) {
    is Step.Scan, is Step.Waiting -> stringResource(Res.string.profile_verify_title, name)
    is Step.MyCode -> stringResource(Res.string.profile_verify_my_code_title)
    is Step.Compare -> stringResource(Res.string.profile_verify_compare_title)
    is Step.Result -> null
}

/** Scan code / My code: two connected toggle buttons, one always on; radio buttons for screen readers. */
@Composable
private fun ColumnScope.MethodToggle(mine: Boolean, onSelect: (Method) -> Unit) {
    val reduce = rememberAppMotion().reduceMotion
    Row(
        modifier = Modifier.align(Alignment.CenterHorizontally).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        MethodButton(
            checked = !mine,
            icon = Res.drawable.ic_qr_code_scanner,
            label = stringResource(Res.string.profile_verify_scan_code),
            shapes = ButtonGroupDefaults.connectedLeadingButtonShapes().still(reduce),
            onClick = { if (mine) onSelect(Method.ScanCode) },
        )
        MethodButton(
            checked = mine,
            icon = Res.drawable.ic_qr_code,
            label = stringResource(Res.string.profile_verify_my_code),
            shapes = ButtonGroupDefaults.connectedTrailingButtonShapes().still(reduce),
            onClick = { if (!mine) onSelect(Method.MyCode) },
        )
    }
}

@Composable
private fun MethodButton(checked: Boolean, icon: DrawableResource, label: String, shapes: ToggleButtonShapes, onClick: () -> Unit) {
    ToggleButton(
        checked = checked,
        onCheckedChange = { onClick() },
        shapes = shapes,
        modifier = Modifier.semantics { role = Role.RadioButton },
        contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MinHeight, hasStartIcon = true),
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.iconSizeFor(ButtonDefaults.MinHeight)))
        Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(ButtonDefaults.MinHeight)))
        Text(label)
    }
}

/** No press morph under reduce motion (the checked shape still changes, instantly). */
private fun ToggleButtonShapes.still(reduce: Boolean): ToggleButtonShapes =
    if (reduce) ToggleButtonShapes(shape = shape, pressedShape = shape, checkedShape = checkedShape) else this

/**
 * The camera with the scan brackets and "Point the camera at Sam's QR code.", dark until it is allowed, or, when it was refused, the
 * explanation with the way to the system settings. One that does not open says so. "Compare safety number instead" is always under it.
 */
@Composable
private fun ColumnScope.ScanStep(
    camera: Camera,
    name: String,
    onText: (String) -> Unit,
    onFailed: () -> Unit,
    onTryAgain: () -> Unit,
    onOpenSettings: () -> Unit,
    onCompare: () -> Unit,
) {
    when (camera) {
        Camera.Refused -> CameraOff(
            title = stringResource(Res.string.profile_verify_camera_off_title),
            body = stringResource(Res.string.profile_verify_camera_off_body, name),
            action = stringResource(if (isApplePlatform) Res.string.action_open_settings_ios else Res.string.action_open_settings_android),
            onAction = onOpenSettings,
        )
        Camera.Failed -> CameraOff(
            title = stringResource(Res.string.profile_verify_camera_failed),
            body = null,
            action = stringResource(Res.string.profile_verify_try_again),
            onAction = onTryAgain,
        )
        Camera.Asking, Camera.Allowed -> {
            CameraFrame(stringResource(Res.string.profile_verify_camera, name)) {
                if (camera == Camera.Allowed && !LocalInspectionMode.current) QrScanner(onText, onFailed, Modifier.fillMaxSize().keepScreenOn())
            }
            Text(
                text = stringResource(Res.string.profile_verify_point, name),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    CompareInstead(onCompare)
}

/** The way that needs no camera and no connection. */
@Composable
private fun ColumnScope.CompareInstead(onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        shapes = buttonShapes(ButtonDefaults.MinHeight),
        modifier = Modifier.align(Alignment.CenterHorizontally),
    ) {
        Text(stringResource(Res.string.profile_verify_compare_instead), textAlign = TextAlign.Center)
    }
}

/** 326 dp dark area, extra-large corners, four 40 dp primary-fixed brackets (4 dp, medium outer corner) 63 dp in. */
@Composable
private fun CameraFrame(label: String, picture: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val bracketColor = colors.primaryFixed
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(326.dp)
            .clip(RoundedCornerShape(AppTokens.Corner.extraLarge))
            .background(colors.scrim)
            .drawWithContent {
                drawContent()
                val inset = 63.dp.toPx()
                val arm = 40.dp.toPx()
                val stroke = 4.dp.toPx()
                val radius = AppTokens.Corner.medium.toPx()
                val big = Size(arm * 2, arm * 2)
                val left = inset
                val top = inset
                val right = size.width - inset
                val bottom = size.height - inset
                fun bracket(clipLeft: Float, clipTop: Float, rectLeft: Float, rectTop: Float) {
                    clipRect(clipLeft, clipTop, clipLeft + arm, clipTop + arm) {
                        drawRoundRect(
                            color = bracketColor,
                            topLeft = Offset(rectLeft + stroke / 2, rectTop + stroke / 2),
                            size = Size(big.width - stroke, big.height - stroke),
                            cornerRadius = CornerRadius(radius, radius),
                            style = Stroke(width = stroke),
                        )
                    }
                }
                bracket(left, top, left, top)
                bracket(right - arm, top, right - big.width, top)
                bracket(left, bottom - arm, left, bottom - big.height)
                bracket(right - arm, bottom - arm, right - big.width, bottom - big.height)
            }
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Image
            },
    ) { picture() }
}

/** No picture: no_photography, why and what to do about it, in the camera's place. */
@Composable
private fun CameraOff(title: String, body: String?, action: String, onAction: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 326.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(AppTokens.Corner.extraLarge))
            .padding(24.dp)
            .semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_no_photography),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(AppTokens.Size.iconLarge),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        if (body != null) {
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        FilledTonalButton(onClick = onAction, shapes = buttonShapes(ButtonDefaults.MinHeight)) {
            Text(action, textAlign = TextAlign.Center)
        }
    }
}

/**
 * Your QR code (248 dp tile), the 30 s line under it (hidden from screen readers; restarts when the code changes,
 * steps once a second under reduce motion), "The code changes every 30 seconds.", your fingerprint in mono and
 * "Friends scan this code to verify you." The screen stays on. Without a [code] its places are empty.
 */
@Composable
private fun ColumnScope.MyCodeStep(code: ShownCode?) {
    RotatingQrCode(code?.qrText, Modifier.align(Alignment.CenterHorizontally))
    val fingerprintLabel = code?.let { stringResource(Res.string.profile_fingerprint_a11y, spelledGroups(it.fingerprint)) }
    Text(
        text = (code?.fingerprint ?: List(8) { "0000" }).joinToString(" "),
        style = MaterialTheme.typography.titleMedium.mono(),
        color = if (code == null) Color.Transparent else Color.Unspecified,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .widthIn(max = 260.dp)
            .clearAndSetSemantics { if (fingerprintLabel != null) contentDescription = fingerprintLabel },
    )
    Text(
        text = stringResource(Res.string.profile_verify_friends),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * "Compare this number with Sam…", the 12 groups of 5 digits in a box, "60 digits in 12 groups of 5…". While it is computed the box has a
 * loading indicator; without their keys there is only the reason.
 */
@Composable
private fun ColumnScope.CompareStep(number: SafetyNumberState, name: String) {
    if (number == SafetyNumberState.NoKeys) {
        Text(
            text = stringResource(Res.string.profile_verify_no_keys, name),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Text(
        text = stringResource(Res.string.profile_verify_compare_body, name),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val safetyNumber = (number as? SafetyNumberState.Ready)?.groups
    if (safetyNumber == null) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 176.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(AppTokens.Corner.large)),
            contentAlignment = Alignment.Center,
        ) { AppLoadingIndicator(Modifier.size(32.dp).clearAndSetSemantics { }) }
        return
    }
    val label = stringResource(Res.string.profile_verify_safety_a11y, spelledGroups(safetyNumber))
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Image
            }
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(AppTokens.Corner.large))
            .padding(horizontal = 16.dp, vertical = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        safetyNumber.forEach { group ->
            Text(group, style = MaterialTheme.typography.headlineSmall.mono(), maxLines = 1)
        }
    }
    val digits = safetyNumber.sumOf { it.length }
    val each = safetyNumber.firstOrNull()?.length ?: 0
    Text(
        text = stringResource(
            Res.string.profile_verify_compare_hint,
            pluralStringResource(Res.plurals.profile_verify_digits, digits, digits),
            pluralStringResource(Res.plurals.profile_verify_groups, safetyNumber.size, safetyNumber.size, each),
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The peer, "Show this code to Sam:", the check code, then the loading indicator and "Waiting for Sam to confirm…". */
@Composable
private fun ColumnScope.WaitingStep(peer: PersonToVerify, checkCode: List<String>?, name: String) {
    VerifyPeerRow(peer, Modifier.fillMaxWidth().padding(top = 16.dp))
    Text(
        text = stringResource(Res.string.profile_verify_show_code, name),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
    CheckCodeBox(checkCode, Modifier.align(Alignment.CenterHorizontally).keepScreenOn())
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppLoadingIndicator(Modifier.size(32.dp).clearAndSetSemantics { })
        Text(
            text = stringResource(Res.string.profile_verify_waiting, name),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

/** How a result looks: what went well, what may be somebody else's phone, and what only did not work. */
private enum class ResultTone { Good, Danger, Failed }

private val VerifyResult.tone: ResultTone
    get() = when (this) {
        VerifyResult.VerifiedEachOther, VerifyResult.YouVerified -> ResultTone.Good
        VerifyResult.TheySawDifferentCode, VerifyResult.CodesDifferent, VerifyResult.Mismatch, VerifyResult.OtherPerson -> ResultTone.Danger
        VerifyResult.NotACode, VerifyResult.Yours, VerifyResult.NotNear, VerifyResult.TooOld, VerifyResult.NoAnswer, VerifyResult.NotStored,
        VerifyResult.Blocked, VerifyResult.AnswerTooLate,
        -> ResultTone.Failed
    }

private val VerifyResult.icon: DrawableResource
    get() = when (tone) {
        ResultTone.Good -> Res.drawable.ic_verified
        ResultTone.Danger -> if (this == VerifyResult.Mismatch) Res.drawable.ic_error else Res.drawable.ic_gpp_bad
        ResultTone.Failed -> Res.drawable.ic_info
    }

/** What happened, and the next step. */
@Composable
private fun resultText(step: Step.Result, name: String): Pair<String, String> = when (step.result) {
    VerifyResult.VerifiedEachOther ->
        stringResource(Res.string.profile_verify_each_other_title, name) to stringResource(Res.string.profile_verify_each_other_body, name)
    VerifyResult.TheySawDifferentCode ->
        stringResource(Res.string.profile_verify_not_verified) to stringResource(Res.string.profile_verify_they_saw_body, name)
    VerifyResult.CodesDifferent -> stringResource(Res.string.profile_verify_not_verified) to stringResource(
        if (step.markStays) Res.string.profile_verify_different_stays_body else Res.string.profile_verify_different_body,
        name,
    )
    VerifyResult.YouVerified ->
        stringResource(Res.string.profile_verify_you_verified_title, name) to stringResource(Res.string.profile_verify_you_verified_body, name)
    VerifyResult.Mismatch ->
        stringResource(Res.string.profile_verify_mismatch_title) to stringResource(Res.string.profile_verify_mismatch_body, name)
    VerifyResult.OtherPerson -> stringResource(Res.string.profile_verify_not_verified) to
        stringResource(Res.string.profile_verify_other_person_body, step.other?.let { peerNameWithCode(it) }.orEmpty(), name)
    VerifyResult.NotACode ->
        stringResource(Res.string.profile_verify_not_a_code_title) to stringResource(Res.string.profile_verify_not_a_code_body, name)
    VerifyResult.Yours ->
        stringResource(Res.string.profile_verify_yours_title) to stringResource(Res.string.profile_verify_yours_body, name)
    VerifyResult.NotNear ->
        stringResource(Res.string.profile_verify_not_near_title) to stringResource(Res.string.profile_verify_not_near_body, name)
    VerifyResult.TooOld ->
        stringResource(Res.string.profile_verify_too_old_title) to stringResource(Res.string.profile_verify_too_old_body, name)
    VerifyResult.NoAnswer ->
        stringResource(Res.string.profile_verify_no_answer_title) to stringResource(Res.string.profile_verify_no_answer_body, name)
    VerifyResult.NotStored ->
        stringResource(Res.string.profile_verify_not_stored_title) to stringResource(Res.string.profile_verify_not_stored_body, name)
    VerifyResult.Blocked ->
        stringResource(Res.string.profile_verify_blocked_title) to stringResource(Res.string.profile_verify_blocked_body, name)
    VerifyResult.AnswerTooLate ->
        stringResource(Res.string.profile_verify_late_title) to stringResource(Res.string.profile_verify_late_body, name)
}

/**
 * The result: a 64 dp circle (verified on primary-container, gpp_bad or error on error-container, info on a neutral one), the title as a
 * heading and the body, announced politely. A confirm haptic on success, a reject haptic otherwise.
 */
@Composable
private fun ResultStep(step: Step.Result, name: String) {
    val colors = MaterialTheme.colorScheme
    val tone = step.result.tone
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(step.result) {
        haptics.performHapticFeedback(if (tone == ResultTone.Good) HapticFeedbackType.Confirm else HapticFeedbackType.Reject)
    }
    val [container, content] = when (tone) {
        ResultTone.Good -> colors.primaryContainer to colors.onPrimaryContainer
        ResultTone.Danger -> colors.errorContainer to colors.onErrorContainer
        ResultTone.Failed -> colors.surfaceContainerHighest to colors.onSurfaceVariant
    }
    val [title, body] = resultText(step, name)
    Box(
        modifier = Modifier
            .padding(top = 48.dp)
            .size(64.dp)
            .clip(CircleShape)
            .background(container),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(step.result.icon),
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(AppTokens.Size.iconLarge),
        )
    }
    Column(
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        Text(body, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
    }
}

/**
 * The step's buttons, full width, 56 dp: the first filled (unless it is Cancel), the rest outlined, Block a text
 * button with the block icon in the error colour.
 */
@Composable
private fun Actions(actions: List<VerifyAction>, name: String, onClick: (VerifyAction) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(start = 32.dp, end = 32.dp, top = if (actions.isEmpty()) 0.dp else 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val height = ButtonDefaults.MediumContainerHeight
        val shapes = buttonShapes(height)
        val buttonModifier = Modifier.fillMaxWidth().heightIn(min = height)
        actions.forEachIndexed { index, action ->
            val label = actionLabel(action, name)
            when {
                action == VerifyAction.BlockPeer -> TextButton(
                    onClick = { onClick(action) },
                    shapes = shapes,
                    modifier = buttonModifier,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    contentPadding = ButtonDefaults.contentPaddingFor(height, hasStartIcon = true),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_block),
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.iconSizeFor(height)),
                    )
                    Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
                    Text(label, style = ButtonDefaults.textStyleFor(height))
                }
                index == 0 && action != VerifyAction.Cancel -> Button(
                    onClick = { onClick(action) },
                    shapes = shapes,
                    modifier = buttonModifier,
                    contentPadding = ButtonDefaults.contentPaddingFor(height),
                ) { Text(label, style = ButtonDefaults.textStyleFor(height), textAlign = TextAlign.Center) }
                else -> OutlinedButton(
                    onClick = { onClick(action) },
                    shapes = shapes,
                    modifier = buttonModifier,
                    contentPadding = ButtonDefaults.contentPaddingFor(height),
                ) { Text(label, style = ButtonDefaults.textStyleFor(height), textAlign = TextAlign.Center) }
            }
        }
    }
}

@Composable
private fun actionLabel(action: VerifyAction, name: String): String = when (action) {
    VerifyAction.TheyMatch -> stringResource(Res.string.profile_verify_they_match)
    VerifyAction.TheyDoNotMatch -> stringResource(Res.string.profile_verify_they_do_not_match)
    VerifyAction.TryAgain -> stringResource(Res.string.profile_verify_try_again)
    VerifyAction.ShowMyCodeAgain -> stringResource(Res.string.profile_verify_show_again)
    VerifyAction.Cancel -> stringResource(Res.string.common_cancel)
    VerifyAction.Done -> stringResource(Res.string.profile_verify_done)
    VerifyAction.MessagePeer -> stringResource(Res.string.profile_verify_message, name)
    VerifyAction.BlockPeer -> stringResource(Res.string.profile_block, name)
}

/** Button shapes for [height] with the press morph; none under reduce motion. */
@Composable
private fun buttonShapes(height: Dp): ButtonShapes {
    val shapes = ButtonDefaults.shapesFor(height)
    return if (rememberAppMotion().reduceMotion) ButtonShapes(shapes.shape, shapes.shape) else shapes
}

@Composable
private fun VerifyPreview(step: Step, dark: Boolean, confirm: Boolean = false) {
    AppTheme(darkTheme = dark) { VerifyContent(PreviewVerifyComponent(step, confirm)) }
}

@Preview
@Composable
private fun VerifyScanPreview() = VerifyPreview(Step.Scan(Camera.Allowed), dark = false)

@Preview
@Composable
private fun VerifyScanDarkPreview() = VerifyPreview(Step.Scan(Camera.Allowed), dark = true)

@Preview
@Composable
private fun VerifyCameraRefusedPreview() = VerifyPreview(Step.Scan(Camera.Refused), dark = false)

@Preview
@Composable
private fun VerifyCameraFailedPreview() = VerifyPreview(Step.Scan(Camera.Failed), dark = false)

@Preview
@Composable
private fun VerifyMyCodePreview() = VerifyPreview(PreviewVerifyComponent.MY_CODE, dark = false)

@Preview
@Composable
private fun VerifyCompareDarkPreview() = VerifyPreview(PreviewVerifyComponent.COMPARE, dark = true)

@Preview
@Composable
private fun VerifyWaitingPreview() = VerifyPreview(PreviewVerifyComponent.WAITING, dark = false)

@Preview
@Composable
private fun VerifyMismatchDarkPreview() = VerifyPreview(Step.Result(VerifyResult.Mismatch), dark = true)

@Preview
@Composable
private fun VerifyOtherPersonPreview() = VerifyPreview(Step.Result(VerifyResult.OtherPerson, PreviewVerifyComponent.NINO, withCodes = true), dark = false)

@Preview
@Composable
private fun VerifyTooOldDarkPreview() = VerifyPreview(Step.Result(VerifyResult.TooOld), dark = true)

@Preview
@Composable
private fun VerifySuccessPreview() = VerifyPreview(Step.Result(VerifyResult.VerifiedEachOther), dark = false)

@Preview
@Composable
private fun VerifyScannedConfirmPreview() = VerifyPreview(PreviewVerifyComponent.MY_CODE, dark = false, confirm = true)
