package com.ifyou.axonory.ui.common

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R

internal val inset = Modifier.padding(horizontal = 20.dp)

@Composable
internal fun Symbol(id: Int) = Icon(painterResource(id), contentDescription = null)

@Composable
internal fun Heading(title: String) {
    Text(title, inset.padding(vertical = 12.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable
internal fun Notice(text: String) {
    Text(text, inset.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun InboxBar(
    title: String, enabled: Boolean, close: Boolean = false, actions: @Composable () -> Unit = {}, back: () -> Unit
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(back, enabled = enabled) {
            Icon(painterResource(if (close) R.drawable.close else R.drawable.back),
                if (close) "Закрыть" else "Назад")
        }
        Text(title, Modifier.weight(1f).padding(start = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        actions()
    }
}

@Composable
internal fun BoxScope.AddButton(label: String, action: () -> Unit) {
    ExtendedFloatingActionButton(onClick = action,
        modifier = Modifier.align(Alignment.BottomEnd).aboveBar().padding(16.dp).semantics { contentDescription = label },
        containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
        icon = { Symbol(R.drawable.plus) }, text = { Text(label) })
}

/** A menu in a title bar, so that a deletion always takes two steps before its question. */
@Composable
internal fun CardMenu(label: String, enabled: Boolean, reveal: () -> Unit, removable: Boolean = true, delete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }, enabled = enabled) { Icon(painterResource(R.drawable.more), "Действия") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("Показать в файлах") }, {
                open = false
                reveal()
            }, leadingIcon = { Symbol(R.drawable.folder) })
            DropdownMenuItem({ Text(label) }, {
                open = false
                delete()
            }, enabled = removable, leadingIcon = { Symbol(R.drawable.trash) })
        }
    }
}

@Composable
internal fun Options(labels: List<String>, index: Int, enabled: Boolean, select: (Int) -> Unit) {
    if (LocalDensity.current.fontScale > 1.3f) {
        labels.forEachIndexed { i, label ->
            FilterChip(index == i, { select(i) }, { Text(label) }, Modifier.fillMaxWidth(), enabled)
        }
    } else SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, label ->
            SegmentedButton(index == i, { select(i) }, SegmentedButtonDefaults.itemShape(i, labels.size),
                enabled = enabled) { Text(label) }
        }
    }
}

@Composable
internal fun ConfirmLeave(text: String, stay: () -> Unit, leave: () -> Unit) {
    AlertDialog(onDismissRequest = stay, title = { Text("Закрыть без сохранения?") },
        text = { Text(text) },
        confirmButton = { TextButton(leave) { Text("Закрыть") } },
        dismissButton = { TextButton(stay) { Text("Остаться") } })
}
