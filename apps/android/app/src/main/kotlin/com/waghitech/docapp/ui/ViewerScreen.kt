package com.waghitech.docapp.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.waghitech.docapp.R
import com.waghitech.docapp.core.CacheSizer
import com.waghitech.docapp.core.DocEngine
import com.waghitech.docapp.core.PdfRenderHelper
import com.waghitech.docapp.core.UriFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
        else -> PdfViewer(workFile, engine, onVisiblePage)
    }
}

private const val MAX_IMAGE_DIMENSION = 2048

private fun decodeImageBitmap(file: File): Bitmap? {
    val path = file.absolutePath
    val bounds =
        BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        return null
    }
    val options =
        BitmapFactory.Options().apply {
            inJustDecodeBounds = false
            inSampleSize = imageSampleSize(bounds.outWidth, bounds.outHeight, MAX_IMAGE_DIMENSION)
        }
    val decoded = BitmapFactory.decodeFile(path, options) ?: return null
    return applyExifOrientation(decoded, path)
}

private fun imageSampleSize(width: Int, height: Int, maxDim: Int): Int {
    var sample = 1
    var w = width
    var h = height
    while (w / sample > maxDim || h / sample > maxDim) {
        sample *= 2
    }
    return sample.coerceAtLeast(1)
}

private fun applyExifOrientation(bitmap: Bitmap, path: String): Bitmap {
    val exif =
        try {
            ExifInterface(path)
        } catch (_: Exception) {
            return bitmap
        }
    val orientation =
        exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    if (orientation == ExifInterface.ORIENTATION_NORMAL) {
        return bitmap
    }
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        else -> return bitmap
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

@Composable
private fun ImageViewer(file: File) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var bitmap by remember(file) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(file) { mutableStateOf(true) }
    var decodeFailed by remember(file) { mutableStateOf(false) }
    LaunchedEffect(file) {
        loading = true
        decodeFailed = false
        bitmap = null
        val decoded =
            withContext(Dispatchers.IO) {
                decodeImageBitmap(file)
            }
        loading = false
        if (decoded == null) {
            decodeFailed = true
        } else {
            bitmap = decoded
        }
    }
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
        when {
            loading ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(0.6f))
                    Text(
                        stringResource(R.string.working),
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
            decodeFailed ->
                Text(
                    text = stringResource(R.string.image_decode_failed),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(24.dp),
                )
            else -> {
                val bmp = bitmap
                if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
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
                }
            }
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
        else -> {
            val pdf = previewPdf
            if (pdf != null) {
                PdfViewer(pdf, engine, onVisiblePage)
            }
        }
    }
}

@Composable
private fun PdfViewer(
    file: File,
    engine: DocEngine,
    onVisiblePage: (Int) -> Unit,
) {
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val widthPx = with(LocalDensity.current) { screenWidthDp.dp.roundToPx() }
    val context = LocalContext.current
    val cacheBytes = remember { CacheSizer.bitmapCacheMaxBytes(context) }
    var viewFile by remember(file) { mutableStateOf(file) }
    var unlockedCache by remember(file) { mutableStateOf<File?>(null) }
    var needsPassword by remember(file) { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var unlockError by remember { mutableStateOf<String?>(null) }
    var unlocking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val helperResult = remember(viewFile) { runCatching { PdfRenderHelper(viewFile, cacheBytes) } }
    val loadError = helperResult.exceptionOrNull()

    LaunchedEffect(loadError, viewFile) {
        needsPassword = loadError is SecurityException
    }

    DisposableEffect(unlockedCache) {
        onDispose { unlockedCache?.delete() }
    }

    if (needsPassword && helperResult.isFailure) {
        val transformation =
            if (passwordVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.pdf_password_protected_title),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.pdf_password_protected_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        unlockError = null
                    },
                    label = { Text(stringResource(R.string.pdf_password)) },
                    visualTransformation = transformation,
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector =
                                    if (passwordVisible) {
                                        Icons.Outlined.VisibilityOff
                                    } else {
                                        Icons.Outlined.Visibility
                                    },
                                contentDescription =
                                    stringResource(
                                        if (passwordVisible) {
                                            R.string.hide_password
                                        } else {
                                            R.string.show_password
                                        },
                                    ),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                unlockError?.let { msg ->
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Button(
                    onClick = {
                        if (password.isBlank() || unlocking) {
                            return@Button
                        }
                        unlocking = true
                        unlockError = null
                        val attempt = password
                        scope.launch {
                            val out = File(context.cacheDir, "viewer-unlock-${System.nanoTime()}.pdf")
                            val result =
                                withContext(Dispatchers.IO) {
                                    engine.unlockPdf(file.absolutePath, out.absolutePath, attempt)
                                }
                            unlocking = false
                            result
                                .onSuccess {
                                    unlockedCache = out
                                    viewFile = out
                                    needsPassword = false
                                    password = ""
                                }
                                .onFailure { err ->
                                    out.delete()
                                    val msg = err.message.orEmpty().lowercase()
                                    unlockError =
                                        if (msg.contains("incorrect")) {
                                            context.getString(R.string.pdf_wrong_password)
                                        } else {
                                            err.message
                                                ?: context.getString(R.string.pdf_open_failed)
                                        }
                                }
                        }
                    },
                    enabled = password.isNotBlank() && !unlocking,
                    modifier = Modifier.padding(top = 16.dp),
                ) {
                    Text(
                        if (unlocking) {
                            stringResource(R.string.working)
                        } else {
                            stringResource(R.string.unlock)
                        },
                    )
                }
            }
        }
        return
    }

    val helper = helperResult.getOrNull()

    if (helper == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = loadError?.message ?: stringResource(R.string.pdf_open_failed),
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
    val bitmaps = remember(viewFile) { mutableStateMapOf<Int, Bitmap>() }
    val pageErrors = remember(viewFile) { mutableStateMapOf<Int, String>() }
    var loadingPages by remember(viewFile) { mutableStateOf(setOf<Int>()) }
    val listState = rememberLazyListState()
    LaunchedEffect(listState.firstVisibleItemIndex) {
        val page = listState.firstVisibleItemIndex + 1
        onVisiblePage(page)
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            itemsIndexed((0 until helper.pageCount).toList(), key = { i, _ -> i }) { index, _ ->
                var scale by remember(index) { mutableFloatStateOf(1f) }
                val transformState =
                    rememberTransformableState { zoom, _, _ ->
                        scale = (scale * zoom).coerceIn(1f, 4f)
                    }
                LaunchedEffect(index, widthPx, scale) {
                    loadingPages = loadingPages + index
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
                        loadingPages = loadingPages - index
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
                        loadingPages.contains(index) ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(0.5f))
                            }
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