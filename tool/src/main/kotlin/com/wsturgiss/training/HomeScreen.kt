package com.wsturgiss.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import com.wsturgiss.training.model.CardioSession
import com.wsturgiss.training.model.DistanceUnit
import com.wsturgiss.training.model.PlanSummary
import com.wsturgiss.training.model.TrainingPreferences
import com.wsturgiss.training.model.TrainingRepository
import com.wsturgiss.training.model.WorkoutSession
import com.wsturgiss.training.heartrate.AutoMatchOutcome
import com.wsturgiss.training.model.distanceUnitFromStorage
import com.wsturgiss.training.model.heartRateRepository
import com.wsturgiss.training.model.trainingRepository
import com.wsturgiss.training.webhook.SessionWebhook
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import java.time.LocalDate

private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")

/** Strength and cardio sessions merged for the home list, by date then createdAt. */
sealed interface LoggedActivity {
    val date: LocalDate
    val createdAt: Long

    data class Weight(val session: WorkoutSession) : LoggedActivity {
        override val date: LocalDate get() = session.date
        override val createdAt: Long get() = session.createdAt
    }

    data class Cardio(val session: CardioSession, val exerciseName: String) : LoggedActivity {
        override val date: LocalDate get() = session.date
        override val createdAt: Long get() = session.createdAt
    }
}

class HomeScreenViewModel(
    private val dataStore: DataStore<Preferences>,
    private val repository: TrainingRepository,
    /** Heart-rate auto-match, throttled; returns what it did. */
    private val autoMatchHeartRate: suspend () -> AutoMatchOutcome = { AutoMatchOutcome.NotConfigured },
    /** Restores the webhook's background schedule (WorkManager forgets it on reinstall). */
    private val syncWebhookSchedule: suspend () -> Unit = {},
    /** Asks the webhook to send what's due (see SessionWebhook.requestSend). */
    private val requestWebhookSend: suspend () -> Unit = {},
) : LightViewModel<Unit>() {

    val activities = MutableStateFlow<List<LoggedActivity>>(emptyList())
    val distanceUnit = MutableStateFlow(DistanceUnit.KM)
    val planSummary = MutableStateFlow<PlanSummary?>(null)
    val planLoaded = MutableStateFlow(false)

    init {
        reloadSessions()
        viewModelScope.launch(Dispatchers.IO) { syncWebhookSchedule() }
        viewModelScope.launch(Dispatchers.IO) {
            dataStore.data.collect { prefs ->
                distanceUnit.value = distanceUnitFromStorage(prefs[TrainingPreferences.DISTANCE_UNIT])
            }
        }
    }

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        super.onScreenShow(screen)
        reloadSessions()
        matchHeartRate()
    }

    /** Heart rate it records for a cardio session goes to the webhook as an update. */
    private fun matchHeartRate() {
        viewModelScope.launch(Dispatchers.IO) {
            val outcome = autoMatchHeartRate()
            if (outcome is AutoMatchOutcome.Done && outcome.attached + outcome.noData > 0) requestWebhookSend()
        }
    }

    /** Returns null if the source was deleted meanwhile, falling back to an unsaved empty draft. */
    suspend fun createAndInsertCopyOf(sourceId: String): String? {
        repository.ensureSeeded()
        return repository.copySession(sourceId)?.id
    }

    private fun reloadSessions() {
        viewModelScope.launch(Dispatchers.IO) {
            repository.ensureSeeded()
            val weightSessions = repository.listSessions().map { LoggedActivity.Weight(it) }
            val exerciseNames = repository.exercises.first().associate { it.id to it.name }
            val cardioSessions = repository.cardioSessions.first().map { cardioSession ->
                LoggedActivity.Cardio(cardioSession, exerciseNames[cardioSession.exerciseId] ?: "Cardio")
            }
            activities.value = (weightSessions + cardioSessions)
                .sortedWith(compareByDescending<LoggedActivity> { it.date }.thenByDescending { it.createdAt })
            planSummary.value = repository.planSummary()
            planLoaded.value = true
        }
    }
}

