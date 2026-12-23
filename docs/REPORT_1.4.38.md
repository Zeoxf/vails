# Laporan akhir remodel (basis 1.4.34, hasil 1.4.38)

Tahap 1-3 lolos clean, assembleDebug, dan test di Code On the Go. Tahap 4 (1.4.38) belum dikompilasi.

## Berkas (kumulatif)
Baru:
- EngineSheet.kt
- Tokens.kt
- ConvertOptions.kt
- QueueCard.kt
- ConvertOptionsTest.kt
- EffectLibraryTest.kt
- EngineBadgeTest.kt

Diubah:
- README.md
- build.gradle.kts
- ConverterContract.kt
- EditorPresets.kt
- AlbumAdapter.kt
- AlbumScreen.kt
- DownloaderPanel.kt
- InfiniteSelectorView.kt
- ModuleHeader.kt
- ConversionRunner.kt
- ConverterActivity.kt
- QueueText.kt
- EditorDock.kt
- EditorStage.kt
- EditorUi.kt
- EffectCatalog.kt
- EffectStack.kt
- FxPanel.kt
- TimelinePanel.kt
- TimelineView.kt
- StudioInspector.kt
- StudioPanel.kt
- StudioState.kt
- EditorDockTest.kt
- PackEffectTest.kt
- CONTRACT.md
- manifest.json

## Efek
| Efek | Kategori | Status |
|---|---|---|
| Mono, Negatif | Basic | Ada |
| Gaussian Blur | Blur | Ada |
| Vignette, Glow, Lens Flare | Light | Ada |
| Hue, LUT .cube | Color | Ada (LUT diimpor di Studio - Color) |
| Motion Blur | Motion | Ada |
| Distorsi Lensa | Distortion | Ada |
| Sepia, Fade | Film | Ada |
| Film Grain | Texture | Ada |
| Sharpen | Sharpen | Ada |
| Pixelate | Stylize | Ada |
| Overlay, blend, mask | Compositing | Ada di Layers, bukan kartu efek |
| Transisi antarklip | Transition | Rencana |

"Ada" = preview foto dan ekspor FFmpeg tersambung. Urutan stack = urutan render untuk efek berparameter;
filter warna selalu pertama dan vignette terakhir.

## Keterbatasan
- Belum ada HSL, kurva warna, equalizer, atau volume track utama.
- Satu overlay foto; belum ada track video bebas.
- Preview efek saat video diputar belum ada.
- Progres konversi tanpa persentase; metadata tidak bisa diedit.
- Tidak ada tes UI di perangkat; tes berjalan di JVM.
