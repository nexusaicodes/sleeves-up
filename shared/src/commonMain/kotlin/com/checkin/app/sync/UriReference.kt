package com.checkin.app.sync

/**
 * Resolving a link against the address of the reply it came in (RFC 3986 §5.2). A reference that is
 * not a URI, or a base that is not an absolute one, leaves the reference as written: the request to
 * it then fails as an address no server answers at.
 */
internal object UriReference {
    private class Parts(
        val scheme: String?,
        val authority: String?,
        val path: String,
        val query: String?,
        val fragment: String?,
    )

    /** RFC 3986 appendix B: the scheme, the authority, the path, the query and the fragment. */
    private val PARTS = Regex("^(?:([^:/?#]+):)?(?://([^/?#]*))?([^?#]*)(?:\\?([^#]*))?(?:#(.*))?$")
    private val SCHEME = Regex("[A-Za-z][A-Za-z0-9+.-]*")

    /** Every character a URI may hold (RFC 3986 §2), a `%` only before its two digits. */
    private val CHARACTERS = Regex("(?:[A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=]|%[0-9A-Fa-f]{2})*")

    /**
     * [href] against [base]. A template's expressions are not URI characters, so only the part before
     * its first `{` is resolved and the rest is kept: `log{?after}` against `https://h/account` is
     * `https://h/log{?after}`.
     */
    fun resolve(base: String, href: String): String {
        val brace = href.indexOf('{')
        val head = if (brace < 0) href else href.substring(0, brace)
        val expressions = href.substring(head.length)
        if (head.isEmpty()) return base + expressions
        val from = parse(base)?.takeIf { it.scheme != null }
        val reference = parse(head)
        if (from == null || reference == null) return href
        return write(target(from, reference)) + expressions
    }

    private fun parse(text: String): Parts? {
        if (!CHARACTERS.matches(text)) return null
        val groups = PARTS.matchEntire(text)?.groups ?: return null
        val parts = groups.drop(1).map { it?.value }
        val (scheme, authority, path) = parts
        if (scheme != null && !SCHEME.matches(scheme)) return null
        val (query, fragment) = parts.takeLast(2)
        return Parts(scheme, authority, path.orEmpty(), query, fragment)
    }

    /** RFC 3986 §5.2.2. */
    private fun target(base: Parts, ref: Parts): Parts = when {
        ref.scheme != null -> Parts(ref.scheme, ref.authority, withoutDots(ref.path), ref.query, ref.fragment)
        ref.authority != null -> Parts(base.scheme, ref.authority, withoutDots(ref.path), ref.query, ref.fragment)
        ref.path.isEmpty() ->
            Parts(base.scheme, base.authority, base.path, ref.query ?: base.query, ref.fragment)
        else -> {
            val path = if (ref.path.startsWith('/')) ref.path else merged(base, ref.path)
            Parts(base.scheme, base.authority, withoutDots(path), ref.query, ref.fragment)
        }
    }

    /** RFC 3986 §5.2.3: [path] in place of the base path's last segment. */
    private fun merged(base: Parts, path: String): String = if (base.authority != null && base.path.isEmpty()) {
        "/$path"
    } else {
        base.path.substringBeforeLast('/', missingDelimiterValue = "").let {
            if ('/' in
                base.path
            ) {
                "$it/$path"
            } else {
                path
            }
        }
    }

    /** RFC 3986 §5.2.4: [path] with its `.` and `..` segments worked out. */
    private fun withoutDots(path: String): String {
        val segments = path.split('/')
        val kept = mutableListOf<String>()
        segments.forEachIndexed { i, segment ->
            val last = i == segments.lastIndex
            when (segment) {
                "." -> if (last) kept += ""
                ".." -> {
                    // The empty segment before a leading slash is never dropped.
                    if (kept.size > 1 || kept.firstOrNull()?.isNotEmpty() == true) kept.removeAt(kept.lastIndex)
                    if (last) kept += ""
                }
                else -> kept += segment
            }
        }
        return kept.joinToString("/")
    }

    private fun write(parts: Parts): String = buildString {
        parts.scheme?.let { append(it).append(':') }
        parts.authority?.let { append("//").append(it) }
        append(parts.path)
        parts.query?.let { append('?').append(it) }
        parts.fragment?.let { append('#').append(it) }
    }
}
