package com.waghitech.docapp.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.waghitech.docapp.R
import com.waghitech.docapp.core.CacheSizer
import com.waghitech.docapp.core.DocEngine
import com.waghitech.docapp.core.PdfRenderHelper
import com.waghitech.docapp.core.UriFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import uniffi.docsuite_ffi.CancelHandle

@Composable
fun ViewerScreen(
    workFile: File,
    mime: String,
    displayName: String,
    engine: DocEngine,
    onVisiblePage: (Int) -> Unit,
) {
    when {
        UriFiles.isImage(mime) -> ImageViewer(workFile)
        UriFiles.isWord(mime, displayName) || UriFiles.isOdt(mime, displayName) ->
            OfficePreviewViewer(workFile, mime, displayName, engine, onVisiblePage)
        else -> PdfViewer(workFile, onVisiblePage)
    }
}

@Composable
private fun ImageViewer(file: File) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    val bitmap = remember(file) { BitmapFactory.decodeFile(file.absolutePath) }
    val transformState =
        rememberTransformableState { zoom, pan, _ ->
            scale = (scale * zoom).coerceIn(1f, 6f)
            offsetX += pan.x
            offsetY += pan.y
        }
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .transformable(transformState),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier =
                    Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                    },
                contentScale = ContentScale.Fit,
            )
        } else {
            Text(
                text = stringResource(R.string.image_decode_failed),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(24.dp),
            )
        }
    }
}

@Composable
private fun OfficePreviewViewer(
    workFile: File,
    mime: String,
    displayName: String,
    engine: DocEngine,
    onVisiblePage: (Int) -> Unit,
) {
    val context = LocalContext.current
    var previewPdf by remember { mutableStateOf<File?>(null) }
    var converting by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(workFile) {
        converting = true
        error = null
        previewPdf = null
        val out = File(context.cacheDir, "preview-${System.currentTimeMillis()}.pdf")
        val result =
            withContext(Dispatchers.IO) {
                val cancel = CancelHandle()
                if (UriFiles.isWord(mime, displayName)) {
                    engine.docxToPdf(workFile.absolutePath, out.absolutePath, cancel, null)
                } else {
                    engine.odtToPdf(workFile.absolutePath, out.absolutePath, cancel, null)
                }
            }
        converting = false
        result
            .onSuccess { previewPdf = out }
            .onFailure {
                out.delete()
                error = it.message ?: context.getString(R.string.preview_failed)
            }
    }

    DisposableEffect(previewPdf) {
        onDispose { previewPdf?.delete() }
    }

    when {
        converting ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(0.6f))
                    Text(
                        stringResource(R.string.preparing_preview),
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
            }
        error != null ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = error ?: stringResource(R.string.preview_failed),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(24.dp),
                )
            }
        previewPdf != null -> PdfViewer(previewPdf!!, onVisiblePage)
    }
}

@Composable
private fun PdfViewer(
    file: File,
    onVisiblePage: (Int) -> Unit,
) {
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val widthPx = with(LocalDensity.current) { screenWidthDp.dp.roundToPx() }
    val context = LocalContext.current
    val cacheBytes = remember { CacheSizer.bitmapCacheMaxBytes(context) }
    val helperResult = remember(file) { runCatching { PdfRenderHelper(file, cacheBytes) } }
    val helper = helperResult.getOrNull()

    if (helper == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text =
                    helperResult.exceptionOrNull()?.message
                        ?: stringResource(R.string.pdf_open_failed),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(24.dp),
            )
        }
        return
    }

    DisposableEffect(helper) {
        onDispose { helper.close() }
    }
    val bitmaps = remember { mutableStateMapOf<Int, android.graphics.Bitmap>() }
    val pageErrors = remember { mutableStateMapOf<Int, String>() }
    var loading by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(listState.firstVisibleItemIndex) {
        val page = listState.firstVisibleItemIndex + 1
        onVisiblePage(page)
    }
    Column(modifier = Modifier.fillMaxSize()) {
        if (loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            itemsIndexed((0 until helper.pageCount).toList(), key = { i, _ -> i }) { index, _ ->
                var scale by remember(index) { mutableFloatStateOf(1f) }
                val transformState =
                    rememberTransformableState { zoom, _, _ ->
                        scale = (scale * zoom).coerceIn(1f, 4f)
                    }
                LaunchedEffect(index, widthPx, scale) {
                    loading = true
                    try {
                        val bmp =
                            withContext(Dispatchers.Default) {
                                helper.renderPage(index, widthPx, scale)
                            }
                        bitmaps[index] = bmp
                        pageErrors.remove(index)
                    } catch (e: Exception) {
                        pageErrors[index] = e.message ?: context.getString(R.string.page_render_failed)
                        bitmaps.remove(index)
                    } finally {
                        loading = false
                    }
                }
                val bmp = bitmaps[index]
                val pageErr = pageErrors[index]
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                            .transformable(transformState),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        bmp != null ->
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.fillMaxWidth(),
                                contentScale = ContentScale.FillWidth,
                            )
                        pageErr != null ->
                            Text(
                                pageErr,
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(16.dp),
                            )
                        else ->
                            Text(
                                stringResource(R.string.working),
                                style = MaterialTheme.typography.bodySmall,
                            )
                    }
                }
            }
        }
    }
}