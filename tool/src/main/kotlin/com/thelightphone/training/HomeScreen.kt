package com.thelightphone.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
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
import com.thelightphone.training.model.CardioSession
import com.thelightphone.training.model.DistanceUnit
import com.thelightphone.training.model.TrainingPreferences
import com.thelightphone.training.model.TrainingRepository
import com.thelightphone.training.model.WorkoutSession
import com.thelightphone.training.heartrate.AutoMatchOutcome
import com.thelightphone.training.heartrate.HeartRateAutoMatch
import com.thelightphone.training.heartrate.LastRun
import com.thelightphone.training.model.distanceUnitFromStorage
import com.thelightphone.training.model.heartRateConfigFrom
import com.thelightphone.training.model.trainingRepository
import com.thelightphone.training.webhook.CoachWebhook
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import java.time.LocalDate
import java.util.UUID

private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")

/** Combines logged weight-training sessions and cardio sessions into one home-screen feed,
 * sorted together by date and then by [createdAt] -- so two sessions logged on the same day
 * order by when they actually happened, not by an arbitrary DB/merge order. There's no
 * separate persistence model for this, it's purely a display-time merge of
 * [TrainingRepository.listSessions] and [TrainingRepository.cardioSessions]. */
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
    syncWebhookSchedule: suspend () -> Unit,
    /** Asks the coach webhook to send what's due (see CoachWebhook.requestSend). */
    private val requestWebhookSend: suspend () -> Unit = {},
) : LightViewModel<Unit>() {

    val activities = MutableStateFlow<List<LoggedActivity>>(emptyList())
    val distanceUnit = MutableStateFlow(DistanceUnit.KM)

    init {
        reloadSessions()
        // Once per launch: (re)schedule the coach webhook's sweep and flush anything pending,
        // e.g. a send that was still backing off when the app was killed.
        viewModelScope.launch(Dispatchers.IO) { syncWebhookSchedule() }
        viewModelScope.launch(Dispatchers.IO) {
            distanceUnit.value = distanceUnitFromStorage(dataStore.data.first()[TrainingPreferences.DISTANCE_UNIT])
        }
    }

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        super.onScreenShow(screen)
        reloadSessions()
    }

    suspend fun createAndInsertNewSession(): String {
        repository.ensureSeeded()
        val session = WorkoutSession(
            id = UUID.randomUUID().toString(),
            name = "Workout ${LocalDate.now()}",
            date = LocalDate.now(),
            exercises = emptyList(),
        )
        repository.insertSession(session)
        return session.id
    }

    /**
     * Creates and persists a new session dated today carrying over [sourceId]'s exercises and
     * sets. Falls back to an empty session if the source was deleted between the picker loading
     * it and the user tapping it.
     */
    suspend fun createAndInsertCopyOf(sourceId: String): String {
        repository.ensureSeeded()
        return repository.copySession(sourceId)?.id ?: createAndInsertNewSession()
    }

    /** Reads heart rate for cardio sessions still waiting for it when the source is reachable;
     * silent otherwise (off home Wi-Fi it simply tries again on a later show). Throttled by
     * [LastRun.process]. Anything it records goes to the coach webhook as an update. */
    private fun autoMatchHeartRate() {
        viewModelScope.launch(Dispatchers.IO) {
            val config = heartRateConfigFrom(dataStore.data.first())
            val outcome = HeartRateAutoMatch(repository).runIfDue(config, LastRun.process)
            if (outcome is AutoMatchOutcome.Done && outcome.attached + outcome.noData > 0) requestWebhookSend()
        }
    }

    private fun reloadSessions() {
        autoMatchHeartRate()
        viewModelScope.launch(Dispatchers.IO) {
            repository.ensureSeeded()
            val weightSessions = repository.listSessions().map { LoggedActivity.Weight(it) }
            val exerciseNames = repository.exercises.first().associate { it.id to it.name }
            val cardioSessions = repository.cardioSessions.first().map { cardioSession ->
                LoggedActivity.Cardio(cardioSession, exerciseNames[cardioSession.exerciseId] ?: "Cardio")
            }
            activities.value = (weightSessions + cardioSessions)
                .sortedWith(compareByDescending<LoggedActivity> { it.date }.thenByDescending { it.createdAt })
        }
    }
}

@InitialScreen
class HomeScreen(sealedActivity: SealedLightActivity) : LightScreen<Unit, HomeScreenViewModel>(sealedActivity) {

    private val repository = lightContext.trainingRepository()

    override val viewModelClass: Class<HomeScreenViewModel>
        get() = HomeScreenViewModel::class.java

    override fun createViewModel(): HomeScreenViewModel =
        HomeScreenViewModel(
            lightContext.dataStore,
            repository,
            syncWebhookSchedule = { CoachWebhook.syncSchedule(lightContext) },
            requestWebhookSend = { CoachWebhook.requestSend(lightContext) },
        )

    @Composable
    override fun Content() {
        val activities by viewModel.activities.collectAsState()
        val distanceUnit by viewModel.distanceUnit.collectAsState()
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
                                                navigateTo(screenFactory = { CardioWorkoutScreen(it) })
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

    private fun openSettings() {
        navigateTo(screenFactory = { SettingsScreen(it) })
    }

    /** Creates the session the user just configured on [StrengthStartScreen] -- empty, or copied
     * from a previous one -- and drops them straight into it. */
    private fun startStrengthSession(choice: StrengthStartChoice) {
        viewModel.viewModelScope.launch {
            val sessionId = withContext(Dispatchers.IO) {
                when (choice) {
                    StrengthStartChoice.Empty -> viewModel.createAndInsertNewSession()
                    is StrengthStartChoice.CopyOf -> viewModel.createAndInsertCopyOf(choice.sessionId)
                }
            }
            openSessionDetail(sessionId)
        }
    }

    private fun openSessionDetail(sessionId: String) {
        navigateTo(screenFactory = { SessionDetailScreen(it, sessionId) })
    }

    private fun openCardioSessionDetail(session: CardioSession) {
        navigateTo(screenFactory = { CardioSessionDetailScreen(it, session.id) })
    }
}

@Composable
private fun EmptyState() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
    ) {
        LightText(
            text = "No workouts logged yet",
            variant = LightTextVariant.Copy,
            lighten = true,
        )
        LightText(
            text = "Tap Start Workout below to log your first session.",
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
            // Start-only padding like other Light tools, so the scrollbar gutter sits at the right edge.
            .padding(start = 1f.gridUnitsAsDp(), top = 12.dp, bottom = 12.dp),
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
            .padding(vertical = 12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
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
    }
}

@Composable
private fun CardioSessionRow(activity: LoggedActivity.Cardio, distanceUnit: DistanceUnit, onClick: () -> Unit) {
    val session = activity.session
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lightClickable(onClick = onClick)
            .padding(vertical = 12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            val details = buildList {
                add(formatDuration(session.durationSeconds))
                session.distanceKm?.let { add("${formatDistance(distanceUnit.fromKm(it))} ${distanceUnit.displayName}") }
            }.joinToString(" · ")
            LightText(
                text = "${activity.exerciseName} — $details",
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
    }
}
