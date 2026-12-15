package com.nickbevers.iglomusic.ui.settings.phonefolders

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.phone.PhoneMusic
import com.nickbevers.iglomusic.ui.choicetile.ChoiceTile
import com.nickbevers.iglomusic.ui.itemsheet.ItemAction
import com.nickbevers.iglomusic.ui.itemsheet.ItemSheet
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun rememberFolderPicker(music: PhoneMusic): () -> Unit {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) music.scan(add = uri)
    }
    return { picker.launch(null) }
}

@Composable
internal fun PhoneFolders(music: PhoneMusic) {
    val add = rememberFolderPicker(music)
    val folders by music.folders.collectAsStateWithLifecycle()
    val scanning by music.scanning.collectAsStateWithLifecycle()
    val failed by music.failed.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<String?>(null) }
    for (folder in folders) {
        val name = DocumentsContract.getTreeDocumentId(Uri.parse(folder.tree)).substringAfter(':').ifBlank { folder.tree }
        val count = pluralStringResource(R.plurals.phone_count, folder.count, folder.count)
        TextButton(onClick = { selected = folder.tree }) {
            Text(name, Modifier.weight(1f))
            Text(count)
        }
        if (folder.lost) Text(stringResource(R.string.phone_lost))
        if (folder.failed) Text(stringResource(R.string.phone_error))
        if (selected == folder.tree) {
            ItemSheet(name, { selected = null }, count, tiles = listOf(
                ItemAction(R.string.phone_remove, R.drawable.ic_sheet_delete, destructive = true) {
                    music.scan(remove = folder.tree)
                },
            ))
        }
    }
    if (failed) Text(stringResource(R.string.phone_error))
    if (scanning) Text(stringResource(R.string.phone_scanning))
    Row(horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md)) {
        ChoiceTile(R.drawable.ic_add, R.string.phone_add, add, Modifier.weight(1f))
        ChoiceTile(R.drawable.ic_remote_retry, R.string.phone_scan, { music.scan() }, Modifier.weight(1f),
            enabled = folders.isNotEmpty() && !scanning)
    }
}
