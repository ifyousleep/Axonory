package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Bar
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.ui.common.BarButton

/** The bar of a tab. It holds the only name of the page. Without [search] the list stands beside an open entry. */
@Composable
internal fun HomeBar(title: String, enabled: Boolean, search: (() -> Unit)?, demo: DemoActions? = null) = Bar(
    actions = {
        if (search != null) BarButton(R.drawable.search, stringResource(R.string.search_vault_cd), enabled, onClick = search)
        if (demo != null) BarButton(R.drawable.settings, stringResource(R.string.settings_title), enabled, onClick = demo.settings)
    },
) {
    Row(
        Modifier.padding(start = Space.s),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val style = MaterialTheme.typography.headlineLarge
        // Large letters get smaller before the name is cut off.
        Text(
            title,
            Modifier.weight(1f).semantics { heading() },
            autoSize = TextAutoSize.StepBased(minFontSize = MIN_TITLE, maxFontSize = style.fontSize, stepSize = 1.sp),
            style = style,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        if (demo != null) VaultButton(stringResource(R.string.vault_demo), enabled, demo.choose)
    }
}

/** The demo has no page of a vault, so its bar leads to the other vaults and to the settings. */
@Immutable
internal class DemoActions(val choose: () -> Unit = {}, val settings: () -> Unit = {})

private val MIN_TITLE = 16.sp
private const val LARGE_LETTERS = 1.3f
private const val DISABLED = 0.38f

/** Leads to the menu with all vaults. With large letters only its signs are left, and the name is still spoken. */
@Composable
private fun VaultButton(label: String, enabled: Boolean, open: () -> Unit) {
    val spoken = stringResource(R.string.vault_choose_cd)
    Surface(
        onClick = open,
        enabled = enabled,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.semantics {
            role = Role.Button
            contentDescription = spoken
            stateDescription = label
        },
    ) {
        Row(
            Modifier.heightIn(min = 40.dp).padding(horizontal = Space.m).alpha(if (enabled) 1f else DISABLED),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            Icon(painterResource(R.drawable.layers), null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary)
            if (LocalDensity.current.fontScale <= LARGE_LETTERS) {
                Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            }
            Icon(painterResource(R.drawable.expand), null, Modifier.size(16.dp))
        }
    }
}
