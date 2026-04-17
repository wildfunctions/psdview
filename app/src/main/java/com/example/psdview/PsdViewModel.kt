package com.example.psdview

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.psdview.psd.PsdDocument
import com.example.psdview.psd.PsdLayer
import com.example.psdview.psd.PsdParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LoadedLayer(val layer: PsdLayer, val bitmap: Bitmap?)

class PsdViewModel(app: Application) : AndroidViewModel(app) {

    var document by mutableStateOf<PsdDocument?>(null)
        private set
    var loadedLayers by mutableStateOf<List<LoadedLayer>>(emptyList())
        private set
    val layerVisibility = mutableStateListOf<Boolean>()

    var fileName by mutableStateOf<String?>(null)
        private set
    var isLoading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun load(uri: Uri, displayName: String?) {
        if (isLoading) return
        isLoading = true
        error = null
        fileName = displayName
        viewModelScope.launch {
            try {
                val (doc, loaded) = withContext(Dispatchers.IO) {
                    val bytes = getApplication<Application>().contentResolver
                        .openInputStream(uri)
                        ?.use { it.readBytes() }
                        ?: throw IllegalStateException("Could not open file")
                    val parsed = PsdParser.parse(bytes)
                    val layersWithBitmaps = parsed.layers.map { layer ->
                        val bmp = if (layer.hasRaster && layer.pixels != null) {
                            Bitmap.createBitmap(layer.pixels, layer.width, layer.height, Bitmap.Config.ARGB_8888)
                        } else null
                        LoadedLayer(layer, bmp)
                    }
                    parsed to layersWithBitmaps
                }
                document = doc
                loadedLayers = loaded
                layerVisibility.clear()
                layerVisibility.addAll(loaded.map { it.layer.visible })
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
                document = null
                loadedLayers = emptyList()
                layerVisibility.clear()
            } finally {
                isLoading = false
            }
        }
    }

    fun toggle(index: Int) {
        if (index in layerVisibility.indices) {
            layerVisibility[index] = !layerVisibility[index]
        }
    }

    fun setAll(visible: Boolean) {
        for (i in layerVisibility.indices) layerVisibility[i] = visible
    }
}
