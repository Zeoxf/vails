# Laporan remodel 1.4.29 – 1.4.34

## Status verifikasi
- 1.4.32: build berhasil (dilaporkan pengguna).
- 1.4.33 dan 1.4.34: belum dikompilasi, belum diuji.

## Selesai
- `ModuleHeader` di Converter, Downloader, Viewer.
- Converter: kartu media + thumbnail, kartu mode dan preset, opsi berkelompok, antrean dengan konversi ulang/hapus.
- Studio: Color, Effects, Layers, Audio, Tools. Simple berikon. Timeline bertema, potong di playhead.
- Effect Library: pratinjau, favorit, stack (urut, duplikat, matikan, kekuatan, keyframe, bandingkan).
- Paket efek tervalidasi lewat importer paket yang ada (ID, versi, SHA-256, `minEngine`).

## Efek
| Sudah ditulis (1.4.34 belum diuji) | Rencana |
|---|---|
| Mono, Sepia, Fade, Negatif, Vignette, LUT, Gaussian Blur, Sharpen, Motion Blur, Glow, Lens Flare, Pixelate, Distorsi Lensa, Film Grain, Hue | Transisi antarklip, compositing lanjutan |

## Belum selesai
- Inspector kontekstual Timeline; lebih dari satu overlay/track video bebas.
- HSL, equalizer, waveform di Studio; kurva warna di Studio.
- Efek terbaru (recent); preview efek saat video diputar.
- Progres persentase konversi (engine hanya melaporkan tahap); edit metadata.
- Tes navigasi Editor, tema, pilihan preset/media Converter (logikanya masih di Activity).
- Uji landscape dan layar kecil di perangkat.

## Batasan
- Filter, LUT, Vignette posisinya tetap; hanya efek stack yang bisa diurutkan.
- Sharpen di preview bisa tampak lebih kuat daripada hasil resolusi besar.
- Paket efek hanya menyusun efek bawaan; tidak membawa kode atau gambar pratinjau.