@InitialScreen
class HomeScreen(sealedActivity: SealedLightActivity) : LightScreen<Unit, HomeScreenViewModel>(sealedActivity) {

    private val repository = lightContext.trainingRepository()

    override val viewModelClass: Class<HomeScreenViewModel>
        get() = HomeScreenViewModel::class.java

    override fun createViewModel(): HomeScreenViewModel = HomeScreenViewModel(
        lightContext.dataStore,
        repository,
        autoMatchHeartRate = { lightContext.heartRateRepository().autoMatchIfDue() },
        syncWebhookSchedule = { SessionWebhook.syncSchedule(lightContext) },
        requestWebhookSend = { SessionWebhook.requestSend(lightContext) },
    )

    @Composable
    override fun Content() {
        val activities by viewModel.activities.collectAsState()
        val distanceUnit by viewModel.distanceUnit.collectAsState()
        val planSummary by viewModel.planSummary.collectAsState()
        val planLoaded by viewModel.planLoaded.collectAsState()
        val themeColors by LightThemeController.colors.collectAsState()

        LightTheme(colors = themeColors) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                LightTopBar(
                    center = LightTopBarCenter.Text("Training Sessions"),
                )

                if (planLoaded) {
                    PlanSummaryRow(summary = planSummary, onClick = ::openPlan)
                }

                Column(modifier = Modifier.weight(1f)) {
                    if (activities.isEmpty()) {
                        EmptyState()
                    } else {
                        ActivityList(
                            activities = activities,
                            distanceUnit = distanceUnit,
                            onSessionClick = { openSessionDetail(it.id) },
                            onCardioSessionClick = ::openCardioSessionDetail,
                        )
                    }
                }

                LightBottomBar(
                    items = listOf(
                        LightBarButton.LightIcon(
                            icon = LightIcons.ADD,
                            contentDescription = "Start workout",
                            onClick = {
                                navigateTo(
                                    screenFactory = { WorkoutStyleScreen(it) },
                                    resultCallback = { choice ->
                                        when (choice) {
                                            WorkoutStyleChoice.STRENGTH -> {
                                                navigateTo(
                                                    screenFactory = { StrengthStartScreen(it) },
                                                    resultCallback = ::startStrengthSession,
                                                )
                                            }
                                            WorkoutStyleChoice.CARDIO -> {
                                                navigateTo(
                                                    screenFactory = { CardioWorkoutScreen(it) },
                                                    resultCallback = { exercise ->
                                                        navigateTo(screenFactory = { CardioLogScreen(it, exercise) })
                                                    },
                                                )
                                            }
                                            WorkoutStyleChoice.INTERVAL -> {
                                                navigateTo(screenFactory = { IntervalWorkoutScreen(it) })
                                            }
                                        }
                                    },
                                )
                            },
                        ),
                        LightBarButton.LightIcon(
                            icon = LightIcons.SETTINGS,
                            contentDescription = "Settings",
                            onClick = { openSettings() },
                        ),
                    ),
                )
            }
        }
    }

    private fun openPlan() {
        navigateTo(screenFactory = { PlanScreen(it) })
    }

    private fun openSettings() {
        navigateTo(screenFactory = { SettingsScreen(it) })
    }

    private fun startStrengthSession(choice: StrengthStartChoice) {
        when (choice) {
            StrengthStartChoice.Empty -> openSessionDetail(sessionId = null)
            is StrengthStartChoice.CopyOf -> {
                viewModel.viewModelScope.launch {
                    val sessionId = withContext(Dispatchers.IO) {
                        viewModel.createAndInsertCopyOf(choice.sessionId)
                    }
                    openSessionDetail(sessionId)
                }
            }
        }
    }

    private fun openSessionDetail(sessionId: String?) {
        navigateTo(screenFactory = { SessionDetailScreen(it, sessionId) })
    }

    private fun openCardioSessionDetail(session: CardioSession) {
        navigateTo(screenFactory = { CardioSessionDetailScreen(it, session.id) })
    }
}

