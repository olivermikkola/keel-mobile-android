package com.keelmobile.android.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.keelmobile.android.data.SavedCarousel
import com.keelmobile.harness.CarouselScript
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CarouselsScreen(state: KeelUiState, controller: KeelController) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val selected = state.carousels.firstOrNull { it.id == state.carouselSelection }
    val busy = state.carouselProgress != null
    var brief by rememberSaveable { mutableStateOf("") }
    var photos by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmRemove by rememberSaveable(selected?.id) { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(CarouselScript.MAX_PHOTOS)
    ) { selection ->
        if (selection.isNotEmpty()) {
            photos = ArrayList(selection.take(CarouselScript.MAX_PHOTOS).map(Uri::toString))
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.imePadding()) {
            TopAppBar(
                title = { Text("Carousels") },
                navigationIcon = {
                    IconButton(onClick = {
                        if (selected == null) controller.navigate(KeelRoute.CHAT) else controller.selectCarousel(null)
                    }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                }
            )
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                (error ?: state.carouselError)?.let {
                    item { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                if (selected == null) {
                    item {
                        Text("Turn up to six photos into a set of slides using your local model.")
                        OutlinedTextField(
                            value = brief, onValueChange = { brief = it.take(CarouselScript.MAX_BRIEF) },
                            label = { Text("What is the carousel about?") }, minLines = 3,
                            enabled = !busy, modifier = Modifier.fillMaxWidth()
                        )
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(enabled = !busy, onClick = {
                                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }) { Text(if (photos.isEmpty()) "Choose photos" else "${photos.size} photos selected") }
                            if (!busy) {
                                Button(enabled = photos.isNotEmpty() && brief.isNotBlank() && !state.isGenerating && !state.isStudioRunning, onClick = {
                                    error = null
                                    focus.clearFocus()
                                    controller.createCarousel(context.applicationContext, brief, photos.map(Uri::parse))
                                }) { Text("Make carousel") }
                            } else {
                                TextButton(onClick = controller::stopCarousel) { Text("Stop") }
                            }
                        }
                        state.carouselProgress?.let { Text(it) }
                    }
                    if (state.carousels.isNotEmpty()) {
                        item { Text("Saved carousels", style = MaterialTheme.typography.titleMedium) }
                        items(state.carousels, key = { it.id }) { saved ->
                            TextButton(onClick = { error = null; controller.selectCarousel(saved.id) }) {
                                Text(saved.title)
                            }
                        }
                    }
                } else {
                    item { CarouselPreview(selected, controller) }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                error = try {
                                    shareSlides(context, selected.slides.indices.mapNotNull { controller.carouselFile(selected, it) })
                                    null
                                } catch (_: Exception) {
                                    "Could not share these slides."
                                }
                            }) { Text("Share PNGs") }
                            TextButton(onClick = { confirmRemove = true }) { Text("Delete") }
                        }
                    }
                }
            }
        }
    }

    if (confirmRemove && selected != null) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Delete carousel?") },
            text = { Text("Keel will remove the saved slides for this carousel.") },
            confirmButton = {
                TextButton(onClick = {
                    controller.deleteCarousel(selected.id)
                    confirmRemove = false
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun CarouselPreview(item: SavedCarousel, controller: KeelController) {
    val pager = rememberPagerState { item.slides.size }
    Text(item.title, style = MaterialTheme.typography.titleMedium)
    HorizontalPager(pager, Modifier.fillMaxWidth().aspectRatio(4f / 5f)) { page ->
        val file = controller.carouselFile(item, page)
        val bitmap by produceState<Bitmap?>(null, file) {
            value = withContext(Dispatchers.IO) {
                file?.let { BitmapFactory.decodeFile(it.absolutePath) }
            }
        }
        bitmap?.let {
            Image(bitmap = it.asImageBitmap(), contentDescription = item.slides[page].headline, modifier = Modifier.fillMaxSize())
        }
    }
    Text("Slide ${pager.currentPage + 1} of ${item.slides.size}")
}

private fun shareSlides(context: Context, files: List<File>) {
    require(files.isNotEmpty() && files.all(File::isFile))
    val uris = ArrayList(files.map { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it) })
    val data = ClipData.newUri(context.contentResolver, "Carousel slides", uris.first())
    uris.drop(1).forEach { data.addItem(ClipData.Item(it)) }
    val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = "image/png"
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        clipData = data
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share carousel"))
}
