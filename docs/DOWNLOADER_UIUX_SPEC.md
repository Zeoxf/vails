# Vails 1.2.1 — Spesifikasi UI/UX Downloader (beranda default)

Dasar: kode 1.1.15. UI tetap View + XML (tanpa Compose, tanpa dependensi baru) agar ringan di Code on the Go.
Batas paket: `contract/` model murni dan antarmuka; `core/downloader/` mesin; `core/downloader/ui/` tampilan; `features/*` hanya dipanggil lewat `ModuleRouter`.

## 1. Header dan drawer
- Kubah signature tinggi 160dp, menyusut ke bar 56dp mengikuti scroll (progres p = scrollY/104dp). Signature alpha = 1-p, skala 1→0,6. Tanpa animasi otomatis.
- Pill modul "Downloader" menempel di dasar kubah; saat ciut pindah ke tengah bar. Ketuk = drawer kiri.
- Titik 3 kiri/kanan (48dp) selalu terlihat. Kiri = modul; kanan = sistem. Geser tepi tetap ditangani DualEdgeDrawerLayout.
- Badge `Raw Registry` (sinkron Raw otomatis; OFF = cache/bawaan) dan `Manual Bridge` (izinkan Bridge sebagai cadangan terakhir). Ketuk = toggle. Teks selalu memuat ON/OFF, bukan warna saja.
- Implementasi: `CollapsingDomeHeader : FrameLayout`, digerakkan `ScrollView.setOnScrollChangeListener` (API 23+).

## 2. Intake dan picker
- Kolom URL 1–4 baris. Lebih dari satu tautan = batch (maks 20); tautan ditolak tetap di kolom.
- Chip tipe: Auto, Media, Archive, Plugin. Jika Media: chip format Video/Audio dan kualitas (memakai `videoQuality`, `audioOnly`).
- Toggle SHA-256 hanya untuk satu tautan.
- `Catatan draft` tampil di kartu pada semua status sebelum selesai; tertaut ke aset saat commit.
- Picker sheet (multi-item): grid 3 kolom, filter Semua/Video/Foto/Audio, pilih semua, tombol `Unduh n item`. Geser gambar penuh = carousel. Tutup sheet = tidak ada yang diunduh.
- Butuh `PickerMode.ASK`: resolver mengembalikan item tanpa mengantre ekstra; entri PAUSED berbendera `awaitingPick`, daftar item disimpan di queue JSON.

## 3. Dua layout
Toggle `Kartu | Tabel` di header antrean, disimpan di DownloadPrefs. Satu daftar data, dua binder.

| Elemen | Token tema |
|---|---|
| Kartu | colors.surface, outline; progres gradients.primary |
| Header tabel | gradients.tableHeader, jatuh ke surfaces.table_header_bg |
| Baris | surfaces.table_row_even / table_row_odd |
| Garis | surfaces.table_border |
| Judul / teks / angka-hash | fonts.display / body / mono; signature untuk "Vails" |

Kunci di berkas `.md` memakai camelCase (`tableHeaderBg`, `tableRowEven`, `tableRowOdd`, `tableBorder`). Tabel di ponsel: Nama (1fr), Status 84dp, Aksi 64dp; kolom Sumber dan Ukuran muncul mulai 600dp.

## 4. Jejak rantai dan diagnostik
Urutan yang DITAMPILKAN mengikuti mesin, bukan urutan ideal:
1. Sumber registry: Raw → cache → bawaan (bukan percobaan unduh).
2. GitHub → Direct → Pinterest → API chain (utama → cadangan → registry) → TikTok web → Bridge. Yang tidak cocok dilewati.
3. Unduh → SHA-256 → ZipGuard (arsip) → Simpan.

Direct lebih dulu karena tautan berkas tidak perlu API; Bridge terakhir karena manual. Simbol: ✓ lolos, ✗ gagal, – dilewati, … berjalan.
Sheet diagnostik: rail tahap dengan latensi, log `DiagLog` yang selalu lewat `LogSanitizer`, `Salin log`. Jika FAILED: DownloadManager (bila ada URL media), Buka di browser (`ACTION_VIEW`), Kirim ke aplikasi lain. Semua atas ketukan pengguna; DownloadManager tidak melewati SHA-256/ZipGuard dan sheet harus mengatakannya.

