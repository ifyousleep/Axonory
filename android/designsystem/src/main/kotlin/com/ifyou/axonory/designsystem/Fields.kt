package com.ifyou.axonory.designsystem

import android.content.res.Configuration
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/**
 * One line of a form. The fill shows the field, and a ring shows the focus or a mistake.
 * [hint] stands below the field. With [isError] it says what is wrong, and TalkBack reads it when it appears.
 */
@Composable
public fun Field(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    hint: String? = null,
    isError: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
): Unit = FieldFrame(hint, isError) { frame, supporting, source, shape, colors ->
    TextField(
        value,
        onValueChange,
        modifier.fillMaxWidth().then(frame),
        enabled = enabled,
        readOnly = readOnly,
        label = { Text(label) },
        supportingText = supporting,
        isError = isError,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = true,
        interactionSource = source,
        shape = shape,
        colors = colors,
    )
}

/** The same field for a caller that keeps the selection as well. */
@Composable
public fun Field(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    hint: String? = null,
    isError: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
): Unit = FieldFrame(hint, isError) { frame, supporting, source, shape, colors ->
    TextField(
        value,
        onValueChange,
        modifier.fillMaxWidth().then(frame),
        enabled = enabled,
        readOnly = readOnly,
        label = { Text(label) },
        supportingText = supporting,
        isError = isError,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = true,
        interactionSource = source,
        shape = shape,
        colors = colors,
    )
}

@Composable
private fun Hint(text: String, isError: Boolean, modifier: Modifier) =
    Text(text, if (isError) modifier.semantics { liveRegion = LiveRegionMode.Polite } else modifier)

/** What both fields share: the fill without a line under it, and the ring around it. */
@Composable
private fun FieldFrame(
    hint: String?,
    isError: Boolean,
    content: @Composable (Modifier, (@Composable () -> Unit)?, MutableInteractionSource, Shape, TextFieldColors) -> Unit,
) {
    val shape = MaterialTheme.shapes.medium
    val fill = MaterialTheme.colorScheme.surfaceContainerLow
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val ring = when {
        isError -> MaterialTheme.colorScheme.error
        focused -> MaterialTheme.colorScheme.primary
        else -> Color.Transparent
    }
    val colors = TextFieldDefaults.colors(
        focusedContainerColor = fill,
        unfocusedContainerColor = fill,
        disabledContainerColor = fill,
        errorContainerColor = fill,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        disabledIndicatorColor = Color.Transparent,
        errorIndicatorColor = Color.Transparent,
    )
    var hintHeight by remember { mutableIntStateOf(0) }
    val supporting: (@Composable () -> Unit)? = hint?.let {
        { Hint(it, isError, Modifier.onSizeChanged { size -> hintHeight = size.height }) }
    }
    content(Modifier.fieldRing(ring, shape) { if (hint == null) 0 else hintHeight }, supporting, source, shape, colors)
}

/** The hint lies below the fill and outside the ring. The fill grows with the letters, so the ring is as high as all but the hint. */
private fun Modifier.fieldRing(color: Color, shape: Shape, hintHeight: () -> Int) = drawWithContent {
    drawContent()
    if (color.isSpecified && color != Color.Transparent) {
        val width = 2.dp.toPx()
        val hint = hintHeight()
        val height = size.height - if (hint == 0) 0f else hint + HINT_GAP.toPx()
        val inner = Size(size.width - width, height - width)
        translate(width / 2, width / 2) {
            drawOutline(shape.createOutline(inner, layoutDirection, this), color, style = Stroke(width))
        }
    }
}

/** What Material leaves between a field and its hint. */
private val HINT_GAP = 4.dp

/** A field whose value is chosen elsewhere: in a sheet or on another page. */
@Composable
public fun ChoiceField(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** A bar has the colour of a field, so a field on a bar needs another one. */
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    leading: (@Composable () -> Unit)? = null,
    trailing: @Composable () -> Unit,
) {
    val content = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else DISABLED)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else DISABLED)
    Surface(onClick, modifier.semantics { role = Role.Button }, enabled, MaterialTheme.shapes.medium, color, content) {
        Row(
            Modifier.heightIn(min = TextFieldDefaults.MinHeight).padding(horizontal = Space.l, vertical = Space.s),
            horizontalArrangement = Arrangement.spacedBy(Space.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f)) {
                Text(label, color = quiet, style = MaterialTheme.typography.bodySmall)
                Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            }
            trailing()
        }
    }
}

/** The dimming of Material for what cannot be used now. */
private const val DISABLED = 0.38f

@Preview(name = "Light", showBackground = true)
@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
internal fun FieldsPreview() {
    AxonoryTheme {
        Surface {
            Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                Field("Call the nursery", {}, "Title")
                Field("Call: the nursery", {}, "File name", hint = "The name has a symbol that files cannot have", isError = true)
                ChoiceField("Project", "Garden", {}, leading = { ProjectPlate("Garden", key = 1) }) { Text("›") }
            }
        }
    }
}
