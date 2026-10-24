package com.thelightphone.training

import android.util.Log
import com.thelightphone.sdk.EntryPoint
import com.thelightphone.sdk.LightEntryPoint
import com.thelightphone.sdk.shared.LightServerData
import com.thelightphone.toolmanager.ClientLeafNode
import com.thelightphone.toolmanager.ClientToolManifest
import com.thelightphone.toolmanager.FileBrowserSpec
import com.thelightphone.training.backup.SessionExportStore
import kotlinx.coroutines.flow.StateFlow

@EntryPoint
object ToolEntryPoint : LightEntryPoint {
    /**
     * Exposes the session exports to Tool Manager, marked as backed up. LightOS reads this
     * manifest to find what to back up, then lists and reads the files itself; nothing in the
     * tool runs at backup time. See tool/PERSISTENCE.md.
     */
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

    // called when Tool first launches, use to initialize dependencies etc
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
