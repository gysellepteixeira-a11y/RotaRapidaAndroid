"""Apply the image-only V89 priority memoization after the complete V88 chain.

Run from the repository root. This patch deliberately leaves application identity,
OCR calls, image geometry, configurePriorities, and the text-message path alone.
The CI workflow owns version/application identity.
"""

from hashlib import sha256
from pathlib import Path


def once(source: str, old: str, new: str) -> str:
    count = source.count(old)
    assert count == 1, ("V89 anchor", old[:120], count)
    return source.replace(old, new, 1)


root = Path("app/src/main/java/com/gy/rotarapida")
parser_path = root / "RouteParser.kt"
service_path = root / "WhatsRouteAccessibilityService.kt"
parser_original = parser_path.read_text(encoding="utf-8")
service_original = service_path.read_text(encoding="utf-8")
assert "matchPriorityNormalizedCachedV89(" not in parser_original, "V89 already applied"
assert 'appendLine("V88 SAFE |' in service_original, "Apply the complete V88 chain first"

# Freeze the actual pre-patch parser as an independent test oracle. The test
# source reuses the production ScreenText/RouteResult types, but no matcher,
# normalization, configuration or other implementation is delegated to it.
type_start = parser_original.index("data class ScreenText(")
object_start = parser_original.index("object RouteParser {")
reference = (
    parser_original[:type_start]
    + "// Frozen V88 oracle; original parser SHA-256: "
    + sha256(parser_original.encode("utf-8")).hexdigest()
    + "\n"
    + once(
        parser_original[object_start:],
        "object RouteParser {",
        "internal object V88PriorityReference {",
    )
)

matcher_start = parser_original.index(
    "    internal fun matchPriorityNormalizedV88(normalized: String): Pair<Int, String>? {"
)
matcher_end = parser_original.index(
    "\n    /**\n     * Primeiro tenta o caso ideal:", matcher_start
)
matcher_original = parser_original[matcher_start:matcher_end]
matcher_header = (
    "    internal fun matchPriorityNormalizedV88(normalized: String): Pair<Int, String>? {\n"
)
assert matcher_original.startswith(matcher_header)
matcher_body = matcher_original[len(matcher_header):]
assert matcher_body.count("priorities.forEachIndexed") == 1
helper_body = once(matcher_body, "priorities.forEachIndexed", "rules.forEachIndexed")

cache_code = r'''    // V89: memoize only normalized text -> priority, never image/row/cage data.
    // Every entry belongs to exactly one immutable, privately owned rules list.
    // configurePriorities still publishes a new list through its original
    // volatile field. The next lookup invalidates this cache by list identity.
    private const val V89_PRIORITY_CACHE_MAX_ENTRIES = 256
    private const val V89_PRIORITY_CACHE_MAX_CHARS = 512
    private val v89PriorityCacheLock = Any()
    private var v89PriorityCacheRules: List<PriorityRule>? = null
    private val v89PriorityCache =
        java.util.LinkedHashMap<String, Pair<Int, String>?>(32, 0.75f, true)

    internal data class PriorityCacheLookupV89(
        val priority: Pair<Int, String>?,
        val hit: Boolean,
        val entries: Int
    )

    internal fun matchPriorityNormalizedCachedV89(
        normalized: String
    ): PriorityCacheLookupV89 = synchronized(v89PriorityCacheLock) {
        // Capture the rules under the cache lock. A concurrent configuration
        // may publish a new list, but this lookup stays on this single snapshot.
        val rules = priorities
        if (v89PriorityCacheRules !== rules) {
            v89PriorityCache.clear()
            v89PriorityCacheRules = rules
        }

        // Limit retained text as well as entry count. Long text is still matched
        // by the exact same V88 algorithm; only memoization is bypassed.
        if (normalized.length > V89_PRIORITY_CACHE_MAX_CHARS) {
            return@synchronized PriorityCacheLookupV89(
                matchPriorityNormalizedExactV89(normalized, rules),
                false,
                v89PriorityCache.size
            )
        }

        // containsKey is required: null is a cached negative result.
        // LinkedHashMap access-order reads are mutations and remain under lock.
        if (v89PriorityCache.containsKey(normalized)) {
            return@synchronized PriorityCacheLookupV89(
                v89PriorityCache[normalized], true, v89PriorityCache.size
            )
        }

        val result = matchPriorityNormalizedExactV89(normalized, rules)
        v89PriorityCache[normalized] = result
        if (v89PriorityCache.size > V89_PRIORITY_CACHE_MAX_ENTRIES) {
            val eldest = v89PriorityCache.entries.iterator()
            eldest.next()
            eldest.remove()
        }
        PriorityCacheLookupV89(result, false, v89PriorityCache.size)
    }

    // Existing callers retain the uncached V88 path. In particular, do not
    // merge this approximate matcher with the separate exact V36 matcher.
    internal fun matchPriorityNormalizedV88(normalized: String): Pair<Int, String>? =
        matchPriorityNormalizedExactV89(normalized, priorities)

    private fun matchPriorityNormalizedExactV89(
        normalized: String,
        rules: List<PriorityRule>
    ): Pair<Int, String>? {
'''

