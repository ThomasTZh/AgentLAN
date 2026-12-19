package dev.agentlan.mobile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static guard for the "no plaintext secrets in logs" acceptance rule.
 *
 * The app has exactly one sanitized logging sink: DiscoveryDiagnostics.kt
 * records fixed discovery event tokens, numeric NSD error codes and small
 * counts; host/service names, IP addresses, ports, PINs and cookies are never
 * parameters of its API. Every other main source must stay free of logging and
 * printing, and this guard asserts that the diagnostics API takes no
 * free-form strings.
 */
class SourceSecretsTest {

    private val forbidden = Regex(
        """\b(Log\.[vdiwe]|println\(|printStackTrace\(|System\.out|HttpLoggingInterceptor)""",
    )

    private val allowedDiagnosticsFile = "DiscoveryDiagnostics.kt"

    private fun mainSources(): List<File> {
        val candidates = listOf(File("src/main/kotlin"), File("app/src/main/kotlin"))
        val root = candidates.firstOrNull { it.isDirectory }
            ?: error("main sources not found from ${File(".").absolutePath}")
        return root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    }

    @Test
    fun mainSourcesArePresent() {
        val files = mainSources()
        assertTrue("expected the app sources to be scanned", files.size >= 20)
    }

    @Test
    fun mainSourcesDoNotLogOrPrintSecrets() {
        val hits = mutableListOf<String>()
        for (file in mainSources()) {
            // The single sanitized discovery diagnostics sink is checked below.
            if (file.name == allowedDiagnosticsFile) continue
            file.readLines().forEachIndexed { index, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) return@forEachIndexed
                if (forbidden.containsMatchIn(line)) {
                    hits.add("${file.name}:${index + 1}: ${line.trim()}")
                }
            }
        }
        assertTrue(
            "The app must not log or print request data, headers, bodies or secrets. Offending lines:\n" +
                hits.joinToString("\n"),
            hits.isEmpty(),
        )
    }

    @Test
    fun discoveryDiagnosticsIsTheOnlySanitizedLoggingSink() {
        val diagnostics = mainSources().firstOrNull { it.name == allowedDiagnosticsFile }
        assertNotNull("explicit discovery diagnostics logger must exist", diagnostics)
        val source = diagnostics!!.readText()
        assertTrue("diagnostics must log only its formatted sanitized line", source.contains("Log.i(TAG, line)"))
        assertTrue("diagnostics events must be fixed tokens", source.contains("enum class DiscoveryEvent"))
        val recordSignature = Regex("""fun record\(([^)]*)\)""").find(source)?.groupValues?.get(1) ?: ""
        assertTrue("record() signature must be found", recordSignature.isNotEmpty())
        assertFalse(
            "record() must not accept free-form strings: $recordSignature",
            recordSignature.contains("String"),
        )
        assertFalse("no other Android logging level is allowed", Regex("""Log\.[vdwe]\(""").containsMatchIn(source))
        assertFalse(source.contains("println("))
        assertFalse(source.contains("printStackTrace("))
        assertFalse(source.contains("System.out"))
    }

    @Test
    fun noLoggingLibraryIsOnTheRuntimeClasspath() {
        val sources = mainSources().joinToString("\n") { it.readText() }
        assertTrue(!sources.contains("okhttp3.logging"))
        assertTrue(!sources.contains("HttpLoggingInterceptor"))
    }
}
