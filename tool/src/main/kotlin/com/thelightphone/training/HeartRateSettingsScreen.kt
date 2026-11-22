package com.thelightphone.training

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
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextInputEditor
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.training.heartrate.AutoMatchOutcome
import com.thelightphone.training.heartrate.FetchResult
import com.thelightphone.training.heartrate.HeartRateAutoMatch
import com.thelightphone.training.heartrate.WhoopPocClient
import com.thelightphone.training.heartrate.normalizeBaseUrl
import com.thelightphone.training.model.TrainingPreferences
import com.thelightphone.training.model.TrainingRepository
import com.thelightphone.training.model.heartRateConfigFrom
import com.thelightphone.training.model.trainingRepository
import com.thelightphone.training.webhook.CoachWebhook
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
    /** The last "Check connection" result, shown under that row. */
    val checkResult: String? = null,
    val checking: Boolean = false,
)

class HeartRateSettingsViewModel(
    private val dataStore: DataStore<Preferences>,
    private val repository: TrainingRepository,
    /** Asks the coach webhook to send what's due (see CoachWebhook.requestSend). */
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
                )
            }
        }
    }

    fun editUrl() = _uiState.update { it.copy(mode = HeartRateSettingsMode.EDIT_URL) }
    fun editToken() = _uiState.update { it.copy(mode = HeartRateSettingsMode.EDIT_TOKEN) }
    fun backToMenu() = _uiState.update { it.copy(mode = HeartRateSettingsMode.MENU) }

    fun submitUrl(raw: CharSequence) {
        val url = raw.toString().trim()
        _uiState.update { it.copy(mode = HeartRateSettingsMode.MENU, url = url, checkResult = null) }
        viewModelScope.launch(Dispatchers.IO) {
            dataStore.edit { it[TrainingPreferences.HEART_RATE_API_URL] = url }
        }
    }

    fun submitToken(raw: CharSequence) {
        val token = raw.toString().trim()
        _uiState.update { it.copy(mode = HeartRateSettingsMode.MENU, tokenSet = token.isNotEmpty(), checkResult = null) }
        viewModelScope.launch(Dispatchers.IO) {
            dataStore.edit { it[TrainingPreferences.HEART_RATE_API_TOKEN] = token }
        }
    }

    /** Fetches the last day of periods, then runs auto-match once, and reports both. */
    fun check() {
        if (_uiState.value.checking) return
        _uiState.update { it.copy(checking = true, checkResult = "Checking…") }
        viewModelScope.launch(Dispatchers.IO) {
            val config = heartRateConfigFrom(dataStore.data.first())
            val message = if (config == null) {
                "Set both the address and the token first."
            } else {
                val now = System.currentTimeMillis() / 1000
                when (val r = WhoopPocClient(config).fetch(now - 86400, now)) {
                    is FetchResult.Ok -> {
                        val matched = when (val o = HeartRateAutoMatch(repository).run(config)) {
                            is AutoMatchOutcome.Done -> {
                                if (o.attached + o.noData > 0) requestWebhookSend()
                                " Matched ${o.attached} session(s), ${o.noData} with none recorded; ${o.waiting} still waiting."
                            }
                            else -> ""
                        }
                        "Connected: ${r.periods.size} period(s) in the last day.$matched"
                    }
                    FetchResult.Unreachable -> "Can't reach ${normalizeBaseUrl(config.baseUrl)}. Is the phone on home Wi-Fi and whoop-poc serving the LAN?"
                    FetchResult.Unauthorized -> "whoop-poc refused the token."
                    is FetchResult.Failed -> r.message
                }
            }
            _uiState.update { it.copy(checking = false, checkResult = message) }
        }
    }
}

/** Settings → Heart Rate: where whoop-poc is and its token. */
class HeartRateSettingsScreen(
    sealedActivity: SealedLightActivity,
) : LightScreen<Unit, HeartRateSettingsViewModel>(sealedActivity) {

    override val viewModelClass: Class<HeartRateSettingsViewModel>
        get() = HeartRateSettingsViewModel::class.java

    private val repository = lightContext.trainingRepository()

    override fun createViewModel(): HeartRateSettingsViewModel =
        HeartRateSettingsViewModel(lightContext.dataStore, repository) { CoachWebhook.requestSend(lightContext) }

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
                        onCheck = viewModel::check,
                    )
                    HeartRateSettingsMode.EDIT_URL -> LightTextInputEditor(
                        title = "whoop-poc address",
                        state = urlField,
                        keyboardOptionsFlow = keyboardOptionsFlow,
                        onSubmit = viewModel::submitUrl,
                        onBack = viewModel::backToMenu,
                        singleLine = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                    HeartRateSettingsMode.EDIT_TOKEN -> LightTextInputEditor(
                        title = "whoop-poc token",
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
        Column(modifier = Modifier.weight(1f).padding(horizontal = 32.dp, vertical = 8.dp)) {
            LightText(
                text = "Cardio sessions get heart rate from Whoop through whoop-poc on your laptop, " +
                    "when the phone is on home Wi-Fi.",
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            LightEditableRow(
                superscript = "Address",
                label = state.url.ifBlank { "Not set" },
                onClick = onEditUrl,
            )
            LightEditableRow(
                superscript = "Token",
                label = if (state.tokenSet) "Set" else "Not set",
                onClick = onEditToken,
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
