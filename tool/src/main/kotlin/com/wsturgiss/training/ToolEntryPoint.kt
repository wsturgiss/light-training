package com.wsturgiss.training

import android.util.Log
import com.thelightphone.sdk.EntryPoint
import com.thelightphone.sdk.LightEntryPoint
import com.thelightphone.sdk.shared.LightServerData
import com.thelightphone.toolmanager.ClientLeafNode
import com.thelightphone.toolmanager.ClientToolManifest
import com.thelightphone.toolmanager.FileBrowserSpec
import com.wsturgiss.training.backup.SessionExportStore
import kotlinx.coroutines.flow.StateFlow

@EntryPoint
object ToolEntryPoint : LightEntryPoint {
    /** Marks the session exports as backed up; LightOS reads them itself. */
    override fun getToolManagerManifest(): ClientToolManifest =
        ClientToolManifest(
            title = "Training",
            roots = listOf(
                ClientLeafNode(
                    FileBrowserSpec(label = "Sessions", path = SessionExportStore.SHARED_PATH),
                    canBeBackedUp = true,
                ),
            ),
        )

    override suspend fun onToolCreate(
        serverData: StateFlow<LightServerData?>,
    ) {
        serverData.collect {
            Log.d("ToolEntryPoint", "Current LightOS registration data: $it")
        }
    }

    override suspend fun onPushNotification(
        data: ByteArray,
    ) {
        Log.d("ToolEntryPoint", "received push notification: $data")
    }
}
