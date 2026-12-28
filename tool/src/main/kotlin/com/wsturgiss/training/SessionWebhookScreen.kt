package com.wsturgiss.training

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
import com.wsturgiss.training.webhook.SessionWebhook
import com.wsturgiss.training.webhook.SessionWebhookClient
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

/** Which sub-screen of the webhook settings is shown. */
sealed class SessionWebhookMode {
    data object Overview : SessionWebhookMode()
    data object EditUrl : SessionWebhookMode()

    /** Always opens empty: the stored token is never read back into the UI. */
    data object EditToken : SessionWebhookMode()
    data object ConfirmRemove : SessionWebhookMode()
}

data class SessionWebhookUiState(
    val mode: SessionWebhookMode = SessionWebhookMode.Overview,
    val url: String = "",
    val enabled: Boolean = false,
    val hasToken: Boolean = false,
    val lastResult: String? = null,
    val lastResultAt: Long? = null,
    val errorModal: String? = null,
) {
    val isActive: Boolean get() = enabled && url.isNotBlank()
}

/**
 * Holds the screen's [lightContext]: saving the URL or switching sending on or off reschedules the webhook's background job,
 * which needs it. Safe to hold, since a [LightScreen]'s ViewModel lives exactly as long as the
 * screen does.
 */
class SessionWebhookViewModel(
    private val lightContext: SealedLightContext,
) : LightViewModel<Unit>() {

    private val _uiState = MutableStateFlow(SessionWebhookUiState())
    val uiState: StateFlow<SessionWebhookUiState> = _uiState.asStateFlow()

    private val tokenStore = SessionWebhook.tokenStore(lightContext)

    init {
        viewModelScope.launch {
            SessionWebhook.status(lightContext.dataStore).collect { status ->
                _uiState.update {
                    it.copy(
                        url = status.config.url,
                        enabled = status.config.enabled,
                        lastResult = status.lastResult,
                        lastResultAt = status.lastResultAt,
                    )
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

    fun startEditUrl() = _uiState.update { it.copy(mode = SessionWebhookMode.EditUrl) }

    fun startEditToken() = _uiState.update { it.copy(mode = SessionWebhookMode.EditToken) }

    fun startRemove() = _uiState.update { it.copy(mode = SessionWebhookMode.ConfirmRemove) }

    fun backToOverview() = _uiState.update { it.copy(mode = SessionWebhookMode.Overview) }

    /** Blank clears the URL and switches sending off, but keeps the token. */
    fun submitUrl(raw: CharSequence) {
        val url = raw.toString().trim()
        if (url.isNotEmpty()) {
            SessionWebhookClient.validateUrl(url)?.let { problem ->
                _uiState.update { it.copy(errorModal = problem) }
                return
            }
        }
        _uiState.update { it.copy(mode = SessionWebhookMode.Overview) }
        viewModelScope.launch { SessionWebhook.saveUrl(lightContext, url) }
    }

    /** Blank removes the token. */
    fun submitToken(raw: CharSequence) {
        val token = raw.toString().trim()
        _uiState.update { it.copy(mode = SessionWebhookMode.Overview) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { tokenStore.write(token) }
            refreshHasToken()
        }
    }

    fun confirmRemove() {
        _uiState.update { it.copy(mode = SessionWebhookMode.Overview) }
        viewModelScope.launch {
            SessionWebhook.remove(lightContext)
            refreshHasToken()
        }
    }

    /** Needs a URL first; switching on without one asks for it. */
    fun toggleEnabled() {
        val state = _uiState.value
        if (state.url.isBlank()) {
            _uiState.update { it.copy(errorModal = "Set the webhook URL first.") }
            return
        }
        viewModelScope.launch { SessionWebhook.setEnabled(lightContext, !state.enabled) }
    }

    fun sendNow() {
        viewModelScope.launch { SessionWebhook.requestSend(lightContext) }
    }

    fun dismissError() = _uiState.update { it.copy(errorModal = null) }
}

class SessionWebhookScreen(
    sealedActivity: SealedLightActivity,
) : LightScreen<Unit, SessionWebhookViewModel>(sealedActivity) {

    override val viewModelClass: Class<SessionWebhookViewModel>
        get() = SessionWebhookViewModel::class.java

    override fun createViewModel(): SessionWebhookViewModel = SessionWebhookViewModel(lightContext)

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
                    SessionWebhookMode.Overview -> OverviewContent(
                        state = state,
                        onBack = { goBack(Unit) },
                        onEditUrl = viewModel::startEditUrl,
                        onEditToken = viewModel::startEditToken,
                        onToggleEnabled = viewModel::toggleEnabled,
                        onSendNow = viewModel::sendNow,
                        onRemove = viewModel::startRemove,
                    )

                    SessionWebhookMode.EditUrl -> LightTextInputEditor(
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
                    SessionWebhookMode.EditToken -> LightTextInputEditor(
                        title = if (state.hasToken) "Replace bearer token" else "Bearer token",
                        state = tokenFieldState,
                        keyboardOptionsFlow = keyboardOptionsFlow,
                        onSubmit = viewModel::submitToken,
                        onBack = viewModel::backToOverview,
                        singleLine = true,
                        modifier = Modifier.fillMaxSize(),
                    )

                    SessionWebhookMode.ConfirmRemove -> ConfirmRemoveContent(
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
    state: SessionWebhookUiState,
    onBack: () -> Unit,
    onEditUrl: () -> Unit,
    onEditToken: () -> Unit,
    onToggleEnabled: () -> Unit,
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
            center = LightTopBarCenter.Text("Webhook"),
        )

        Column(modifier = Modifier.weight(1f)) {
            LightScrollView(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(UiConstants.scrollViewPadding()),
            ) {
                LightEditableRow(
                    label = "URL",
                    subscript = state.url.ifBlank { "Not set" },
                    onClick = onEditUrl,
                )
                LightEditableRow(
                    label = "Send completed workouts",
                    subscript = if (state.enabled && state.url.isNotBlank()) "On" else "Off",
                    onClick = onToggleEnabled,
                    editable = false,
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
            items = listOfNotNull(
                LightBarButton.LightIcon(
                    icon = LightIcons.SEND,
                    onClick = onSendNow,
                    contentDescription = "Send pending now",
                ).takeIf { state.isActive },
                LightBarButton.LightIcon(
                    icon = LightIcons.TRASH,
                    onClick = onRemove,
                    contentDescription = "Remove webhook",
                ).takeIf { state.url.isNotBlank() },
            ),
        )
    }
}

private fun statusText(state: SessionWebhookUiState): String {
    if (state.url.isBlank()) {
        return "Set an https URL to POST each workout there as JSON when you complete it (see WEBHOOK.md)."
    }
    if (!state.enabled) {
        return "Off. Nothing is sent. Switching it on sends workouts you complete from then on, not earlier ones."
    }
    val last = state.lastResult ?: return "Nothing sent yet. Strength workouts go out when you complete them, " +
        "cardio when you save it. Offline sends are retried."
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
                text = "Remove the webhook URL and token? Workouts will stop being sent.",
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