## 5. Dedup, jadwal, handoff
- Dedup sheet: thumbnail, alasan (URL/SHA-256/ukuran), `Buka yang lama`, `Catatan ke berkas lama`, `Unduh lagi`.
- Jadwal (sheet): Wi-Fi saja (`NET_CAPABILITY_NOT_METERED`, butuh ACCESS_NETWORK_STATE); paralel 1–4 (pool dibuat untuk 4); batas kecepatan Off/512 KB/1/5 MB per detik (token bucket di HttpTransport; tidak berlaku untuk DownloadManager/Bridge).
- Safe Redaction default ON untuk share/ekspor (`RedactionOptions`); data asli tidak berubah.
- Export Bundle: `ExportBundle.build` → zip berisi media/, meta.json, note.md.
- Handoff: `router.openAsset` (Viewer), Notes, `router.handoffToFeature` (Convert/Edit/Art). Tidak ada import `features/*`.

## 6. Wireframe
```
BERANDA                         PICKER SHEET
┌──────────────────────────┐    ┌──────────────────────────┐
│⋮        ~ Vails ~       ⋮│    │ ▂▂  7 item dari postingan│
│      [ Downloader ▾ ]    │    │ [Semua][Video][Foto][Aud]│
│[Raw: ON] [Bridge: OFF]   │    │ ┌─☑──┐ ┌─☑──┐ ┌─☐──┐    │
│┌ tautan (1–4 baris) ┐[⧉] │    │ │ ▶  │ │ 🖼 │ │ ♪  │    │
│[Auto][Media][Arc][Plug]  │    │ └────┘ └────┘ └────┘    │
│ SHA-256 ○                │    │ Pilih semua  [Unduh 2]   │
│ [      Antrekan        ] │    └──────────────────────────┘
│ Antrean 3   [Kartu|Tabel]│    DIAGNOSTIK SHEET
│┌ clip.mp4    Berjalan  ┐ │    ┌──────────────────────────┐
││ ▓▓▓▓░░ 62%  ⏸ 📝    │ │    │ Registry: cache          │
│└───────────────────────┘ │    │ – GitHub   – Direct      │
│┌ app.zip     Gagal     ┐ │    │ ✗ API utama      820 ms  │
││ Ulangi  Jejak         │ │    │ ✓ API cadangan   410 ms  │
│└───────────────────────┘ │    │ … Unduh   – SHA-256      │
└──────────────────────────┘    │ [Salin log] [Fallback ▾] │
                                └──────────────────────────┘
```

## 7. State machine
```
IDLE (panel kosong) ──antre──> QUEUED ──slot──> RESOLVING ──> RUNNING ──> VERIFYING ──> DONE
QUEUED/RESOLVING/RUNNING ⇄ PAUSED
RESOLVING/RUNNING ──gagal sementara──> QUEUED (backoff, maks 5)
RESOLVING/RUNNING/VERIFYING ──gagal tetap──> FAILED ──ulangi──> QUEUED
live ──batal──> CANCELED
```
- IDLE adalah state panel (`DownloaderUiState`), bukan status item.
- REDACTED adalah lapisan tampilan (`redacted: Boolean`), bukan status: item tetap DONE/FAILED, sumber dan @handle disamarkan. Menjadikannya status akan merusak antrean lama.

## 8. Struktur layout
```
DualEdgeDrawerLayout                activity_main.xml
├─ contentRoot
│  ├─ CollapsingDomeHeader          imgDome, imgSignature, btnMenuLeft/Right, slotModule
│  └─ ScrollView
│     └─ view_downloader_panel.xml
│        ├─ chipsSource             badge
│        ├─ etUrl, btnClear, btnPaste
│        ├─ chipsTarget, chipsFormat
│        ├─ swSha, etSha, swAutoOpen, btnQueue
│        ├─ layoutToggle
│        └─ queueContainer          item_card.xml | item_queue.xml
├─ drawer_left.xml
└─ drawer_right.xml
sheet_picker.xml · sheet_diagnostics.xml · sheet_dedup.xml · sheet_schedule.xml
```
Tag tema: `vt:card`, `vt:chip`, `vt:input`, `vt:table.header`.

## 9. Fase
| Fase | Isi | Status |
|---|---|---|
| 1 | Batch URL, badge toggle, jejak bertingkat, salin log | Dikode, belum di-build |
| 2 | Header ciut, chip format, Catatan draft di kartu, Kartu/Tabel | Dikode (ciut dua keadaan, tanpa skala bertahap), belum di-build |
| 3 | Sheet picker, diagnostik, dedup | Dikode sebagian: item 1 langsung diunduh, picker daftar tanpa thumbnail/filter/carousel; belum di-build |
| 4 | Wi-Fi saja, paralel, batas kecepatan, redaksi, Export Bundle dari antrean | Dikode, belum di-build |
