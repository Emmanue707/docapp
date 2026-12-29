package com.waghitech.docapp.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlin.math.min
import com.waghitech.docapp.R
import com.waghitech.docapp.core.ScanBitmapProcessor
import com.waghitech.docapp.core.ScanCrop
import com.waghitech.docapp.core.ScanFilter
import com.waghitech.docapp.core.ScanPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ScanReviewScreen(
    pages: List<ScanPage>,
    selectedIndex: Int,
    onSelectPage: (Int) -> Unit,
    onAddPage: () -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onDeletePage: () -> Unit,
    onRotate: () -> Unit,
    onResetCrop: () -> Unit,
    onAutoCrop: () -> Unit,
    autoCropping: Boolean,
    onCropEdgeDrag: (ScanBitmapProcessor.CropEdge, Float) -> Unit,
    onFilter: (ScanFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val page = pages.getOrNull(selectedIndex)
    Column(modifier.fillMaxSize()) {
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
            IconButton(onClick = onAddPage, modifier = Modifier.testTag("scan_add_page")) {
                Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.scan_add_page))
            }
        }
        if (page != null) {
            ScanPageEditPreview(
                page = page,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(8.dp),
                onCropEdgeDrag = onCropEdgeDrag,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                IconButton(onClick = onMoveLeft, enabled = selectedIndex > 0) {
                    Icon(Icons.Outlined.ChevronLeft, contentDescription = stringResource(R.string.scan_move_left))
                }
                IconButton(onClick = onRotate) {
                    Icon(Icons.Outlined.RotateRight, contentDescription = stringResource(R.string.scan_rotate))
                }
                IconButton(onClick = onDeletePage, enabled = pages.size > 1) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(R.string.scan_delete_page))
                }
                IconButton(onClick = onMoveRight, enabled = selectedIndex < pages.lastIndex) {
                    Icon(Icons.Outlined.ChevronRight, contentDescription = stringResource(R.string.scan_move_right))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                TextButton(onClick = onResetCrop) {
                    Text(stringResource(R.string.scan_reset_crop))
                }
                TextButton(onClick = onAutoCrop, enabled = !autoCropping) {
                    Text(
                        if (autoCropping) {
                            stringResource(R.string.working)
                        } else {
                            stringResource(R.string.scan_auto_crop)
                        },
                    )
                }
            }
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ScanFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = page.filter == filter,
                        onClick = { onFilter(filter) },
                        label = { Text(scanFilterLabel(filter)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun scanFilterLabel(filter: ScanFilter): String =
    when (filter) {
        ScanFilter.Original -> stringResource(R.string.scan_filter_original)
        ScanFilter.Enhanced -> stringResource(R.string.scan_filter_enhanced)
        ScanFilter.Grayscale -> stringResource(R.string.scan_filter_grayscale)
        ScanFilter.BlackAndWhite -> stringResource(R.string.scan_filter_bw)
    }

@Composable
internal fun PageThumb(
    page: ScanPage,
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
) {
    var bitmap by remember(page.sourcePath, page.rotationSteps, page.crop, page.filter) {
        mutableStateOf<Bitmap?>(null)
    }
    LaunchedEffect(page) {
        val rendered =
            withContext(Dispatchers.Default) {
                ScanBitmapProcessor.renderPage(page, 256)
            }
        bitmap?.recycle()
        bitmap = rendered
    }
    DisposableEffect(page.sourcePath) {
        onDispose {
            bitmap?.recycle()
            bitmap = null
        }
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier =
            Modifier
                .width(72.dp)
                .clickable(onClick = onClick)
                .then(
                    if (selected) {
                        Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                    } else {
                        Modifier
                    },
                )
                .padding(4.dp)
                .testTag("scan_thumb_$label"),
    ) {
        val bmp = bitmap
        Box(
            modifier =
                Modifier
                    .size(64.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun ScanPageEditPreview(
    page: ScanPage,
    onCropEdgeDrag: (ScanBitmapProcessor.CropEdge, Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var bitmap by remember(page.sourcePath, page.rotationSteps, page.crop, page.filter) {
        mutableStateOf<Bitmap?>(null)
    }
    LaunchedEffect(page) {
        val rendered =
            withContext(Dispatchers.Default) {
                ScanBitmapProcessor.renderPageForEdit(page, ScanBitmapProcessor.PREVIEW_MAX_EDGE)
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
    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        if (bmp == null) {
            Text(stringResource(R.string.preparing_preview))
            return@BoxWithConstraints
        }
        val containerW = with(density) { maxWidth.toPx() }
        val containerH = with(density) { maxHeight.toPx() }
        val bmpW = bmp.width.toFloat()
        val bmpH = bmp.height.toFloat()
        val scale = min(containerW / bmpW, containerH / bmpH)
        val dispW = bmpW * scale
        val dispH = bmpH * scale
        val offsetX = (containerW - dispW) / 2f
        val offsetY = (containerH - dispH) / 2f
        val imageRect = Rect(offsetX, offsetY, offsetX + dispW, offsetY + dispH)
        val crop = page.crop.clamped()
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
        )
        val edgeHitPx = with(density) { 28.dp.toPx() }
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .pointerInput(page, imageRect) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            val pos = change.position
                            if (!imageRect.contains(pos)) {
                                return@detectDragGestures
                            }
                            val leftX = imageRect.left + crop.left * imageRect.width
                            val rightX = imageRect.left + crop.right * imageRect.width
                            val topY = imageRect.top + crop.top * imageRect.height
                            val bottomY = imageRect.top + crop.bottom * imageRect.height
                            val edge =
                                when {
                                    kotlin.math.abs(pos.x - leftX) < edgeHitPx -> ScanBitmapProcessor.CropEdge.Left
                                    kotlin.math.abs(pos.x - rightX) < edgeHitPx -> ScanBitmapProcessor.CropEdge.Right
                                    kotlin.math.abs(pos.y - topY) < edgeHitPx -> ScanBitmapProcessor.CropEdge.Top
                                    kotlin.math.abs(pos.y - bottomY) < edgeHitPx -> ScanBitmapProcessor.CropEdge.Bottom
                                    else -> null
                                }
                            if (edge != null) {
                                val delta =
                                    when (edge) {
                                        ScanBitmapProcessor.CropEdge.Left,
                                        ScanBitmapProcessor.CropEdge.Right,
                                        -> drag.x / imageRect.width
                                        ScanBitmapProcessor.CropEdge.Top,
                                        ScanBitmapProcessor.CropEdge.Bottom,
                                        -> drag.y / imageRect.height
                                    }
                                onCropEdgeDrag(edge, delta)
                            }
                        }
                    },
        ) {
            CropOverlay(crop = crop, imageRect = imageRect, density = density)
        }
    }
}

@Composable
private fun CropOverlay(
    crop: ScanCrop,
    imageRect: Rect,
    density: androidx.compose.ui.unit.Density,
) {
    val shape = RoundedCornerShape(2.dp)
    val left = with(density) { imageRect.left.toDp() }
    val top = with(density) { imageRect.top.toDp() }
    val width = with(density) { imageRect.width.toDp() }
    val height = with(density) { imageRect.height.toDp() }
    val cropLeft = with(density) { (crop.left * imageRect.width).toDp() }
    val cropTop = with(density) { (crop.top * imageRect.height).toDp() }
    val cropWidth = with(density) { ((crop.right - crop.left) * imageRect.width).toDp() }
    val cropHeight = with(density) { ((crop.bottom - crop.top) * imageRect.height).toDp() }
    Box(Modifier.fillMaxSize()) {
        Box(
            modifier =
                Modifier
                    .padding(start = left, top = top)
                    .width(width)
                    .height(height),
        ) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .width(width)
                        .height(cropTop)
                        .background(Color.Black.copy(alpha = 0.35f)),
            )
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .width(width)
                        .height(height - cropTop - cropHeight)
                        .background(Color.Black.copy(alpha = 0.35f)),
            )
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(top = cropTop)
                        .width(cropLeft)
                        .height(cropHeight)
                        .background(Color.Black.copy(alpha = 0.35f)),
            )
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = cropTop)
                        .width(width - cropLeft - cropWidth)
                        .height(cropHeight)
                        .background(Color.Black.copy(alpha = 0.35f)),
            )
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(start = cropLeft, top = cropTop)
                        .width(cropWidth)
                        .height(cropHeight)
                        .border(2.dp, MaterialTheme.colorScheme.primary, shape),
            )
        }
    }
}