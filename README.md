# psdview

A small Android app for opening Photoshop `.psd` files, viewing their layers,
and toggling layer visibility. Written in Kotlin with Jetpack Compose. The PSD
parser is written from scratch in pure Kotlin with no third party PSD
dependency.

## What it does

- Opens `.psd` files picked from anywhere on the device via the system file
  picker (Storage Access Framework), or via "Open with" from a file manager.
- Shows the full layer list with each layer's name and visibility state.
- Tapping a layer row toggles that layer on or off. The canvas re-composites
  instantly.
- Supports pinch to zoom, one finger drag to pan, and zooms around the pinch
  centroid so the point under your fingers stays under your fingers.
- Honors per layer opacity and the hidden flag stored in the PSD.
- Foldables (for example Samsung Z Fold) resize in place on unfold without
  restarting the activity. State like zoom, pan, and layer toggles is
  preserved.
- The layer panel scrolls with your finger when the layer list is tall.
- Landscape or tablet layouts (>=720dp wide) show the canvas and layer panel
  side by side. Narrower screens stack them vertically.

## What's supported

- PSD version 1 (the standard Photoshop file, not PSB).
- 8 bit per channel, RGB or RGBA color mode.
- Raw and PackBits (RLE) channel compression.
- Layer bounds, names (including Unicode via the `luni` block), opacity,
  blend mode identifier, and visibility flag.

## Known limitations

- Blend modes other than normal render as normal with the layer's alpha.
  Multiply, screen, overlay, and friends are not implemented.
- No layer effects (drop shadow, stroke, outer glow, and so on).
- No smart objects, no adjustment layers, no live text rendering. Only what
  is baked into raster form inside the PSD shows up.
- No 16 or 32 bit depth, no CMYK, no Lab. The parser throws a clear error
  message in those cases.
- ZIP compressed channel data (PSD compression modes 2 and 3) is not decoded.
  Rare in practice.
- Group layers are flattened. Group header and bounding marker records are
  dropped from the list, so the children appear as a flat list.
- Large PSDs (a few thousand pixels per side with many layers) may run out of
  memory because every layer becomes its own `ARGB_8888` `Bitmap`.

## Quick start

### Requirements

- Android Studio Hedgehog or newer (Koala, Ladybug, Meerkat all work).
- JDK 17 (bundled with Android Studio).
- Android SDK with API 34 installed.

### Open and run

1. Clone this repo and open the project folder in Android Studio. Let the
   Gradle sync finish. The wrapper is bundled, so the first sync will download
   Gradle 8.9 and Android Gradle Plugin 8.5.2.
2. Plug in a physical device with USB debugging enabled, or start an emulator
   from Device Manager.
3. Pick the device in the top toolbar, then press Run (Shift+F10 or the green
   play button).

### Putting PSD files on the device

From Android Studio:

1. View > Tool Windows > Device Explorer.
2. Pick the running device from the dropdown.
3. Navigate to `/storage/emulated/0/Download`.
4. Drag `.psd` files into the panel, or right click > Upload.

From the command line with adb:

```
adb push "path/to/file.psd" /sdcard/Download/
```

### Using the app

- Tap **Open** in the top bar. Pick any `.psd` through the system file picker.
  If Downloads is not visible, open the picker's menu and show internal
  storage.
- Pinch on the canvas to zoom, drag with one finger to pan.
- Tap a layer row in the side panel to toggle it. Use the **All** and **None**
  shortcuts to flip every layer at once.
- Layers in the panel appear top down (the topmost layer is at the top of the
  list, matching the Photoshop layer panel order).

## Project layout

```
app/
  src/main/
    AndroidManifest.xml
    java/com/example/psdview/
      MainActivity.kt        Compose UI: top bar, picker, canvas, layer list
      PsdViewModel.kt        Coroutine backed load, layer visibility state
      psd/PsdParser.kt       PSD parser: header, layers, RLE, composite
    res/                     Theme, icon, strings
build.gradle.kts             Root build script
app/build.gradle.kts         App module build script
settings.gradle.kts
gradle/wrapper/              Gradle wrapper (8.9)
```

### How the parser works

`PsdParser.parse(bytes)` returns a `PsdDocument`:

- `width`, `height` from the PSD header.
- A `List<PsdLayer>` in bottom to top draw order. Each layer carries its
  bounds, name, opacity, visibility, blend mode identifier, and the decoded
  pixels as an ARGB `IntArray`.
- An optional composite `IntArray` recovered from the PSD's image data
  section (the flattened preview Photoshop embeds for compatibility).

The `PsdViewModel` wraps each layer's `IntArray` in an `android.graphics.Bitmap`
via `Bitmap.createBitmap(pixels, width, height, ARGB_8888)`. The Compose
`Canvas` then draws each layer in order with `drawImage`, using the layer's
own `(left, top)` offset and opacity.

## License

MIT. See headers in individual files or add a `LICENSE` file as you see fit.
