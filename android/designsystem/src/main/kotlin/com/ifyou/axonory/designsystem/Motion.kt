package com.ifyou.axonory.designsystem

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** A row that leaves fades, and the others spring into its place. The system setting for animations switches this off. */
@Composable
public fun LazyItemScope.springing(): Modifier = with(MaterialTheme.motionScheme) {
    Modifier.animateItem(
        fadeInSpec = defaultEffectsSpec(),
        placementSpec = defaultSpatialSpec(),
        fadeOutSpec = fastEffectsSpec(),
    )
}