parser = once(parser_original, matcher_original, cache_code + helper_body)

# Only the image bairro-first callback opts into the persistent cache. Its
# existing per-callback raw-string cache and Feu Rosa guard remain intact.
block_start = service_original.index("    private fun readDenseBairroFirst(")
block_end = service_original.index("\n    private fun readDenseFullFallback(", block_start)
block_original = service_original[block_start:block_end]
block = once(
    block_original,
    "                var best: BairroFirstHit? = null\n",
    """                v89PriorityQueries=0
                v89PriorityHits=0
                v89PriorityEntries=0
                var best: BairroFirstHit? = null
""",
)
block = once(
    block,
    "                        RouteParser.matchPriorityNormalizedV88(normalizedV88(rawText)).also { v79Matches[rawText]=it }",
    """                        val lookup=RouteParser.matchPriorityNormalizedCachedV89(normalizedV88(rawText))
                        v89PriorityQueries++
                        if (lookup.hit) v89PriorityHits++
                        v89PriorityEntries=lookup.entries
                        lookup.priority.also { v79Matches[rawText]=it }""",
)
service = (
    service_original[:block_start] + block + service_original[block_end:]
)
service = once(
    service,
    "    private var v79CacheHits=0\n",
    """    private var v79CacheHits=0
    private var v89PriorityQueries=0
    private var v89PriorityHits=0
    private var v89PriorityEntries=0
""",
)
service = once(
    service,
    "        v79CacheHits=0\n",
    """        v79CacheHits=0
        v89PriorityQueries=0
        v89PriorityHits=0
        v89PriorityEntries=0
""",
)
diagnostic = '            appendLine("V88 SAFE | ADPF="+v88HintState+" | target=50ms | parser=EXACT_SHARED_NORMALIZE | OCR=UNCHANGED | fallback=UNCHANGED")\n'
service = once(
    service,
    diagnostic,
    diagnostic
    + '            appendLine("V89 PRIORITY CACHE | scope=IMAGE_MATCH_ONLY | consultas="+v89PriorityQueries+" | cacheHits="+v89PriorityHits+" | entradas="+v89PriorityEntries+" | limite=256 | maxChars=512 | regras=V88_EXACT | pixels=UNCHANGED")\n',
)

# Fail closed if this small patch accidentally touches any recognition setup,
# image crop prefix, cage recovery, normalization or priority configuration.
callback_marker = "            .addOnSuccessListener { text ->"
assert block.split(callback_marker, 1)[0] == block_original.split(callback_marker, 1)[0]
assert service.count("recognizer.process(") == service_original.count("recognizer.process(")
for source in (service_original, service):
    assert source.count("    private fun readDenseCageOnly(") == 1
    assert source.count("    private fun prepareEnhancedFileBitmap(") == 1
