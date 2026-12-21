# Converter 1.3.0 — tahap 1 & 2

Baru: `contract/ConverterContract.kt`, `ModuleRouter.convert()` dan `convertAssets()`,
`features/converter/probe/MediaProbe.kt` dan `CapabilityRouter.kt`.

Jalur: Native → FFmpeg → Bridge (hanya bila diizinkan pengguna).
Tahap 3 (eksekusi): `contract/ConverterHost.kt` (pintu ke Library/Notes yang dipasang core),
`features/converter/exec/` → `Control.kt` (JobControl, StorageGuard, stub FFmpeg/Bridge),
`NativeEngine.kt` (foto, teks, ZIP terverifikasi), `ConversionRunner.kt` (.part, retry, dedup, commit atomik, sidecar, backlink).
Belum: UI, mesin FFmpeg/Bridge nyata, encoder audio bawaan (stub), bake redaksi, trim video,
pemasangan `ConverterHost` oleh core, dan pemanggilan runner dari `ConverterEntry`.
Verifikasi: seluruh sumber dikompilasi dengan kotlinc 1.9.24 + android-34 (bukan Gradle penuh).

Tahap 4 (UI + sambungan): `features/converter/ui/ConverterActivity.kt` (header, badge kapabilitas, mode Quick/Studio/Batch,
antrean Kartu/Tabel, Jeda/Lanjut/Batal, Salin Log tersensor, bar aksi akhir), `ConverterEntry` kini membuka layar,
`core/library/ConverterHostImpl.kt` dipasang di `Library.init`, activity terdaftar di manifest.
Belum: saklar Bridge di UI, mesin FFmpeg/Bridge nyata, encoder audio bawaan, bake redaksi, trim video,
tombol "Kirim ke Converter" di Album/Viewer.

Tahap 5 (titik masuk): tombol "Konversi" di bar multi-select Album (lewat `ModuleRouter.convertAssets`),
menu Viewer "Konversi" membawa klip A-B (`clipInMs`/`clipOutMs`) bila loop A-B aktif.
Catatan: klip baru dicatat di sidecar dan backlink; pemotongan video sebenarnya menunggu mesin FFmpeg.

Tahap 6 (audio bawaan): `exec/NativeAudio.kt` + `AudioFormats.kt` — decode MediaExtractor/MediaCodec → WAV (PCM16),
M4A (AAC-LC via MediaMuxer) atau AAC ADTS; trim klip dari Viewer (clipInMs/clipOutMs); ekstrak audio dari video.
Batas: maks. stereo, hanya codec yang didekode perangkat; presisi trim mengikuti frame sinkron.
Header ADTS/WAV diuji; alur MediaCodec belum diuji di perangkat.

Tahap 7 (pemasangan modul): `features/converter/module/` (ModuleManifest, FfmpegModule, FfmpegCommands),
`exec/FfmpegEngine.kt` (menyiapkan input, menyusun argumen, memanggil backend), chip "Modul FFmpeg" di UI.
Belum: pemuat backend dari paket (JNI/exec) — lihat docs/MODUL_FFMPEG.md.

Tambahan (versionCode 46): `exec/PhotoBake.kt` (redaksi, crop, rotate, watermark foto via Studio), multi-select di Batch.
Uji: `./gradlew assembleDebug` (belum dijalankan; Kotlin lolos kotlinc 1.9.24 + android-34 dengan stub R/androidx); lalu di perangkat coba redaksi+crop, Batch pilih sebagian.
Juga: Handoff, Impor hasil, Dari Library (termasuk unduhan), dome header.
FFmpeg: opsional lewat AAR di app/libs (src/ffmpeg vs src/noffmpeg); impor paket ZIP dihapus dari UI. Video H.264 memakai h264_mediacodec (LGPL, tanpa x264).
