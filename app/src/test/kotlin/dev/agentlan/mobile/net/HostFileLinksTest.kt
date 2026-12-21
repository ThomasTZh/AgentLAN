package dev.agentlan.mobile.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HostFileLinksTest {

    private fun local(url: String): LocalFileLink =
        (HostFileLinks.classify(url) as HostLinkTarget.LocalFile).link

    @Test
    fun absoluteFilesystemPathsBecomeLocalFileTargets() {
        val target = local("/home/user/Documents/AgentLAN-v1.5-test.apk")
        assertEquals("/home/user/Documents/AgentLAN-v1.5-test.apk", target.hostPath)
        assertEquals("AgentLAN-v1.5-test.apk", target.displayName)
        assertEquals("/home/user/Documents/AgentLAN-v1.5-test.apk", target.rawUrl)
    }

    @Test
    fun encodedSpacesAndUnicodeAreDecodedForTheHostPathAndFilename() {
        val spaces = local("/home/user/My%20Report%20final.pdf")
        assertEquals("/home/user/My Report final.pdf", spaces.hostPath)
        assertEquals("My Report final.pdf", spaces.displayName)

        val unicode = local("/tmp/r%C3%A9sum%C3%A9%20%E2%80%94%20final.pdf")
        assertEquals("/tmp/résumé — final.pdf", unicode.hostPath)
        assertEquals("résumé — final.pdf", unicode.displayName)

        val literalUnicode = local("/tmp/报告 最终.pdf")
        assertEquals("/tmp/报告 最终.pdf", literalUnicode.hostPath)
        assertEquals("报告 最终.pdf", literalUnicode.displayName)
    }

    @Test
    fun fileUrisAreAcceptedAndNormalizedToAnAbsoluteHostPath() {
        val tripleSlash = local("file:///home/user/My%20Report.pdf")
        assertEquals("/home/user/My Report.pdf", tripleSlash.hostPath)
        assertEquals("My Report.pdf", tripleSlash.displayName)

        val localhost = local("file://localhost/home/user/notes/a+b%23c.txt")
        assertEquals("/home/user/notes/a+b#c.txt", localhost.hostPath)
        assertEquals("a+b#c.txt", localhost.displayName)

        val upper = local("FILE:///tmp/Case%20Sensitive.PDF")
        assertEquals("/tmp/Case Sensitive.PDF", upper.hostPath)
    }

    @Test
    fun externalAndPlainTextLinksAreLeftExternal() {
        for (url in listOf(
            "https://example.com/file.pdf",
            "http://192.168.1.10:3083/report.pdf",
            "HTTPS://EXAMPLE.COM/a",
            "mailto:someone@example.com",
            "tel:+123456",
            "report.pdf",
            "home/thomas/report.pdf",
            "./report.pdf",
            "../report.pdf",
            "#section",
            "//server/share/report.pdf",
            "",
            "   ",
        )) {
            assertEquals("$url must stay external", HostLinkTarget.External, HostFileLinks.classify(url))
        }
    }

    @Test
    fun malformedOrInvalidLocalLinksAreHandledAsInvalidLocalNotOpenedExternally() {
        for (url in listOf(
            "file:/home/user/report.pdf",
            "file://server/share/report.pdf",
            "file://",
            "file://localhost",
        )) {
            val result = HostFileLinks.classify(url)
            assertTrue("$url must be invalid-local, was $result", result is HostLinkTarget.InvalidLocal)
        }

        // A syntactically valid file URI for a directory is still handled
        // locally; the host rejects directories with a clear 400 error.
        val root = HostFileLinks.classify("file:///")
        assertTrue(root is HostLinkTarget.LocalFile)
        assertEquals("/", (root as HostLinkTarget.LocalFile).link.hostPath)
        assertEquals("download", root.link.displayName)

        val nul = HostFileLinks.classify("/tmp/bad\u0000name.pdf")
        assertTrue(nul is HostLinkTarget.InvalidLocal)

        val tooLong = HostFileLinks.classify("/" + "a".repeat(5000))
        assertTrue(tooLong is HostLinkTarget.InvalidLocal)
    }

    @Test
    fun localLikeLinksReportWhetherTheyShouldNeverOpenInABrowser() {
        assertTrue(HostFileLinks.classify("/home/a.txt") is HostLinkTarget.LocalFile)
        assertTrue(HostFileLinks.classify("file:///home/a.txt") is HostLinkTarget.LocalFile)
        assertTrue(HostFileLinks.classify("file://host/a") is HostLinkTarget.InvalidLocal)
        assertEquals(HostLinkTarget.External, HostFileLinks.classify("https://example.com/a.txt"))
    }
}
