package com.waghitech.docapp.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.waghitech.docapp.R
import com.waghitech.docapp.core.ScanBitmapProcessor
import com.waghitech.docapp.core.ScanPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun CameraOcrScreen(
    pages: List<ScanPage>,
    selectedIndex: Int,
    onSelectPage: (Int) -> Unit,
    onAddPageCamera: () -> Unit,
    onAddPageFromGallery: () -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onDeletePage: () -> Unit,
    cropEnabled: Boolean,
    onCropEnabled: (Boolean) -> Unit,
    handwriting: Boolean,
    onHandwriting: (Boolean) -> Unit,
    onRotate: () -> Unit,
    onResetCrop: () -> Unit,
    onCropEdgeDrag: (ScanBitmapProcessor.CropEdge, Float) -> Unit,
    ocrText: String,
    onOcrTextChange: (String) -> Unit,
    showEmptyHint: Boolean,
    extracting: Boolean,
    onExtract: () -> Unit,
    onSaveSearchablePdf: () -> Unit,
    onStartOver: () -> Unit,
    onCopied: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val page = pages.getOrNull(selectedIndex)
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            pages.forEachIndexed { index, p ->
                PageThumb(
                    page = p,
                    selected = index == selectedIndex,
                    label = "${index + 1}",
                    onClick = { onSelectPage(index) },
                )
            }
            IconButton(onClick = onAddPageCamera, modifier = Modifier.testTag("camera_ocr_add_camera")) {
                Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.scan_add_page))
            }
            IconButton(onClick = onAddPageFromGallery, modifier = Modifier.testTag("camera_ocr_add_gallery")) {
                Icon(Icons.Outlined.Image, contentDescription = stringResource(R.string.camera_ocr_add_images))
            }
        }
        if (page != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = onRotate, modifier = Modifier.testTag("camera_ocr_rotate")) {
                    Icon(Icons.Outlined.RotateRight, contentDescription = stringResource(R.string.scan_rotate))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.camera_ocr_crop), modifier = Modifier.padding(end = 4.dp))
                    Switch(checked = cropEnabled, onCheckedChange = onCropEnabled)
                }
                if (cropEnabled) {
                    TextButton(onClick = onResetCrop) {
                        Text(stringResource(R.string.scan_reset_crop))
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                IconButton(onClick = onMoveLeft, enabled = selectedIndex > 0) {
                    Icon(Icons.Outlined.ChevronLeft, contentDescription = stringResource(R.string.scan_move_left))
                }
                IconButton(onClick = onDeletePage, enabled = pages.size > 1) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(R.string.scan_delete_page))
                }
                IconButton(onClick = onMoveRight, enabled = selectedIndex < pages.lastIndex) {
                    Icon(Icons.Outlined.ChevronRight, contentDescription = stringResource(R.string.scan_move_right))
                }
            }
            if (cropEnabled) {
                ScanPageEditPreview(
                    page = page,
                    modifier = Modifier.fillMaxWidth().height(240.dp).padding(horizontal = 8.dp),
                    onCropEdgeDrag = onCropEdgeDrag,
                )
            } else {
                CameraOcrPreview(
                    page = page,
                    modifier = Modifier.fillMaxWidth().height(240.dp).padding(horizontal = 8.dp),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = handwriting, onCheckedChange = onHandwriting)
            Text(stringResource(R.string.handwriting_ocr))
        }
        Button(
            onClick = onExtract,
            enabled = pages.isNotEmpty() && !extracting,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("camera_ocr_extract"),
        ) {
            Text(
                if (extracting) {
                    stringResource(R.string.working)
                } else {
                    stringResource(R.string.extract_text)
                },
            )
        }
        OutlinedButton(
            onClick = onSaveSearchablePdf,
            enabled = pages.isNotEmpty() && !extracting,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .testTag("camera_ocr_searchable_pdf"),
        ) {
            Text(stringResource(R.string.camera_ocr_save_searchable_pdf))
        }
        if (showEmptyHint) {
            Text(
                stringResource(R.string.camera_ocr_no_text),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        OutlinedTextField(
            value = ocrText,
            onValueChange = onOcrTextChange,
            modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("camera_ocr_text"),
            minLines = 4,
            label = { Text(stringResource(R.string.camera_ocr_result_label)) },
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = {
                    copyPlainText(context, ocrText)
                    onCopied()
                },
                enabled = ocrText.isNotEmpty(),
                modifier = Modifier.weight(1f).testTag("camera_ocr_copy"),
            ) {
                Text(stringResource(R.string.copy_text))
            }
            OutlinedButton(
                onClick = { sharePlainText(context, ocrText) },
                enabled = ocrText.isNotEmpty(),
                modifier = Modifier.weight(1f).testTag("camera_ocr_share"),
            ) {
                Text(stringResource(R.string.share))
            }
        }
        TextButton(
            onClick = onStartOver,
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp).testTag("camera_ocr_retake"),
        ) {
            Text(stringResource(R.string.camera_ocr_start_over))
        }
    }
}

@Composable
private fun CameraOcrPreview(
    page: ScanPage,
    modifier: Modifier = Modifier,
) {
    var bitmap by remember(page.sourcePath, page.rotationSteps, page.crop, page.filter) {
        mutableStateOf<Bitmap?>(null)
    }
    LaunchedEffect(page) {
        val rendered =
            withContext(Dispatchers.Default) {
                ScanBitmapProcessor.renderPage(page, ScanBitmapProcessor.PREVIEW_MAX_EDGE)
            }
        bitmap?.recycle()
        bitmap = rendered
    }
    DisposableEffect(page.sourcePath, page.rotationSteps, page.crop, page.filter) {
        onDispose {
            bitmap?.recycle()
            bitmap = null
        }
    }
    val bmp = bitmap
    if (bmp == null) {
        Text(stringResource(R.string.preparing_preview), modifier = modifier.padding(16.dp))
    } else {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            modifier = modifier,
            contentScale = ContentScale.Fit,
        )
    }
}

private fun copyPlainText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("ocr", text))
}

private fun sharePlainText(context: Context, text: String) {
    val intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
    context.startActivity(Intent.createChooser(intent, null))
}