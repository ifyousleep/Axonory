package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.impulse
import com.ifyou.axonory.designsystem.mainAction
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.tabs
import com.ifyou.axonory.ui.titleRes
import com.ifyou.axonory.window.Area

internal const val AREA_BAR_TAG = "area_bar"

@Composable
private fun AreaIcon(area: Area) = AppIcon(
    when (area) {
        Area.INBOX -> R.drawable.inbox
        Area.PROJECTS -> R.drawable.projects
        Area.FILES -> R.drawable.layers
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
            label = { Text(stringResource(tab.titleRes), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
        )
    }
}

/** What can be added to an area first. */
internal class AreaAction(val label: String, val icon: Int, val run: () -> Unit)

/** Where a tab puts its name and the count: in one row, or with the name under the icon. */
internal enum class AreaBarForm { ROW, STACKED }

/** Large letters or phone widths stack the icon above the name so all three tabs stay readable. */
internal fun areaBarForm(width: Dp, fontScale: Float): AreaBarForm = when {
    fontScale > 1.3f || width / fontScale < 600.dp -> AreaBarForm.STACKED
    else -> AreaBarForm.ROW
}

/** A tab has room for two digits. The page of Inbox tells the exact number. */
internal fun shortCount(count: Int) = if (count > 99) "99+" else count.toString()

/** The areas of the vault in a narrow window, within reach of a thumb. The list goes on under them. */
@Composable
internal fun BoxScope.AreaBar(area: Area, waiting: Int, enabled: Boolean, form: AreaBarForm, turn: (Area) -> Unit, action: AreaAction?) =
    BoxWithConstraints(
        Modifier.align(Alignment.BottomCenter).aboveBar().padding(Space.l).widthIn(max = 560.dp).fillMaxWidth(),
    ) {
        val barWidth = if (action != null) (maxWidth - BAR - Space.m).coerceAtLeast(0.dp) else maxWidth
        val labels = tabs.map { stringResource(it.titleRes) }
        val baseStyle = (if (form == AreaBarForm.STACKED) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall)
            .copy(fontWeight = FontWeight.SemiBold)
        val badgeStyle = MaterialTheme.typography.labelMedium
        val inboxCount = if (area != Area.INBOX) waiting else 0
        val tabFontSize = rememberTabFontSize(labels, baseStyle, badgeStyle, barWidth, form, inboxCount)
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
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
                    tabs.forEachIndexed { index, tab ->
                        // The open Inbox shows its rows, and its summary counts them.
                        val count = if (tab == Area.INBOX) inboxCount else 0
                        AreaTab(
                            tab,
                            labels[index],
                            area == tab,
                            count,
                            enabled,
                            form,
                            baseStyle,
                            tabFontSize,
                            Modifier.weight(1f).fillMaxHeight(),
                        ) { turn(tab) }
                    }
                }
            }
            if (action != null) {
                Surface(
                    onClick = action.run,
                    modifier = Modifier.width(BAR).fillMaxHeight().heightIn(min = BAR).semantics { role = Role.Button },
                    enabled = enabled,
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.mainAction.container.copy(alpha = if (enabled) 1f else DISABLED),
                    contentColor = MaterialTheme.mainAction.content.copy(alpha = if (enabled) 1f else DISABLED),
                    shadowElevation = if (enabled) FLOATING else 0.dp,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(painterResource(action.icon), action.label, Modifier.size(26.dp))
                    }
                }
            }
        }
    }

private val BAR = 64.dp
private val FLOATING = 6.dp
private const val DISABLED = 0.38f
private const val MIN_TAB_FONT_SP = 10f
private const val TAB_FONT_STEP_SP = 0.5f

@Composable
private fun rememberTabFontSize(
    labels: List<String>,
    baseStyle: TextStyle,
    badgeStyle: TextStyle,
    maxWidth: Dp,
    form: AreaBarForm,
    inboxCount: Int,
): TextUnit {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    return remember(labels, baseStyle, badgeStyle, maxWidth, form, inboxCount, density.density, density.fontScale, measurer) {
        with(density) {
            val tabWidth = (maxWidth - 20.dp) / tabs.size
            val baseAvailPx = when (form) {
                AreaBarForm.STACKED -> (tabWidth - 4.dp).toPx().toInt().coerceAtLeast(1)
                AreaBarForm.ROW -> (tabWidth - 48.dp).toPx().toInt().coerceAtLeast(1)
            }
            val badgeWidthPx = if (form == AreaBarForm.ROW && inboxCount > 0) {
                (22.dp).toPx().toInt() + measurer.measure(shortCount(inboxCount), style = badgeStyle, maxLines = 1).size.width
            } else {
                0
            }
            val inboxIndex = tabs.indexOf(Area.INBOX)
            val availPerTab = labels.indices.map { i ->
                if (i == inboxIndex && badgeWidthPx > 0) (baseAvailPx - badgeWidthPx).coerceAtLeast(1) else baseAvailPx
            }
            var candidate = baseStyle.fontSize.value
            while (candidate > MIN_TAB_FONT_SP) {
                val testStyle = baseStyle.copy(fontSize = candidate.sp)
                val allFit = labels.indices.all { i ->
                    val measured = measurer.measure(
                        labels[i],
                        style = testStyle,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                    )
                    !measured.didOverflowWidth && measured.size.width <= availPerTab[i]
                }
                if (allFit) break
                candidate = (candidate - TAB_FONT_STEP_SP).coerceAtLeast(MIN_TAB_FONT_SP)
            }
            candidate.coerceAtLeast(MIN_TAB_FONT_SP).sp
        }
    }
}

@Composable
private fun AreaTab(
    area: Area,
    label: String,
    chosen: Boolean,
    waiting: Int,
    enabled: Boolean,
    form: AreaBarForm,
    baseStyle: TextStyle,
    fontSize: TextUnit,
    modifier: Modifier,
    turn: () -> Unit,
) = Surface(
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
            label,
            fontSize = fontSize,
            style = baseStyle,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (form == AreaBarForm.STACKED) {
        val badgeSp = with(LocalDensity.current) { 11.dp.toSp() }
        Column(
            Modifier.padding(horizontal = 2.dp, vertical = Space.s).alpha(alpha),
            Arrangement.Center,
            Alignment.CenterHorizontally,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                AreaIcon(area)
                if (waiting > 0) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.impulse.plate,
                        contentColor = MaterialTheme.impulse.dot,
                    ) {
                        Text(
                            shortCount(waiting),
                            Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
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
        Row(
            Modifier.padding(horizontal = Space.s).alpha(alpha),
            Arrangement.spacedBy(Space.s, Alignment.CenterHorizontally),
            Alignment.CenterVertically,
        ) {
            AreaIcon(area)
            title()
            if (waiting > 0) {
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
