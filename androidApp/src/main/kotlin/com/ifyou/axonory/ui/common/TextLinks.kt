package com.ifyou.axonory.ui.common

import androidx.compose.runtime.Immutable
import com.ifyou.axonory.views.LinkWay
import com.ifyou.axonory.views.MarkdownLink

/** Where the links of a text lead, and what a tap on one does. */
@Immutable
internal class TextLinks(val way: (MarkdownLink) -> LinkWay, val follow: (MarkdownLink) -> Unit)
