package dev.agentlan.mobile.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.net.HostFileLinks
import dev.agentlan.mobile.net.HostLinkTarget
import dev.agentlan.mobile.net.LocalFileLink
import dev.agentlan.mobile.ui.theme.AgentLanTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the local-file download dialogs and link interception:
 * - a local file link opens a confirmation dialog showing filename, host path
 *   and Downloads destination; Download confirms and Cancel/dismiss makes no
 *   request (callbacks only);
 * - downloading shows determinate/indeterminate progress and Cancel;
 * - success reports the saved filename/size and Done; failure and unavailable
 *   states explain the problem and offer only Close (no Download action).
 */
@RunWith(AndroidJUnit4::class)
class ChatDownloadUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val reportLink = LocalFileLink(
        hostPath = "/home/user/Documents/My Report final.pdf",
        displayName = "My Report final.pdf",
        rawUrl = "/home/user/Documents/My%20Report%20final.pdf",
    )

    private fun renderDownload(
        download: ChatDownloadUiState?,
        actions: ChatActions = ChatActions(),
    ) {
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                ChatContent(
                    state = ChatFixtures.state(
                        items = listOf(ChatFixtures.assistant(id = "a1", text = "Answer")),
                        download = download,
                    ),
                    actions = actions,
                )
            }
        }
    }

    @Test
    fun confirmationDialogShowsFilenamePathDestinationAndCancelOrDownload() {
        var confirmed = 0
        var cancelled = 0
        var dismissed = 0
        renderDownload(
            download = ChatDownloadUiState(
                link = reportLink,
                displayName = reportLink.displayName,
                path = reportLink.hostPath,
                status = DownloadStatus.CONFIRM,
            ),
            actions = ChatActions(
                onDownloadConfirm = { confirmed++ },
                onDownloadCancel = { cancelled++ },
                onDownloadDismiss = { dismissed++ },
            ),
        )

        rule.onNodeWithTag("download-dialog").assertExists()
        rule.onNodeWithTag("download-title").assertTextEquals("Download file?")
        rule.onNodeWithTag("download-filename").assertTextEquals("My Report final.pdf")
        rule.onNodeWithTag("download-path").assertTextEquals("/home/user/Documents/My Report final.pdf")
        rule.onNodeWithTag("download-destination").assertTextEquals("Save to Downloads")
        rule.onNodeWithTag("download-confirm").assertExists()
        rule.onNodeWithTag("download-cancel").assertExists()

        // Cancel makes no request (only the cancel callback fires).
        rule.onNodeWithTag("download-cancel").performClick()
        assertEquals(0, confirmed)
        assertEquals(1, cancelled)
        assertEquals(0, dismissed)

        rule.onNodeWithTag("download-confirm").performClick()
        assertEquals(1, confirmed)
        assertEquals(1, cancelled)
    }

    @Test
    fun downloadingDialogShowsDeterminateProgressWithCancelAndIndeterminateWithoutLength() {
        var cancelled = 0
        val download = mutableStateOf<ChatDownloadUiState?>(
            ChatDownloadUiState(
                link = reportLink,
                displayName = reportLink.displayName,
                path = reportLink.hostPath,
                status = DownloadStatus.DOWNLOADING,
                bytesDownloaded = 512,
                totalBytes = 1024,
            ),
        )
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.DARK) {
                ChatContent(
                    state = ChatFixtures.state(
                        items = listOf(ChatFixtures.assistant(id = "a1", text = "Answer")),
                        download = download.value,
                    ),
                    actions = ChatActions(onDownloadCancel = { cancelled++ }),
                )
            }
        }
        rule.onNodeWithTag("download-title").assertTextEquals("Downloading…")
        rule.onNodeWithTag("download-progress").assertExists()
        rule.onNodeWithTag("download-progress-text").assertTextEquals("512 B of 1.0 KB")
        rule.onNodeWithTag("download-confirm").assertDoesNotExist()
        rule.onNodeWithTag("download-cancel").assertExists().performClick()
        assertEquals(1, cancelled)

        // No Content-Length: indeterminate progress plus downloaded byte count.
        download.value = download.value!!.copy(bytesDownloaded = 2048, totalBytes = null)
        rule.waitForIdle()
        rule.onNodeWithTag("download-progress").assertExists()
        rule.onNodeWithTag("download-progress-text").assertTextEquals("2.0 KB downloaded")
        rule.onNodeWithTag("download-cancel").assertExists()
    }

    @Test
    fun successDialogReportsSavedFilenameAndSizeWithDoneOnly() {
        var dismissed = 0
        var cancelled = 0
        renderDownload(
            download = ChatDownloadUiState(
                link = reportLink,
                displayName = reportLink.displayName,
                path = reportLink.hostPath,
                status = DownloadStatus.SUCCESS,
                bytesDownloaded = 2048,
                totalBytes = 2048,
                savedName = "My Report final (1).pdf",
                savedSizeBytes = 2048,
            ),
            actions = ChatActions(
                onDownloadDismiss = { dismissed++ },
                onDownloadCancel = { cancelled++ },
            ),
        )
        rule.onNodeWithTag("download-title").assertTextEquals("Download complete")
        rule.onNodeWithTag("download-filename").assertTextEquals("My Report final (1).pdf")
        rule.onNodeWithTag("download-success").assertTextEquals("Saved to Downloads")
        rule.onNodeWithTag("download-size").assertTextEquals("2.0 KB")
        rule.onNodeWithTag("download-done").assertExists().performClick()
        assertEquals(1, dismissed)
        assertEquals(0, cancelled)
        rule.onNodeWithTag("download-confirm").assertDoesNotExist()
        rule.onNodeWithTag("download-cancel").assertDoesNotExist()
    }

    @Test
    fun failedAndUnavailableDialogsExplainTheProblemAndOfferOnlyClose() {
        var dismissed = 0
        val download = mutableStateOf<ChatDownloadUiState?>(
            ChatDownloadUiState(
                link = reportLink,
                displayName = reportLink.displayName,
                path = reportLink.hostPath,
                status = DownloadStatus.FAILED,
                message = "File not found.",
            ),
        )
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                ChatContent(
                    state = ChatFixtures.state(
                        items = listOf(ChatFixtures.assistant(id = "a1", text = "Answer")),
                        download = download.value,
                    ),
                    actions = ChatActions(onDownloadDismiss = { dismissed++ }),
                )
            }
        }
        rule.onNodeWithTag("download-title").assertTextEquals("Download failed")
        rule.onNodeWithTag("download-filename").assertTextEquals("My Report final.pdf")
        rule.onNodeWithTag("download-message").assertTextEquals("File not found.")
        rule.onNodeWithTag("download-confirm").assertDoesNotExist()
        rule.onNodeWithTag("download-cancel").assertDoesNotExist()
        rule.onNodeWithTag("download-close").assertExists().performClick()
        assertEquals(1, dismissed)

        // Unsupported/offline host: no download action, only Close.
        download.value = ChatDownloadUiState(
            link = reportLink,
            displayName = reportLink.displayName,
            path = reportLink.hostPath,
            status = DownloadStatus.UNAVAILABLE,
            message = "This host doesn't support file downloads.",
        )
        rule.waitForIdle()
        rule.onNodeWithTag("download-title").assertTextEquals("Download unavailable")
        rule.onNodeWithTag("download-message").assertTextEquals("This host doesn't support file downloads.")
        rule.onNodeWithTag("download-confirm").assertDoesNotExist()
        rule.onNodeWithTag("download-cancel").assertDoesNotExist()
        rule.onNodeWithTag("download-close").assertExists()
    }

    @Test
    fun tappingALocalFileLinkIsInterceptedAndOpensTheConfirmationDialog() {
        var clicked: String? = null
        var state by mutableStateOf(
            ChatFixtures.state(
                items = listOf(ChatFixtures.assistant(id = "a1", text = "[report.pdf](/home/user/report.pdf)")),
            ),
        )
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT) {
                ChatContent(
                    state = state,
                    actions = ChatActions(
                        onLinkClick = { url ->
                            clicked = url
                            when (val target = HostFileLinks.classify(url)) {
                                is HostLinkTarget.LocalFile -> {
                                    state = state.copy(
                                        download = ChatDownloadUiState(
                                            link = target.link,
                                            displayName = target.link.displayName,
                                            path = target.link.hostPath,
                                            status = DownloadStatus.CONFIRM,
                                        ),
                                    )
                                    true
                                }

                                else -> false
                            }
                        },
                    ),
                )
            }
        }
        rule.onNodeWithText("report.pdf").assertExists().performTouchInput { click() }
        assertEquals("/home/user/report.pdf", clicked)
        rule.onNodeWithTag("download-dialog").assertExists()
        rule.onNodeWithTag("download-title").assertTextEquals("Download file?")
        rule.onNodeWithTag("download-filename").assertTextEquals("report.pdf")
        rule.onNodeWithTag("download-path").assertTextEquals("/home/user/report.pdf")
        rule.onNodeWithTag("download-confirm").assertExists()
        rule.onNodeWithTag("download-cancel").assertExists()
    }
}
