package com.waghitech.docapp.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CallMerge
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.TextSnippet
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.ui.graphics.vector.ImageVector

fun toolIcon(tool: DocTool): ImageVector =
    when (tool) {
        DocTool.PdfToWord -> Icons.Outlined.Description
        DocTool.Merge -> Icons.Outlined.CallMerge
        DocTool.Split -> Icons.Outlined.Layers
        DocTool.Rotate -> Icons.Outlined.RotateRight
        DocTool.Compress -> Icons.Outlined.Compress
        DocTool.Delete -> Icons.Outlined.DeleteOutline
        DocTool.Reorder -> Icons.Outlined.SwapVert
        DocTool.Crop -> Icons.Outlined.Crop
        DocTool.AddText -> Icons.Outlined.TextFields
        DocTool.AddImage -> Icons.Outlined.Image
        DocTool.Sign -> Icons.Outlined.Draw
        DocTool.Ocr -> Icons.Outlined.Article
        DocTool.CameraOcr -> Icons.Outlined.PhotoCamera
        DocTool.ScanToPdf -> Icons.Outlined.CameraAlt
        DocTool.ImagesToPdf -> Icons.Outlined.PictureAsPdf
        DocTool.OdtToWord -> Icons.Outlined.Description
        DocTool.WordToOdt -> Icons.Outlined.TextSnippet
        DocTool.WordToPdf -> Icons.Outlined.PictureAsPdf
        DocTool.OdtToPdf -> Icons.Outlined.PictureAsPdf
        DocTool.ExtractText -> Icons.Outlined.TextFields
        DocTool.ProtectPdf -> Icons.Outlined.Lock
        DocTool.UnlockPdf -> Icons.Outlined.LockOpen
        DocTool.VerifySignatures -> Icons.Outlined.VerifiedUser
        DocTool.PdfToImages -> Icons.Outlined.Image
        DocTool.Share -> Icons.Outlined.TouchApp
        DocTool.Save -> Icons.Outlined.Description
    }