package com.simplecityapps.shuttle.designsystem.component

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplecityapps.shuttle.designsystem.theme.rowMeta

private const val WrapTitleFontScale = 1.3f

/**
 * The `ListItem` every library row shares: title `rowTitle` (`bodyLarge`) on `onSurface`, secondary
 * `rowSubtitle` (`bodyMedium`) on `onSurfaceVariant` (both the M3 defaults), meta `rowMeta`, selection
 * on `secondaryContainer`, and an optional overflow button. The unselected container is
 * transparent, so a row takes the colour of what it sits on: a screen, a sheet or the search view.
 * The text is styled so a row can show spans, such as a search query's matches in bold.
 * [edgeInset] is how far the row sits in from the screen edge (an inset selection container), so its overflow
 * button still lands on the shared keyline ([RowMoreButton]). [expanded] non-null adds a fold chevron: the open
 * state is carried by its direction alone, never by the selection colour.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MediaRow(
    title: AnnotatedString,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: AnnotatedString? = null,
    meta: String? = null,
    leading: (@Composable () -> Unit)? = null,
    supportingLeading: (@Composable RowScope.() -> Unit)? = null,
    titleEmphasis: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    dragHandle: (@Composable () -> Unit)? = null,
    edgeInset: Dp = 0.dp,
    tabularMeta: Boolean = false,
    titleMaxLines: Int? = null,
    expanded: Boolean? = null,
) {
    // Above this the meta (a duration) moves under the title, so the title keeps the width and can wrap.
    val metaBelow = meta != null && LocalDensity.current.fontScale > WrapTitleFontScale
    val secondary = if (metaBelow) {
        buildAnnotatedString {
            append(meta.orEmpty())
            supporting?.let {
                append(" · ")
                append(it)
            }
        }
    } else {
        supporting
    }
    ListItem(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        onLongClick = onLongClick,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = leading,
        supportingContent = secondary?.let {
            {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    supportingLeading?.invoke(this)
                    Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        trailingContent = if ((meta != null && !metaBelow) || onMore != null || dragHandle != null || expanded != null) {
            {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    meta?.takeUnless { metaBelow }?.let {
                        val style = MaterialTheme.typography.rowMeta
                        Text(it, style = if (tabularMeta) style.copy(fontFeatureSettings = "tnum") else style)
                    }
                    expanded?.let {
                        Icon(
                            imageVector = if (it) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    onMore?.let {
                        RowMoreButton(onClick = it, enabled = enabled, edgeInset = edgeInset)
                    }
                    dragHandle?.invoke()
                }
            }
        } else {
            null
        },
    ) {
        Text(
            text = title,
            maxLines = titleMaxLines ?: if (LocalDensity.current.fontScale > WrapTitleFontScale) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            color = if (titleEmphasis) MaterialTheme.colorScheme.primary else Color.Unspecified,
        )
    }
}
