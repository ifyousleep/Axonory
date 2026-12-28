package com.ifyou.axonory.ui.common

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space

@OptIn(ExperimentalMaterial3Api::class)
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
    choose: (T) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = dismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        LazyColumn(contentPadding = PaddingValues(bottom = Space.l)) {
            item(key = "/title", contentType = "heading") { Heading(title) }
            if (options.isEmpty() && create == null) {
                item(key = "/empty", contentType = "empty") { Notice(stringResource(R.string.picker_empty)) }
            }
            items(options, key = { it.toString() }, contentType = { "option" }) { option ->
                ListItem(
                    onClick = {
                        if (option != selected) choose(option)
                        dismiss()
                    },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.semantics { this.selected = option == selected },
                    supportingContent = detail?.let { { Text(it(option)) } },
                    trailingContent = { if (option == selected) AppIcon(R.drawable.check, tint = MaterialTheme.colorScheme.primary) },
                ) { Text(label(option)) }
            }
            if (create != null) {
                item(key = "/create", contentType = "create") {
                    ListItem(
                        onClick = {
                            create()
                            dismiss()
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        leadingContent = { AppIcon(R.drawable.plus, tint = MaterialTheme.colorScheme.primary) },
                    ) { Text(stringResource(R.string.picker_new_project)) }
                }
            }
            if (hint != null) item(key = "/hint", contentType = "hint") { Notice(hint) }
        }
    }
}
