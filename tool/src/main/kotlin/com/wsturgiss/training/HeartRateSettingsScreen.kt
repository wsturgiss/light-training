package com.wsturgiss.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.rememberKeyboardOptions
import com.thelightphone.sdk.ui.LightBarButton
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
import com.wsturgiss.training.heartrate.AutoMatchOutcome
import com.wsturgiss.training.heartrate.HeartRateAutoMatch
import com.wsturgiss.training.heartrate.HeartRateConfig
import com.wsturgiss.training.heartrate.HeartRateSourceClient
import com.wsturgiss.training.heartrate.LiveResult
import com.wsturgiss.training.heartrate.SessionWindow
import com.wsturgiss.training.heartrate.SourceFailure
import com.wsturgiss.training.heartrate.WindowResult
import com.wsturgiss.training.heartrate.normalizeBaseUrl
import com.wsturgiss.training.model.HeartRateRepository
import com.wsturgiss.training.model.TrainingPreferences
import com.wsturgiss.training.model.heartRateConfigFrom
import com.wsturgiss.training.model.heartRateRepository
import com.wsturgiss.training.webhook.SessionWebhook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class HeartRateSettingsMode { MENU, EDIT_URL, EDIT_TOKEN }

data class HeartRateSettingsUiState(
    val mode: HeartRateSettingsMode = HeartRateSettingsMode.MENU,
    val url: String = "",
    val tokenSet: Boolean = false,
    val liveEnabled: Boolean = false,
    /** The last "Check connection" result, shown under that row. */
    val checkResult: String? = null,
    val checking: Boolean = false,
)

/** How far back "Check connection" reads `/v1/hr/range` to see whether the source serves it. */
private const val CHECK_RANGE_SECONDS = 600L

class HeartRateSettingsViewModel(
    private val dataStore: DataStore<Preferences>,
    private val heartRates: HeartRateRepository,
    /** Asks the webhook to send what's due (see SessionWebhook.requestSend). */
    private val requestWebhookSend: suspend () -> Unit = {},
) : LightViewModel<Unit>() {

    private val _uiState = MutableStateFlow(HeartRateSettingsUiState())
    val uiState: StateFlow<HeartRateSettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val prefs = dataStore.data.first()
            _uiState.update {
                it.copy(
                    url = prefs[TrainingPreferences.HEART_RATE_API_URL].orEmpty(),
                    tokenSet = !prefs[TrainingPreferences.HEART_RATE_API_TOKEN].isNullOrBlank(),
                    liveEnabled = prefs[TrainingPreferences.HEART_RATE_LIVE_ENABLED] == true,
                )
            }
        }
    }

    fun editUrl() = _uiState.update { it.copy(mode = HeartRateSettingsMode.EDIT_URL) }
    fun editToken() = _uiState.update { it.copy(mode = HeartRateSettingsMode.EDIT_TOKEN) }
    fun backToMenu() = _uiState.update { it.copy(mode = HeartRateSettingsMode.MENU) }

    /** Blank turns heart rate off. A new address forgets what the old source said about itself. */
    fun submitUrl(raw: CharSequence) {
        val url = raw.toString().trim()
        _uiState.update { it.copy(mode = HeartRateSettingsMode.MENU, url = url, checkResult = null) }
        viewModelScope.launch(Dispatchers.IO) {
            dataStore.edit { prefs ->
                if (prefs[TrainingPreferences.HEART_RATE_API_URL] != url) {
                    TrainingPreferences.HEART_RATE_SOURCE_FACTS.forEach { prefs.remove(it) }
                }
                if (url.isEmpty()) prefs.remove(TrainingPreferences.HEART_RATE_API_URL) else prefs[TrainingPreferences.HEART_RATE_API_URL] = url
            }
        }
    }

    /** Blank removes the token. */
    fun submitToken(raw: CharSequence) {
        val token = raw.toString().trim()
        _uiState.update { it.copy(mode = HeartRateSettingsMode.MENU, tokenSet = token.isNotEmpty(), checkResult = null) }
        viewModelScope.launch(Dispatchers.IO) {
            dataStore.edit {
                if (token.isEmpty()) it.remove(TrainingPreferences.HEART_RATE_API_TOKEN) else it[TrainingPreferences.HEART_RATE_API_TOKEN] = token
            }
        }
    }

    fun toggleLive() {
        val enabled = !_uiState.value.liveEnabled
        _uiState.update { it.copy(liveEnabled = enabled) }
        viewModelScope.launch(Dispatchers.IO) {
            dataStore.edit { it[TrainingPreferences.HEART_RATE_LIVE_ENABLED] = enabled }
        }
    }

    /** Reads `/v1/hr/live`, then whether `/v1/hr/range` is served, then runs auto-match once. */
    fun check() {
        if (_uiState.value.checking) return
        _uiState.update { it.copy(checking = true, checkResult = "Checking…") }
        viewModelScope.launch(Dispatchers.IO) {
            val config = heartRateConfigFrom(dataStore.data.first())
            val message = if (config == null) {
                "Set the source's address first."
            } else {
                val client = HeartRateSourceClient(config)
                when (val live = client.live()) {
                    is LiveResult.Failed -> failureMessage(live.failure, normalizeBaseUrl(config.baseUrl))
                    is LiveResult.Reading -> {
                        val liveLine = live.bpm?.let { "Live: $it bpm." } ?: "Live: no reading right now."
                        "Connected to ${live.source}. $liveLine ${checkStored(client, config)}"
                    }
                }
            }
            _uiState.update { it.copy(checking = false, checkResult = message) }
        }
    }

    /** One line on stored heart rate, recording what the source said; matches waiting sessions when it is served. */
    private suspend fun checkStored(client: HeartRateSourceClient, config: HeartRateConfig): String {
        val now = System.currentTimeMillis() / 1000
        return when (val range = client.heartRate(SessionWindow("check", now - CHECK_RANGE_SECONDS, now))) {
            is WindowResult.Ok -> {
                heartRates.recordSourceAnswer(range.source, null)
                val matched = when (val o = HeartRateAutoMatch(heartRates, { client }).run(config)) {
                    is AutoMatchOutcome.Done -> {
                        if (o.attached + o.noData > 0) requestWebhookSend()
                        " Matched ${o.attached} session(s), ${o.noData} with none recorded; ${o.waiting} still waiting."
                    }
                    else -> ""
                }
                "Stored heart rate: available.$matched"
            }
            is WindowResult.Failed -> when (range.failure) {
                SourceFailure.NotSupported -> {
                    heartRates.recordSourceAnswer(null, SourceFailure.NotSupported)
                    "Stored heart rate: not served (live only)."
                }
                else -> "Stored heart rate: ${failureMessage(range.failure, null)}"
            }
        }
    }
}

