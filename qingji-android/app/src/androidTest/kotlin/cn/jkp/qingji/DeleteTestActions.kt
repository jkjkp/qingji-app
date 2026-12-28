package cn.jkp.qingji

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule

internal fun ComposeTestRule.confirmDeletion() {
    waitUntil(5000) { onAllNodesWithTag("confirmDeletion").fetchSemanticsNodes().isNotEmpty() }
    onNodeWithTag("confirmDeletion").performClick()
}

internal fun ComposeTestRule.awaitUndo() {
    waitUntil(5000) { onAllNodesWithText("撤销").fetchSemanticsNodes().isNotEmpty() }
}
