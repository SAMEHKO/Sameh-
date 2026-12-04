package com.yourapp.transfer

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

sealed class RowItem {
    abstract val id: String

    data class Item(
        override val id: String = UUID.randomUUID().toString(),
        val barcode: String,
        val name: String,
        val qty: Int
    ) : RowItem()

    data class Separator(
        override val id: String = UUID.randomUUID().toString(),
        val branchName: String
    ) : RowItem()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    TransferApp(onSendEmail = { file -> sendEmail(file) })
                }
            }
        }
    }

    private fun sendEmail(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.provider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            putExtra(Intent.EXTRA_SUBJECT, "ورقة تحويل بين الفروع")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "ارسال عبر الايميل"))
    }
}

@Composable
fun TransferApp(onSendEmail: (File) -> Unit) {
    val context = LocalContext.current

    var list by remember { mutableStateOf<List<RowItem>>(emptyList()) }
    var scannedBarcode by remember { mutableStateOf("") }
    var showQtyDialog by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }
    var showSeparatorDialog by remember { mutableStateOf(false) }
    var editItem by remember { mutableStateOf<RowItem.Item?>(null) }
    var torchEnabled by remember { mutableStateOf(false) }

    var qtyInput by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf("") }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val isDialogOpen = showQtyDialog || showManualDialog || showSeparatorDialog || editItem != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(12.dp)
    ) {
        Text(
            text = "ورقة تحويل بين الفروع",
            style = MaterialTheme.typography.headlineSmall
        )

        Spacer(modifier = Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .clipToBounds()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            if (hasCameraPermission) {
                BarcodeCameraPreview(
                    isScanningEnabled = !isDialogOpen,
                    torchEnabled = torchEnabled,
                    onBarcodeDetected = { code ->
                        scannedBarcode = code
                        showQtyDialog = true
                    }
                )
                SmallFloatingActionButton(
                    onClick = { torchEnabled = !torchEnabled },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                    containerColor = if (torchEnabled) Color(0xFFFFD54F) else Color(0xAA000000),
                    contentColor = if (torchEnabled) Color.Black else Color.White
                ) {
                    Text(if (torchEnabled) "🔦" else "💡")
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("مطلوب صلاحية الكاميرا لمسح الباركود", color = Color.White)
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text("منح الصلاحية")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Button(
            onClick = { showManualDialog = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("✍️ إدخال يدوي - اذا الكاميرا ما قرأت")
        }

        Text(
            text = "عدد الأصناف: ${list.filterIsInstance<RowItem.Item>().size}",
            modifier = Modifier.padding(vertical = 8.dp),
            style = MaterialTheme.typography.titleMedium
        )

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(list, key = { it.id }) { row ->
                when (row) {
                    is RowItem.Item -> {
                        var totalDrag by remember(row.id) { mutableFloatStateOf(0f) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { editItem = row }
                                .pointerInput(row.id) {
                                    detectHorizontalDragGestures(
                                        onDragEnd = {
                                            if (totalDrag < -120f) {
                                                list = list.filterNot { it.id == row.id }
                                            }
                                            totalDrag = 0f
                                        },
                                        onDragCancel = { totalDrag = 0f },
                                        onHorizontalDrag = { _, dragAmount ->
                                            totalDrag += dragAmount
                                        }
                                    )
                                }
                                .padding(vertical = 10.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(row.barcode, modifier = Modifier.weight(1f))
                            Text(row.name, modifier = Modifier.weight(1f))
                            Text(row.qty.toString(), modifier = Modifier.weight(0.5f))
                            Text(
                                text = "🗑️",
                                modifier = Modifier
                                    .clickable { list = list.filterNot { it.id == row.id } }
                                    .padding(horizontal = 4.dp)
                            )
                        }
                        HorizontalDivider()
                    }

                    is RowItem.Separator -> {
                        Text(
                            text = "--- ${row.branchName} ---",
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp)
                                .background(Color(0xFFFFF3CD))
                                .clickable { list = list.filterNot { it.id == row.id } }
                                .padding(10.dp),
                            color = Color.Black
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Button(onClick = { showSeparatorDialog = true }) {
                Text("--- فاصل فرع ---")
            }
            Button(
                onClick = {
                    if (list.isEmpty()) {
                        Toast.makeText(context, "الورقة فارغة", Toast.LENGTH_SHORT).show()
                    } else {
                        val file = exportToExcel(context, list)
                        onSendEmail(file)
                    }
                }
            ) {
                Text("💾 حفظ + 📧 ارسال")
            }
        }
    }

    if (showQtyDialog) {
        AlertDialog(
            onDismissRequest = { showQtyDialog = false },
            title = { Text("باركود: $scannedBarcode") },
            text = {
                Column {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("اسم الصنف") },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = qtyInput,
                        onValueChange = { qtyInput = it },
                        label = { Text("الكمية") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        list = list + RowItem.Item(
                            barcode = scannedBarcode,
                            name = nameInput.trim(),
                            qty = qtyInput.toIntOrNull() ?: 1
                        )
                        qtyInput = ""
                        nameInput = ""
                        showQtyDialog = false
                    }
                ) {
                    Text("تم - مسح اللي بعده")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        qtyInput = ""
                        nameInput = ""
                        showQtyDialog = false
                    }
                ) {
                    Text("إلغاء")
                }
            }
        )
    }

    if (showManualDialog) {
        var mBarcode by remember { mutableStateOf("") }
        var mName by remember { mutableStateOf("") }
        var mQty by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showManualDialog = false },
            title = { Text("إدخال يدوي") },
            text = {
                Column {
                    OutlinedTextField(
                        value = mBarcode,
                        onValueChange = { mBarcode = it },
                        label = { Text("باركود الصنف") },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = mName,
                        onValueChange = { mName = it },
                        label = { Text("اسم الصنف") },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = mQty,
                        onValueChange = { mQty = it },
                        label = { Text("الكمية") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        list = list + RowItem.Item(
                            barcode = mBarcode.trim(),
                            name = mName.trim(),
                            qty = mQty.toIntOrNull() ?: 1
                        )
                        showManualDialog = false
                    }
                ) {
                    Text("إضافة ورجوع للكاميرا")
                }
            },
            dismissButton = {
                TextButton(onClick = { showManualDialog = false }) {
                    Text("إلغاء")
                }
            }
        )
    }

    if (showSeparatorDialog) {
        var bName by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showSeparatorDialog = false },
            title = { Text("فاصل فرع") },
            text = {
                OutlinedTextField(
                    value = bName,
                    onValueChange = { bName = it },
                    label = { Text("اسم الفرع - مثال: فرع مكة") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        list = list + RowItem.Separator(
                            branchName = bName.trim().ifEmpty { "فرع" }
                        )
                        showSeparatorDialog = false
                    }
                ) {
                    Text("إضافة فاصل")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSeparatorDialog = false }) {
                    Text("إلغاء")
                }
            }
        )
    }

    editItem?.let { item ->
        var eBarcode by remember(item.id) { mutableStateOf(item.barcode) }
        var eName by remember(item.id) { mutableStateOf(item.name) }
        var eQty by remember(item.id) { mutableStateOf(item.qty.toString()) }

        AlertDialog(
            onDismissRequest = { editItem = null },
            title = { Text("تعديل صنف") },
            text = {
                Column {
                    OutlinedTextField(
                        value = eBarcode,
                        onValueChange = { eBarcode = it },
                        label = { Text("باركود الصنف") },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = eName,
                        onValueChange = { eName = it },
                        label = { Text("اسم الصنف") },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = eQty,
                        onValueChange = { eQty = it },
                        label = { Text("الكمية") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val updated = item.copy(
                                barcode = eBarcode.trim(),
                                name = eName.trim(),
                                qty = eQty.toIntOrNull() ?: item.qty
                            )
                            list = list.map { if (it.id == item.id) updated else it }
                            editItem = null
                        }
                    ) {
                        Text("حفظ التعديل")
                    }
                    Button(
                        onClick = {
                            list = list.filterNot { it.id == item.id }
                            editItem = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Red)
                    ) {
                        Text("حذف")
                    }
                }
            }
        )
    }
}

