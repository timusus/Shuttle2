package com.simplecityapps.shuttle.telemetry

/**
 * Takes what could name a user's server, network or files out of text bound for crash reports: the messages of Sentry
 * events and breadcrumbs, on Android (`SentryBreadcrumbTree`) and iOS (`beforeSend`, `beforeBreadcrumb`). Each match
 * becomes a placeholder saying what it was, so a report still reads.
 *
 * - `http(s)://` URLs with a query, up to the next space
 * - absolute file paths (`/storage/emulated/0/...`), SAF document ids (`primary:Music/...`) and all other URLs
 *   (`file://`, `content://`, `s2local://`, `https://host/Music/...`), each with the rest of its line: a file name can
 *   hold any character, so nothing marks where one ends. Only an `: open failed: <errno>` that ends the line is kept
 * - the JSON a decode error quotes (`JSON input: ...`, to the end of the text) and the value it could not read
 * - credentials outside a URL (`user=`, `token=`, `api_key=`, `X-Plex-Token=` and the like, and Subsonic's `u`, `t`,
 *   `s` and `p` query parameters)
 * - email addresses, IPv4 and IPv6 addresses
 * - host names of any case (`music.example.com`, `Tims-NAS.local`), leaving code names (`kotlin.`, `com.simplecityapps.`)
 *   and source files (`Queue.kt`) be; a single-label one (`homeserver`) where the text marks it as a host: after
 *   `connect to`, `resolve`, `host:` or `//`, or before `/<ip>` or a port
 */
object TelemetryScrubber {
    fun scrub(text: String): String {
        if (text.isEmpty()) return text
        var result = QUOTED_VALUE.replace(text.withoutJsonInput(), "'<value>")
        // Queried URLs and addresses before paths, which would take them and the rest of their line
        result = SERVER_URL.replace(result) { if (it.groups[1] == null) it.value else "<url>" }
        result = result.withoutEmails()
        result = IPV4.replace(result, "<ip>")
        result = IPV6.replace(result, "<ip>")
        // Paths before the rest, which would otherwise take a piece from the start of one and hide it
        result = result.split('\n').joinToString("\n") { it.withoutLocalName() }
        result = CREDENTIAL.replace(result) { "${it.groupValues[1]}=<redacted>" }
        result = HOST_AFTER_SLASHES.replace(result) { match ->
            if (match.groupValues[1].isOrdinaryWord()) match.value else "//<host>"
        }
        result = HOST.replace(result) { match -> if (match.value.isCodeName()) match.value else "<host>" }
        result = HOST_AFTER_KEYWORD.replace(result) { match ->
            if (match.groupValues[2].isOrdinaryWord()) match.value else "${match.groupValues[1]}<host>"
        }
        result = HOST_BEFORE_ADDRESS.replace(result) { match ->
            if (match.groupValues[1].isOrdinaryWord()) match.value else "<host>"
        }
        return result
    }

    // A decode error ends by quoting the server's response, over as many lines as it has
    private fun String.withoutJsonInput(): String {
        val start = indexOf(JSON_INPUT)
        return if (start < 0) this else substring(0, start + JSON_INPUT.length) + "<json>"
    }

    /** This line up to where a path, document id or local URL starts, and a placeholder for the rest. */
    private fun String.withoutLocalName(): String {
        val start = LOCAL_START.find(this) ?: return this
        val placeholder = if (start.value.endsWith("://")) "<url>" else "<path>"
        return substring(0, start.range.first) + placeholder + ERRNO_AT_END.find(this, start.range.last + 1)?.value.orEmpty()
    }

    /**
     * `local@domain.tld`. Scanned out from each `@`, since a regex retries the local part from every character of a long
     * run without one, which takes seconds on Kotlin/Native.
     */
    private fun String.withoutEmails(): String {
        val result = StringBuilder()
        var copied = 0
        var at = indexOf('@')
        while (at >= 0) {
            var start = at
            while (start > copied && this[start - 1].isLocalPart()) start--
            val end = if (start < at) domainEnd(at + 1) else null
            if (end != null) {
                result.append(this, copied, start).append("<email>")
                copied = end
            }
            at = indexOf('@', at + 1)
        }
        return result.append(this, copied, length).toString()
    }

    /** Where the longest domain starting at [from] ends: after the letters that follow its last usable dot. */
    private fun String.domainEnd(from: Int): Int? {
        var runEnd = from
        while (runEnd < length && this[runEnd].isDomainPart()) runEnd++
        for (dot in runEnd - 3 downTo from + 1) {
            if (this[dot] == '.' && this[dot + 1].isAsciiLetter() && this[dot + 2].isAsciiLetter()) {
                var end = dot + 3
                while (end < runEnd && this[end].isAsciiLetter()) end++
                return end
            }
        }
        return null
    }

    private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'

    private fun Char.isDomainPart() = isAsciiLetter() || this in '0'..'9' || this == '.' || this == '-'

    private fun Char.isLocalPart() = isDomainPart() || this == '_' || this == '%' || this == '+'

    private val CREDENTIAL = Regex(
        """(?i)\b(user(?:name|_?id)?|token|access_?token|api_?key|x-(?:plex|emby|mediabrowser)-token|password|pw|auth(?:orization)?|(?<=[?&])[utsp])=([^&\s"',;()\[\]{}<>]+)"""
    )

