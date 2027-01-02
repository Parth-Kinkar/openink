package io.github.parthkinkar.openink.ui

import android.content.Context
import android.content.Intent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** As many pictures as can be inserted at once. */
internal const val MAX_PICTURES = 20

/** Android's photo picker for several pictures, which shows 1, 2, 3… on them as they're tapped: that's their order here. */
internal class PickPictures : ActivityResultContracts.PickMultipleVisualMedia(MAX_PICTURES) {
    // MediaStore.EXTRA_PICK_IMAGES_IN_ORDER; pickers that don't know it show ticks.
    override fun createIntent(context: Context, input: PickVisualMediaRequest): Intent =
        super.createIntent(context, input).putExtra("android.provider.extra.PICK_IMAGES_IN_ORDER", true)
}

/** Asked when several pictures were picked in a page notebook: together, or each on its own new page. */
@Composable
internal fun PicturesWhereDialog(count: Int, onInsert: (onePerPage: Boolean) -> Unit, onCancel: () -> Unit) {
    var perPage by rememberSaveable { mutableStateOf(false) }
    OiDialog(onDismiss = onCancel, width = 460.dp) {
        DlgTitle("Insert $count pictures")
        DlgRadioCard("All on this page", "Side by side, in the part of the page you see.", selected = !perPage) { perPage = false }
        DlgRadioCard("One per page", "$count new pages after this one, each with a large picture.", selected = perPage) { perPage = true }
        DlgActions(start = { DlgButton("Cancel", onCancel, DlgKind.Quiet) }) {
            DlgButton("Insert", { onInsert(perPage) }, DlgKind.Primary)
        }
    }
}

/** While pictures are copied into the notebook. */
@Composable
internal fun PicturesBusy(text: String) {
    Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) { DlgBusyCard(text) }
}
