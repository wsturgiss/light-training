package com.thelightphone.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightQrCodeScanner
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SealedLightContext
import com.thelightphone.sdk.rememberKeyboardOptions
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightFullscreenModal
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextInputEditor
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.training.webhook.CoachWebhook
import com.thelightphone.training.webhook.CoachWebhookClient
import com.thelightphone.training.webhook.CoachWebhookQr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val statusTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, h:mm a")

/** Which sub-screen of the coach webhook settings is shown. */
sealed class CoachWebhookMode {
    data object Overview : CoachWebhookMode()
    data object EditUrl : CoachWebhookMode()

    /** Always opens empty: the stored token is never read back into the UI. */
    data object EditToken : CoachWebhookMode()
    data object ConfirmRemove : CoachWebhookMode()

    /** Camera preview from the SDK's QR scanner. */
    data object ScanQr : CoachWebhookMode()

    /** What a scanned code would save, shown before anything is saved. */
    data class ConfirmScan(val url: String, val token: String?) : CoachWebhookMode()
}

data class CoachWebhookUiState(
    val mode: CoachWebhookMode = CoachWebhookMode.Overview,
    val url: String = "",
    val hasToken: Boolean = false,
    val lastResult: String? = null,
    val lastResultAt: Long? = null,
    val errorModal: String? = null,
) {
    val isActive: Boolean get() = url.isNotBlank()
}

/**
 * Holds the screen's [lightContext]: saving the URL reschedules the webhook's background job,
 * which needs it. Safe to hold, since a [LightScreen]'s ViewModel lives exactly as long as the
 * screen does.
 */
class CoachWebhookViewModel(
    private val lightContext: SealedLightContext,
) : LightViewModel<Unit>() {

    private val _uiState = MutableStateFlow(CoachWebhookUiState())
    val uiState: StateFlow<CoachWebhookUiState> = _uiState.asStateFlow()

    private val tokenStore = CoachWebhook.tokenStore(lightContext)

    init {
        viewModelScope.launch {
            CoachWebhook.status(lightContext.dataStore).collect { status ->
                _uiState.update {
                    it.copy(url = status.config.url, lastResult = status.lastResult, lastResultAt = status.lastResultAt)
                }
            }
        }
        refreshHasToken()
    }

    private fun refreshHasToken() {
        viewModelScope.launch(Dispatchers.IO) {
            val hasToken = tokenStore.read() != null
            _uiState.update { it.copy(hasToken = hasToken) }
        }
    }

    fun startEditUrl() = _uiState.update { it.copy(mode = CoachWebhookMode.EditUrl) }

    fun startEditToken() = _uiState.update { it.copy(mode = CoachWebhookMode.EditToken) }

    fun startRemove() = _uiState.update { it.copy(mode = CoachWebhookMode.ConfirmRemove) }

    fun backToOverview() = _uiState.update { it.copy(mode = CoachWebhookMode.Overview) }

    /** Blank turns the webhook off but keeps the token, so it can be switched back on. */
    fun submitUrl(raw: CharSequence) {
        val url = raw.toString().trim()
        if (url.isNotEmpty()) {
            CoachWebhookClient.validateUrl(url)?.let { problem ->
                _uiState.update { it.copy(errorModal = problem) }
                return
            }
        }
        _uiState.update { it.copy(mode = CoachWebhookMode.Overview) }
        viewModelScope.launch { CoachWebhook.saveUrl(lightContext, url) }
    }

    /** Blank removes the token. */
    fun submitToken(raw: CharSequence) {
        val token = raw.toString().trim()
        _uiState.update { it.copy(mode = CoachWebhookMode.Overview) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { tokenStore.write(token) }
            refreshHasToken()
        }
    }

    fun confirmRemove() {
        _uiState.update { it.copy(mode = CoachWebhookMode.Overview) }
        viewModelScope.launch {
            CoachWebhook.remove(lightContext)
            refreshHasToken()
        }
    }

    fun sendNow() {
        viewModelScope.launch { CoachWebhook.requestSend(lightContext) }
    }

    fun startScan() = _uiState.update { it.copy(mode = CoachWebhookMode.ScanQr) }

    fun onQrScanned(raw: String) {
        when (val result = CoachWebhookQr.parse(raw)) {
            is CoachWebhookQr.ParseResult.Success -> _uiState.update {
                it.copy(mode = CoachWebhookMode.ConfirmScan(result.config.url, result.config.token))
            }
            is CoachWebhookQr.ParseResult.Failure -> _uiState.update {
                it.copy(mode = CoachWebhookMode.Overview, errorModal = result.reason)
            }
        }
    }

    /** Saves the scanned URL and token together. A code without a token removes the stored one:
     * the code describes the whole configuration, and the confirmation screen says so. */
    fun confirmScan() {
        val scan = _uiState.value.mode as? CoachWebhookMode.ConfirmScan ?: return
        CoachWebhookClient.validateUrl(scan.url)?.let { problem ->
            _uiState.update { it.copy(mode = CoachWebhookMode.Overview, errorModal = problem) }
            return
        }
        _uiState.update { it.copy(mode = CoachWebhookMode.Overview) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { tokenStore.write(scan.token) }
            refreshHasToken()
            CoachWebhook.saveUrl(lightContext, scan.url)
        }
    }

    fun dismissError() = _uiState.update { it.copy(errorModal = null) }
}

