package com.ifyou.axonory.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.ui.common.MainButton
import com.ifyou.axonory.window.Reading

/** Stands in for a page whose lists are not there: they are still being read, or the reading can be tried again. */
@Composable
internal fun Unread(reading: Reading?, enabled: Boolean, navigator: Navigator) {
    if (reading != null) return ReadingNotice(reading, navigator::stop, navigator::resume)
    MainButton(navigator::again, Modifier.padding(Space.l), enabled = enabled) { Text(stringResource(R.string.action_retry_read)) }
}
