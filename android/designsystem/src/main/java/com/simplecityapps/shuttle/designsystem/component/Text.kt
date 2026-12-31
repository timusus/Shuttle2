package com.simplecityapps.shuttle.designsystem.component

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow

/** S2's text: a [style] (the surrounding one, so slot-styled containers like ListItem keep theirs, unless given), in [color] (the surrounding content colour when unspecified). */
@Composable
fun S2Text(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    autoSize: TextAutoSize? = null,
) {
    Text(text, modifier = modifier, color = color, style = style, textAlign = textAlign, maxLines = maxLines, overflow = overflow, autoSize = autoSize)
}
