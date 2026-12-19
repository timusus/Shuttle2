package com.simplecityapps.shuttle.ui.common

import androidx.compose.ui.semantics.CustomAccessibilityAction

/**
 * Move up, down and to the top for the row at [index] of a list ending at [lastIndex], as alternatives to dragging it.
 * Each is offered only where the row can go that way; [moveTo] receives the row's index in the list once moved.
 */
internal fun moveActions(
    index: Int,
    lastIndex: Int,
    moveUp: String,
    moveDown: String,
    moveToTop: String,
    moveTo: (targetIndex: Int) -> Unit,
): List<CustomAccessibilityAction> {
    if (index < 0 || index > lastIndex) return emptyList()
    return buildList {
        if (index > 0) {
            add(
                CustomAccessibilityAction(moveUp) {
                    moveTo(index - 1)
                    true
                },
            )
        }
        if (index < lastIndex) {
            add(
                CustomAccessibilityAction(moveDown) {
                    moveTo(index + 1)
                    true
                },
            )
        }
        if (index > 0) {
            add(
                CustomAccessibilityAction(moveToTop) {
                    moveTo(0)
                    true
                },
            )
        }
    }
}
