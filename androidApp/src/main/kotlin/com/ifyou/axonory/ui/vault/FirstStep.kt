package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Panel
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.files.FolderLink
import com.ifyou.axonory.ui.common.PreviewPage
import com.ifyou.axonory.ui.common.ThemePreviews
import com.ifyou.axonory.ui.common.inset

/** An empty vault offers the first step instead of an empty list. */
@Composable
internal fun FirstStep(location: FolderLink?, enabled: Boolean, createProject: () -> Unit, capture: () -> Unit) {
    Panel(inset.padding(vertical = Space.s), spacing = Arrangement.spacedBy(Space.m)) {
        Text(stringResource(R.string.first_step_title), style = MaterialTheme.typography.titleLarge)
        location?.let {
            Text(
                stringResource(R.string.first_step_folder, it.displayPath(stringResource(R.string.internal_storage_prefix))),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Button(createProject, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled) {
            Text(stringResource(R.string.first_step_create_project))
        }
        FilledTonalButton(capture, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled) {
            Text(stringResource(R.string.first_step_capture))
        }
    }
}

@ThemePreviews
@Composable
private fun FirstStepPreview() = PreviewPage { FirstStep(null, enabled = true, createProject = {}, capture = {}) }
