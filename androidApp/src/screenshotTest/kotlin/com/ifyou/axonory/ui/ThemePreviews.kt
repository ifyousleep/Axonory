package com.ifyou.axonory.ui

import android.content.res.Configuration
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.ifyou.axonory.designsystem.AxonoryTheme

/** One pixel for a dp keeps the reference pictures small. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=160"

/** A page in both themes and in large letters. */
@Preview(name = "Light", device = PHONE, locale = "en", showBackground = true)
@Preview(name = "Dark", device = PHONE, locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Preview(name = "Large", device = PHONE, locale = "en", fontScale = 2f, showBackground = true)
internal annotation class ThemePreviews

@Composable
internal fun PreviewPage(content: @Composable () -> Unit) = AxonoryTheme { Surface(content = content) }
