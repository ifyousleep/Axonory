package com.ifyou.axonory.ui.common

import android.content.res.Configuration
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.ifyou.axonory.designsystem.AxonoryTheme

/** A page in both themes and in large letters. */
@Preview(name = "Light", showBackground = true)
@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Preview(name = "Large letters", fontScale = 2f, showBackground = true)
internal annotation class ThemePreviews

@Composable
internal fun PreviewPage(content: @Composable () -> Unit) = AxonoryTheme { Surface(content = content) }
