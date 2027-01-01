package com.ifyou.axonory.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.ifyou.axonory.views.MarkdownLink

/** Resolve a general browser, even for domains claimed by a native app. Only the outer intent carries the destination. */
internal fun openBrowser(context: Context, link: MarkdownLink, launch: (Context, Intent) -> Unit): BrowserResult {
    val uri = link.webUrl?.toUri() ?: return BrowserResult.INVALID
    if (uri.scheme != "http" && uri.scheme != "https") return BrowserResult.INVALID
    if (!uri.isHierarchical || uri.host.isNullOrEmpty() || uri.userInfo != null) return BrowserResult.INVALID
    return try {
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        intent.selector = Intent(Intent.ACTION_VIEW, "${uri.scheme}://".toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
        launch(context, intent)
        BrowserResult.OPENED
    } catch (_: ActivityNotFoundException) {
        BrowserResult.NO_HANDLER
    } catch (_: SecurityException) {
        BrowserResult.NO_HANDLER
    }
}
