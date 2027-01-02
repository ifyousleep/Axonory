package com.ifyou.axonory.files

import android.content.Context
import com.ifyou.axonory.InMemoryStage1StateStore
import com.ifyou.axonory.Stage1StateStore
import com.ifyou.axonory.SyncKeyRing
import com.ifyou.axonory.crypto.TinkPrimitives

/** What the two synthetic exchanges keep outside the vaults. There is one of each for all windows. */
internal class DriveStores(val stage1: Stage1StateStore, val stage2: Stage1StateStore, val keys: SyncKeyRing) {
    constructor(context: Context) : this(
        AndroidStage1StateStore(context, "stage1-drive-state.json"),
        AndroidStage1StateStore(context, "stage2-drive-state.json"),
        SyncKeyRing(TinkPrimitives(), AndroidSyncKeyCache(context)),
    )

    companion object {
        fun inMemory() = DriveStores(InMemoryStage1StateStore(), InMemoryStage1StateStore(), SyncKeyRing(TinkPrimitives(), cache = null))
    }
}
