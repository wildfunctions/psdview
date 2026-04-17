package com.example.psdview

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    private val viewModel: PsdViewModel by viewModels()

    // URIs arriving via intent (launcher "Open with") are handed to the composable.
    private var pendingUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingUri = intentUri()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                PsdScreen(
                    viewModel = viewModel,
                    openUri = { uri -> viewModel.load(uri, queryDisplayName(uri)) },
                )
                LaunchedEffect(pendingUri) {
                    pendingUri?.let { viewModel.load(it, queryDisplayName(it)) }
                    pendingUri = null
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingUri = intentUri()
    }

    private fun intentUri(): Uri? =
        if (intent?.action == Intent.ACTION_VIEW) intent?.data else null

    private fun queryDisplayName(uri: Uri): String? = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment
    } catch (_: Throwable) {
        uri.lastPathSegment
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PsdScreen(viewModel: PsdViewModel, openUri: (Uri) -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) openUri(uri)
    }
    val launch = { picker.launch(arrayOf("*/*")) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("PSD View", fontWeight = FontWeight.SemiBold)
                        viewModel.fileName?.let {
                            Text(it, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                actions = {
                    TextButton(onClick = { launch() }) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null)
                        Text(" Open", modifier = Modifier.padding(start = 4.dp))
                    }
                },
            )
        },
    ) { padding ->
        Surface(
            modifier = Modifier.fillMaxSize().padding(padding),
            color = MaterialTheme.colorScheme.background,
        ) {
            when {
                viewModel.isLoading -> LoadingState()
                viewModel.error != null -> ErrorState(viewModel.error!!, launch)
                viewModel.document == null -> EmptyState(launch)
                else -> LoadedState(viewModel)
            }
        }
    }
}

@Composable
private fun EmptyState(onPick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("No PSD loaded.", fontSize = 18.sp)
        Text("Tap Open to pick a .psd file.", fontSize = 14.sp, color = Color.Gray)
        Button(onClick = onPick, modifier = Modifier.padding(top = 16.dp)) {
            Icon(Icons.Default.FolderOpen, contentDescription = null)
            Text(" Open PSD", modifier = Modifier.padding(start = 6.dp))
        }
    }
}

@Composable
private fun LoadingState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Text("Parsing…", modifier = Modifier.padding(top = 12.dp))
        }
    }
}

@Composable
private fun ErrorState(msg: String, onPick: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Couldn't load PSD", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text(msg, fontSize = 13.sp, color = Color(0xFFFF8B8B), modifier = Modifier.padding(top = 8.dp))
        Button(onClick = onPick, modifier = Modifier.padding(top = 16.dp)) { Text("Pick another file") }
    }
}

@Composable
private fun LoadedState(vm: PsdViewModel) {
    val config = LocalConfiguration.current
    val isWide = config.screenWidthDp >= 720
    if (isWide) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxSize()) { CanvasArea(vm) }
            Box(Modifier.width(1.dp).fillMaxHeight().background(Color(0xFF2A2A2A)))
            Box(Modifier.width(280.dp).fillMaxSize()) { LayerPanel(vm) }
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) { CanvasArea(vm) }
            Divider()
            Box(Modifier.fillMaxWidth().weight(0.9f)) { LayerPanel(vm) }
        }
    }
}

@Composable
private fun CanvasArea(vm: PsdViewModel) {
    val doc = vm.document ?: return
    var scale by remember(doc) { mutableStateOf(1f) }
    var offsetX by remember(doc) { mutableStateOf(0f) }
    var offsetY by remember(doc) { mutableStateOf(0f) }
    var fitted by remember(doc) { mutableStateOf(false) }

    val imageBitmaps = remember(vm.loadedLayers) {
        vm.loadedLayers.map { it.bitmap?.asImageBitmap() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF1A1A1A))
            .pointerInput(doc) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(0.05f, 20f)
                    val actualZoom = newScale / scale
                    // Keep the content point under the pinch centroid pinned while zooming.
                    offsetX = centroid.x - (centroid.x - offsetX) * actualZoom + pan.x
                    offsetY = centroid.y - (centroid.y - offsetY) * actualZoom + pan.y
                    scale = newScale
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (!fitted && doc.width > 0 && doc.height > 0) {
                val fit = minOf(size.width / doc.width, size.height / doc.height) * 0.95f
                scale = if (fit > 0f) fit else 1f
                offsetX = (size.width - doc.width * scale) / 2f
                offsetY = (size.height - doc.height * scale) / 2f
                fitted = true
            }

            withTransform({
                translate(offsetX, offsetY)
                scale(scale, scale, pivot = Offset.Zero)
            }) {
                drawRect(
                    color = Color(0xFF2B2B2B),
                    topLeft = Offset.Zero,
                    size = Size(doc.width.toFloat(), doc.height.toFloat()),
                )
                for (i in vm.loadedLayers.indices) {
                    if (i >= vm.layerVisibility.size || !vm.layerVisibility[i]) continue
                    val ll = vm.loadedLayers[i]
                    val ib = imageBitmaps[i] ?: continue
                    val layer = ll.layer
                    drawImage(
                        image = ib,
                        topLeft = Offset(layer.left.toFloat(), layer.top.toFloat()),
                        alpha = layer.opacity / 255f,
                    )
                }
            }
        }
    }
}

@Composable
private fun LayerPanel(vm: PsdViewModel) {
    Column(Modifier.fillMaxSize().background(Color(0xFF141414))) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Layers (${vm.loadedLayers.size})", fontWeight = FontWeight.SemiBold)
            Row {
                TextButton(onClick = { vm.setAll(true) }) { Text("All") }
                TextButton(onClick = { vm.setAll(false) }) { Text("None") }
            }
        }
        Divider(color = Color(0xFF2A2A2A))
        // Top-down display (reverse of file's bottom-up order).
        val indexed = vm.loadedLayers.withIndex().toList().asReversed()
        LazyColumn(contentPadding = PaddingValues(vertical = 4.dp)) {
            items(indexed, key = { it.index }) { (idx, ll) ->
                LayerRow(
                    name = ll.layer.name,
                    visible = vm.layerVisibility.getOrElse(idx) { false },
                    onToggle = { vm.toggle(idx) },
                    hasRaster = ll.bitmap != null,
                )
            }
        }
    }
}

@Composable
private fun LayerRow(name: String, visible: Boolean, onToggle: () -> Unit, hasRaster: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
            if (visible) Icon(Icons.Default.Visibility, contentDescription = "Hide")
            else Icon(Icons.Default.VisibilityOff, contentDescription = "Show", tint = Color.Gray)
        }
        Text(
            text = name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (hasRaster) Color.White else Color.Gray,
            modifier = Modifier.padding(start = 8.dp).weight(1f),
        )
    }
}
