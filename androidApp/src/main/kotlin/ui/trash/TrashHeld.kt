package com.ifyou.axonory.ui.trash

import com.ifyou.axonory.texts.STILL_READING
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.trash.*
import com.ifyou.axonory.ui.Held
import com.ifyou.axonory.ui.Session

internal typealias TrashHeld = Held<TrashIntent, TrashState, TrashLabel>

internal fun trashOf(session: Session): TrashHeld = Held(TrashStore(session.window)) {
    session.writer.message = when (it) {
        is TrashLabel.Read -> if (it.result.pending) STILL_READING else it.result.message
        TrashLabel.Changed -> "Файл изменился. Откройте его заново."
    }
}
