package com.winlator.cmod

import java.util.Locale

/** Makes a game's name out of the name of a folder or a program. Letters of every script stay. */
internal object WineNames {
    private const val ILLEGAL = "\\/:*?\"<>|[]"
    private const val MAX_BYTES = 180   // a file name holds 255, and endings, " (2)" and backup names come on top

    // "word" borders that also hold beside "_" and for every script
    private const val FROM = "(?<![\\p{L}\\p{N}])"
    private const val TO = "(?![\\p{L}\\p{N}])"
    private const val TAG = "win64|win32|x64|x86|amd64|64[ -]?bit|32[ -]?bit|windows|shipping|repack|portable|multi\\d+|gog|drm[ -]?free|setup|installer|install"

    private val BRACKETS = Regex("\\[[^\\]]*]")
    private val VERSION = Regex("(?i)$FROM(v|ver|version|build|rev)[ ._-]*\\d[\\d.]*[a-z]?$TO")
    private val LONG_VERSION = Regex("$FROM\\d+(\\.\\d+){2,}[a-z]?$TO")
    private val NOTE = Regex("(?i)\\((?=[^)]*($FROM(v\\.?\\d|build|update|english|$TAG)))[^)]*\\)")
    private val END_TAG = Regex("(?i)[ _.-]+($TAG)[ _.-]*$")
    private val START_TAG = Regex("(?i)^(setup|installer|install)[ _.-]+")
    private val GLUED_BITS = Regex("(?i)(?<=\\p{L}{3})(x64|x86|64)$")
    private val CAMEL = Regex("(?<=\\p{Ll})(?=\\p{Lu})")
    private val NUMBER = Regex("(?<=\\p{L}{4})(?=\\d{1,2}$)")
    private val SPACES = Regex("\\s+")

    /** @param raw a folder's name, or a program's without its ending. @return the title, or "" when nothing is left */
    fun clean(raw: String): String {
        var s = raw.trim()
        if (' ' !in s) {
            s = s.replace('+', ' ').replace(Regex("(?<!\\d)\\.|\\.(?!\\d)"), " ")
            if (s.count { it == '-' } >= 2 && s == s.lowercase(Locale.ROOT)) s = s.replace('-', ' ')
        }
        s = s.replace('_', ' ')
        s = keep(s, s.replace(BRACKETS, " "))
        s = keep(s, s.replace(NOTE, " "))
        s = keep(s, s.replace(VERSION, " "))
        s = keep(s, s.replace(LONG_VERSION, " "))
        while (true) {
            val next = keep(s, tidy(s).replace(END_TAG, "").replace(START_TAG, "").replace(GLUED_BITS, ""))
            if (next == s) break
            s = next
        }
        s = tidy(s)
        if (' ' !in s) {
            val parts = s.split(CAMEL)
            if (parts.size > 1 && parts.all { it.length >= 3 }) s = parts.joinToString(" ")
            s = s.replace(NUMBER, " ")
        }
        if (s.none(Char::isUpperCase)) s = s.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.ROOT) } }
        return s
    }

    private fun tidy(s: String) = s.replace(SPACES, " ").trim { it in " -_.,~" }
    private fun keep(before: String, after: String) = if (after.any(Char::isLetterOrDigit)) after else before

    /** [title] as the name of a file and a line of a .desktop file. Never empty. */
    fun fileName(title: String): String {
        val s = title.replace(": ", " - ").map { if (it in ILLEGAL || it.isISOControl() || it.category == CharCategory.FORMAT) ' ' else it }
            .joinToString("").replace(SPACES, " ").trim(' ', '.')
        val out = StringBuilder()
        var bytes = 0
        var i = 0
        while (i < s.length) {
            val c = s.codePointAt(i)
            val part = String(Character.toChars(c))
            bytes += part.toByteArray().size
            if (bytes > MAX_BYTES) break
            out.append(part)
            i += part.length
        }
        return out.toString().trim(' ', '.').ifEmpty { "Game" }
    }

    /** [name], or "name (2)" and so on when it is taken. */
    fun unique(name: String, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        var n = 2
        while (taken("$name ($n)")) n++
        return "$name ($n)"
    }

    /** For comparing names: letters and digits only. */
    fun plain(s: String): String = s.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
}
