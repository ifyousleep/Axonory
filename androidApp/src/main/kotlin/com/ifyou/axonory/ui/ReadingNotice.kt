package com.ifyou.axonory.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.ifyou.axonory.R
import com.ifyou.axonory.texts.readingText
import com.ifyou.axonory.designsystem.*
import com.ifyou.axonory.ui.common.*

/** The lists come only as a whole. Until then the files, a new thought and the other vaults are at hand. */
@Composable
internal fun ReadingNotice(editor: Editor) {
    val reading = editor.session.reading ?: return
    Column(inset.padding(vertical = Space.s).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.m)) {
        Text(readingText(reading.done, reading.total, reading.stopped), color = MaterialTheme.colorScheme.onSurfaceVariant)
        val part = if (reading.total > 0) reading.done.toFloat() / reading.total else 0f
        if (reading.total > 0 || reading.stopped) LinearProgressIndicator({ part }, Modifier.fillMaxWidth())
        else LinearProgressIndicator(Modifier.fillMaxWidth())
        if (reading.stopped) Button({ editor.navigator.resume() }) { Text(stringResource(R.string.action_continue)) }
        else OutlinedButton({ editor.navigator.stop() }) { Text(stringResource(R.string.action_stop)) }
    }
}
