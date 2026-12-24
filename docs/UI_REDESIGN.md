# Redesign UI editor 1.4.38

Status: terkompilasi terhadap android.jar (stub AndroidX) dan 157 tes unit lulus di JVM; belum dibuild Gradle atau dicek di perangkat.

## Audit dan pemetaan aksi
Semua aksi tetap lewat `EditorHost.edit/preview`; engine, render, proyek, dan Undo/Redo tidak diubah.

| Aksi | Komponen |
|---|---|
| Menu, Undo, Redo, mode, Ekspor | `EditorTopBar` (tidak diubah) |
| Filter, Adjust, Efek, Trim, Ekspor | `EditorDock`, kartu alat |
| Pilih lajur, klip, keyframe; scrub | `TimelineView` |
| Potong, Mulai/Akhiri di playhead | `TimelinePanel`, baris aksi |
| Color, Effects, Layers, Audio, Tools | `StudioInspector` |
| Cari, kategori, favorit, terbaru, pasang | `StudioPanel` |
| Parameter dan stack efek | `FxPanel` |

## Komponen
- `ThemeApplier`: tag `vt:tile`, `vt:nav`, `vt:panel`, `vt:seek` (warna dari tema).
- `EditorUi.bar`: tombol sama lebar tanpa gulir.
- `TimelineView`: ruler, lajur, klip, keyframe, playhead. `CurveView`: kisi dan kurva bertema.

## Spesifikasi layout
- Jarak 4/8/12dp; sudut 16dp (kartu, panel), 8dp (klip).
- Timeline 192dp, empat lajur sama tinggi.
- Library: 3 kolom (2 di bawah 360dp); kategori maksimal 4 kolom.

Timeline: zoom 1x/2x/4x; seret klip berbingkai ke klip lain untuk memindahkan urutan.

## Tes
Ditambah: pemilihan klip (`EditorDockTest`). Tampilan belum punya tes.

## Tambahan terakhir
Seret keyframe di timeline; pintasan kekuatan per efek; kolom library mengikuti lebar panel landscape;
judul dan kartu mode Converter disamakan dengan editor.

## Belum dikerjakan
Parameter engine baru per efek, penataan ulang penuh Converter, tes instrumentasi UI, screenshot sebelum/sesudah.
