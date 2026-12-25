package com.ifyou.axonory.ui.trash

import com.ifyou.axonory.AppStrings
import com.ifyou.axonory.texts.STILL_READING
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.trash.*
import com.ifyou.axonory.ui.StoreHolder
import com.ifyou.axonory.ui.Session

internal typealias TrashHeld = StoreHolder<TrashIntent, TrashState, TrashLabel>

internal fun trashOf(session: Session): TrashHeld = StoreHolder(TrashStore(session.window)) {
    session.writer.message = when (it) {
        is TrashLabel.Read -> if (it.result.pending) STILL_READING else it.result.message
        TrashLabel.Changed -> AppStrings.current.fileChangedReopen
    }
}
