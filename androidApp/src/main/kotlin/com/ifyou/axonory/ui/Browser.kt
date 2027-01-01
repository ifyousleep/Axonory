package com.ifyou.axonory.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.ifyou.axonory.views.MarkdownLink
import java.net.URI
import java.net.URISyntaxException

/** Resolve a general browser, even for domains claimed by a native app. Only the outer intent carries the destination. */
internal fun openBrowser(context: Context, link: MarkdownLink, launch: (Context, Intent) -> Unit): Boolean {
    val address = link.webUrl ?: return false
    return try {
        val uri = URI(address).toASCIIString().toUri()
        if (uri.host.isNullOrEmpty() || !uri.isHierarchical) return false
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        intent.selector = Intent(Intent.ACTION_VIEW, "${uri.scheme}://".toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
        launch(context, intent)
        true
    } catch (_: URISyntaxException) {
        false
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