@Composable
private fun PlanSummaryRow(summary: PlanSummary?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .lightClickable(onClick = onClick)
            .padding(horizontal = UiConstants.screenHorizontalMargin(), vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            if (summary == null) {
                LightText(text = "Set a weekly plan", variant = LightTextVariant.Detail, lighten = true)
            } else {
                LightText(text = "Next: ${summary.nextSlot.name}", variant = LightTextVariant.Copy)
                LightText(
                    text = "This week: ${summary.thisWeek.sessions}/${summary.plan.sessionsPerWeek}",
                    variant = LightTextVariant.Detail,
                    lighten = true,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        LightIcon(
            icon = LightIcons.ARROW_RIGHT,
            size = 1.5f,
            contentDescription = null,
            modifier = Modifier
                .padding(start = 12.dp)
                .alpha(0.55f),
        )
    }
}

@Composable
private fun EmptyState() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = UiConstants.screenHorizontalMargin(), vertical = 24.dp),
    ) {
        LightText(
            text = "No workouts logged yet",
            variant = LightTextVariant.Copy,
            lighten = true,
        )
        LightText(
            text = "Tap the add button below to log your first session.",
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun ActivityList(
    activities: List<LoggedActivity>,
    distanceUnit: DistanceUnit,
    onSessionClick: (WorkoutSession) -> Unit,
    onCardioSessionClick: (CardioSession) -> Unit,
) {
    LightScrollView(
        modifier = Modifier
            .fillMaxSize()
            .padding(UiConstants.scrollViewPadding(vertical = 8.dp)),
    ) {
        activities.forEach { activity ->
            when (activity) {
                is LoggedActivity.Weight -> SessionRow(activity.session, onClick = { onSessionClick(activity.session) })
                is LoggedActivity.Cardio -> CardioSessionRow(
                    activity,
                    distanceUnit = distanceUnit,
                    onClick = { onCardioSessionClick(activity.session) },
                )
            }
        }
    }
}

@Composable
private fun SessionRow(session: WorkoutSession, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lightClickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val muscleGroupText = if (session.exercises.isEmpty()) {
                "Empty workout"
            } else {
                session.muscleGroups.joinToString(", ") { it.name }
            }
            LightText(
                text = muscleGroupText,
                variant = LightTextVariant.Copy,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 16.dp),
            )
            LightText(
                text = session.date.format(dateFormatter),
                variant = LightTextVariant.Detail,
                lighten = true,
            )
        }
        val summary = strengthSessionSummary(session)
        if (summary.isNotEmpty()) {
            LightText(
                text = summary,
                variant = LightTextVariant.Detail,
                lighten = true,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun CardioSessionRow(activity: LoggedActivity.Cardio, distanceUnit: DistanceUnit, onClick: () -> Unit) {
    val session = activity.session
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lightClickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LightText(
                text = activity.exerciseName,
                variant = LightTextVariant.Copy,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 16.dp),
            )
            LightText(
                text = session.date.format(dateFormatter),
                variant = LightTextVariant.Detail,
                lighten = true,
            )
        }
        LightText(
            text = cardioSessionSummary(session, distanceUnit),
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

internal fun strengthSessionSummary(session: WorkoutSession): String {
    val parts = buildList {
        if (!session.isCompleted) add("In progress")
        val exercises = session.exercises.size
        if (exercises > 0) {
            add("$exercises ${if (exercises == 1) "exercise" else "exercises"}")
            val loggedSets = session.totalSets
            if (loggedSets > 0 || session.isCompleted) {
                add("$loggedSets ${if (loggedSets == 1) "set" else "sets"}")
            }
        }
    }
    return parts.joinToString(" · ")
}

internal fun cardioSessionSummary(session: CardioSession, distanceUnit: DistanceUnit): String =
    buildList {
        add(formatDuration(session.durationSeconds))
        session.distanceKm?.let { add("${formatDistance(distanceUnit.fromKm(it))} ${distanceUnit.displayName}") }
    }.joinToString(" · ")
