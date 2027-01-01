package com.ifyou.axonory.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.knowledge.DatePrecision
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.NoteDate
import java.text.DateFormat
import java.util.Locale
import java.util.TimeZone

/** A moment is shown in the zone of the device, a day and a local time as they were written. */
internal fun NoteDate.shown(locale: Locale): String {
    val format = when (precision) {
        DatePrecision.DAY -> DateFormat.getDateInstance(DateFormat.MEDIUM, locale)
        else -> DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale)
    }
    if (precision != DatePrecision.MOMENT) format.timeZone = TimeZone.getTimeZone("UTC")
    return format.format(millis)
}

/** When the note was written and last edited, at the end of its menu. Dates that it does not name leave no gap. */
@Composable
internal fun DateLines(note: KnowledgeNote?) {
    // The language of this page: a preview chooses its own.
    val locale = LocalLocale.current.platformLocale
    val lines = listOfNotNull(
        note?.created?.let { stringResource(R.string.note_created, it.shown(locale)) },
        note?.updated?.let { stringResource(R.string.note_updated, it.shown(locale)) },
    )
    if (lines.isEmpty()) return
    Column(Modifier.widthIn(max = 280.dp).padding(horizontal = Space.l, vertical = Space.s)) {
        for (line in lines) {
            Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
