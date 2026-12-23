package com.nickbevers.iglomusic.ui.librarydelete

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryDeleteResult
import com.nickbevers.iglomusic.library.LibraryDeletes
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.ui.confirmationsheet.ConfirmationSheet
import com.nickbevers.iglomusic.ui.itemsheet.ItemAction
import com.nickbevers.iglomusic.ui.playlists.playlistdialogerror.PlaylistDialogError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The destructive sheet action. Empty when [available] is false. */
internal fun libraryDeleteActions(available: Boolean, onDelete: () -> Unit): List<ItemAction> =
    if (!available) emptyList()
    else listOf(ItemAction(R.string.library_delete, R.drawable.ic_sheet_delete, destructive = true, run = onDelete))

/** The message for a failed delete, or null when every file is gone. */
@StringRes
internal fun LibraryDeleteResult.failure(): Int? = message.takeUnless { this == LibraryDeleteResult.DONE }

@Composable
internal fun rememberLibraryDeletes(): LibraryDeletes =
    (LocalContext.current.applicationContext as IgloMusicApplication).libraryDeletes

/**
 * Asks before a delete from the library, and stays open while it runs.
 * A failure shows in the sheet. Success closes it; the frame says so.
 */
@Composable
internal fun LibraryDeleteSheet(
    @StringRes title: Int,
    message: String,
    description: String,
    onDismiss: () -> Unit,
    delete: suspend () -> LibraryDeleteResult,
    onDeleted: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    ConfirmationSheet(
        title = title,
        message = message,
        label = R.string.library_delete,
        description = description,
        onDismiss = { if (!busy) onDismiss() },
        onConfirm = {
            if (!busy) {
                busy = true
                error = null
                scope.launch {
                    val failure = try {
                        delete().failure()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failed: LibraryError) {
                        failed.stringRes()
                    } catch (_: Exception) {
                        R.string.library_delete_error
                    }
                    busy = false
                    if (failure == null) {
                        onDismiss()
                        onDeleted()
                    } else {
                        error = failure
                    }
                }
            }
        },
        busy = busy,
        error = error?.let { message -> { PlaylistDialogError(message) } },
    )
}
