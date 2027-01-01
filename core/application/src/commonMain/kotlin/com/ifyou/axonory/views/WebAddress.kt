package com.ifyou.axonory.views

private const val MAX_PORT = 65535
private val badEscape = Regex("%(?![0-9a-fA-F]{2})")

/** Never decode a local path into a URL. Only an absolute Markdown destination can get here. */
internal fun webAddress(raw: String): String? {
    val scheme = raw.substringBefore("://", "").lowercase()
    if (scheme != "https" && scheme != "http") return null
    if (raw.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    if (badEscape.containsMatchIn(raw)) return null
    val rest = raw.substringAfter("://")
    val authority = rest.takeWhile { it !in "/?#" }
    if (authority.isEmpty() || '@' in authority || '%' in authority) return null
    val host = if (authority.startsWith('[')) authority.substringBefore(']') + "]" else authority.substringBefore(':')
    if (!validHost(host)) return null
    val suffix = authority.removePrefix(host)
    if (suffix.isNotEmpty() && !validPort(suffix)) return null
    return "$scheme://$authority" + encodeTail(rest.substring(authority.length))
}

// Escape raw ASCII delimiters once, without re-encoding existing % escapes, Unicode or query separators.
private fun encodeTail(tail: String) = buildString {
    for (char in tail) {
        if (char in "|^{}\"`<>") append('%').append(char.code.toString(16).uppercase()) else append(char)
    }
}

private fun validPort(suffix: String): Boolean {
    val digits = suffix.drop(1)
    return suffix.startsWith(':') && digits.all { it in '0'..'9' } && digits.toIntOrNull() in 1..MAX_PORT
}

// The native URI parser checks the full URL again before dispatch, including IPv6 literals.
private fun validHost(host: String): Boolean {
    if (host.startsWith('[')) {
        val literal = host.drop(1).dropLast(1)
        return ':' in literal && literal.all { it in ":." || it.digitToIntOrNull(16) != null }
    }
    return host.removeSuffix(".").split('.').all { label ->
        label.isNotEmpty() && !label.startsWith('-') && !label.endsWith('-') && label.all { it.isLetterOrDigit() || it == '-' }
    }
}
