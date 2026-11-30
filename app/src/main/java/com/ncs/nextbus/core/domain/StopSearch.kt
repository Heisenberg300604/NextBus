package com.ncs.nextbus.core.domain

import com.ncs.nextbus.core.model.Route
import com.ncs.nextbus.core.model.Stop
import java.text.Normalizer
import java.util.Locale
import kotlin.math.min

/**
 * Forgiving stop and route search for English and Hindi:
 * - matches the English name, the Hindi name and aliases ("Rajiv Chowk" finds Connaught Place)
 * - ignores case, punctuation and accents, and Devanagari nukta/chandrabindu variants
 * - tolerates small typos ("conaught", "kashmiri gate")
 * - a route number ("st4", "ST 4") matches every stop on that route
 *
 * Lower scores are better matches.
 */
object StopSearch {
    private const val SCORE_PREFIX = 0
    private const val SCORE_WORDS = 1
    private const val SCORE_ROUTE = 2
    private const val SCORE_FUZZY = 3

    fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("[\\u0300-\\u036f]"), "") // Latin accents
            .replace("़", "") // Devanagari nukta: ज़ -> ज
            .replace('ँ', 'ं') // chandrabindu -> anusvara
            .replace(Regex("[\\u200B-\\u200D]"), "") // zero-width joiners
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\p{M}]+"), " ")
            .trim()
    }

    private fun compact(text: String) = normalize(text).replace(" ", "")

    /** Best (lowest) score of [stop] against [query], or null when it doesn't match. */
    fun score(query: String, stop: Stop, routesAtStop: List<Route>): Int? {
        val q = normalize(query)
        if (q.isEmpty()) return SCORE_PREFIX
        val tokens = q.split(' ')
        val fields = (listOf(stop.name, stop.nameHi) + stop.aliases).filter(String::isNotBlank).map(::normalize)

        if (fields.any { it.startsWith(q) }) return SCORE_PREFIX
        if (fields.any { field -> tokens.all { field.contains(it) } }) return SCORE_WORDS

        val compactQuery = compact(query)
        if (routesAtStop.any { compact(it.number) == compactQuery }) return SCORE_ROUTE

        val fuzzy = fields.any { field ->
            val words = field.split(' ')
            tokens.all { token -> token.length >= MIN_FUZZY_LENGTH && words.any { word -> fuzzyWordMatch(token, word) } }
        }
        return if (fuzzy) SCORE_FUZZY else null
    }

    /** Routes whose number or name matches the query. */
    fun matchingRoutes(query: String, routes: List<Route>): List<Route> {
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        val compactQuery = q.replace(" ", "")
        return routes.filter { route ->
            compact(route.number) == compactQuery || normalize(route.name).contains(q)
        }
    }

    /** A token matches a word if it is a prefix of it, or within a small edit distance of its same-length prefix. */
    internal fun fuzzyWordMatch(token: String, word: String): Boolean {
        if (word.startsWith(token)) return true
        val allowed = if (token.length <= 5) 1 else 2
        val candidates = listOf(word, word.take(token.length), word.take(token.length + 1))
        return candidates.any { editDistance(token, it) <= allowed }
    }

    /** Optimal string alignment distance (Levenshtein plus adjacent transpositions). */
    internal fun editDistance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                d[i][j] = min(min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    d[i][j] = min(d[i][j], d[i - 2][j - 2] + 1)
                }
            }
        }
        return d[a.length][b.length]
    }

    private const val MIN_FUZZY_LENGTH = 3
}
