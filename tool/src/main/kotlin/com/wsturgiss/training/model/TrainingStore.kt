package com.wsturgiss.training.model

import com.thelightphone.sdk.SealedLightContext
import com.thelightphone.sdk.buildDatabase
import com.wsturgiss.training.backup.SessionExportStore

/** The only place the repository is built; screens call this. */
internal fun SealedLightContext.trainingRepository(): TrainingRepository =
    TrainingRepository.getInstance(
        databaseProvider = {
            buildDatabase(TrainingDatabase::class.java, TrainingRepository.DATABASE_NAME)
        },
        exportStoreProvider = { SessionExportStore.inSharedFiles(filesDir) },
        dataStoreProvider = { dataStore },
    )