class CoachWebhookScreen(
    sealedActivity: SealedLightActivity,
) : LightScreen<Unit, CoachWebhookViewModel>(sealedActivity) {

    override val viewModelClass: Class<CoachWebhookViewModel>
        get() = CoachWebhookViewModel::class.java

    override fun createViewModel(): CoachWebhookViewModel = CoachWebhookViewModel(lightContext)

    @Composable
    override fun Content() {
        val state by viewModel.uiState.collectAsState()
        val themeColors by LightThemeController.colors.collectAsState()
        val keyboardOptionsFlow = rememberKeyboardOptions()

        val urlFieldState = remember(state.mode) { TextFieldState(state.url) }
        val tokenFieldState = remember(state.mode) { TextFieldState("") }

        LightTheme(colors = themeColors) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                when (val mode = state.mode) {
                    CoachWebhookMode.Overview -> OverviewContent(
                        state = state,
                        onBack = { goBack(Unit) },
                        onEditUrl = viewModel::startEditUrl,
                        onEditToken = viewModel::startEditToken,
                        onScan = viewModel::startScan,
                        onSendNow = viewModel::sendNow,
                        onRemove = viewModel::startRemove,
                    )

                    CoachWebhookMode.ScanQr -> LightQrCodeScanner(
                        title = "Scan webhook code",
                        onScanned = viewModel::onQrScanned,
                        onBack = viewModel::backToOverview,
                        modifier = Modifier.fillMaxSize(),
                    )

                    is CoachWebhookMode.ConfirmScan -> ConfirmScanContent(
                        url = mode.url,
                        token = mode.token,
                        hasStoredToken = state.hasToken,
                        onCancel = viewModel::backToOverview,
                        onConfirm = viewModel::confirmScan,
                    )

                    CoachWebhookMode.EditUrl -> LightTextInputEditor(
                        title = "Webhook URL",
                        state = urlFieldState,
                        keyboardOptionsFlow = keyboardOptionsFlow,
                        onSubmit = viewModel::submitUrl,
                        onBack = viewModel::backToOverview,
                        singleLine = true,
                        modifier = Modifier.fillMaxSize(),
                    )

                    // The SDK editor has no masked mode, so the token is visible while typed.
                    // It is never shown again afterwards.
                    CoachWebhookMode.EditToken -> LightTextInputEditor(
                        title = if (state.hasToken) "Replace bearer token" else "Bearer token",
                        state = tokenFieldState,
                        keyboardOptionsFlow = keyboardOptionsFlow,
                        onSubmit = viewModel::submitToken,
                        onBack = viewModel::backToOverview,
                        singleLine = true,
                        modifier = Modifier.fillMaxSize(),
                    )

                    CoachWebhookMode.ConfirmRemove -> ConfirmRemoveContent(
                        onCancel = viewModel::backToOverview,
                        onConfirm = viewModel::confirmRemove,
                    )
                }

                state.errorModal?.let { message ->
                    LightFullscreenModal(message = message, onClose = viewModel::dismissError)
                }
            }
        }
    }
}