assert service[
    service.index("    private fun readDenseCageOnly("):
    service.index("    private fun prepareEnhancedFileBitmap(")
] == service_original[
    service_original.index("    private fun readDenseCageOnly("):
    service_original.index("    private fun prepareEnhancedFileBitmap(")
], "The entire cage OCR/recovery function must remain byte-for-byte unchanged"
for start, end in [
    ("    fun configurePriorities(", "    fun matchPriority("),
    ("    fun normalize(", "    fun extractCage("),
    ("    private fun priorityForNormalizedV36(", "    data class PlainParseDiagV36("),
]:
    assert parser[parser.index(start):parser.index(end)] == parser_original[
        parser_original.index(start):parser_original.index(end)
    ], start
assert helper_body == matcher_body.replace("priorities.forEachIndexed", "rules.forEachIndexed", 1)
assert service.count("RouteParser.matchPriorityNormalizedCachedV89(") == 1

tests = r'''package com.gy.rotarapida

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

class V89PriorityCacheTest {
    private val defaults = listOf(
        "Eurico", "Rosario", "Manoel Plaza", "Mata da Praia",
        "Praia da Baleia", "Morada de Laranjeiras"
    )

    @Before fun before() = configure(defaults)
    @After fun after() = configure(defaults)

    private fun configure(names: List<String>) {
        RouteParser.configurePriorities(names)
        V88PriorityReference.configurePriorities(names)
    }

    private fun check(raw: String): RouteParser.PriorityCacheLookupV89 {
        val normalized = RouteParser.normalize(raw)
        assertEquals("normalization: " + raw, V88PriorityReference.normalize(raw), normalized)
        val expected = V88PriorityReference.matchPriority(raw)
        assertEquals("existing raw path: " + raw, expected, RouteParser.matchPriority(raw))
        assertEquals(
            "existing normalized path: " + raw,
            expected,
            RouteParser.matchPriorityNormalizedV88(normalized)
        )
        val result = RouteParser.matchPriorityNormalizedCachedV89(normalized)
        assertEquals("cached path: " + raw, expected, result.priority)
        assertTrue("bounded entries", result.entries in 0..256)
        return result
    }

    @Test fun positiveAndNegativeResultsAreCached() {
        configure(listOf("Mata da Praia"))
        val first = check("Mata da Praia")
        assertEquals(0 to "Mata da Praia", first.priority)
        assertFalse(first.hit)
        assertTrue(check("MATA DA PRAIA").hit)

        val absent = check("zzzz unrelated 123")
        assertNull(absent.priority)
        assertFalse(absent.hit)
        assertTrue(check("ZZZZ unrelated 123").hit)
        assertNull(check("zzzz unrelated 123").priority)

        assertFalse(check("").hit)
        assertTrue(check("   ").hit)
    }

    @Test fun reorderingAndDisplayNameChangesInvalidateTheSnapshot() {
        val both = "Mata da Praia Eurico"
        configure(listOf("Mata da Praia", "Eurico"))
        assertEquals(0 to "Mata da Praia", check(both).priority)
        assertTrue(check(both).hit)

        configure(listOf("Eurico", "Mata da Praia"))
        val reordered = check(both)
        assertEquals(0 to "Eurico", reordered.priority)
        assertFalse(reordered.hit)

        configure(listOf("Rosario", "Eurico", "Mata da Praia"))
        assertEquals(1 to "Eurico", check(both).priority)
        configure(listOf("  MATA DA PRAIA  ", "Mata da Praia", "Eurico"))
        val renamed = check(both)
        assertEquals(0 to "MATA DA PRAIA", renamed.priority)
        assertFalse(renamed.hit)
    }

    @Test fun additionsAndRemovalsInvalidateCachedMissesAndMatches() {
        configure(listOf("Mata da Praia"))
        assertNull(check("Eurico").priority)
        assertTrue(check("Eurico").hit)
        configure(listOf("Mata da Praia", "Eurico"))
        val added = check("Eurico")
        assertEquals(1 to "Eurico", added.priority)
        assertFalse(added.hit)
        configure(listOf("Mata da Praia"))
        val removed = check("Eurico")
        assertNull(removed.priority)
        assertFalse(removed.hit)
    }

    @Test fun emptyConfigurationIsNoOpAndCallerMutationCannotChangeRules() {
        val external = mutableListOf("Mata da Praia", "Eurico")
        configure(external)
        assertEquals(0 to "Mata da Praia", check("Mata da Praia Eurico").priority)
        external.reverse()
        external.clear()
        external.add("Rosario")
        assertEquals(0 to "Mata da Praia", check("Mata da Praia Eurico").priority)

        configure(listOf("", "  ", "\t\n"))
        assertEquals(0 to "Mata da Praia", check("Mata da Praia Eurico").priority)
        assertTrue(check("Mata da Praia Eurico").hit)
    }

    @Test fun feuRosaProtectionAndUnicodeMatchFrozenV88() {
        configure(listOf("Rosário de Fátima", "Mata da Praia", "Eurico"))
        for (raw in listOf("Feu Rosa", "FEV ROZA", "Feu Rosário", "rosa")) {
            assertNull(raw, check(raw).priority)
            assertTrue(check(raw).hit)
        }
        for (raw in listOf(
            "Rosa rio", "Rosár io", "Rosano", "Rosário de Fátima",
            "ROSARIO", "Mata da Praia", "MATA---DA\tPRAIA",
            "A-26 Mata da Praia", "Ros\u0061\u0301rio de Fa\u0301tima"
        )) {
            check(raw)
            assertTrue(check(raw).hit)
        }

        configure(listOf("Jardim América", "São José", "Feu Rosa", "Rosário"))
        for (raw in listOf(
            "Jardim América", "JARDIM AME\u0301RICA", "Jardim\u00a0América",
            "São José", "SA\u0303O JOSE\u0301", "Feu Rosa", "FEV ROZA",
            "Feu-Rosa", "Rosário", "\u0130", "\ufb01", "\u2003", "😀",
            "!! São  José !!", "SÃO\tJOSÉ", ""
        )) {
            check(raw)
            assertTrue(check(raw).hit)
        }
    }

    @Test fun deterministicMutationsAgreeWithIndependentReference() {
        val configs = listOf(
            defaults,
            listOf("Rosário de Fátima", "Mata da Praia", "Jardim América"),
            listOf("Feu Rosa", "Colina de Laranjeiras", "Valparaiso", "São José"),
            listOf("Mata da Praia", "Mata da Praia", "Praia da Baleia", "Eurico")
        )
        val samples = listOf(
            "Feu Rosa", "Fev Roza", "Rosa rio", "Rosário de Fátima",
            "Mata da Praia", "Morada de Laranjeiras", "Valparaiso",
            "Colina de Laranjeiras", "Eurico", "A-26 Mata da Praia",
            "Jardim América", "rosa", "plaza", "São José", ""
        )
        val random = Random(8901)
        for (names in configs) {
            configure(names)
            for (raw in samples) check(raw)
            repeat(400) {
                val raw = samples[random.nextInt(samples.size)]
                val position = random.nextInt(raw.length + 1)
                val changed = when (random.nextInt(4)) {
                    0 -> raw.substring(0, position) + " " + raw.substring(position)
                    1 -> raw.substring(0, position) + "-" + raw.substring(position)
                    2 -> if (raw.isEmpty()) "" else {
                        val p = random.nextInt(raw.length)
                        raw.removeRange(p, p + 1)
                    }
                    else -> raw.uppercase(java.util.Locale.ROOT)
                }
                check(changed)
            }
        }
    }

    @Test fun lruEvictionAndLongTextBypassNeverChangeResults() {
        configure(listOf("Mata da Praia"))
        assertFalse(check("Mata da Praia").hit)
        assertTrue(check("Mata da Praia").hit)
        assertFalse(check("zzzz absent").hit)
        assertTrue(check("zzzz absent").hit)
        repeat(300) { index ->
            val result = check("zzzz absent " + index)
            assertNull(result.priority)
            assertFalse(result.hit)
        }
        val evictedMatch = check("Mata da Praia")
        assertFalse(evictedMatch.hit)
        assertEquals(0 to "Mata da Praia", evictedMatch.priority)
        assertEquals(256, evictedMatch.entries)
        assertFalse(check("zzzz absent").hit)

        val longText = "x".repeat(513) + " Mata da Praia"
        val firstLong = check(longText)
        val secondLong = check(longText)
        assertFalse(firstLong.hit)
        assertFalse(secondLong.hit)
        assertEquals(0 to "Mata da Praia", firstLong.priority)
        assertEquals(256, secondLong.entries)
        assertTrue(check("Mata da Praia").hit)

        // A hit refreshes recency: retain the frequently reused positive
        // result when a newer negative result forces eviction.
        configure(listOf("Mata da Praia"))
        check("Mata da Praia")
        repeat(255) { index -> check("zzzz cache " + index) }
        assertTrue(check("Mata da Praia").hit)
        check("zzzz newly observed")
        assertTrue(check("Mata da Praia").hit)
        assertFalse(check("zzzz cache 0").hit)
    }

    @Test(timeout = 15000) fun concurrentConfigurationUsesWholeSnapshots() {
        val configurations = listOf(
            listOf("Mata da Praia", "Eurico"),
            listOf("Rosario", "Eurico", "Mata da Praia"),
            listOf("Rosario")
        )
        val raw = "Mata da Praia Eurico"
        val allowed = configurations.map { names ->
            V88PriorityReference.configurePriorities(names)
            V88PriorityReference.matchPriority(raw)
        }.toSet()
        assertEquals(setOf(0 to "Mata da Praia", 1 to "Eurico", null), allowed)
        val normalized = RouteParser.normalize(raw)
        RouteParser.configurePriorities(configurations.first())
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val writer = pool.submit(Callable<Unit> {
                start.await()
                repeat(300) { index ->
                    RouteParser.configurePriorities(configurations[index % configurations.size])
                    if (index % 4 == 0) Thread.yield()
                }
            })
            val readers = List(3) {
                pool.submit(Callable<Unit> {
                    start.await()
                    repeat(800) {
                        val result = RouteParser.matchPriorityNormalizedCachedV89(normalized)
                        assertTrue("result from one complete snapshot", result.priority in allowed)
                        assertTrue(result.entries in 0..256)
                    }
                })
            }
            start.countDown()
            writer.get(10, TimeUnit.SECONDS)
            readers.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            start.countDown()
            pool.shutdownNow()
            assertTrue(pool.awaitTermination(2, TimeUnit.SECONDS))
        }

        // A configuration completed before a new call must invalidate any
        // old positive/negative cache, even after the concurrent workload.
        for (names in configurations) {
            configure(names)
            val first = check(raw)
            assertFalse(first.hit)
            repeat(20) {
                assertEquals(first.priority, check(raw).priority)
                assertTrue(check(raw).hit)
            }
        }
    }
}
'''

test_root = Path("app/src/test/java/com/gy/rotarapida")
reference_path = test_root / "V88PriorityReference.kt"
tests_path = test_root / "V89PriorityCacheTest.kt"
assert not reference_path.exists(), "Refusing to overwrite an existing V88 oracle"
assert not tests_path.exists(), "Refusing to overwrite existing V89 tests"

# All anchors and invariants were checked before any output is written.
test_root.mkdir(parents=True, exist_ok=True)
reference_path.write_text(reference, encoding="utf-8")
tests_path.write_text(tests, encoding="utf-8")
parser_path.write_text(parser, encoding="utf-8")
service_path.write_text(service, encoding="utf-8")
print(
    "V89 image priority cache: 256 entries, 512 chars, negative-result caching, "
    "snapshot invalidation; configurePriorities/OCR/pixels/text path preserved."
)
print("Generated tests: " + str(reference_path) + ", " + str(tests_path))
