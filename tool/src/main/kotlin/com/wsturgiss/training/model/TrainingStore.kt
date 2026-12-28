package com.wsturgiss.training.model

import com.thelightphone.sdk.SealedLightContext
import com.thelightphone.sdk.buildDatabase
import com.wsturgiss.training.backup.SessionExportStore

/** One [TrainingDatabase] per process, shared by every repository below. */
private object TrainingDatabaseHolder {
    @Volatile
    private var instance: TrainingDatabase? = null

    fun get(context: SealedLightContext): TrainingDatabase =
        instance ?: synchronized(this) {
            instance ?: context.buildDatabase(TrainingDatabase::class.java, TrainingRepository.DATABASE_NAME)
                .also { instance = it }
        }
}

/** The only place the repository is built; screens call this. */
internal fun SealedLightContext.trainingRepository(): TrainingRepository =
    TrainingRepository.getInstance(
        databaseProvider = { TrainingDatabaseHolder.get(this) },
        exportStoreProvider = { SessionExportStore.inSharedFiles(filesDir) },
        dataStoreProvider = { dataStore },
    )

internal fun SealedLightContext.heartRateRepository(): HeartRateRepository =
    HeartRateRepository(TrainingDatabaseHolder.get(this), dataStore)

internal fun SealedLightContext.webhookDeliveryRepository(): WebhookDeliveryRepository =
    WebhookDeliveryRepository(TrainingDatabaseHolder.get(this))
