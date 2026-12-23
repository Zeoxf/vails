# Audit tahap 1 (basis: 1.4.34)

Status: "Ada" = kode tertulis dan terhubung. Kode 1.4.33 ke atas belum pernah dikompilasi atau diuji.

## Komponen dan pemilik state
| Area | Komponen pakai ulang | Pemilik state |
|---|---|---|
| Tema | ThemeApplier, Tokens, UiState | ThemeManager |
| Header | ModuleHeader, EngineBadge, EngineSheet | EngineAvailability |
| Dialog | VailsDialog, VailsInputSheet, VailsToast | - |
| Downloader | DownloaderPanel | QueueStore, DownloadScheduler |
| Viewer | AlbumScreen, ViewerHost | AlbumRepository, PlayerController |
| Converter | ConverterStage | ConverterStage (masih di UI), ConversionRunner |
| Editor | EditorTopBar, EditorDock, StudioPanel, TimelineView | EditorEngine (EditState, undo/redo), EditorSession, StudioState |
| Render | RenderGraph, PhotoRenderer/PixelFx, VideoRender (FFmpeg) | EditState |

## Efek
| Efek | Kategori | Preview foto | Ekspor video | Status |
|---|---|---|---|---|
| Mono, Sepia, Fade, Negatif | Color/Film | matriks | FFmpeg | Ada |
| Vignette | Light | RenderGraph | FFmpeg | Ada |
| LUT .cube | Color | RenderGraph | lut3d | Ada |
| Gaussian Blur, Sharpen | Blur/Sharpen | PixelFx | FFmpeg | Ada |
| Motion Blur, Glow, Lens Flare | Motion/Light | PixelFx | FFmpeg | Ada |
| Pixelate, Distorsi Lensa, Film Grain, Hue | Distortion/Texture/Color | PixelFx | FFmpeg | Ada |
| Transisi antarklip | Transition | - | - | Rencana |
| Basic, Compositing, Stylize | - | - | - | Rencana (kategori belum ada) |

## Preset Converter
| Jenis | Preset |
|---|---|
| Video | Social MP4, Kompres Ringan, M4A, MP3, WEBM, GIF, Ambil Frame, Potong Klip |
| Audio | MP3, M4A, OGG, OPUS, WAV, Potong Audio |
| Foto | Light WebP, JPG, PNG, Resize & Strip EXIF |
| Semua jenis terdeteksi | Bundle ZIP, Bundle MD+JSON, preset dari paket |

## Celah engine
- Tidak ada HSL, kurva warna (CurveView hanya untuk keyframe), atau equalizer.
- Satu overlay; belum ada track video bebas.
- Progres konversi per tahap, bukan persentase; metadata tidak bisa diedit.
- Preview efek saat video diputar belum ada.
- Logika pemilihan preset Converter masih di Activity, sehingga belum bisa diuji JVM.
