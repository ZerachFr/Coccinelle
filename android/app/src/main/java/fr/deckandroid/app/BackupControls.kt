package fr.deckandroid.app

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BackupControls(onRestored: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingImport by remember { mutableStateOf<String?>(null) }

    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(DeckBackup.create(context)) }
                        ?: error("Impossible d'écrire le fichier.")
                }
            }
            result.onSuccess { Toast.makeText(context, "Sauvegarde Coccinelle enregistrée.", Toast.LENGTH_LONG).show() }
                .onFailure { Toast.makeText(context, "Échec de la sauvegarde : ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("Impossible de lire ce fichier.")
                }
            }
            result.onSuccess { pendingImport = it }
                .onFailure { Toast.makeText(context, "Lecture impossible : ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { exportPicker.launch("Coccinelle-sauvegarde.json") }, modifier = androidx.compose.ui.Modifier.weight(1f)) {
            Text("Exporter")
        }
        OutlinedButton(onClick = { importPicker.launch(arrayOf("application/json", "text/json", "text/plain")) }, modifier = androidx.compose.ui.Modifier.weight(1f)) {
            Text("Importer")
        }
    }

    pendingImport?.let { json ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Restaurer la sauvegarde ?") },
            text = { Text("Cette opération remplacera les playlists, destinations et emplacements actuellement enregistrés sur cet appareil.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { DeckBackup.restore(context, json) } }
                        result.onSuccess {
                            onRestored()
                            Toast.makeText(context, "Sauvegarde restaurée.", Toast.LENGTH_LONG).show()
                        }.onFailure {
                            Toast.makeText(context, "Restauration impossible : ${it.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }) { Text("Remplacer les données") }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Annuler") } }
        )
    }
}
