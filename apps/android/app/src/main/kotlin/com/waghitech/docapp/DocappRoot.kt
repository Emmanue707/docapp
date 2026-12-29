package com.waghitech.docapp

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.waghitech.docapp.core.CameraOcrText
import com.waghitech.docapp.core.DocEngine
import com.waghitech.docapp.core.DownloadOutput
import com.waghitech.docapp.core.ModelDownloader
import com.waghitech.docapp.core.OutputNames
import com.waghitech.docapp.core.ProducedFile
import com.waghitech.docapp.core.RecentEntry
import com.waghitech.docapp.core.RecentStore
import com.waghitech.docapp.core.ScanBitmapProcessor
import com.waghitech.docapp.core.ScanCrop
import com.waghitech.docapp.core.ScanFiles
import com.waghitech.docapp.core.ScanPage
import com.waghitech.docapp.core.ScanSessionOps
import com.waghitech.docapp.core.ToolInput
import com.waghitech.docapp.core.ToolMime
import com.waghitech.docapp.core.ToolParams
import com.waghitech.docapp.core.ToolRunner
import com.waghitech.docapp.core.UriFiles
import com.waghitech.docapp.ui.CameraOcrScreen
import com.waghitech.docapp.ui.DocTool
import com.waghitech.docapp.ui.HomeScreen
import com.waghitech.docapp.ui.ResultCard
import com.waghitech.docapp.ui.ScanReviewScreen
import com.waghitech.docapp.ui.SavedOutput
import com.waghitech.docapp.ui.ToolsSheet
import com.waghitech.docapp.ui.VerifySignaturesSheet
import com.waghitech.docapp.ui.ViewerScreen
import com.waghitech.docapp.core.PdfImageFormat
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.docsuite_ffi.CancelHandle
import uniffi.docsuite_ffi.ProgressListener

private sealed interface Screen {
    data object Home : Screen
    data object Viewer : Screen
    data object ScanReview : Screen
    data object CameraOcr : Screen
}

private enum class ScanCameraMode {
    FirstPage,
    AddPage,
    CameraOcrNew,
    CameraOcrAdd,
}

private enum class PendingCameraOcrAction {
    Extract,
    SaveSearchablePdf,
}

private data class QueuedTool(
    val tool: DocTool,
    val input: ToolInput,
    val pageCount: Int = 0,
)

