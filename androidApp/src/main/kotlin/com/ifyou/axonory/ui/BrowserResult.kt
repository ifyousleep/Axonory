package com.ifyou.axonory.ui

import com.ifyou.axonory.views.LinkState

internal enum class BrowserResult(val error: LinkState?) {
    OPENED(null),
    INVALID(LinkState.EXTERNAL),
    NO_HANDLER(LinkState.WEB),
}