@OptIn(ExperimentalGetImage::class)
@Composable
fun BarcodeCameraPreview(
    isScanningEnabled: Boolean,
    torchEnabled: Boolean,
    onBarcodeDetected: (String) -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnDetected by rememberUpdatedState(onBarcodeDetected)
    val scanningEnabledState by rememberUpdatedState(isScanningEnabled)
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    val barcodeScanner = remember { BarcodeScanning.getClient() }
    var cameraControlRef by remember { mutableStateOf<Camera?>(null) }

    LaunchedEffect(torchEnabled, cameraControlRef) {
        cameraControlRef?.cameraControl?.enableTorch(torchEnabled)
    }

    DisposableEffect(Unit) {
        onDispose {
            cameraExecutor.shutdown()
            barcodeScanner.close()
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            }
            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)

            cameraProviderFuture.addListener({
                val cameraProvider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                val imageAnalyzer = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { analysis ->
                        analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                            val mediaImage = imageProxy.image
                            if (mediaImage != null && scanningEnabledState) {
                                val image = InputImage.fromMediaImage(
                                    mediaImage,
                                    imageProxy.imageInfo.rotationDegrees
                                )
                                barcodeScanner.process(image)
                                    .addOnSuccessListener { barcodes ->
                                        val firstValue = barcodes.firstOrNull()?.rawValue
                                        if (!firstValue.isNullOrBlank() && scanningEnabledState) {
                                            ContextCompat.getMainExecutor(ctx).execute {
                                                currentOnDetected(firstValue)
                                            }
                                        }
                                    }
                                    .addOnCompleteListener {
                                        imageProxy.close()
                                    }
                            } else {
                                imageProxy.close()
                            }
                        }
                    }

                try {
                    cameraProvider.unbindAll()
                    cameraControlRef = cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        imageAnalyzer
                    )
                } catch (_: Exception) {
                }
            }, ContextCompat.getMainExecutor(ctx))

            previewView
        }
    )
}

