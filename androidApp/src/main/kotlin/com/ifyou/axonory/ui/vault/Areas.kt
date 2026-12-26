package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.projects.projects
import com.ifyou.axonory.ui.tabs
import com.ifyou.axonory.ui.titleRes
import com.ifyou.axonory.window.Area

@Composable
private fun AreaIcon(area: Area) = AppIcon(
    when (area) {
        Area.INBOX -> R.drawable.inbox
        Area.PROJECTS -> R.drawable.projects
        Area.FILES -> R.drawable.folder
    },
)

/** The areas of the vault in a wide window. */
@Composable
internal fun AreaRail(area: Area, enabled: Boolean, turn: (Area) -> Unit) = NavigationRail(
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom),
) {
    Spacer(Modifier.height(Space.m))
    tabs.forEach { tab ->
        NavigationRailItem(
            area == tab,
            { turn(tab) },
            { AreaIcon(tab) },
            enabled = enabled,
            label = { Text(stringResource(tab.titleRes)) },
        )
    }
}

/** The areas of the vault in a narrow window. */
@Composable
internal fun AreaBar(area: Area, enabled: Boolean, turn: (Area) -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
        tabs.forEach { tab ->
            NavigationBarItem(
                area == tab,
                { turn(tab) },
                { AreaIcon(tab) },
                enabled = enabled,
                label = { Text(stringResource(tab.titleRes)) },
            )
        }
    }
}
