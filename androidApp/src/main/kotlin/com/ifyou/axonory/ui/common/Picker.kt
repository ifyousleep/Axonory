package com.ifyou.axonory.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.bar
import com.ifyou.axonory.designsystem.overlay

/** A small page over the open one. It has a name and the same blocks of rows as every other page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Sheet(title: String, dismiss: () -> Unit, content: LazyListScope.() -> Unit) = ModalBottomSheet(
    onDismissRequest = dismiss,
    containerColor = MaterialTheme.overlay.ground,
    dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outline) },
    sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
) {
    LazyColumn(contentPadding = PaddingValues(bottom = Space.l), verticalArrangement = Arrangement.spacedBy(Space.joint)) {
        item(key = "/title", contentType = "title") {
            Text(title, inset.padding(bottom = Space.m).semantics { heading() }, style = MaterialTheme.typography.bar)
        }
        content()
    }
}

/** One row of a sheet. The chosen one has the colour that a chosen row has everywhere, and a check. */
@Composable
internal fun SheetRow(
    index: Int,
    count: Int,
    title: String,
    onClick: () -> Unit,
    caption: String? = null,
    /** Null for a row that is no choice. */
    chosen: Boolean? = null,
    sign: (@Composable () -> Unit)? = null,
    action: (@Composable RowScope.() -> Unit)? = null,
) = BlockRow(
    index,
    count,
    inset.semantics { if (chosen != null) selected = chosen },
    onClick,
    color = if (chosen == true) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.overlay.card,
    padding = PaddingValues(start = Space.l, end = if (action == null) Space.l else Space.xs, top = Space.s, bottom = Space.s),
    minHeight = 56.dp,
) {
    // The signs differ in width, and the names stand below each other.
    if (sign != null) Box(Modifier.widthIn(min = 28.dp), Alignment.Center) { sign() }
    RowText(title, caption)
    if (chosen == true) AppIcon(R.drawable.check, tint = MaterialTheme.colorScheme.primary)
    action?.invoke(this)
}

@Composable
internal fun <T> Picker(
    title: String,
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    dismiss: () -> Unit,
    hint: String? = null,
    create: (() -> Unit)? = null,
    detail: ((T) -> String)? = null,
    /** What stands for the option elsewhere: the glyph of a status, the plate of a project. */
    sign: (@Composable (T) -> Unit)? = null,
    choose: (T) -> Unit,
) = Sheet(title, dismiss) {
    if (options.isEmpty() && create == null) {
        item(key = "/empty", contentType = "empty") { Notice(stringResource(R.string.picker_empty)) }
    }
    val count = options.size + if (create == null) 0 else 1
    // The place is the key: a project may be called anything, "null" too, and the option for all of them has no name.
    itemsIndexed(options, key = { index, _ -> index }, contentType = { _, _ -> "option" }) { index, option ->
        SheetRow(
            index,
            count,
            label(option),
            {
                if (option != selected) choose(option)
                dismiss()
            },
            detail?.invoke(option),
            option == selected,
            sign?.let { { it(option) } },
        )
    }
    if (create != null) {
        item(key = "/create", contentType = "create") {
            SheetRow(
                count - 1,
                count,
                stringResource(R.string.picker_new_project),
                {
                    create()
                    dismiss()
                },
                sign = { AppIcon(R.drawable.plus, tint = MaterialTheme.colorScheme.primary) },
            )
        }
    }
    if (hint != null) item(key = "/hint", contentType = "hint") { Notice(hint) }
}

/** A project out of a list, with the plates that it has everywhere. */
@Composable
internal fun ProjectPicker(
    title: String,
    projects: List<String>,
    selected: String?,
    dismiss: () -> Unit,
    hint: String? = null,
    create: (() -> Unit)? = null,
    choose: (String) -> Unit,
) = Picker(title, projects, selected, { it }, dismiss, hint, create, sign = { ProjectPlate(it, 28.dp) }, choose = choose)