private data class ResultState(
    val uri: Uri,
    val label: String,
    val mime: String,
    val cacheFile: File?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocappRoot(
    incomingIntent: Intent?,
    onIntentConsumed: () -> Unit,
    onPersistUri: (Uri) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { RecentStore(context) }
    val engine = remember { DocEngine() }
    val models = remember { ModelDownloader(context) }
  val workDir = remember { File(context.cacheDir, "work").also { it.mkdirs() } }
    val runner = remember(workDir) { ToolRunner(engine, workDir, models.modelsDir) }
    var recent by remember { mutableStateOf(store.list()) }
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var workFile by remember { mutableStateOf<File?>(null) }
    var displayName by remember { mutableStateOf("") }
    var mime by remember { mutableStateOf("application/pdf") }
    var sourceUri by remember { mutableStateOf<Uri?>(null) }
    var toolsOpen by remember { mutableStateOf(false) }
    var visiblePage by remember { mutableIntStateOf(1) }
    var pageCount by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var status by remember { mutableStateOf("") }
    var cancelHandle by remember { mutableStateOf<CancelHandle?>(null) }
    var workJob by remember { mutableStateOf<Job?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ResultState?>(null) }
    var pendingTool by remember { mutableStateOf<DocTool?>(null) }
    var queued by remember { mutableStateOf<QueuedTool?>(null) }
    var optDialog by remember { mutableStateOf<String?>(null) }
    var handwritingOcr by remember { mutableStateOf(false) }
    var signPassword by remember { mutableStateOf("") }
    var pdfToolPassword by remember { mutableStateOf("") }
    var pdfToolPasswordConfirm by remember { mutableStateOf("") }
    var pdfToolOwnerPassword by remember { mutableStateOf("") }
    var pdfToolPasswordVisible by remember { mutableStateOf(false) }
    var signP12 by remember { mutableStateOf<File?>(null) }
    var signName by remember { mutableStateOf("Signed") }
    var signReason by remember { mutableStateOf("") }
    var rangeText by remember { mutableStateOf("1") }
    var rotateDegrees by remember { mutableStateOf("90") }
    var compressPreset by remember { mutableStateOf("balanced") }
    var reorderText by remember { mutableStateOf("") }
    var addTextValue by remember { mutableStateOf("") }
    var wordEditable by remember { mutableStateOf(false) }
    var stampImage by remember { mutableStateOf<File?>(null) }
    var mergeWith by remember { mutableStateOf<List<File>>(emptyList()) }
    var verifyReports by remember { mutableStateOf<List<uniffi.docsuite_ffi.SignatureReportFfi>?>(null) }
    var pdfImageFormat by remember { mutableStateOf("png") }
    var pdfImagesAllPages by remember { mutableStateOf(true) }
    var storagePermissionRequested by remember { mutableStateOf(false) }
    var pendingProducedSave by remember { mutableStateOf<List<ProducedFile>?>(null) }
    var scanPages by remember { mutableStateOf<List<ScanPage>>(emptyList()) }
    var scanSelected by remember { mutableIntStateOf(0) }
    var scanCameraMode by remember { mutableStateOf<ScanCameraMode?>(null) }
    var pendingCapture by remember { mutableStateOf<File?>(null) }
    var cameraOcrPages by remember { mutableStateOf<List<ScanPage>>(emptyList()) }
    var cameraOcrSelected by remember { mutableIntStateOf(0) }
    var cameraOcrCropEnabled by remember { mutableStateOf(false) }
    var cameraOcrText by remember { mutableStateOf("") }
    var cameraOcrShowEmpty by remember { mutableStateOf(false) }
    var pendingCameraOcrAction by remember { mutableStateOf<PendingCameraOcrAction?>(null) }
    var scanAutoCropping by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    fun fail(msg: String) {
        Log.e("Docapp", msg)
        errorMsg = msg
    }

    fun openUri(uri: Uri) {
        val resolver = context.contentResolver
        try {
            onPersistUri(uri)
        } catch (_: SecurityException) {
        }
        val name: String
        val type: String
        val file: File
        try {
            name = UriFiles.displayName(resolver, uri)
            type = UriFiles.mime(resolver, uri)
            file = UriFiles.copyToCache(context, uri, name)
        } catch (e: Exception) {
            store.remove(uri.toString())
            recent = store.list()
            fail(e.message ?: "Could not open file")
            return
        }
        workFile = file
        displayName = name
        mime = type
        sourceUri = uri
        screen = Screen.Viewer
        visiblePage = 1
        pageCount = 0
        store.add(RecentEntry(uri.toString(), name, type, System.currentTimeMillis()))
        recent = store.list()
        if (UriFiles.isPdf(type)) {
            scope.launch {
                engine.pages(file.absolutePath).onSuccess { pageCount = it }.onFailure { fail(it.message ?: "pages") }
            }
        }
    }

    fun clearScanSession() {
        ScanFiles.cleanupPages(scanPages)
        scanPages = emptyList()
        scanSelected = 0
        pendingCapture?.let { file ->
            ScanFiles.deleteIfEmpty(file)
            ScanFiles.deleteQuietly(file)
        }
        pendingCapture = null
        scanCameraMode = null
    }

    fun clearCameraOcrSession() {
        ScanFiles.cleanupPages(cameraOcrPages)
        cameraOcrPages = emptyList()
        cameraOcrSelected = 0
        cameraOcrText = ""
        cameraOcrShowEmpty = false
        cameraOcrCropEnabled = false
        pendingCameraOcrAction = null
    }

    fun updateCameraOcrPage(index: Int, transform: (ScanPage) -> ScanPage) {
        if (index !in cameraOcrPages.indices) {
            return
        }
        cameraOcrPages =
            cameraOcrPages.mapIndexed { i, page ->
                if (i == index) {
                    transform(page)
                } else {
                    page
                }
            }
    }

    fun finishCameraOcr() {
        clearCameraOcrSession()
        screen = Screen.Home
    }

    fun finishScanReview() {
        clearScanSession()
        screen = Screen.Home
    }

    fun updateScanPage(index: Int, transform: (ScanPage) -> ScanPage) {
        if (index !in scanPages.indices) {
            return
        }
        scanPages =
            scanPages.mapIndexed { i, page ->
                if (i == index) {
                    transform(page)
                } else {
                    page
                }
            }
    }

    val takePicture =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val file = pendingCapture
            pendingCapture = null
            val mode = scanCameraMode
            scanCameraMode = null
            if (file == null) {
                return@rememberLauncherForActivityResult
            }
            if (!ok || !file.exists() || file.length() == 0L) {
                ScanFiles.deleteIfEmpty(file)
                ScanFiles.deleteQuietly(file)
                return@rememberLauncherForActivityResult
            }
            val page = ScanPage(sourcePath = file.absolutePath)
            when (mode) {
                ScanCameraMode.FirstPage -> {
                    scanPages = listOf(page)
                    scanSelected = 0
                    screen = Screen.ScanReview
                }
                ScanCameraMode.AddPage -> {
                    scanPages = scanPages + page
                    scanSelected = scanPages.lastIndex
                }
                ScanCameraMode.CameraOcrNew -> {
                    ScanFiles.cleanupPages(cameraOcrPages)
                    cameraOcrPages = listOf(page)
                    cameraOcrSelected = 0
                    cameraOcrText = ""
                    cameraOcrShowEmpty = false
                    cameraOcrCropEnabled = false
                    screen = Screen.CameraOcr
                }
                ScanCameraMode.CameraOcrAdd -> {
                    cameraOcrPages = cameraOcrPages + page
                    cameraOcrSelected = cameraOcrPages.lastIndex
                    cameraOcrShowEmpty = false
                    screen = Screen.CameraOcr
                }
                null -> ScanFiles.deleteQuietly(file)
            }
        }

    fun launchCameraCapture() {
        val file = ScanFiles.newCameraCapture(context)
        pendingCapture = file
        val uri =
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
        try {
            takePicture.launch(uri)
        } catch (_: ActivityNotFoundException) {
            ScanFiles.deleteIfEmpty(file)
            pendingCapture = null
            scanCameraMode = null
            fail(context.getString(R.string.camera_unavailable))
        }
    }

    val cameraPermLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                launchCameraCapture()
            } else {
                scanCameraMode = null
                fail(context.getString(R.string.camera_permission_denied))
            }
        }

    fun requestScanCapture(mode: ScanCameraMode) {
        scanCameraMode = mode
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            launchCameraCapture()
        } else {
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun requestCameraOcrCapture(clearExisting: Boolean = false) {
        if (clearExisting) {
            clearCameraOcrSession()
        }
        val mode =
            if (clearExisting || cameraOcrPages.isEmpty()) {
                ScanCameraMode.CameraOcrNew
            } else {
                ScanCameraMode.CameraOcrAdd
            }
        requestScanCapture(mode)
    }

    val pickCameraOcrImages =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isEmpty()) {
                return@rememberLauncherForActivityResult
            }
            scope.launch {
                val added =
                    withContext(Dispatchers.Default) {
                        uris.mapNotNull { uri ->
                            runCatching {
                                try {
                                    onPersistUri(uri)
                                } catch (_: SecurityException) {
                                }
                                val name = UriFiles.displayName(context.contentResolver, uri)
                                UriFiles.copyToCache(context, uri, name)
                            }.getOrNull()
                        }.map { file -> ScanPage(sourcePath = file.absolutePath) }
                    }
                if (added.isEmpty()) {
                    fail(context.getString(R.string.empty_selection))
                    return@launch
                }
                if (cameraOcrPages.isEmpty()) {
                    cameraOcrPages = added
                    cameraOcrSelected = 0
                    screen = Screen.CameraOcr
                } else {
                    cameraOcrPages = cameraOcrPages + added
                    cameraOcrSelected = cameraOcrPages.lastIndex
                }
                cameraOcrShowEmpty = false
            }
        }

    val openDoc =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                openUri(uri)
            }
        }

    val openToolOptions: (DocTool, ToolInput, Int) -> Unit = { tool, input, count ->
        when {
            tool.needsModels() && !models.ready() -> optDialog = "models"
            tool == DocTool.Ocr && handwritingOcr && !models.handwritingReady() -> optDialog = "handwriting_models"
            else -> {
                if (count > 0) {
                    reorderText = (1..count).joinToString(",")
                }
                promptOptions(tool, input, count) { optDialog = it }
            }
        }
    }

    val pickMulti =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            val tool = pendingTool
            pendingTool = null
            if (tool == null) {
                return@rememberLauncherForActivityResult
            }
            if (uris.isEmpty()) {
                fail(context.getString(R.string.empty_selection))
                return@rememberLauncherForActivityResult
            }
            val files = mergeWith.toMutableList()
            mergeWith = emptyList()
            var name = ""
            var type = ""
            for (uri in uris) {
                try {
                    try {
                        onPersistUri(uri)
                    } catch (_: SecurityException) {
                    }
                    val n = UriFiles.displayName(context.contentResolver, uri)
                    val m = UriFiles.mime(context.contentResolver, uri)
                    val cached = UriFiles.copyToCache(context, uri, n)
                    if (files.isEmpty()) {
                        name = n
                        type = m
                    }
                    files.add(cached)
                } catch (e: Exception) {
                    fail(e.message ?: "Could not open file")
                    return@rememberLauncherForActivityResult
                }
            }
            if (files.isEmpty()) {
                fail(context.getString(R.string.empty_selection))
                return@rememberLauncherForActivityResult
            }
            if (name.isBlank()) {
                name = files.first().name
                type = ToolMime.outputMime(name)
            }
            val input = ToolInput(files, name, type)
            scope.launch {
                val count =
                    if (UriFiles.isPdf(type)) {
                        engine.pages(files.first().absolutePath).getOrElse {
                            fail(it.message ?: "pages")
                            return@launch
                        }
                    } else {
                        0
                    }
                queued = QueuedTool(tool, input, count)
                openToolOptions(tool, input, count)
            }
        }

    val pickSingle =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val tool = pendingTool
            pendingTool = null
            if (tool == null) {
                if (uri != null) {
                    openUri(uri)
                }
                return@rememberLauncherForActivityResult
            }
            if (uri == null) {
                return@rememberLauncherForActivityResult
            }
            try {
                try {
                    onPersistUri(uri)
                } catch (_: SecurityException) {
                }
                val name = UriFiles.displayName(context.contentResolver, uri)
                val type = UriFiles.mime(context.contentResolver, uri)
                val file = UriFiles.copyToCache(context, uri, name)
                val input = ToolInput(listOf(file), name, type)
                scope.launch {
                    val count =
                        if (UriFiles.isPdf(type)) {
                            engine.pages(file.absolutePath).getOrElse {
                                fail(it.message ?: "pages")
                                return@launch
                            }
                        } else {
                            0
                        }
                    queued = QueuedTool(tool, input, count)
                    openToolOptions(tool, input, count)
                }
            } catch (e: Exception) {
                fail(e.message ?: "Could not open file")
            }
        }

    val pickStampImage =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) {
                return@rememberLauncherForActivityResult
            }
            try {
                try {
                    onPersistUri(uri)
                } catch (_: SecurityException) {
                }
                val name = UriFiles.displayName(context.contentResolver, uri)
                stampImage = UriFiles.copyToCache(context, uri, name)
            } catch (e: Exception) {
                fail(e.message ?: "Could not open file")
            }
        }

    val pickSignP12 =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) {
                return@rememberLauncherForActivityResult
            }
            try {
                try {
                    onPersistUri(uri)
                } catch (_: SecurityException) {
                }
                val name = UriFiles.displayName(context.contentResolver, uri)
                signP12 = UriFiles.copyToCache(context, uri, name)
            } catch (e: Exception) {
                fail(e.message ?: "Could not open file")
            }
        }

    val saveDoc =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
            val src = workFile ?: return@rememberLauncherForActivityResult
            if (uri == null) {
                return@rememberLauncherForActivityResult
            }
            scope.launch {
                runCatching { UriFiles.copyFromPath(context, src, uri) }
                    .onFailure { fail(it.message ?: "save") }
            }
        }

    LaunchedEffect(incomingIntent) {
        val uri = UriFiles.extractIntentUri(incomingIntent) ?: return@LaunchedEffect
        openUri(uri)
        onIntentConsumed()
    }

    val progressListener =
        remember {
            object : ProgressListener {
                override fun `onProgress`(done: ULong, total: ULong, stage: String) {
                    if (total > 0uL) {
                        progress = done.toFloat() / total.toFloat()
                    }
                    status = stage
                }
            }
        }

    fun runJob(block: suspend () -> Unit) {
        workJob?.cancel()
        val cancel = CancelHandle()
        cancelHandle = cancel
        busy = true
        progress = 0f
        status = context.getString(R.string.working)
        workJob =
            scope.launch {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    fail(e.message ?: e.toString())
                } finally {
                    busy = false
                    cancelHandle = null
                }
            }
    }

    fun ensureModelsForCameraOcr(action: PendingCameraOcrAction): Boolean {
        when {
            !models.ready() -> {
                pendingCameraOcrAction = action
                optDialog = "models"
                return false
            }
            handwritingOcr && !models.handwritingReady() -> {
                pendingCameraOcrAction = action
                optDialog = "handwriting_models"
                return false
            }
        }
        pendingCameraOcrAction = null
        return true
    }

    suspend fun exportCameraOcrPagesToPdfs(exports: List<File>): File {
        val cancel = cancelHandle ?: error("cancel")
        val parts = mutableListOf<File>()
        try {
            exports.forEachIndexed { i, image ->
                val part = File(workDir, "ocr-page-$i-${System.nanoTime()}.pdf")
                engine.imagesToPdf(image.absolutePath, part.absolutePath, cancel, progressListener).getOrThrow()
                parts.add(part)
            }
            val merged = File(workDir, "ocr-merged-${System.nanoTime()}.pdf")
            if (parts.size == 1) {
                parts[0].copyTo(merged, overwrite = true)
            } else {
                engine.mergePdfs(parts.map { it.absolutePath }, merged.absolutePath, cancel, progressListener)
                    .getOrThrow()
            }
            return merged
        } finally {
            parts.forEach { it.delete() }
        }
    }

    fun runCameraOcrExtract() {
        if (cameraOcrPages.isEmpty() || busy) {
            return
        }
        if (!ensureModelsForCameraOcr(PendingCameraOcrAction.Extract)) {
            return
        }
        val sources = cameraOcrPages.toList()
        runJob {
            val exports = mutableListOf<File>()
            try {
                withContext(Dispatchers.Default) {
                    sources.forEachIndexed { i, page ->
                        val out =
                            File(
                                ScanFiles.cameraDir(context),
                                "ocr-export-$i-${System.nanoTime()}.jpg",
                            )
                        exports.add(ScanBitmapProcessor.exportPageToJpeg(page, out))
                    }
                }
                val cancel = cancelHandle ?: return@runJob
                val pageTexts = mutableListOf<String>()
                for (export in exports) {
                    val text =
                        engine
                            .ocr(
                                export.absolutePath,
                                models.modelsDir.absolutePath,
                                handwritingOcr,
                                cancel,
                                progressListener,
                            ).getOrThrow()
                    pageTexts.add(text)
                }
                val joined = CameraOcrText.joinPageTexts(pageTexts)
                cameraOcrText = joined
                cameraOcrShowEmpty = CameraOcrText.isEmptyResult(joined)
            } finally {
                ScanFiles.cleanupFiles(exports)
            }
        }
    }

    suspend fun persistProducedFiles(produced: List<ProducedFile>) {
        val saved = mutableListOf<Pair<Uri, String>>()
        val taken = mutableSetOf<String>()
        for (p in produced) {
            val name = OutputNames.unique(p.publicName, taken)
            taken.add(name)
            val uri =
                DownloadOutput.save(context, p.file, name, p.mime)
                    .getOrElse {
                        fail(it.message ?: "save")
                        return
                    }
            saved.add(uri to name)
        }
        if (saved.isEmpty()) {
            fail(context.getString(R.string.empty_selection))
            return
        }
        val primary = saved.last()
        val baseLabel =
            if (saved.size == 1) {
                context.getString(R.string.saved_to, "${DownloadOutput.FOLDER_LABEL}/${primary.second}")
            } else {
                context.getString(R.string.saved_many, saved.size, DownloadOutput.FOLDER_LABEL)
            }
        val detail = produced.lastOrNull()?.detailLine
        val label =
            if (detail != null) {
                "$baseLabel\n$detail"
            } else {
                baseLabel
            }
        val openCache =
            if (ToolMime.outputMime(primary.second) == "application/pdf") {
                produced.lastOrNull()?.file
            } else {
                null
            }
        result =
            ResultState(
                uri = primary.first,
                label = label,
                mime = ToolMime.outputMime(primary.second),
                cacheFile = openCache,
            )
    }

    fun runCameraOcrSaveSearchablePdf() {
        if (cameraOcrPages.isEmpty() || busy) {
            return
        }
        if (!ensureModelsForCameraOcr(PendingCameraOcrAction.SaveSearchablePdf)) {
            return
        }
        val sources = cameraOcrPages.toList()
        runJob {
            val exports = mutableListOf<File>()
            var plainPdf: File? = null
            try {
                withContext(Dispatchers.Default) {
                    sources.forEachIndexed { i, page ->
                        val out =
                            File(
                                ScanFiles.cameraDir(context),
                                "ocr-pdf-$i-${System.nanoTime()}.jpg",
                            )
                        exports.add(ScanBitmapProcessor.exportPageToJpeg(page, out))
                    }
                }
                plainPdf = exportCameraOcrPagesToPdfs(exports)
                val cancel = cancelHandle ?: return@runJob
                val publicName = OutputNames.searchableCameraPdf()
                val searchablePdf = File(workDir, publicName)
                engine.searchable(
                    plainPdf.absolutePath,
                    searchablePdf.absolutePath,
                    models.modelsDir.absolutePath,
                    handwritingOcr,
                    cancel,
                    progressListener,
                ).getOrThrow()
                persistProducedFiles(
                    listOf(
                        ProducedFile(
                            searchablePdf,
                            publicName,
                            "application/pdf",
                        ),
                    ),
                )
                ScanFiles.cleanupPages(sources)
                cameraOcrPages = emptyList()
                cameraOcrSelected = 0
                cameraOcrText = ""
                cameraOcrShowEmpty = false
                screen = Screen.Home
            } finally {
                ScanFiles.cleanupFiles(exports)
                plainPdf?.delete()
            }
        }
    }

    val storagePermLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            val produced = pendingProducedSave
            pendingProducedSave = null
            if (produced != null) {
                runJob {
                    persistProducedFiles(produced)
                }
            }
        }

    suspend fun saveProduced(tool: DocTool, input: ToolInput, params: ToolParams) {
        val cancel = cancelHandle ?: return
        runner.run(tool, input, params, cancel, progressListener)
            .onFailure { fail(it.message ?: "failed") }
            .onSuccess { produced ->
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    val granted =
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.WRITE_EXTERNAL_STORAGE,
                        ) == PackageManager.PERMISSION_GRANTED
                    if (!granted && !storagePermissionRequested) {
                        storagePermissionRequested = true
                        pendingProducedSave = produced
                        withContext(Dispatchers.Main) {
                            storagePermLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        }
                        return
                    }
                }
                persistProducedFiles(produced)
            }
    }

    fun exportScanPdf() {
        if (scanPages.isEmpty() || busy) {
            return
        }
        val sources = scanPages.toList()
        runJob {
            val exports = mutableListOf<File>()
            try {
                withContext(Dispatchers.Default) {
                    sources.forEachIndexed { i, page ->
                        val out =
                            File(
                                ScanFiles.scansDir(context),
                                "export-$i-${System.nanoTime()}.jpg",
                            )
                        exports.add(ScanBitmapProcessor.exportPageToJpeg(page, out))
                    }
                }
                val pdfName = OutputNames.scannedPdf()
                val input = ToolInput(exports, pdfName, "image/jpeg")
                saveProduced(DocTool.ScanToPdf, input, ToolParams.None)
                ScanFiles.cleanupPages(sources)
                scanPages = emptyList()
                scanSelected = 0
                screen = Screen.Home
            } finally {
                ScanFiles.cleanupFiles(exports)
            }
        }
    }

    fun startHomeTool(tool: DocTool) {
        when (tool) {
            DocTool.ScanToPdf -> requestScanCapture(ScanCameraMode.FirstPage)
            DocTool.CameraOcr -> requestCameraOcrCapture()
            else -> {
                pendingTool = tool
                val types = ToolMime.openTypes(tool)
                if (ToolMime.multiSelect(tool)) {
                    pickMulti.launch(types)
                } else {
                    pickSingle.launch(types)
                }
            }
        }
    }

    fun startViewerTool(tool: DocTool) {
        val src = workFile ?: return
        val input = ToolInput(listOf(src), displayName, mime)
        queued = QueuedTool(tool, input, pageCount)
        when (tool) {
            DocTool.Save -> saveDoc.launch(displayName)
            DocTool.Share -> {
                val uri = sourceUri
                if (uri != null) {
                    val share =
                        Intent(Intent.ACTION_SEND).apply {
                            type = mime
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    context.startActivity(Intent.createChooser(share, null))
                }
            }
            DocTool.Merge -> {
                mergeWith = listOf(src)
                pendingTool = tool
                pickMulti.launch(ToolMime.openTypes(tool))
            }
            DocTool.ImagesToPdf -> {
                pendingTool = tool
                pickMulti.launch(ToolMime.openTypes(tool))
            }
            DocTool.Ocr -> {
                if (!models.ready()) {
                    optDialog = "models"
                    return
                }
                optDialog = "ocr_opts"
            }
            DocTool.Sign -> optDialog = "sign"
            DocTool.AddImage -> optDialog = "stamp_image_pick"
            DocTool.VerifySignatures -> {
                runJob {
                    verifyReports =
                        engine.verifyPdf(src.absolutePath).getOrElse {
                            fail(it.message ?: "verify failed")
                            return@runJob
                        }
                }
            }
            else -> promptOptions(tool, input, pageCount) { optDialog = it }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            when (screen) {
                Screen.Viewer ->
                    TopAppBar(
                        title = {
                            Column {
                                Text(displayName)
                                if (pageCount > 0) {
                                    Text(stringResource(R.string.page_of, visiblePage, pageCount))
                                }
                            }
                        },
                        navigationIcon = {
                            TextButton(onClick = { screen = Screen.Home }) {
                                Text(stringResource(R.string.back))
                            }
                        },
                        actions = {
                            IconButton(onClick = { toolsOpen = true }) {
                                androidx.compose.material3.Icon(
                                    painter = painterResource(R.drawable.ic_tools),
                                    contentDescription = stringResource(R.string.tools),
                                )
                            }
                        },
                    )
                Screen.ScanReview ->
                    TopAppBar(
                        title = { Text(stringResource(R.string.scan_review_title)) },
                        navigationIcon = {
                            TextButton(onClick = { finishScanReview() }) {
                                Text(stringResource(R.string.back))
                            }
                        },
                        actions = {
                            TextButton(
                                onClick = { exportScanPdf() },
                                enabled = scanPages.isNotEmpty() && !busy,
                            ) {
                                Text(stringResource(R.string.scan_save_pdf))
                            }
                        },
                    )
                Screen.CameraOcr ->
                    TopAppBar(
                        title = { Text(stringResource(R.string.camera_ocr_title)) },
                        navigationIcon = {
                            TextButton(onClick = { finishCameraOcr() }) {
                                Text(stringResource(R.string.back))
                            }
                        },
                    )
                Screen.Home -> Unit
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when (screen) {
                Screen.Home ->
                    HomeScreen(
                        recent = recent,
                        tools = ToolMime.homeTools(),
                        onOpen = { openDoc.launch(arrayOf("application/pdf", "image/*", "*/*")) },
                        onRecent = { entry -> openUri(Uri.parse(entry.uri)) },
                        onTool = { startHomeTool(it) },
                        working = busy,
                    )
                Screen.Viewer -> {
                    val file = workFile
                    if (file != null) {
                        ViewerScreen(
                            workFile = file,
                            mime = mime,
                            displayName = displayName,
                            engine = engine,
                            onVisiblePage = { visiblePage = it },
                        )
                    }
                }
                Screen.ScanReview ->
                    ScanReviewScreen(
                        pages = scanPages,
                        selectedIndex = scanSelected,
                        onSelectPage = { scanSelected = it },
                        onAddPage = { requestScanCapture(ScanCameraMode.AddPage) },
                        onMoveLeft = {
                            if (scanSelected > 0) {
                                scanPages = ScanSessionOps.moveLeft(scanPages, scanSelected)
                                scanSelected -= 1
                            }
                        },
                        onMoveRight = {
                            if (scanSelected < scanPages.lastIndex) {
                                scanPages = ScanSessionOps.moveRight(scanPages, scanSelected)
                                scanSelected += 1
                            }
                        },
                        onDeletePage = {
                            if (scanPages.size <= 1) {
                                return@ScanReviewScreen
                            }
                            val removedIndex = scanSelected
                            val removed = scanPages[removedIndex]
                            scanPages = ScanSessionOps.removeAt(scanPages, removedIndex)
                            scanSelected =
                                ScanSessionOps.selectedAfterRemove(
                                    scanPages,
                                    removedIndex,
                                    removedIndex,
                                )
                            ScanFiles.deleteQuietly(removed.sourceFile())
                        },
                        onRotate = {
                            updateScanPage(scanSelected) { it.rotateClockwise() }
                        },
                        onResetCrop = {
                            updateScanPage(scanSelected) { it.copy(crop = ScanCrop.Full) }
                        },
                        onAutoCrop = {
                            val index = scanSelected
                            val target = scanPages.getOrNull(index) ?: return@ScanReviewScreen
                            scope.launch {
                                scanAutoCropping = true
                                val detected =
                                    withContext(Dispatchers.Default) {
                                        ScanBitmapProcessor.detectAutoCrop(target)
                                    }
                                updateScanPage(index) { it.copy(crop = detected) }
                                scanAutoCropping = false
                            }
                        },
                        autoCropping = scanAutoCropping,
                        onCropEdgeDrag = { edge, delta ->
                            updateScanPage(scanSelected) { page ->
                                page.copy(
                                    crop =
                                        ScanBitmapProcessor.adjustCropEdge(
                                            page.crop,
                                            edge,
                                            delta,
                                        ),
                                )
                            }
                        },
                        onFilter = { filter ->
                            updateScanPage(scanSelected) { it.copy(filter = filter) }
                        },
                    )
                Screen.CameraOcr ->
                    if (cameraOcrPages.isNotEmpty()) {
                        CameraOcrScreen(
                            pages = cameraOcrPages,
                            selectedIndex = cameraOcrSelected,
                            onSelectPage = { cameraOcrSelected = it },
                            onAddPageCamera = { requestCameraOcrCapture(clearExisting = false) },
                            onAddPageFromGallery = { pickCameraOcrImages.launch(arrayOf("image/*")) },
                            onMoveLeft = {
                                if (cameraOcrSelected > 0) {
                                    cameraOcrPages =
                                        ScanSessionOps.moveLeft(cameraOcrPages, cameraOcrSelected)
                                    cameraOcrSelected -= 1
                                }
                            },
                            onMoveRight = {
                                if (cameraOcrSelected < cameraOcrPages.lastIndex) {
                                    cameraOcrPages =
                                        ScanSessionOps.moveRight(cameraOcrPages, cameraOcrSelected)
                                    cameraOcrSelected += 1
                                }
                            },
                            onDeletePage = {
                                if (cameraOcrPages.size <= 1) {
                                    return@CameraOcrScreen
                                }
                                val removedIndex = cameraOcrSelected
                                val removed = cameraOcrPages[removedIndex]
                                cameraOcrPages = ScanSessionOps.removeAt(cameraOcrPages, removedIndex)
                                cameraOcrSelected =
                                    ScanSessionOps.selectedAfterRemove(
                                        cameraOcrPages,
                                        removedIndex,
                                        removedIndex,
                                    )
                                ScanFiles.deleteQuietly(removed.sourceFile())
                                cameraOcrShowEmpty = false
                            },
                            cropEnabled = cameraOcrCropEnabled,
                            onCropEnabled = { cameraOcrCropEnabled = it },
                            handwriting = handwritingOcr,
                            onHandwriting = { handwritingOcr = it },
                            onRotate = {
                                updateCameraOcrPage(cameraOcrSelected) { it.rotateClockwise() }
                                cameraOcrShowEmpty = false
                            },
                            onResetCrop = {
                                updateCameraOcrPage(cameraOcrSelected) { it.copy(crop = ScanCrop.Full) }
                            },
                            onCropEdgeDrag = { edge, delta ->
                                updateCameraOcrPage(cameraOcrSelected) { page ->
                                    page.copy(
                                        crop =
                                            ScanBitmapProcessor.adjustCropEdge(
                                                page.crop,
                                                edge,
                                                delta,
                                            ),
                                    )
                                }
                            },
                            ocrText = cameraOcrText,
                            onOcrTextChange = { cameraOcrText = it },
                            showEmptyHint = cameraOcrShowEmpty,
                            extracting = busy,
                            onExtract = { runCameraOcrExtract() },
                            onSaveSearchablePdf = { runCameraOcrSaveSearchablePdf() },
                            onStartOver = { requestCameraOcrCapture(clearExisting = true) },
                            onCopied = {
                                scope.launch {
                                    snackbarHostState.showSnackbar(context.getString(R.string.text_copied))
                                }
                            },
                        )
                    }
            }
            if (busy) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text(status)
                    TextButton(
                        onClick = {
                            cancelHandle?.cancel()
                            workJob?.cancel()
                        },
                    ) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }
            val rs = result
            if (rs != null) {
                ResultCard(
                    output =
                        SavedOutput(
                            label = rs.label,
                            mime = rs.mime,
                            canOpenInApp = rs.cacheFile != null && UriFiles.isPdf(rs.mime),
                        ),
                    onOpen = {
                        val view =
                            Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(rs.uri, rs.mime)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                        context.startActivity(view)
                    },
                    onShare = {
                        val share =
                            Intent(Intent.ACTION_SEND).apply {
                                type = rs.mime
                                putExtra(Intent.EXTRA_STREAM, rs.uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                        context.startActivity(Intent.createChooser(share, null))
                    },
                    onViewInApp =
                        if (rs.cacheFile != null && UriFiles.isPdf(rs.mime)) {
                            {
                                workFile = rs.cacheFile
                                displayName = rs.cacheFile.name
                                mime = "application/pdf"
                                screen = Screen.Viewer
                                result = null
                                scope.launch {
                                    rs.cacheFile?.let { f ->
                                        engine.pages(f.absolutePath).onSuccess { pageCount = it }
                                    }
                                }
                            }
                        } else {
                            null
                        },
                    onDismiss = { result = null },
                )
            }
        }
    }

    ToolsSheet(
        visible = toolsOpen,
        mime = mime,
        onDismiss = { toolsOpen = false },
        onTool = { startViewerTool(it) },
    )

    VerifySignaturesSheet(
        visible = verifyReports != null,
        reports = verifyReports,
        onDismiss = { verifyReports = null },
    )

    optionDialogs(
        optDialog = optDialog,
        onDismiss = { optDialog = null },
        rangeText = rangeText,
        onRange = { rangeText = it },
        rotateDegrees = rotateDegrees,
        onRotateDegrees = { rotateDegrees = it },
        compressPreset = compressPreset,
        onCompressPreset = { compressPreset = it },
        reorderText = reorderText,
        onReorder = { reorderText = it },
        addTextValue = addTextValue,
        onAddText = { addTextValue = it },
        wordEditable = wordEditable,
        onWordEditable = { wordEditable = it },
        handwritingOcr = handwritingOcr,
        onHandwriting = { handwritingOcr = it },
        signName = signName,
        onSignName = { signName = it },
        signReason = signReason,
        onSignReason = { signReason = it },
        signPassword = signPassword,
        onSignPassword = { signPassword = it },
        pdfToolPassword = pdfToolPassword,
        onPdfToolPassword = { pdfToolPassword = it },
        pdfToolPasswordConfirm = pdfToolPasswordConfirm,
        onPdfToolPasswordConfirm = { pdfToolPasswordConfirm = it },
        pdfToolOwnerPassword = pdfToolOwnerPassword,
        onPdfToolOwnerPassword = { pdfToolOwnerPassword = it },
        pdfToolPasswordVisible = pdfToolPasswordVisible,
        onPdfToolPasswordVisible = { pdfToolPasswordVisible = it },
        signP12 = signP12,
        onPickP12 = { pickSignP12.launch(arrayOf("*/*")) },
        stampImage = stampImage,
        onPickStamp = { pickStampImage.launch(arrayOf("image/*")) },
        onTakePhotoForOcr = {
            optDialog = null
            queued = null
            requestCameraOcrCapture()
        },
        onDownloadModels = {
            scope.launch {
                busy = true
                progress = 0f
                status = context.getString(R.string.download_models)
                try {
                    models.download { done, total ->
                        if (total > 0) {
                            progress = done.toFloat() / total.toFloat()
                        }
                    }.onFailure { fail(it.message ?: "Model download failed") }
                    if (models.ready()) {
                        when (pendingCameraOcrAction) {
                            PendingCameraOcrAction.Extract -> {
                                optDialog = null
                                runCameraOcrExtract()
                            }
                            PendingCameraOcrAction.SaveSearchablePdf -> {
                                optDialog = null
                                runCameraOcrSaveSearchablePdf()
                            }
                            null -> optDialog = "ocr_opts"
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    fail(e.message ?: "Model download failed")
                } finally {
                    busy = false
                    status = ""
                    progress = 0f
                }
            }
        },
        pdfImagesAllPages = pdfImagesAllPages,
        onPdfImagesAllPages = { pdfImagesAllPages = it },
        pdfImageFormat = pdfImageFormat,
        onPdfImageFormat = { pdfImageFormat = it },
        onDownloadHandwriting = {
            scope.launch {
                busy = true
                progress = 0f
                status = context.getString(R.string.download_handwriting_model)
                try {
                    models.downloadHandwriting { done, total ->
                        if (total > 0) {
                            progress = done.toFloat() / total.toFloat()
                        }
                    }.onFailure { fail(it.message ?: "Model download failed") }
                    if (models.handwritingReady()) {
                        when (pendingCameraOcrAction) {
                            PendingCameraOcrAction.Extract -> {
                                optDialog = null
                                runCameraOcrExtract()
                            }
                            PendingCameraOcrAction.SaveSearchablePdf -> {
                                optDialog = null
                                runCameraOcrSaveSearchablePdf()
                            }
                            null -> optDialog = "ocr_opts"
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    fail(e.message ?: "Model download failed")
                } finally {
                    busy = false
                    status = ""
                    progress = 0f
                }
            }
        },
        onConfirm = { key ->
            val q = queued ?: return@optionDialogs
            if (key == "verify_run") {
                optDialog = null
                runJob {
                    verifyReports =
                        engine.verifyPdf(q.input.files.single().absolutePath).getOrElse {
                            fail(it.message ?: "verify failed")
                            return@runJob
                        }
                }
                return@optionDialogs
            }
            if (key == "ocr_opts" && handwritingOcr && !models.handwritingReady()) {
                optDialog = "handwriting_models"
                return@optionDialogs
            }
            if (key == "protect_opts" && pdfToolPassword != pdfToolPasswordConfirm) {
                fail(context.getString(R.string.passwords_mismatch))
                return@optionDialogs
            }
            optDialog = null
            val params =
                paramsFromDialog(
                    key,
                    q,
                    q.pageCount,
                    rangeText,
                    rotateDegrees,
                    compressPreset,
                    reorderText,
                    addTextValue,
                    wordEditable,
                    handwritingOcr,
                    signName,
                    signReason,
                    signP12,
                    signPassword,
                    stampImage,
                    visiblePage,
                    pdfImagesAllPages,
                    pdfImageFormat,
                    pdfToolPassword,
                    pdfToolOwnerPassword,
                )
            if (params == null) {
                fail(context.getString(R.string.missing_options))
                return@optionDialogs
            }
            runJob {
                saveProduced(q.tool, q.input, params)
            }
        },
    )

    val err = errorMsg
    if (err != null) {
        AlertDialog(
            onDismissRequest = { errorMsg = null },
            title = { Text(stringResource(R.string.error_title)) },
            text = { Text(err) },
            confirmButton = {
                TextButton(onClick = { errorMsg = null }) { Text("OK") }
            },
        )
    }
}

private fun DocTool.needsModels(): Boolean = this == DocTool.Ocr

private fun promptOptions(
    tool: DocTool,
    input: ToolInput,
    pageCount: Int,
    set: (String) -> Unit,
) {
    val d =
        when (tool) {
            DocTool.Split -> "split_opts"
            DocTool.Rotate -> "rotate_opts"
            DocTool.Compress -> "compress_opts"
            DocTool.Delete -> "delete_opts"
            DocTool.Reorder -> "reorder_opts"
            DocTool.Crop -> "crop_opts"
            DocTool.AddText -> "text_opts"
            DocTool.AddImage -> "stamp_image_opts"
            DocTool.PdfToWord -> "word_opts"
            DocTool.Sign -> "sign"
            DocTool.Ocr -> "ocr_opts"
            DocTool.ProtectPdf -> "protect_opts"
            DocTool.UnlockPdf -> "unlock_opts"
            DocTool.Merge,
            DocTool.ImagesToPdf,
            DocTool.ScanToPdf,
            DocTool.CameraOcr,
            -> "run_merge"
            DocTool.OdtToWord,
            DocTool.WordToOdt,
            DocTool.WordToPdf,
            DocTool.OdtToPdf,
            DocTool.ExtractText,
            -> "run_merge"
            DocTool.VerifySignatures -> "verify_run"
            DocTool.PdfToImages -> "pdf_images_opts"
            else -> "run_merge"
        }
    if (tool == DocTool.Reorder && pageCount > 0) {
        // caller should set reorderText
    }
    set(d)
}

private fun paramsFromDialog(
    key: String,
    q: QueuedTool,
    pageCount: Int,
    rangeText: String,
    rotateDegrees: String,
    compressPreset: String,
    reorderText: String,
    addText: String,
    wordEditable: Boolean,
    handwriting: Boolean,
    signName: String,
    signReason: String,
    signP12: File?,
    signPassword: String,
    stampImage: File?,
    visiblePage: Int,
    pdfImagesAllPages: Boolean,
    pdfImageFormat: String,
    pdfToolPassword: String,
    pdfToolOwnerPassword: String,
): ToolParams? =
    when (key) {
        "run_merge" -> ToolParams.None
        "split_opts" -> ToolParams.Split(rangeText)
        "rotate_opts" -> {
            val deg = rotateDegrees.toIntOrNull() ?: return null
            ToolParams.Rotate(deg, rangeText.ifBlank { null }, pageCount)
        }
        "compress_opts" ->
            ToolParams.Compress(
                when (compressPreset) {
                    "light" -> uniffi.docsuite_ffi.CompressPresetFfi.LIGHT
                    "maximum" -> uniffi.docsuite_ffi.CompressPresetFfi.MAXIMUM
                    else -> uniffi.docsuite_ffi.CompressPresetFfi.BALANCED
                },
            )
        "delete_opts" -> ToolParams.Delete(rangeText, pageCount)
        "reorder_opts" -> ToolParams.Reorder(reorderText, pageCount)
        "crop_opts" -> ToolParams.Crop(visiblePage.coerceAtLeast(1), ToolRunner.defaultCropRect())
        "text_opts" ->
            if (addText.isBlank()) {
                null
            } else {
                ToolParams.AddText(visiblePage.coerceAtLeast(1), addText)
            }
        "stamp_image_opts" -> {
            val img = stampImage ?: return null
            ToolParams.AddImage(visiblePage.coerceAtLeast(1), img, ToolRunner.defaultStampRect())
        }
        "word_opts" -> ToolParams.PdfToWord(wordEditable)
        "ocr_opts" -> ToolParams.Ocr(handwriting)
        "protect_opts" ->
            if (pdfToolPassword.isBlank()) {
                null
            } else {
                ToolParams.Protect(
                    pdfToolPassword,
                    pdfToolOwnerPassword.takeIf { it.isNotBlank() },
                )
            }
        "unlock_opts" ->
            if (pdfToolPassword.isBlank()) {
                null
            } else {
                ToolParams.Unlock(pdfToolPassword)
            }
        "sign_visible" ->
            ToolParams.SignVisible(
                visiblePage.coerceAtLeast(1),
                signName,
                signReason,
                stampImage,
                ToolRunner.defaultSignRect(),
            )
        "sign_digital" -> {
            val p12 = signP12 ?: return null
            ToolParams.SignDigital(p12, signPassword)
        }
        "pdf_images_opts" -> {
            val spec =
                if (pdfImagesAllPages) {
                    null
                } else {
                    rangeText.ifBlank { return null }
                }
            val format =
                if (pdfImageFormat == "jpeg") {
                    PdfImageFormat.Jpeg
                } else {
                    PdfImageFormat.Png
                }
            ToolParams.PdfToImages(format, spec, pageCount)
        }
        else -> ToolParams.None
    }

@Composable
private fun optionDialogs(
    optDialog: String?,
    onDismiss: () -> Unit,
    rangeText: String,
    onRange: (String) -> Unit,
    rotateDegrees: String,
    onRotateDegrees: (String) -> Unit,
    compressPreset: String,
    onCompressPreset: (String) -> Unit,
    reorderText: String,
    onReorder: (String) -> Unit,
    addTextValue: String,
    onAddText: (String) -> Unit,
    wordEditable: Boolean,
    onWordEditable: (Boolean) -> Unit,
    handwritingOcr: Boolean,
    onHandwriting: (Boolean) -> Unit,
    signName: String,
    onSignName: (String) -> Unit,
    signReason: String,
    onSignReason: (String) -> Unit,
    signPassword: String,
    onSignPassword: (String) -> Unit,
    pdfToolPassword: String,
    onPdfToolPassword: (String) -> Unit,
    pdfToolPasswordConfirm: String,
    onPdfToolPasswordConfirm: (String) -> Unit,
    pdfToolOwnerPassword: String,
    onPdfToolOwnerPassword: (String) -> Unit,
    pdfToolPasswordVisible: Boolean,
    onPdfToolPasswordVisible: (Boolean) -> Unit,
    signP12: File?,
    onPickP12: () -> Unit,
    stampImage: File?,
    onPickStamp: () -> Unit,
    onTakePhotoForOcr: () -> Unit,
    onDownloadModels: () -> Unit,
    onDownloadHandwriting: () -> Unit,
    pdfImagesAllPages: Boolean,
    onPdfImagesAllPages: (Boolean) -> Unit,
    pdfImageFormat: String,
    onPdfImageFormat: (String) -> Unit,
    onConfirm: (String) -> Unit,
) {
    when (optDialog) {
        "split_opts" ->
            textOptionDialog(
                title = stringResource(R.string.split),
                label = stringResource(R.string.page_ranges),
                value = rangeText,
                onValue = onRange,
                onDismiss = onDismiss,
                onConfirm = { onConfirm("split_opts") },
            )
        "rotate_opts" ->
            columnOptionDialog(
                title = stringResource(R.string.rotate),
                onDismiss = onDismiss,
                onConfirm = { onConfirm("rotate_opts") },
            ) {
                OutlinedTextField(
                    value = rotateDegrees,
                    onValueChange = onRotateDegrees,
                    label = { Text(stringResource(R.string.degrees)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = rangeText,
                    onValueChange = onRange,
                    label = { Text(stringResource(R.string.page_ranges_optional)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        "compress_opts" ->
            columnOptionDialog(
                title = stringResource(R.string.compress),
                onDismiss = onDismiss,
                onConfirm = { onConfirm("compress_opts") },
            ) {
                Text(stringResource(R.string.compress_preset))
                listOf(
                    "light" to stringResource(R.string.preset_light),
                    "balanced" to stringResource(R.string.preset_balanced),
                    "maximum" to stringResource(R.string.preset_maximum),
                ).forEach { (id, label) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = compressPreset == id,
                            onClick = { onCompressPreset(id) },
                        )
                        Text(label, modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
        "delete_opts" ->
            textOptionDialog(
                title = stringResource(R.string.delete_pages),
                label = stringResource(R.string.page_ranges),
                value = rangeText,
                onValue = onRange,
                onDismiss = onDismiss,
                onConfirm = { onConfirm("delete_opts") },
            )
        "reorder_opts" ->
            textOptionDialog(
                title = stringResource(R.string.reorder),
                label = stringResource(R.string.page_order),
                value = reorderText,
                onValue = onReorder,
                onDismiss = onDismiss,
                onConfirm = { onConfirm("reorder_opts") },
            )
        "text_opts" ->
            textOptionDialog(
                title = stringResource(R.string.add_text),
                label = stringResource(R.string.text_to_add),
                value = addTextValue,
                onValue = onAddText,
                onDismiss = onDismiss,
                onConfirm = { onConfirm("text_opts") },
            )
        "word_opts" ->
            columnOptionDialog(
                title = stringResource(R.string.pdf_to_word),
                onDismiss = onDismiss,
                onConfirm = { onConfirm("word_opts") },
            ) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = wordEditable, onCheckedChange = onWordEditable)
                    Text(stringResource(R.string.editable))
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = !wordEditable, onCheckedChange = { onWordEditable(!it) })
                    Text(stringResource(R.string.exact_look))
                }
            }
        "ocr_opts" ->
            columnOptionDialog(
                title = stringResource(R.string.make_searchable),
                onDismiss = onDismiss,
                onConfirm = { onConfirm("ocr_opts") },
            ) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = handwritingOcr, onCheckedChange = onHandwriting)
                    Text(stringResource(R.string.handwriting_ocr))
                }
                TextButton(onClick = onTakePhotoForOcr) {
                    Text(stringResource(R.string.camera_ocr_take_photo))
                }
            }
        "protect_opts" ->
            columnOptionDialog(
                title = stringResource(R.string.protect_pdf),
                onDismiss = onDismiss,
                onConfirm = { onConfirm("protect_opts") },
            ) {
                maskedPasswordField(
                    value = pdfToolPassword,
                    onValueChange = onPdfToolPassword,
                    label = stringResource(R.string.pdf_password),
                    visible = pdfToolPasswordVisible,
                    onToggleVisible = { onPdfToolPasswordVisible(!pdfToolPasswordVisible) },
                )
                maskedPasswordField(
                    value = pdfToolPasswordConfirm,
                    onValueChange = onPdfToolPasswordConfirm,
                    label = stringResource(R.string.confirm_password),
                    visible = pdfToolPasswordVisible,
                    onToggleVisible = { onPdfToolPasswordVisible(!pdfToolPasswordVisible) },
                )
                maskedPasswordField(
                    value = pdfToolOwnerPassword,
                    onValueChange = onPdfToolOwnerPassword,
                    label = stringResource(R.string.owner_password_optional),
                    visible = pdfToolPasswordVisible,
                    onToggleVisible = { onPdfToolPasswordVisible(!pdfToolPasswordVisible) },
                )
            }
        "unlock_opts" ->
            columnOptionDialog(
                title = stringResource(R.string.unlock_pdf),
                onDismiss = onDismiss,
                onConfirm = { onConfirm("unlock_opts") },
            ) {
                maskedPasswordField(
                    value = pdfToolPassword,
                    onValueChange = onPdfToolPassword,
                    label = stringResource(R.string.pdf_password),
                    visible = pdfToolPasswordVisible,
                    onToggleVisible = { onPdfToolPasswordVisible(!pdfToolPasswordVisible) },
                )
            }
        "pdf_images_opts" ->
            columnOptionDialog(
                title = stringResource(R.string.pdf_to_images),
                onDismiss = onDismiss,
                onConfirm = { onConfirm("pdf_images_opts") },
            ) {
                Text(stringResource(R.string.export_format))
                listOf(
                    "png" to stringResource(R.string.format_png),
                    "jpeg" to stringResource(R.string.format_jpeg),
                ).forEach { (id, label) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = pdfImageFormat == id,
                            onClick = { onPdfImageFormat(id) },
                        )
                        Text(label, modifier = Modifier.padding(start = 4.dp))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = pdfImagesAllPages,
                        onCheckedChange = onPdfImagesAllPages,
                    )
                    Text(stringResource(R.string.all_pages))
                }
                if (!pdfImagesAllPages) {
                    OutlinedTextField(
                        value = rangeText,
                        onValueChange = onRange,
                        label = { Text(stringResource(R.string.page_ranges)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        "verify_run" -> {
            LaunchedEffect(Unit) {
                onDismiss()
                onConfirm("verify_run")
            }
        }
        "stamp_image_pick" ->
            columnOptionDialog(
                title = stringResource(R.string.add_image),
                onDismiss = onDismiss,
                onConfirm = {
                    onDismiss()
                    if (stampImage != null) {
                        onConfirm("stamp_image_opts")
                    }
                },
            ) {
                TextButton(onClick = onPickStamp) {
                    Text(stringResource(R.string.pick_image))
                }
                stampImage?.let { Text(it.name) }
            }
        "sign" ->
            columnOptionDialog(
                title = stringResource(R.string.sign),
                onDismiss = onDismiss,
                onConfirm = { onConfirm("sign_visible") },
            ) {
                OutlinedTextField(
                    value = signName,
                    onValueChange = onSignName,
                    label = { Text(stringResource(R.string.sign_name)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = signReason,
                    onValueChange = onSignReason,
                    label = { Text(stringResource(R.string.sign_reason)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = onPickStamp) {
                    Text(stringResource(R.string.pick_image_optional))
                }
                stampImage?.let { Text(it.name) }
                TextButton(onClick = onPickP12) {
                    Text(stringResource(R.string.sign_pick_p12))
                }
                signP12?.let { Text(it.name) }
                OutlinedTextField(
                    value = signPassword,
                    onValueChange = onSignPassword,
                    label = { Text(stringResource(R.string.sign_password)) },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (signP12 != null) {
                    TextButton(onClick = { onConfirm("sign_digital") }) {
                        Text(stringResource(R.string.sign_apply))
                    }
                }
            }
        "models" ->
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.download_models)) },
                confirmButton = {
                    TextButton(onClick = onDownloadModels) {
                        Text(stringResource(R.string.download_models))
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                },
            )
        "handwriting_models" ->
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.download_handwriting_model)) },
                confirmButton = {
                    TextButton(onClick = onDownloadHandwriting) {
                        Text(stringResource(R.string.download_handwriting_model))
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                },
            )
        "run_merge" -> {
            LaunchedEffect(Unit) {
                onConfirm("run_merge")
                onDismiss()
            }
        }
        "crop_opts" -> {
            LaunchedEffect(Unit) {
                onConfirm("crop_opts")
                onDismiss()
            }
        }
    }
}

@Composable
private fun maskedPasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        visualTransformation =
            if (visible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
        trailingIcon = {
            IconButton(onClick = onToggleVisible) {
                Icon(
                    imageVector =
                        if (visible) {
                            Icons.Outlined.VisibilityOff
                        } else {
                            Icons.Outlined.Visibility
                        },
                    contentDescription =
                        stringResource(
                            if (visible) {
                                R.string.hide_password
                            } else {
                                R.string.show_password
                            },
                        ),
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun textOptionDialog(
    title: String,
    label: String,
    value: String,
    onValue: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = onValue,
                label = { Text(label) },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.run_tool)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun columnOptionDialog(
    title: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    content: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Column { content() } },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.run_tool)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}