private fun escapeXml(value: String): String {
    return value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}

private fun inlineStrCell(ref: String, value: String): String {
    return """<c r="$ref" t="inlineStr"><is><t>${escapeXml(value)}</t></is></c>"""
}

private fun numberCell(ref: String, value: Int): String {
    return """<c r="$ref" t="n"><v>$value</v></c>"""
}

fun exportToExcel(context: Context, rows: List<RowItem>): File {
    val sheetRows = StringBuilder()

    // Header row (Row 1)
    sheetRows.append("""<row r="1">""")
    sheetRows.append(inlineStrCell("A1", "باركود الصنف"))
    sheetRows.append(inlineStrCell("B1", "اسم الصنف"))
    sheetRows.append(inlineStrCell("C1", "الكمية"))
    sheetRows.append("</row>")

    rows.forEachIndexed { index, row ->
        val r = index + 2
        sheetRows.append("""<row r="$r">""")
        when (row) {
            is RowItem.Item -> {
                sheetRows.append(inlineStrCell("A$r", row.barcode))
                sheetRows.append(inlineStrCell("B$r", row.name))
                sheetRows.append(numberCell("C$r", row.qty))
            }
            is RowItem.Separator -> {
                sheetRows.append(inlineStrCell("A$r", ""))
                sheetRows.append(inlineStrCell("B$r", "--- ${row.branchName} ---"))
                sheetRows.append(inlineStrCell("C$r", ""))
            }
        }
        sheetRows.append("</row>")
    }

    val sheetXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetViews>
    <sheetView rightToLeft="1" workbookViewId="0"/>
  </sheetViews>
  <cols>
    <col min="1" max="1" width="22" customWidth="1"/>
    <col min="2" max="2" width="28" customWidth="1"/>
    <col min="3" max="3" width="12" customWidth="1"/>
  </cols>
  <sheetData>$sheetRows</sheetData>
</worksheet>"""

    val contentTypesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
</Types>"""

    val relsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

    val workbookRelsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
</Relationships>"""

    val workbookXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    <sheet name="ورقة التحويل" sheetId="1" r:id="rId1"/>
  </sheets>
</workbook>"""

    val file = File(context.cacheDir, "transfer.xlsx")
    ZipOutputStream(BufferedOutputStream(FileOutputStream(file))).use { zip ->
        fun putEntry(name: String, content: String) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(content.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        putEntry("[Content_Types].xml", contentTypesXml)
        putEntry("_rels/.rels", relsXml)
        putEntry("xl/_rels/workbook.xml.rels", workbookRelsXml)
        putEntry("xl/workbook.xml", workbookXml)
        putEntry("xl/worksheets/sheet1.xml", sheetXml)
    }
    return file
}
