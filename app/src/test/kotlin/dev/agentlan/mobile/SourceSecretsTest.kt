package dev.agentlan.mobile

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static guard for the "no plaintext secrets in logs" acceptance rule. The app
 * currently performs no logging or printing at all: the PIN and session cookie
 * only travel through AgentLanHttp/AgentLanSocket and live in memory, and the
 * PIN is sealed by PinVault before it touches storage. If a future change needs
 * diagnostics, add an explicit redacting logger and update this guard rather
 * than printing requests, headers, bodies or secrets.
 */
class SourceSecretsTest {

    private val forbidden = Regex(
        """\b(Log\.[vdiwe]|println\(|printStackTrace\(|System\.out|HttpLoggingInterceptor)""",
    )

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
    fun noLoggingLibraryIsOnTheRuntimeClasspath() {
        val sources = mainSources().joinToString("\n") { it.readText() }
        assertTrue(!sources.contains("okhttp3.logging"))
        assertTrue(!sources.contains("HttpLoggingInterceptor"))
    }
}