internal fun failureMessage(failure: SourceFailure, address: String?): String = when (failure) {
    SourceFailure.Unreachable -> if (address == null) "can't reach the source." else "Can't reach $address. Is the phone on the same network as the source?"
    SourceFailure.Unauthorized -> "The source refused the token."
    SourceFailure.NotSupported -> "The source doesn't serve /v1/hr/live."
    is SourceFailure.Failed -> failure.message
}

/** Settings → Heart Rate: where the heart-rate source is, its token, and live heart rate. */
class HeartRateSettingsScreen(
    sealedActivity: SealedLightActivity,
) : LightScreen<Unit, HeartRateSettingsViewModel>(sealedActivity) {

    override val viewModelClass: Class<HeartRateSettingsViewModel>
        get() = HeartRateSettingsViewModel::class.java

    override fun createViewModel(): HeartRateSettingsViewModel =
        HeartRateSettingsViewModel(lightContext.dataStore, lightContext.heartRateRepository()) {
            SessionWebhook.requestSend(lightContext)
        }

    @Composable
    override fun Content() {
        val state by viewModel.uiState.collectAsState()
        val themeColors by LightThemeController.colors.collectAsState()
        val keyboardOptionsFlow = rememberKeyboardOptions()
        val urlField = remember(state.mode) { TextFieldState(state.url) }
        val tokenField = remember(state.mode) { TextFieldState("") }

        LightTheme(colors = themeColors) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                when (state.mode) {
                    HeartRateSettingsMode.MENU -> HeartRateSettingsMenu(
                        state = state,
                        onBack = { goBack(Unit) },
                        onEditUrl = viewModel::editUrl,
                        onEditToken = viewModel::editToken,
                        onToggleLive = viewModel::toggleLive,
                        onCheck = viewModel::check,
                    )
                    HeartRateSettingsMode.EDIT_URL -> LightTextInputEditor(
                        title = "Source address",
                        state = urlField,
                        keyboardOptionsFlow = keyboardOptionsFlow,
                        onSubmit = viewModel::submitUrl,
                        onBack = viewModel::backToMenu,
                        singleLine = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // The SDK editor has no masked mode, so the token is visible while typed.
                    // It is never shown again afterwards.
                    HeartRateSettingsMode.EDIT_TOKEN -> LightTextInputEditor(
                        title = "Source token",
                        state = tokenField,
                        keyboardOptionsFlow = keyboardOptionsFlow,
                        onSubmit = viewModel::submitToken,
                        onBack = viewModel::backToMenu,
                        singleLine = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun HeartRateSettingsMenu(
    state: HeartRateSettingsUiState,
    onBack: () -> Unit,
    onEditUrl: () -> Unit,
    onEditToken: () -> Unit,
    onToggleLive: () -> Unit,
    onCheck: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(
            leftButton = LightBarButton.LightIcon(
                icon = LightIcons.BACK,
                onClick = onBack,
                contentDescription = "Back",
            ),
            center = LightTopBarCenter.Text("Heart Rate"),
        )
        LightScrollView(modifier = Modifier.weight(1f).padding(UiConstants.scrollViewPadding(vertical = 8.dp))) {
            LightText(
                text = "Read heart rate from a source on your network that serves the light-hr API " +
                    "(see HEART_RATE.md). Cardio sessions get stored heart rate; workouts can show live bpm.",
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            LightEditableRow(
                superscript = "Address",
                label = state.url.ifBlank { "Not set - heart rate is off" },
                onClick = onEditUrl,
            )
            LightEditableRow(
                superscript = "Token",
                label = if (state.tokenSet) "Set" else "Not set (optional)",
                onClick = onEditToken,
            )
            LightEditableRow(
                superscript = "Live heart rate during workouts",
                label = if (state.liveEnabled) "On" else "Off",
                onClick = onToggleLive,
                editable = false,
            )
            LightEditableRow(
                label = if (state.checking) "Checking…" else "Check connection",
                subscript = state.checkResult,
                onClick = onCheck,
                editable = false,
            )
        }
    }
}