@Composable
private fun OverviewContent(
    state: CoachWebhookUiState,
    onBack: () -> Unit,
    onEditUrl: () -> Unit,
    onEditToken: () -> Unit,
    onScan: () -> Unit,
    onSendNow: () -> Unit,
    onRemove: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Coach Webhook"),
        )

        Column(modifier = Modifier.weight(1f)) {
            LightScrollView(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(UiConstants.SpacedScrollPadding),
            ) {
                LightEditableRow(
                    label = "URL",
                    subscript = state.url.ifBlank { "Not set - the webhook is off" },
                    onClick = onEditUrl,
                )
                LightEditableRow(
                    label = "Bearer token",
                    subscript = if (state.hasToken) "Set" else "Not set (optional)",
                    onClick = onEditToken,
                )
                LightText(
                    text = statusText(state),
                    variant = LightTextVariant.Detail,
                    lighten = true,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.CAMERA,
                    onClick = onScan,
                    contentDescription = "Scan QR code",
                ),
            ) + if (state.isActive) {
                listOf(
                    LightBarButton.LightIcon(
                        icon = LightIcons.SEND,
                        onClick = onSendNow,
                        contentDescription = "Send pending now",
                    ),
                    LightBarButton.LightIcon(
                        icon = LightIcons.TRASH,
                        onClick = onRemove,
                        contentDescription = "Remove webhook",
                    ),
                )
            } else {
                emptyList()
            },
        )
    }
}

@Composable
private fun ConfirmScanContent(
    url: String,
    token: String?,
    hasStoredToken: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val tokenText = when {
        token != null -> CoachWebhookQr.maskToken(token)
        hasStoredToken -> "None - the saved token will be removed"
        else -> "None"
    }
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onCancel,
                contentDescription = "Cancel",
            ),
            center = LightTopBarCenter.Text("Use this webhook?"),
        )

        Column(modifier = Modifier.weight(1f)) {
            LightScrollView(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(UiConstants.SpacedScrollPadding),
            ) {
                LightText(text = "URL", variant = LightTextVariant.Fine, lighten = true)
                LightText(
                    text = url,
                    variant = LightTextVariant.Copy,
                    modifier = Modifier.padding(top = 4.dp, bottom = 20.dp),
                )
                LightText(text = "Bearer token", variant = LightTextVariant.Fine, lighten = true)
                LightText(
                    text = tokenText,
                    variant = LightTextVariant.Copy,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.DENY,
                    onClick = onCancel,
                    contentDescription = "Cancel",
                ),
                LightBarButton.LightIcon(
                    icon = LightIcons.ACCEPT,
                    onClick = onConfirm,
                    contentDescription = "Save",
                ),
            ),
        )
    }
}

private fun statusText(state: CoachWebhookUiState): String {
    if (!state.isActive) {
        return "Set a URL to send each workout to your coach when you complete it."
    }
    val last = state.lastResult ?: return "Nothing sent yet. Workouts go out when you complete them, " +
        "or 45 minutes after your last edit."
    val at = state.lastResultAt?.let {
        Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(statusTimeFormatter)
    }
    return if (at == null) "Last run: $last" else "Last run, $at: $last"
}

@Composable
private fun ConfirmRemoveContent(
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onCancel,
                contentDescription = "Cancel",
            ),
            center = LightTopBarCenter.Text("Remove webhook"),
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            LightText(
                text = "Remove the webhook URL and token? Workouts will stop being sent to your coach.",
                variant = LightTextVariant.Copy,
            )
        }

        LightBottomBar(
            items = listOf(
                LightBarButton.LightIcon(
                    icon = LightIcons.DENY,
                    onClick = onCancel,
                    contentDescription = "Cancel",
                ),
                LightBarButton.LightIcon(
                    icon = LightIcons.ACCEPT,
                    onClick = onConfirm,
                    contentDescription = "Remove",
                ),
            ),
        )
    }
}
