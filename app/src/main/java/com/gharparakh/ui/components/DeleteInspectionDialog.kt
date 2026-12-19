package com.gharparakh.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.gharparakh.R

/**
 * Asks before an inspection is deleted from this phone. A signed one also loses its report file
 * here, so the text says that copies already shared stay valid.
 */
@Composable
fun DeleteInspectionDialog(flatLabel: String, signed: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.inspection_delete_title, flatLabel)) },
        text = {
            Text(stringResource(if (signed) R.string.inspection_delete_body_signed else R.string.inspection_delete_body))
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.finding_delete_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
