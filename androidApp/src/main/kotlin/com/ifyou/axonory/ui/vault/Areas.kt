package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.ui.common.AppIcon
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

/** What can be added to an area first. */
internal class AreaAction(val label: String, val icon: Int, val run: () -> Unit)

/** The areas of the vault in a narrow window, within reach of a thumb. The list goes on under them. */
@Composable
internal fun BoxScope.AreaBar(area: Area, waiting: Int, enabled: Boolean, turn: (Area) -> Unit, action: AreaAction?) = Row(
    Modifier.align(Alignment.BottomCenter).aboveBar().padding(Space.l).widthIn(max = 480.dp).fillMaxWidth(),
    Arrangement.spacedBy(Space.m),
    Alignment.CenterVertically,
) {
    Surface(
        Modifier.weight(1f),
        RoundedCornerShape(BAR / 2),
        MaterialTheme.colorScheme.surfaceBright,
        shadowElevation = FLOATING,
    ) {
        Row(Modifier.height(IntrinsicSize.Min).padding(6.dp).selectableGroup(), Arrangement.spacedBy(Space.xs)) {
            tabs.forEach { tab ->
                AreaTab(
                    tab,
                    area == tab,
                    waiting.takeIf {
                        tab == Area.INBOX
                    } ?: 0,
                    enabled,
                    Modifier.weight(1f).fillMaxHeight(),
                ) { turn(tab) }
            }
        }
    }
    if (action != null) {
        FloatingActionButton(
            action.run,
            Modifier.size(BAR),
            MaterialTheme.shapes.large,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.onPrimary,
        ) { Icon(painterResource(action.icon), action.label, Modifier.size(26.dp)) }
    }
}

private val BAR = 64.dp
private val FLOATING = 6.dp

@Composable
private fun AreaTab(area: Area, chosen: Boolean, waiting: Int, enabled: Boolean, modifier: Modifier, turn: () -> Unit) = Surface(
    chosen,
    turn,
    modifier.heightIn(min = 52.dp).semantics { role = Role.Tab },
    enabled,
    RoundedCornerShape(26.dp),
    if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
    with(MaterialTheme.colorScheme) { if (chosen) onSecondaryContainer else onSurfaceVariant },
) {
    val title = @Composable {
        Text(stringResource(area.titleRes), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall, maxLines = 1)
    }
    if (LocalDensity.current.fontScale > 1.3f) {
        Column(Modifier.padding(vertical = Space.s), Arrangement.Center, Alignment.CenterHorizontally) {
            AreaIcon(area)
            title()
        }
    } else {
        Row(
            Modifier.padding(horizontal = Space.s),
            Arrangement.spacedBy(Space.s, Alignment.CenterHorizontally),
            Alignment.CenterVertically,
        ) {
            AreaIcon(area)
            title()
            // The open Inbox shows its rows, and its summary counts them.
            if (waiting > 0 && !chosen) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Text(
                        waiting.toString(),
                        Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}