    // A query marks a URL built by code, so encoded: it ends at a space. Any other may hold a name with spaces, and is left
    // for the local rule. The group is optional so that a run of `http://` is consumed once
    private val SERVER_URL = Regex("""(?i)https?://[^\s?]*(\?[^\s=&/]+=\S*)?""")

    private const val JSON_INPUT = "JSON input: "

    // The value a decode error could not read. A lone character is punctuation and stays
    private val QUOTED_VALUE = Regex("""(?<=but had |for input )'(?!.'(?: instead| at path|$))(?:.*(?=' (?:instead )?at path)|.*)""")
    private val IPV4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?::\d{1,5})?\b""")

    // A "::" or three colons at least, so a time (12:30:45) stays
    private val IPV6 = Regex("""(?i)(?<![\w:.])(?=[0-9a-f:]*::|(?:[0-9a-f]{1,4}:){3})(?:[0-9a-f]{0,4}:){2,7}[0-9a-f]{0,4}(?![\w:])""")

    // Labels of any case ending in a letters-only one written in one case (com, LOCAL): a member (Fragment.onCreate) is
    // camel case. Spelled out rather than (?i), which would let the last label be camel case too
    // Labels are capped (an IPv6 reverse name has 34): Kotlin/Native recurses per repeated group, so an unbounded run
    // overflows the stack, and the cap is the work done at each start
    private val HOST = Regex(
        """\b(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.){1,40}(?:[a-z]{2,24}|[A-Z]{2,24})(?::\d{1,5})?\b"""
    )

    // One label, port and all, where only the context says it's a host. Runs after HOST, so a dotted name is already
    // gone, and a label followed by a dot and more (`homeserver.lan`) is never cut short
    private const val LABEL = """[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"""
    private const val LABEL_END = """(?::\d{1,5})?(?![\w-]|\.\w)"""

    // `connect to homeserver`, `resolve host "homeserver"`, `host: homeserver`, `hostname=homeserver`
    private val HOST_AFTER_KEYWORD = Regex(
        """(?i)\b((?:connect(?:ed|ing)?\s+to|resolve)(?:\s+host(?:name)?)?\s+["']?|host(?:name)?\s*(?:[:=]\s*["']?|["']))($LABEL)$LABEL_END"""
    )

    // `//homeserver:8096`: what's left of a URL without a scheme
    private val HOST_AFTER_SLASHES = Regex("""(?<![\w:/])//($LABEL)(?::\d{1,5})?(?![\w/-]|\.\w)""")

    // `homeserver/<ip>` (Java's InetSocketAddress) or `homeserver:8096`; a letter first, so a time (12:30) stays, and
    // never after a dot, so a source location (Queue.kt:42) does too
    private val HOST_BEFORE_ADDRESS = Regex(
        """(?<![\w.<>/:-])([A-Za-z](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)(?:(?=/<ip>)|:\d{2,5}(?![\d:]))"""
    )

    // The ASCII classes are spelled out: `\w` and `\b` count letters of any script on Android, not on the JVM, and would
    // hide a start that follows one
    private const val SCHEME = """(?<![A-Za-z0-9+.-])[A-Za-z][A-Za-z0-9+.-]*://"""

    // A slash with a name after it and another slash later on, so `2/3`, `a / b` and `/<ip>` start nothing
    private const val PATH_START = """(?<![A-Za-z0-9_])/(?=[^\s/<][^\n]*/)"""

    // A volume is `primary`, `home`, or a FAT, NTFS or ext4 volume's id; the colon is escaped in a document URI's path
    private const val DOCUMENT_START =
        """(?<![A-Za-z0-9-])(?:primary|home|[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}|[0-9A-Fa-f]{16}|[0-9A-Fa-f]{8}(?:-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12})(?::|%3[Aa])(?=\S)"""

    // Server URLs start anywhere, even straight after a digit or a dot, where a scheme can't
    private val LOCAL_START = Regex("$SCHEME|[Hh][Tt][Tt][Pp][Ss]?://|$PATH_START|$DOCUMENT_START")

    // Anchored to the line's end and of a fixed shape, so it can't mistake part of a name for the end of a path
    private val ERRNO_AT_END = Regex(""": open failed: E[A-Z0-9]{2,15}(?: \([A-Za-z ]{1,60}\))?$""")

    private val CODE_PREFIXES = listOf(
        "kotlin.", "kotlinx.", "java.", "javax.", "android.", "androidx.", "dalvik.", "com.simplecityapps.", "io.ktor.",
        "okhttp3.", "okio.", "io.sentry.", "com.posthog.", "com.google.", "platform.", "sun.",
    )

    private val SOURCE_EXTENSIONS = listOf(".kt", ".kts", ".java", ".swift")

    // Words that follow `connect to` or precede a colon in ordinary prose, and name no one's machine
    private val ORDINARY_WORDS = setOf(
        "a", "an", "the", "any", "server", "host", "hostname", "remote", "network", "internet", "proxy", "service",
        "localhost", "line", "code", "status", "error", "port", "attempt", "http", "https",
    )

    // Case-sensitive on purpose: packages are lower case, so a capitalised first label (Platform.example.com) is a host
    private fun String.isCodeName() = CODE_PREFIXES.any { startsWith(it) } || SOURCE_EXTENSIONS.any { substringBefore(':').endsWith(it) }

    private fun String.isOrdinaryWord() = lowercase() in ORDINARY_WORDS
}
