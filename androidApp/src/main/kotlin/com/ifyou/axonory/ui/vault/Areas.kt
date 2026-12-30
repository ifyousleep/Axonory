package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.impulse
import com.ifyou.axonory.ui.common.ActionTone
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.container
import com.ifyou.axonory.ui.common.content
import com.ifyou.axonory.ui.tabs
import com.ifyou.axonory.ui.titleRes
import com.ifyou.axonory.window.Area

internal const val AREA_BAR_TAG = "area_bar"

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
internal fun AreaRail(area: Area, waiting: Int, enabled: Boolean, turn: (Area) -> Unit) = NavigationRail(
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom),
) {
    Spacer(Modifier.height(Space.m))
    tabs.forEach { tab ->
        val count = if (tab == Area.INBOX && area != tab) waiting else 0
        NavigationRailItem(
            area == tab,
            { turn(tab) },
            {
                if (count > 0) {
                    BadgedBox({
                        Badge(containerColor = MaterialTheme.impulse.plate, contentColor = MaterialTheme.impulse.dot) {
                            Text(shortCount(count), maxLines = 1, softWrap = false)
                        }
                    }) { AreaIcon(tab) }
                } else {
                    AreaIcon(tab)
                }
            },
            enabled = enabled,
            label = { Text(stringResource(tab.titleRes)) },
        )
    }
}

/** What can be added to an area first. */
internal class AreaAction(val label: String, val icon: Int, val tone: ActionTone = ActionTone.ACCENT, val run: () -> Unit)

/** Where a tab puts its name and the count: in one row, with the count on the icon, or with the name under the icon as well. */
internal enum class AreaBarForm { ROW, COUNT_ON_ICON, STACKED }

/** Large letters need more of the [width], so it is measured in them. */
internal fun areaBarForm(width: Dp, fontScale: Float): AreaBarForm = when {
    fontScale > 1.3f || width / fontScale < 345.dp -> AreaBarForm.STACKED
    width / fontScale < 400.dp -> AreaBarForm.COUNT_ON_ICON
    else -> AreaBarForm.ROW
}

/** A tab has room for two digits. The page of Inbox tells the exact number. */
internal fun shortCount(count: Int) = if (count > 99) "99+" else count.toString()

/** The areas of the vault in a narrow window, within reach of a thumb. The list goes on under them. */
@Composable
internal fun BoxScope.AreaBar(area: Area, waiting: Int, enabled: Boolean, form: AreaBarForm, turn: (Area) -> Unit, action: AreaAction?) =
    Row(
        Modifier.align(Alignment.BottomCenter).aboveBar().padding(Space.l).widthIn(max = 480.dp).fillMaxWidth(),
        Arrangement.spacedBy(Space.m),
        Alignment.CenterVertically,
    ) {
        Surface(
            Modifier.weight(1f).testTag(AREA_BAR_TAG),
            RoundedCornerShape(BAR / 2),
            MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = FLOATING,
        ) {
            Row(Modifier.height(IntrinsicSize.Min).padding(6.dp).selectableGroup(), Arrangement.spacedBy(Space.xs)) {
                tabs.forEach { tab ->
                    // The open Inbox shows its rows, and its summary counts them.
                    val count = if (tab == Area.INBOX && area != tab) waiting else 0
                    AreaTab(tab, area == tab, count, enabled, form, Modifier.weight(1f).fillMaxHeight()) { turn(tab) }
                }
            }
        }
        if (action != null) {
            Surface(
                onClick = action.run,
                modifier = Modifier.size(BAR).semantics { role = Role.Button },
                enabled = enabled,
                shape = MaterialTheme.shapes.large,
                color = action.tone.container.copy(alpha = if (enabled) 1f else DISABLED),
                contentColor = action.tone.content.copy(alpha = if (enabled) 1f else DISABLED),
                shadowElevation = if (enabled) FLOATING else 0.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(painterResource(action.icon), action.label, Modifier.size(26.dp))
                }
            }
        }
    }

private val BAR = 64.dp
private val FLOATING = 6.dp
private const val DISABLED = 0.38f

@Composable
private fun AreaTab(area: Area, chosen: Boolean, waiting: Int, enabled: Boolean, form: AreaBarForm, modifier: Modifier, turn: () -> Unit) =
    Surface(
        chosen,
        turn,
        modifier.heightIn(min = 52.dp).semantics { role = Role.Tab },
        enabled,
        RoundedCornerShape(26.dp),
        if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        with(MaterialTheme.colorScheme) { if (chosen) onSecondaryContainer else onSurfaceVariant },
    ) {
        val alpha = if (enabled) 1f else DISABLED
        val title = @Composable {
            Text(
                stringResource(area.titleRes),
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val icon = @Composable {
            if (waiting == 0 || form == AreaBarForm.ROW || form == AreaBarForm.STACKED) {
                AreaIcon(area)
            } else {
                BadgedBox({
                    Badge(containerColor = MaterialTheme.impulse.plate, contentColor = MaterialTheme.impulse.dot) {
                        Text(shortCount(waiting), maxLines = 1, softWrap = false)
                    }
                }) { AreaIcon(area) }
            }
        }
        if (form == AreaBarForm.STACKED) {
            val badgeSp = with(LocalDensity.current) { 12.dp.toSp() }
            Column(
                Modifier.padding(horizontal = Space.xs, vertical = Space.s).alpha(alpha),
                Arrangement.Center,
                Alignment.CenterHorizontally,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
                    icon()
                    if (waiting > 0) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.impulse.plate,
                            contentColor = MaterialTheme.impulse.dot,
                        ) {
                            Text(
                                shortCount(waiting),
                                Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                maxLines = 1,
                                softWrap = false,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = badgeSp, lineHeight = badgeSp),
                            )
                        }
                    }
                }
                title()
            }
        } else {
            // The count on the icon reaches out to the name, the further the larger its letters are.
            val gap = if (waiting > 0 && form == AreaBarForm.COUNT_ON_ICON) Space.l * LocalDensity.current.fontScale else Space.s
            Row(
                Modifier.padding(horizontal = Space.s).alpha(alpha),
                Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
                Alignment.CenterVertically,
            ) {
                icon()
                title()
                if (waiting > 0 && form == AreaBarForm.ROW) {
                    Surface(shape = CircleShape, color = MaterialTheme.impulse.plate, contentColor = MaterialTheme.impulse.dot) {
                        Text(
                            shortCount(waiting),
                            Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            maxLines = 1,
                            softWrap = false,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
