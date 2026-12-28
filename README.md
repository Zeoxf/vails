# Vails

Suite media open-source untuk Android (Kotlin), lisensi MIT.

- `:contract` kontrak modul dan router.
- `:core` beranda, Viewer, Downloader, paket, tema.
- `:features:art`, `:features:converter`, `:features:editor` fitur opsional saat build.

Rilis: **Universal** (semua fitur) dan **Core** (tanpa Art, Converter, Editor).

## Modul tambahan (APK Core)

Buka **Impor Paket**, pilih Art, Converter, atau Editor, lalu **Unduh dari GitHub**. Paket `.vmod` menyatu tanpa memasang aplikasi lain (Android 9+). Setelah Vails diperbarui, unduh ulang modulnya.

## Cadangan

**Tampilan & penyimpanan** menyediakan cadangan pengaturan dan proyek. Berkas media asli tidak ikut.

Build: `./gradlew :app:assembleDebug`
Test: `./gradlew :core:testDebugUnitTest :features:art:testDebugUnitTest :features:converter:testDebugUnitTest :features:editor:testDebugUnitTest`

Komponen pihak ketiga: `THIRD_PARTY_NOTICES.md` (font: `docs/fonts-OFL.txt`).

## Art (Sketch)

- Kuas, penghapus, isi warna, pipet, garis, kotak, dan oval, dengan ukuran dan opacity.
- Sampai 8 layer: opacity, blend, sembunyi, gandakan, satukan, ganti nama, dan impor gambar.
- Dua jari untuk zoom dan geser. Warna bebas lewat kode HEX.
- Kanvas sampai 2048 px, autosave, proyek `.vailsart`, ekspor PNG/JPG, dan bagikan.

## Changelog

### 1.4.60 (versionCode 109)
- Art: alat bentuk, zoom dua jari, warna HEX, operasi layer, impor gambar, kanvas bebas, bagikan. Belum dikompilasi.

### 1.4.59 (versionCode 108)
- Preview semua efek lewat Media3; efek tanpa shader diproses CPU pada 480p. Belum dikompilasi.

### 1.4.58 (versionCode 107)
- FxRouter: semua efek masuk jalur Transformer (shader, LUT otomatis, atau cadangan CPU). Belum dikompilasi.

### 1.4.57 (versionCode 106)
- ShaderFx: satu mesin shader untuk efek; 12 efek (Light, Blur, Sharpen, Stylize, Texture) kini di GPU. Belum dikompilasi.

### 1.4.56 (versionCode 105)
- Neon Glow menjadi shader GPU (preview dan ekspor). Ekspor video dengan editan dasar + Neon Glow lewat Media3 Transformer. Belum dikompilasi.

### 1.4.55 (versionCode 104)
- Timeline: seret ujung klip untuk trim, tahan untuk pindah urutan, cubit untuk zoom. Studio: sampai 8 layer teks/gambar dengan urutan, sembunyi, kunci, ukuran, opasitas, dan waktu tampil. Belum dikompilasi.

### 1.4.54 (versionCode 103)
- Teks satu lapisan di semua mode: isi, ukuran, warna, geser posisi; ikut ke ekspor foto dan render video. Belum dikompilasi.

### 1.4.53 (versionCode 102)
- Perbaikan kompilasi preview, dan persen ekspor kini dari statistik waktu/frame FFmpeg. Belum dikompilasi.

### 1.4.52 (versionCode 101)
- Preview video memakai Media3 (warna/LUT/putar/crop di GPU); efek spasial, overlay, vignette, dan keyframe masih lewat LivePreview. Kanvas, fps, dan latar project diterapkan ke preview dan render video. Belum dikompilasi.

### 1.4.51 (versionCode 100)
- Gabungan 1.4.47 (preview berefek, SDK 35) dengan beranda project Editor, panel Buat Project, layar ekspor, dan tema aplikasi. Belum dikompilasi.

### 1.4.47 (versionCode 96)
- `compileSdk` dan `targetSdk` naik ke 35. Penegakan edge-to-edge Android 15 dimatikan lewat tema. Belum dikompilasi dan belum diuji.

### 1.4.46 (versionCode 95)
- Preview video kini menampilkan warna, efek, LUT, crop/putar, vignette, dan overlay saat diputar (`LivePreview`). Resolusi turun otomatis (540 sampai 144 px) dan frame dilewati bila render lambat.
- Overlay sisipan pojok juga tampil di preview diam.
- Efek 100-katalog (selain efek lama) dirender paralel per baris.

### 1.4.45 (versionCode 94)
- 14 efek terakhir katalog: Surface Blur, God Rays, Curves, Cartoon, Oil Paint, Watercolor, Denoise, Median, Crystallize, Triangulate, Datamosh, Pixel Sort, Echo Trail, Light Wrap.
- Datamosh, Pixel Sort, Echo Trail, dan Light Wrap adalah tiruan satu frame (tanpa frame sebelumnya, pengurutan asli, atau layer latar). Curves memakai tiga slider, bukan editor kurva.

### 1.4.44 (versionCode 93)
- Galeri efek: thumbnail dirender hanya untuk kartu yang terlihat (maks. 3×3 per putaran), setelah scroll berhenti, di luar main thread.
- 12 efek baru: Bloom, Neon Glow, Halation, Streak, Dream, Clarity, Detail Enhance, Defocus, Bokeh, Halftone, Sketch, Paper.

### 1.4.43 (versionCode 92)
- Perbaikan 4 unit test yang gagal: 34 efek baru didaftarkan di `EditorPresets.EFFECT_TYPES`, kekuatan Heat Haze digandakan agar terlihat pada gambar kecil, dan daftar kategori Blur di tes diperbarui.

### 1.4.42 (versionCode 91)
- 10 efek bergerak: Flicker, Camera Shake, Block Glitch, Scan Tear, Signal Loss, VHS, Dust and Scratches, Film Burn, Heat Haze, Turbulent Displace.
- Waktu efek dihitung dari awal trim, sama di preview dan ekspor. Gerak terlihat saat scrub/jeda; pemutaran preview menampilkan video asli.
- Preview dan filter FFmpeg diukur di PC (FFmpeg 6.1.1, gambar uji 160x120). APK belum dikompilasi dan belum diuji di perangkat.

### 1.4.41 (versionCode 90)
- 12 efek baru: Box Blur, Zoom Blur, Radial Blur, Directional Blur, Tilt Shift, Unsharp Mask, Color Balance, Hex Mosaic, Polar, CRT, Hologram, Digital Noise.
- Preview dan filter FFmpeg diukur di PC (FFmpeg 6.1.1, gambar uji 160x120). APK belum dikompilasi dan belum diuji di perangkat.

### 1.4.40 (versionCode 89)
- 12 efek baru: Twirl, Bulge, Pinch, Ripple, Kaleidoscope, Emboss, High Pass, Edge Detect, Neon Edges, Outline, Bleach Bypass, Light Leak.
- Preview dan filter FFmpeg diukur di PC (FFmpeg 6.1.1, gambar uji 160x120). APK belum dikompilasi dan belum diuji di perangkat.

### 1.4.39 (versionCode 88)
- Editor: bar atas bertema dengan Undo/Redo; Simple memakai grid kartu, kartu adjustment, dan thumbnail filter selebar panel.
- Parameter efek dengan nama dan satuan per efek; landscape berdampingan di semua tier. docs/REDESIGN_1.5.md.
- Belum dikompilasi dan belum diuji.

### 1.4.38 (versionCode 87)
- Effect library: 12 kategori, kartu dengan sumber (bawaan/paket), favorit, Pratinjau dan Pasang.
- Inspector: rentang dan nilai bawaan, status keyframe, Sebelum/Sesudah.
- Paket efek: tolak id ganda dan parameter tak dikenal; gambar "preview" opsional divalidasi.
- Laporan akhir: docs/REPORT_1.4.38.md. Belum dikompilasi dan belum diuji.

### 1.4.37 (versionCode 86)
- Editor: pindah tier hanya lewat bar atas; dock Simple berisi Filter, Adjust, Efek, Trim, Ekspor.
- Timeline: pilih layer (Video, Overlay, Audio) dengan inspector sesuai layer.
- Studio: efek terakhir dipakai, track audio 2 beserta volume.
- Belum dikompilasi dan belum diuji.

### 1.4.36 (versionCode 85)
- Converter: Pengaturan Lanjutan (resolusi, FPS, bitrate video/audio, kualitas, normalisasi, ukuran, nama, metadata); hanya yang dipakai engine yang tampil.
- Converter: kartu antrean dengan gambar kecil, format, status, progres, galat, Ulangi, dan Hapus.
- Pilihan metadata masuk kunci duplikat. Belum dikompilasi dan belum diuji.

### 1.4.35 (versionCode 84)
- Token UI bersama (`Tokens`, `UiState`); header modul dengan menu diagnostik, status FFmpeg, dan penyimpanan di Downloader, Viewer, Converter.
- Diagnostik Converter pindah ke menu header. Warna tetap di Downloader dan Viewer diganti warna tema.
- Audit: docs/REPORT_1.4.38.md. Belum dikompilasi dan belum diuji.

### 1.4.34 (versionCode 83)
- Efek baru di preview dan ekspor: Motion Blur, Glow, Lens Flare, Pixelate, Distorsi Lensa, Film Grain, Hue. Paket efek: engine 2.
- Belum dikompilasi dan belum diuji.

### 1.4.33 (versionCode 82)
- Converter: thumbnail, opsi lanjutan berkelompok, baris antrean (format, status, galat), konversi ulang dan hapus per berkas.
- Paket efek lewat paket preset editor (`effects`); contoh di docs/examples/effects-pack.json.
- Laporan: docs/REMODEL_1.4.md. Belum dikompilasi dan belum diuji.

### 1.4.32 (versionCode 81)
- Gaussian Blur dan Sharpen di preview dan ekspor.
- Effect Stack: urutkan, duplikat, matikan, hapus, kekuatan, keyframe.
- Timeline: warna tema, jalur Video/Overlay/Audio, potong di playhead. Simple: tab berikon.
- Belum dikompilasi dan belum diuji.

### 1.4.31 (versionCode 80)
- Studio: tab Color, Effects, Layers, Audio, Tools. Preset warna pindah ke Color; profil ekspor pindah ke Tools.
- Effect Library awal: Mono, Sepia, Fade, Negatif, Vignette, dengan favorit dan stack (urutan render tetap).
- Belum dikompilasi dan belum diuji.

### 1.4.30 (versionCode 79)
- `ModuleHeader` dipakai juga di Downloader dan Viewer.
- Belum dikompilasi dan belum diuji.

### 1.4.29 (versionCode 78)
- Remodel tahap 1: komponen `ModuleHeader` (ikon, deskripsi, status FFmpeg, penyimpanan), Converter dengan kartu Mode dan Preset berikon, tombol Hapus media.
- Belum dikompilasi dan belum diuji.

### 1.4.28 (versionCode 77)
- Test tambahan: isolasi antar-modul, registry rusak, modul nonaktif. Tidak ada perubahan perilaku aplikasi.
- Belum dijalankan.

### 1.4.27 (versionCode 76)
- Perbaikan: NPE Downloader saat antrean berisi (`leaving` dideklarasikan setelah `init`).
- Gagal membuat/membuka modul langsung dikarantina dan bertahan setelah restart; versi baru melepasnya.
- Module Health Center di drawer kanan: status, laporan, coba lagi, tetap nonaktif, hapus riwayat.
- Menonaktifkan Downloader menjeda semua unduhan; galat render/sambung panel dan callback Editor tidak menjatuhkan aplikasi.
- Jurnal crash dibatasi per modul.
- Studio: ikon Presets/Export/Reset/Play vektor, gagang mengikuti jari, grid preset 2–3 kolom, navigasi landscape tetap di bawah, warna pill dan latar preview ikut tema, kartu Export tidak menawarkan render video untuk audio.
- Konversi audio: codec dan extractor dilepas juga saat pembukaan atau pembersihan gagal.
- Belum dikompilasi dan belum diuji (unit test maupun perangkat).

### 1.4.26 (versionCode 75)
- Pemulihan crash-loop: jurnal crash tersanitasi, deteksi sesi terputus, isolasi modul 24 jam, mode aman setelah 3 crash beruntun, dialog Pemulihan.
- Init dan modul (Downloader, Viewer, Converter, Editor, tema) punya batas kegagalan sendiri; unduhan yang terputus oleh crash dijeda.
- Data rusak (bookmark, sampah, dedup, staging, registry, proyek editor) dikarantina, tidak ditimpa.
- Perbaikan: layanan audio/unduhan tidak lagi crash saat gagal start foreground.
- Dikompilasi dengan kotlinc 1.9.24 + android.jar 34; belum di-build APK lewat Gradle dan belum diuji di perangkat.
- `release/manifest.json` disamakan ke 1.4.26 (diwajibkan test); jangan rilis sebelum APK diuji di perangkat.

### 1.4.25 (versionCode 74)
- Studio: inspector tiga ukuran, navigasi Color/Presets/Layers/Audio/Export, Undo/Redo di bar atas, layout landscape, warna ikut tema.
- Editor: Simple, Timeline, dan Studio aktif bawaan.
- Buka tier langsung lewat `ModuleRouter.openEditor` atau `vails://editor?tier=basic|timeline|studio`.

### 1.4.24 (versionCode 73)
- Converter: Pilih Media di urutan pertama, lalu status, mode, preset 2 kolom, dan "Opsi & alat"; satu halaman gulir.
- Viewer: Grid 2-6 (default Grid 3), header Vails ikut tergulir, tombol hapus pencarian, tanda centang saat memilih.
- `release/manifest.json` disamakan ke 1.4.24.
- Belum diuji di perangkat.

### 1.4.23 (versionCode 72)
- Antrean: transisi status dan denyut halus saat selesai.
- Viewer: search, rak, dan jumlah/mode dalam satu kartu; mode pilih diperjelas; foto & sampul audio tidak di-crop di grid.
- Pemutar: latar memudar saat buka/kembali; kontrol bergeser halus saat tampil/sembunyi.
- Belum di-build.

### 1.4.22 (versionCode 71)
- Downloader: header ikut tergulir penuh (satu halaman), zoom-out sampai 0.89 dan tilt 3°; bintang/awan memudar. Nonaktif bila skala animator 0.
- Animasi kecil ikon Tempel/Hapus, item antrean baru, dan item yang dihapus.
- Viewer: tombol mode pindah ke baris jumlah item, baris judul kosong di beranda dihilangkan, judul kartu grid dipertegas, transisi halus saat ganti filter.
- `release/manifest.json` disamakan ke 1.4.22.
- Belum di-build/diuji di perangkat.

### 1.4.21 (versionCode 70)

- Downloader URL-first: URL card, More Options, Infinite Selector, judul Queue menonjol, header ringkas.

### 1.4.15 (versionCode 68)
- Editor: dock bawah baru (Buka Media, Undo, Redo, Reset; tab Filter, Adjust, Efek, Trim, plus Timeline/Studio bila terbuka).
- Editor: thumbnail filter, slider satu baris (Terang, Kontras, Saturasi, Awal, Akhir), kanvas lebih besar dengan penanda sudut.
- Editor: jam preview `00:00 / 00:00`; tab alat ikut tersimpan saat layar dibuat ulang.
- Belum dikompilasi dengan Gradle, tes belum dijalankan, belum diuji di perangkat.

### 1.4.12 (versionCode 65)
- Editor Studio: Blend/Mask kini ikut ter-render di video (overlay sebingkai) dan tampil di preview; tanpa Blend/Mask tetap sisipan pojok.
- Perbaikan: Multiply pada foto tidak lagi menggelapkan/melubangi area yang di-mask.
- Profil ekspor ikut tersimpan di proyek dan bertahan saat layar dibuat ulang.
- Belum: Campur → WAV belum menyertakan klip sambungan; render video belum mendukung mode Split.
- Belum dikompilasi dengan Gradle dan belum diuji di perangkat.

### 1.4.11 (versionCode 64)
- Editor Timeline: sambung hingga 6 klip video (trim & urutan per klip), keyframe kontras dan saturasi.
- Paket `EDITOR_PRESET` bisa membawa `exportProfiles`.
- "Campur → WAV" di Timeline hanya muncul bila Studio terbuka.

### 1.4.10 (versionCode 63)
- Editor: UI dipisah per tier (Simple/Timeline/Studio) di atas satu engine; profil ekspor, meter audio, track timeline.
- Editor: ekspor video yang diedit kini di-render, bukan hanya dipotong; preview diam menampilkan warna/crop.
- Editor: keyframe exposure beranimasi di hasil render.

### 1.4.8 (versionCode 62)
- Modul Editor: Simple; Timeline dan Studio dibuka oleh paket `EDITOR_PRESET`.
- Render video memakai mesin FFmpeg (mode monolith). Mode split belum didukung.

### 1.4.1 (versionCode 58)

- Paket: rollback memulihkan tema/provider versi lama; paket tema tidak bisa menimpa ID tema yang sudah ada.
- Paket: `sizeBytes` di `manifest.json` dalam ZIP ikut diperiksa (harus sama dengan ukuran ZIP).
- Paket: SELF-HASHED juga menolak ELF/DEX yang diganti ekstensinya.
- Tes: `PackageSystemActivationTest` menggantikan `PackageImporterTest`.

### 1.4.0 (versionCode 57)
- Perbaikan "Commit gagal": `library/converted` belum terdaftar di FileProvider sehingga `uriFor()` menolak semua hasil media dan hasilnya terhapus.
- `MediaCommit`: rename, fallback salin + fsync + verifikasi ukuran/SHA-256, nama bentrok diberi akhiran.
- Kegagalan indeks tidak membuang media (`INDEX_PENDING`, dicoba lagi). Album menyegarkan diri otomatis.

### 1.3.10 (versionCode 56)
- Impor Paket: bagian "Paket yang Didukung" di atas layar, kartu FFmpeg Full Engine (`engine.ffmpeg` v6.1.1) dengan tautan yang bisa disalin, Unduh & Pasang, Salin Link, Pasang dari Lokal, Copot.
- Pasang dari Lokal kini langsung lanjut ke pemasangan setelah hash; label status `SELF-HASHED`.
- Lisensi AAR rilis tersebut GPL v3 (dibangun dengan `--enable-gpl`), bukan LGPL.
- Belum dikompilasi dengan Gradle dan belum diuji di perangkat.

### 1.2.2 part 10 (versionCode 41)
Terhubung:
- Audio di latar + MediaSession: pemutaran audio lanjut saat layar mati / aplikasi ditutup ke latar, dengan kontrol Putar/Jeda/Tutup di notifikasi dan layar kunci (judul disamarkan saat Redaksi). Menu `[V]` → "Putar di latar" (default ON). Izin baru: FOREGROUND_SERVICE_MEDIA_PLAYBACK.

Batasan: pemutar tetap milik ViewerHost; bila Activity dihancurkan sistem, audio berhenti. Hanya audio (video tetap dijeda). Seek dari layar kunci bergantung dukungan peluncur. Notifikasi butuh izin POST_NOTIFICATIONS agar terlihat.
Belum dikompilasi dengan Gradle dan belum diuji di perangkat.

### 1.2.2 part 9 (versionCode 40) — penutup 1.2.2
Terhubung:
- Downloader: batas waktu resolve + percobaan ulang per provider (Settings → Downloader → "Batas waktu & percobaan ulang per provider…"); `ResolveGuard` membungkus resolve, tahap unduh tetap memakai timeout transport + backoff penjadwal.
- Dry-Run provider: uji tahap resolve untuk satu tautan (tanpa unduh/tulis antrean); hanya host hasil yang ditampilkan.
- Bridge Watchdog: status heartbeat worker, daftar job, minta batal (penanda `inbox/<jobId>/cancel`), impor hasil job DONE ke `Export/bridge-import/`, bersihkan job selesai. TermuxBridgeProvider memberi waktu tunggu lebih panjang bila worker terbukti hidup.
- Pilih banyak: Ekspor bundle .zip massal (ACTION_SEND_MULTIPLE) dan Salin keterangan (disensor saat Redaksi).
- Viewer video: Bisukan, pilih trek audio, Burst capture 5 frame (tiap 200 ms, video dijeda).

Batasan: timeout resolve tidak bisa menghentikan koneksi yang sudah memblokir (thread berakhir oleh read timeout transport); heartbeat butuh worker menulis `outbox/heartbeat.json` (lihat docs/BRIDGE.md), tanpanya dipakai umur status.json; pilihan trek audio bergantung dukungan MediaPlayer perangkat; bisu hanya untuk video yang sedang dibuka.
Belum dikompilasi dengan Gradle dan belum diuji di perangkat (tidak ada Kotlin/Android SDK di lingkungan penyusun).

### 1.2.2 part 8 (versionCode 39)
Terhubung:
- Jadwal unduh (jam mulai-selesai) dan batas ruang kosong untuk memulai unduhan baru.
- Template nama media: {name} {platform} {date}.

Perubahan perilaku: batas ruang kosong aktif bawaan 500 MB (bisa dimatikan).
Batasan: jadwal hanya diperiksa selama proses aplikasi hidup; berlaku untuk unduhan baru saja.
Belum dikompilasi dengan Gradle dan belum diuji di perangkat.

### 1.2.2 part 7 (versionCode 38)
Terhubung:
- Cari dan filter antrean (Semua/Aktif/Selesai/Gagal).
- Pin & prioritas: item dipin tampil di atas dan diambil lebih dulu saat ada slot.
- Folder per platform (opsional) untuk media di MediaStore, mis. Movies/Vails/TikTok.

Batasan: folder per platform hanya Android 10+ dan unduhan baru; tidak memotong unduhan yang sedang jalan.
Belum dikompilasi dengan Gradle dan belum diuji di perangkat.

### 1.2.2 part 6 (versionCode 37)
Terhubung:
- Periksa ulang SHA-256 hasil unduhan.
- Archive Guard: pratinjau isi ZIP, tolak entri keluar folder dan arsip di atas 512 MB, ekstrak lalu bagikan per berkas.
- Cari duplikat (SHA-256 / URL) dan pindahkan salinan ke Sampah.

Batasan: hasil ekstrak ada di folder privat aplikasi (Export/); daftar menampilkan maksimal 100 berkas.
Belum dikompilasi dengan Gradle dan belum diuji di perangkat.

### 1.2.2 part 5 (versionCode 36)
Terhubung:
- Video: muat subtitle SRT/VTT lokal (tersimpan per aset), tampil sesuai waktu mulai-selesai.
- Foto: blok hitam / mosaik, pipet warna, simpan sebagai salinan PNG baru; Info EXIF (GPS disamarkan saat Redaksi).

Batasan: salinan foto maksimal sisi 2560 px dan tanpa EXIF; berkas subtitle dibaca sebagai UTF-8.
Belum dikompilasi dengan Gradle dan belum diuji di perangkat.

### 1.2.2 part 4 (versionCode 35)
Terhubung:
- Video: -1f/+1f (perkiraan 30 fps), kecepatan 0.25x-3x, putar 90 derajat, cermin, Picture-in-Picture sistem (Android 8+).
- Video/audio: lanjut dari posisi terakhir, timer tidur.
- Downloader: salin tautan, Pilih banyak (salin, jeda, lanjutkan, Sampah dengan Urungkan).

Batasan: capture frame tidak ikut putar/cermin; PiP tanpa tombol putar/jeda; timer tidur tidak bertahan setelah Viewer ditutup.
Belum dikompilasi dengan Gradle dan belum diuji di perangkat.

### 1.2.2 part 3 (versionCode 34)
Terhubung:
- Anti-blink: header beranda memakai transform/alpha/klip, tinggi layout tidak lagi dianimasikan.
- Ganti nama berkas (Downloader dan Viewer): ekstensi dijaga, judul sidecar dan entri antrean ikut, catatan tetap tertaut.
- Sampah: pindahkan, Urungkan, pulihkan, hapus permanen (Downloader › Antrean & jadwal › Sampah).
- VailsInputSheet (galat tampil di form, aman keyboard); edit metadata menambah Penulis.
- Redaksi: URL, path, dan nama berkas di toast/sheet disamarkan; form rename/metadata minta konfirmasi.

Belum: PiP, subtitle, waveform zoom, smart folder, bridge watchdog, jadwal, routing, template nama.
Belum dikompilasi dengan Gradle dan belum diuji di perangkat.

### 1.2.2 part 2 (versionCode 33)
- Semua AlertDialog diganti VailsDialog (bottom sheet bertema, naik di atas keyboard); PopupMenu Viewer juga diganti.
- Undo 5 detik untuk hapus item antrean; edit judul/keterangan/URL sumber (nama berkas tidak berubah).
- Belum: rename berkas, Direct Rename di Viewer, masking Redaksi di engine.
- Belum dikompilasi.

### 1.2.2 part 1 (versionCode 32)
- Terhubung: VailsToast menggantikan semua Toast; VailsSheet menggantikan dialog di panel Downloader.
- Terhubung: baris antrean dipakai ulang (anti-blink), header ciut beranimasi, Jeda/Lanjutkan semua, Ulangi gagal.
- Belum: AlertDialog di Viewer, Notes, Registry, Endpoint, tema, MainActivity; input sheet, undo, masking Redaksi.
- Belum dikompilasi.

### 1.2.1 part 4 — Downloader tahap 4 (versionCode 31)
- Wi-Fi saja, paralel 1–4, batas kecepatan, redaksi ekspor, Export bundle dari antrean.
- Izin baru: ACCESS_NETWORK_STATE.
- Belum dikompilasi.

### 1.2.1 part 3 — Downloader tahap 3 (versionCode 30)
- Sheet picker (mode multi-item "Tanya dulu"), diagnostik, dan dedup.
- Batasan: item pertama tetap diunduh; yang dipilih hanya item 2 dan seterusnya, tanpa thumbnail.
- Belum dikompilasi. Fase 4 belum dikerjakan.

### 1.2.1 part 2 — Downloader tahap 2 (versionCode 29)
- Header ciut saat digulung, chip Format/Kualitas, tampilan Tabel/Kartu, tombol Catatan di item yang belum selesai.
- Halaman sosial yang dikenal tidak lagi jatuh ke Direct saat tidak ada provider yang cocok.
- Belum dikompilasi. Fase 3–4 belum dikerjakan.

### 1.2.1 part 1 — Downloader tahap 1 (versionCode 28)
- Input multi-URL (maks 20 per antre), badge Raw Registry dan Manual Bridge, jejak rantai bertingkat + Salin log tersanitasi.
- Belum dikompilasi; jalankan `assembleDebug`.

### 1.1.15 — Viewer: Floating Glass Stage, tahap 7 — StageRenderer + sisa spesifikasi (versionCode 27)
- **Refaktor `StageRenderer`/`StageState`** (§7–8.2): paket `core/viewer/stage/` kini berisi `StageRenderer` (antarmuka), `StageState`, `DockSpec`/`DockChip`, `StageContext` (jembatan sempit ke host) dan tiga renderer `VideoStage`, `PhotoStage`, `AudioStage`. Pembuatan view media, aksen per tipe, isi dock, penanda scrubber, capture frame, dekode foto, sampul + glow audio dipindah dari `ViewerHost`. Dock sekarang dibangun dari `DockSpec` (view chip dipakai ulang per id); baris Comparing menjadi spesifikasi dock foto, bukan view terpisah.
- **Blur latar sungguhan** (§2.2, API ≥ 31): `glass/GlassBackdrop` mengaburkan *salinan kecil* stage di belakang pill dan dock (24dp), mati saat video diputar, disembunyikan saat zoom/geser lalu diambil ulang. Menu `[V]` → *Blur latar kaca* (default ON, hanya muncul di API ≥ 31). Gagal/OOM = panel tetap terbaca tanpa blur.
- **InspectorSheet** (§5.2): Inspector kini bottom sheet kaca 28dp (setengah/penuh, snap 260ms decelerate; side sheet ≥ 600dp), bukan dialog tengah. Satu sheet pada satu waktu; chrome tertahan saat terbuka.
- **Inspector**: baris *Resolusi · FPS* untuk video (FPS dari header trek → jumlah frame/durasi → frame rate tangkapan).
- **Dock edit cepat** (§5.1): catatan yang di-pin untuk aset ini tampil sebagai chip di dock (ketuk = lompat ke waktunya + edit).
- **Chip Fit**: kembali ke fit dengan animasi 220ms (juga tombol Fit foto, zona gestur Reset zoom, ketuk dua kali saat zoom).
- **Menu `[V]`**: saklar *Jeda saat menulis catatan* (sebelumnya hanya preferensi tersembunyi).
- **Aksesibilitas**: urutan fokus pill → stage → dock (`accessibilityTraversalBefore`).
- **Perbaikan**: `setImmersive` di ViewerHost bentrok dengan `Activity.setImmersive` (error kompilasi) → `applyImmersive`. Zoom maksimum foto 8× (sebelumnya 6×, sesuai §4.2). Tombol Bandingkan tidak lagi muncul di audio.
- Dikompilasi dengan kotlinc terhadap android.jar API 34 (tanpa Gradle/AAPT): tidak ada error Kotlin. Belum diuji di perangkat; mohon jalankan `assembleDebug` dan coba blur + dock.

### 1.1.14 — Viewer: Floating Glass Stage, tahap 6 — sisa polesan (versionCode 26)
- **Kontras otomatis** (`glass/GlassContrast`): alfa fill kaca (pill, dock, sheet, kartu) dinaikkan otomatis bila rasio WCAG teks/kaca < 4,5:1 pada latar terburuk (putih untuk teks terang, hitam untuk teks gelap). Kotlin murni, siap diuji. Tema bawaan sudah lolos, jadi tampilan tidak berubah.
- **Pill: area sentuh 48dp** (§3.1): tinggi view 48dp, kaca terlihat tetap 40dp (InsetDrawable 4dp atas/bawah); posisi visual pill, judul, dan radar tidak bergeser. Semua segmen kini setinggi 48dp.
- **FLAG_SECURE opsional** (§6): Menu `[V]` → *Layar recents hitam saat Redaksi: ON/OFF* (default OFF). Aktif hanya saat Redaksi menyala; mengikuti toggle Redaksi dari pill dan dari Inspector.
- **Aksesibilitas seekbar**: aksi gulir maju/mundur = seek ±10 dtk pada `MarkerSeekBar` (waveform sudah sejak 1.1.12).
- Belum dikompilasi di lingkungan ini; mohon jalankan `assembleDebug`.

### 1.1.13 — Viewer: Floating Glass Stage, tahap 5 — Inspector (versionCode 25)
- **File Inspector tabel ↔ kartu** (§5.2): tombol `Tabel | Kartu` (pilihan diingat). Mode tabel memakai `tableContainer`/`tableHeader`/`tableRow` tema (header Properti | Nilai, baris zebra); mode kartu mengelompokkan baris jadi Berkas · Media · Integritas dalam `card(16f)`. Nilai mono untuk MIME/URI/hash; **tahan nilai = salin** (salinan tetap utuh); SHA-256 dipotong tengah dengan ellipsis di tampilan; tombol `Hitung` tetap ada.
- **Handoff** dari Inspector: Bagikan · Konversi · Edit · Art lewat `router.handoffToFeature` (hasil via `Ui.report`); tanpa import `features/*`.
- Redaksi tetap menyamarkan link asal/@handle/URI di tampilan dan hasil salin.
- Belum dikerjakan di tahap ini: refaktor `StageRenderer`/`StageState` (logika masih di `ViewerHost`). Belum dikompilasi di lingkungan ini; mohon jalankan `assembleDebug`.

### 1.1.12 — Viewer: Floating Glass Stage, tahap 4 — Audio (versionCode 24)
- **Ambient cover glow** (`viewer/stage/AmbientGlowView`): radial gradient di belakang sampul, alfa 0.35 → 0, berdenyut halus 6 dtk dan ikut amplitudo waveform; hanya berdenyut saat audio diputar, statis bila ANIMATOR_DURATION_SCALE = 0. Warna = warna dominan sampul (`CoverColor`: sampel 16×16, rata-rata berbobot saturasi, warna terlalu gelap diangkat); tanpa sampul = aksen audio. Latar tetap `colors.background`.
- **Sampul + Judul · Artis**: ukuran sampul menyesuaikan tinggi layar; artis dibaca lewat `MediaProbe`; label disamarkan saat Redact.
- **Transcript & hook sheet** (`viewer/sheet/TranscriptSheet`): lembar lipat di atas dock audio, default tertutup (gagang + baris aktif), seret/ketuk gagang atau chip `Teks` untuk membuka (maks 34% tinggi layar, animasi 260ms decelerate). Baris aktif tersorot aksen, ketuk baris = seek, daftar otomatis menggulir ke baris aktif (ditahan 3 dtk setelah pengguna menggulir sendiri). Sumber: catatan bertag `transcript`/`lyrics` (parser `TranscriptMarkers`) + catatan bertag `hook` ber-timestamp (tampil sebagai chip HOOK). Chip `Teks` tanpa data = buka dialog impor. Sheet terbuka menahan chrome tetap tampil; Back menutup sheet dulu.
- **Waveform scrubber** (`WaveformView`): pita rentang A-B (aksen α 0.3) dengan gagang A/B yang bisa digeser (min 0,5 dtk, diterapkan saat dilepas), pratinjau waktu mengambang saat menyeret, chip hook di tepi bawah (ketuk = lompat tepat ke hook), penanda catatan `warn` di tepi atas (baris lirik tidak lagi menggambar penanda sendiri), `AccessibilityAction` seek ±10s.
- **Chip A-B bertahap**: ketuk 1 = set A, 2 = set B, 3 = hapus (sebelumnya ketuk 3 = set A baru). Berlaku juga di video. `PlayerController.setAB()` baru untuk gagang waveform.
- Belum dikompilasi di lingkungan ini (tidak ada Kotlin/Gradle); hanya kurung seimbang yang dicek. Mohon jalankan `assembleDebug`.

### 1.1.11 — Viewer: Floating Glass Stage, tahap 3 — Foto (versionCode 23)
- **Corner zoom radar** (`RadarView`): peta mini 72×72dp di pojok kiri-atas (di bawah pill), bingkai aksen foto, kotak viewport, area luar diredupkan. Muncul saat zoom > 1.2×; seret di radar = pan cepat; hilang 1,5 dtk setelah gestur berhenti dan saat zoom kembali ≤ 1.2×. Menu `[V]` → *Radar di sisi kanan/kiri* untuk pengguna kidal (disimpan).
- **Curtain A/B inline** untuk foto: tombol *Bandingkan* → pilih foto B dari pustaka → tirai tampil langsung di stage (bukan dialog layar penuh lagi). Gagang 48dp, label A/B, zoom & pan tersinkron kedua sisi, mode Geser ↔ Ketuk A↔B. Pill berubah jadi `COMPARE A/B`; dock disederhanakan (Mode, Tukar A/B, Snapshot, Tutup); Back menutup compare dulu.
- **Snapshot** saat Comparing menyimpan komposit tirai; di luar Comparing menyimpan tampilan zoom saat ini tanpa chrome.
- `ZoomLayout`: tambah `visibleRectNorm()` dan `centerOn()`. Compare video (dialog lama) tidak berubah.
- Belum dikompilasi di lingkungan ini (tidak ada Kotlin/Gradle).


### 1.1.10 — Viewer: Floating Glass Stage, tahap 2 — Notes sheet (versionCode 22)
- **Notes sheet** (`viewer/sheet/NotesSheet`): potret = bottom sheet 3 titik berhenti (intip 96dp · setengah 50% · penuh 92%), seret gagang/header atau ketuk gagang untuk berganti, tarik ke bawah = tutup; lebar ≥ 600dp = side sheet 360dp. Animasi 260ms decelerate mengikuti ANIMATOR_DURATION_SCALE; tombol Back menutup sheet dulu.
- Isi sheet: `Catatan · N`, tombol `+ Note @ MM:SS` (selalu menampilkan posisi putar; video/audio dijeda saat editor terbuka), chip 4 template (`NoteTemplates`; memilih = buat catatan lalu langsung buka editor), kartu catatan (chip waktu mono = lompat, ketuk kartu = edit/hapus, pin, ikon privat), bagian **Disebut di** (backlinks dari `NoteGraph`, ketuk = buka lewat `ModuleRouter`, bisa berpindah aset). Catatan privat disamarkan saat Redact. Tombol `Laci` membuka Laci Catatan lama.
- Ikon catatan di pill, chip `Catatan` di dock, dan zona gestur "Buka catatan" kini membuka sheet. Sheet terbuka menahan chrome tetap tampil.
- **Scrubber** (`MarkerSeekBar`): berlian `warn` 8dp di posisi tiap catatan (ketuk = lompat + buka sheet), pita aksen α 0.3 untuk rentang A-B.
- Belum dikompilasi di lingkungan ini (tidak ada Kotlin/Gradle).


### 1.1.9 — Viewer: Floating Glass Stage, tahap 1 (versionCode 21)
Mengikuti dokumen "Vails Unified Viewer — Floating Glass Stage". Hanya `core/viewer` yang berubah (+ ikon `ic_capture`); tanpa dependensi baru.
- **Stage penuh layar**: chrome kini overlay melayang (margin 12dp + inset sistem), bukan baris layout; status/nav bar transparan dan ikut imersif saat chrome hilang.
- **Micro-pill atas**: `[V]` (menu: Inspector, Bagikan, Buka di aplikasi lain, Kembali, dll.) · `TIPE n/total` (ketuk = daftar playlist) · ikon catatan + jumlah (ketuk = Laci Catatan) · toggle Redact. Judul berkas muncul 2 detik di bawah pill, tidak tampil saat Redact.
- **Glass dock bawah**: ringkas (seekbar + transport) ↔ lengkap (+ filmstrip + alat), gagang di tengah atas (geser/ketuk), pilihan diingat per tipe. Foto: hanya baris alat (Fit, Bandingkan, Snapshot, + Note, Catatan). Capture 56dp bercincin aksen tipe; tahan = capture + catatan.
- **Aturan chrome (§3.3)**: video diputar → hilang 3,5 dtk; jeda/selesai/error/memuat → selalu tampil; audio → redup 0,6 setelah 5 dtk; foto → ketuk 1× = toggle. Sentuhan apa pun membangunkan chrome.
- **Chip `Fit · N%`** melayang di atas dock saat video di-zoom; tombol Fit di dock foto aktif hanya saat zoom ≠ fit.
- **Token Glass** (`viewer/glass/GlassStyle`): fill pill/dock/sheet, stroke, kilau tepi atas, aksen per tipe (video=primary, foto=accent, audio=campuran); override Aksen modul tetap berlaku. Semua warna dari `ThemeManager`.
- Efek kilat putih 120ms + haptic saat Capture; thumbnail filmstrip diburamkan saat Redact (API ≥ 31, selain itu diredupkan).


### 1.1.8 — Sisa 1.1.7 disesuaikan ke basis gabungan (versionCode 20)
Hanya bagian yang belum ada di Part 6 yang dibawa (basis downloader Part 6 tetap: `UrlClassifier`, `EndpointSpec`/`BackupEndpointProvider`, `TikTokWebProvider`, `DownloadService`, trace/`RESOLVING`, `FallbackLauncher` tidak diubah):
- `DownloadMime`: `.apk` dikenali sebagai berkas langsung (sebelumnya tautan `.apk` ditolak sebagai bukan berkas).
- `GitHubReleaseProvider`: pemilihan APK menurut **ABI HP** (`Build.SUPPORTED_ABIS`); `github.com/…/blob|raw/…` → `raw.githubusercontent.com`; repo yang hanya punya pra-rilis (`/latest` 404) memakai rilis teratas dari daftar; rilis tanpa aset → source zip; berkas checksum/tanda tangan (`.sha256`, `.sig`, …) tidak dipilih sebagai cadangan.
- `TermuxBridgeProvider`: batas tunggu **45 dtk** untuk jawaban pertama worker (`ackTimeoutMs`) dengan pesan jelas; batas total 10 menit tetap.
- Belum dikompilasi di lingkungan ini (kurung seimbang dicek saja).

### 1.1.8 — Penyesuaian UX Viewer (versionCode 19)
- `ViewerHost`: area sentuh semua chip ≥ 48dp; **badge tipe** `VIDEO/PHOTO/AUDIO` (+ indeks playlist) dan chip **`Notes: N`** di top chrome; toggle **Redaksi** cepat (`◉/○`);
  **auto-hide** chrome saat video diputar; label **`+ Note @ MM:SS`**; **overlay status** *Memuat…* / *Corrupt-Unsupported* dengan aksi *Buka di aplikasi lain*, *Bagikan*, *Unduh ulang (DM)* (+ batas waktu muat 15 dtk).
- Dokumen baru `docs/VIEWER_UX.md`: spesifikasi UI/UX lengkap (token tema, wireframe video/foto/audio, gestur, state, padanan XML/Compose, handoff `ModuleRouter`, status ✓/◆/○).
- Belum dikompilasi di lingkungan ini (tidak ada Kotlin/Gradle); balanced-brace dicek, bagian tersisa ada di `docs/VIEWER_UX.md` §9.

### 1.1.8 — Gabungan 1.1.7 Part 6 + 1.1.8 final (versionCode 18)
Dua cabang digabung menjadi satu basis: **Downloader 1.1.7 Part 6** (rantai provider, TikTok web, Pinterest, GitHub, foreground service, folder bridge, fallback)
dan **1.1.8 final** (Unified Viewer, Laci Catatan, Pustaka, Export Bundle, badge kapabilitas, hot-preview tema, log disanitasi).
- Dasar kode downloader = 1.1.7 Part 6 (1.1.8 final dikerjakan paralel di atas basis downloader sebelum Part 6, jadi bagian itu tidak ikut); semua berkas 1.1.8 yang tidak ada di 1.1.7 ditambahkan apa adanya.
- Berkas yang diubah di kedua cabang digabung manual: `MainActivity` (badge kapabilitas + *Salin log* di About, tetap memakai folder bridge pilihan),
  `DownloadEngine` (listener selesai → `DiagLog` + `LibraryBridge` di atas rantai provider 1.1.7 dan `DownloadService`),
  `DownloaderPanel` (dialog dedup, menu *Catatan*/*Catatan draft*, aksen modul + log tahap, fallback DownloadManager, `RESOLVING`),
  `AndroidManifest.xml` (izin & `DownloadService` 1.1.7 + activity `ViewerHost` & `NotesScreen` 1.1.8).
- `versionCode` 18 (> 17 milik 1.1.7 Part 6 dan > 12 milik 1.1.8 final) agar bisa dipasang menimpa kedua build. Folder `bridge/` dan `tests/` dari 1.1.7 tetap ada.
- Saklar Manual Bridge memakai kunci `bridge_enabled` yang sama di kedua cabang. Belum dikompilasi/diuji di perangkat dari lingkungan penggabungan ini.

### 1.1.8 final — Badge kapabilitas, dedup pasca-unduh, verifikasi (versionCode 12)
- **Badge kapabilitas** di drawer kiri & ringkasan beranda: `Siap / Pembaruan tersedia / Hanya via Bridge / Belum terpasang` dari `ModuleRouter.getCapabilities` (`core/CapabilityPrefs`).
  Saklar Manual Bridge memakai kunci SharedPreferences `bridge_enabled` (default MATI) — 1.1.7 cukup membaca/menulis kunci yang sama.
- **Dedup pasca-unduh**: bila unduhan selesai identik (SHA-256/URL) dengan aset lama → dialog *Pakai yang lama* (catatan dipindah, entri pustaka baru dihapus; berkas tidak dihapus) atau *Simpan keduanya*.
- Verifikasi: seluruh proyek dikompilasi dengan `kotlinc` (R/FileProvider di-stub) tanpa error, dan 12 uji logika murni lulus (normalisasi URL, redaksi, sanitasi log, backlinks, note.md, validasi klip).
- Batas modul dicek: tidak ada import `features.*` dari `core/`/`contract/`; tidak ada kunci/kredensial.

### 1.1.8 part 4 — Pelengkap metadata & export (versionCode 12)
- `LibraryBridge`: durasi aset hasil unduhan diisi (`MediaMetadataRetriever`) dan **creator** diambil dari URL bila memuat `/@handle/`.
- Export Bundle: tombol **Ekspor folder** (isi sama dengan zip: `media/`, `note.md`, `meta.json`) di samping **Ekspor .zip**. Folder disimpan di folder Export aplikasi (belum ada tombol bagikan folder).

### 1.1.8 part 3 — Laci Catatan, Export Bundle, Diagnostik, Tema (versionCode 12)
- **Laci Catatan** (`core/notes/ui/NotesScreen`): catatan tertaut ke aset, ke URL antrean (draft), atau mandiri. Bookmark waktu (`▶ 00:42` melompat ke Viewer),
  4 template, tag, flag privat, **Terkait/backlinks** (URL, tag, kreator sama), **pin dock**. `ModuleRouter.openNotesFor` / `openNotesForSource` kini aktif (`ViewerEntry` menangani `OPEN_NOTES`).
- **Downloader ↔ Pustaka** (`core/library/LibraryBridge`): saat unduhan selesai dibuat sidecar `AssetRecord` (provider, SHA-256, sumber), **Draft Queue Link** otomatis menautkan catatan yang ditulis sejak masih antre.
  Saat Queue, URL yang sudah ada di pustaka memunculkan dialog dedup: *Buka yang lama / Catatan ke berkas lama / Unduh lagi*. Menu baris antrean: *Catatan draft* / *Catatan*.
- **Export Bundle** (`core/export/ExportBundle`): `.zip` berisi `media/`, `note.md`, `meta.json`; mengikuti saklar **Redaksi** (sumber/handle disamarkan, catatan privat dibuang). Dibagikan lewat FileProvider.
- **Copy Sanitized Log** (`core/diag/DiagLog`): Drawer kanan → About → *Salin log (disanitasi)*. Token, kunci API, email, dan path perangkat disamarkan oleh `LogSanitizer`; log hanya di memori.
- **Tema**: *Theme Pack → Pratinjau…* (hot-preview, lalu Terapkan/Batal) dan *Aksen modul…* (override warna indikator Viewer/Downloader/Catatan).
- Perbaikan build dari part 2: `MediaProbe.sha256` memakai `return` di fungsi ekspresi (error kompilasi) → diubah ke block body. Seluruh sumber Kotlin diperiksa dengan `kotlinc` terhadap `android.jar` (hanya `R`/`androidx` yang tak terselesaikan di luar Gradle).
- Detail: `docs/NOTES.md`, `docs/CONTRACT.md`.

### 1.1.8 part 2 — Unified Viewer (versionCode 12)
- `core/viewer/ViewerHost`: satu shell untuk **Video, Foto, Audio** (MediaPlayer + TextureView, tanpa dependensi baru).
- Kontrol: play/pause, scrub, kecepatan, ulang/loop A-B (+ klip non-destruktif), zoom/fit, capture frame/screenshot, bookmark + **filmstrip**.
- **Bandingkan A/B** (geser atau ketuk, zoom bersama), **File Inspector** (SHA-256, salin, redaksi), **zona gestur satu tangan** yang bisa diatur.
- Audio: waveform ringan (MediaCodec) + penanda lirik/transkrip (LRC / `mm:ss`). Handoff Converter/Editor/Bagikan via `ModuleRouter`.
- `ViewerEntry`: `openAsset`, `captureFrame`, dan (part 3) `openNotesFor` aktif. Detail: `docs/VIEWER.md`.

### 1.1.8 part 1 — Fondasi kontrak, catatan, dedup, privasi (versionCode 12)
- **Kontrak bersama** (`contract/`): `MediaAsset`, `MediaNote`, `AssetKind`, `MediaJson`; aksi router baru `openAsset`, `openNotesFor`, `captureFrame`,
  `handoffToFeature` (Converter/Editor/Art/Share), `getCapabilities`; `CapabilityHandshake` + badge `Ready / UpdateAvailable / BridgeOnly / NotInstalled`.
- **Lapisan data** (`core/notes`, `core/library`): `JsonNoteStore` (catatan ke aset/URL/mandiri, bookmark waktu, pin dock, Draft Queue Link),
  `NoteTemplates` (4 template), `NoteGraph` (backlink URL/tag/creator), `JsonAssetIndex` (sidecar + deteksi duplikat SHA-256/URL/ukuran).
- **Privasi** (`contract/Privacy.kt`): `Redactor` (URL/handle/catatan privat) dan `LogSanitizer` (token, kunci API, email, path perangkat).
- **Tema**: `ThemeManager.startPreview/cancelPreview/commitPreview` (hot-preview) dan `accentFor/setModuleAccent` (aksen per modul).
- Belum ada UI baru; ViewerHost, laci catatan, Export Bundle, dan UI dedup menyusul di part 2–3. `captureFrame`/`openNotesFor` sementara mengembalikan Failure yang jelas.
- Detail: `docs/CONTRACT.md`. Rilis ini dibuat di atas 1.1.6; digabung dengan 1.1.7 (Downloader API chain) saat merge.
### 1.1.7 — Part 6: TikTok benar-benar bisa diunduh (versionCode 17)
Penomoran: sesuai permintaan, label rilis ini **1.1.7 Part 6**. `versionCode` tetap naik (17 > 16) supaya bisa dipasang menimpa build 1.2.2.

**Perbaikan penyebab unduhan TikTok gagal**
- **Build rusak di basis 1.2.2**: komentar KDoc `PinterestProvider.kt` memuat `videos/*.mp4`; Kotlin membaca `/*` itu sebagai komentar bersarang yang tak pernah ditutup (*Unclosed comment*). Sudah dibetulkan.
- **UA & header unduhan**: sebelumnya berkas media diunduh dengan `User-Agent: Vails/1.1 (Android)`; CDN TikTok/tikwm sering menjawab 403 untuk UA non-browser, padahal bot WA (`func/ttdl.js`) memakai UA browser seluler.
  Kini `HttpTransport.download(..., extraHeaders)` mengirim **UA browser + Referer** (API cadangan, API utama, Pinterest) dan **UA + Referer + Cookie halaman** (TikTok web). Expand shortlink `vt/vm` juga memakai UA browser (`curl -sL` di bot).
- **Tidak lagi buntu bila URL ketemu tapi unduhan gagal**: `ProviderStrategy` kini lanjut ke provider berikutnya (mis. tikwm ✓ → unduh 403 ✗ → TikTok web). Satu kandidat saja = perilaku lama. Log: `API cadangan ✓ → Unduh ✗ → TikTok web ✓ → Unduh ✓`.
- **Slideshow/foto**: tikwm mengisi `play` dengan musik `.mp3`; bila hanya ada audio + `images`, kini foto pertama yang diambil (bukan musik).

**Fitur baru**
- `TikTokWebProvider` (`tiktok-web`, tanpa API pihak ketiga, urutan setelah API cadangan & sebelum Bridge): buka halaman TikTok seperti browser seluler → baca `__UNIVERSAL_DATA_FOR_REHYDRATION__` (atau `SIGI_STATE`) →
  bitrate tertinggi › `playAddr` › `downloadAddr`, foto slideshow, audio; unduh dengan cookie halaman. Status 10204/10222/10216 → alasan jelas (dihapus/privat/wilayah). Hanya host `*.tiktok.com` yang diikuti redirect-nya.
- `ShortlinkExpander` (dipakai bersama), `TikTokPageParser` (murni JVM, teruji).
- Endpoint bawaan bertambah: tiklydown & douyin.wtf (TikTok) — **tidak terjamin hidup**, gagal = lanjut. Pengguna yang masih memakai daftar bawaan lama otomatis naik ke daftar baru; daftar yang sudah diubah sendiri tidak disentuh.
- Fallback manual: toast gagal kini menunjuk menu item (Lihat log tahap / DownloadManager / browser / aplikasi downloader lain); DownloadManager mengirim Referer.

- **Slideshow lengkap**: `ResolveResult.Resolved.extraUrls` + `FetchContext.enqueueExtra`. Setelah foto 1 sukses, foto 2..N (maks 30) diantrekan sebagai item baru (UA browser lewat `DirectHttpProvider`). Gagal di foto 1 = tidak ada yang diantrekan.
- Settings → Downloader: tombol **Tes jalur TikTok langsung (tanpa API)** (tahap resolve saja) untuk mengetahui apakah HP/jaringan Anda bisa membaca halaman TikTok.

**Urutan AUTO**: `github-release` → `direct-http` → `pinterest` → `configurable-api` → `backup-endpoints` → `tiktok-web` → `termux-bridge` (manual, default OFF).
**Uji**: `tests/` bertambah `TikTokPageParserTest`, `BackupSlideshowAndDefaultsTest`, `ProviderStrategyFallthroughTest`; 39 uji JVM dijalankan hijau (kecuali `BridgeDirTest` yang butuh Android).
**Jujur soal batasan**: semua API publik (tikwm dkk.) pihak ketiga & bisa berubah/mati/memblokir IP; jalur TikTok web juga bergantung markup TikTok. Belum diuji di perangkat nyata/jaringan nyata dari lingkungan ini.

### 1.2.2 — Part 6: Folder bridge pilihan (versionCode 16)
- `ProviderSettings.bridgeDir` (kosong = bawaan). Settings → Downloader: kolom **Folder bridge**, tombol folder yang disarankan (`/storage/emulated/0/Vails/bridge`),
  **Beri izin Akses semua file** (Android 11+, `MANAGE_EXTERNAL_STORAGE`, hanya diminta manual) dan **Buat folder & tes bridge**; tampil juga perintah `VAILS_BRIDGE=… bash vails-worker.sh`.
- `TermuxBridgeFactory`: `customDirError` (hanya path absolut di `/storage/…`, tanpa `.`/`..`, bukan akar), `resolveDir`, `needsAllFilesAccess`. Folder dibaca ulang tiap dipakai (tanpa restart).
- Status "Bridge belum siap" menyebut izin Akses semua file bila itu penyebabnya.
- Catatan: izin Akses semua file tidak cocok untuk Google Play; aplikasi ini ditujukan sideload, dan izin hanya dipakai bila Anda memilih folder bersama.

### 1.2.1 — Part 5: Worker Termux & uji unit siap pakai (versionCode 15)
- `bridge/vails-worker.sh` (di luar app): worker `fetch.media` berbasis `yt-dlp` + `jq`; progres ke `status.json`, validasi ketat (https saja, `url.txt`, nama hasil aman), mode `--once`.
  Diuji dengan yt-dlp palsu (job valid selesai, `http://`/jenis lain ditolak, tidak memproses ulang). Panduan + batasan Android 11+: `bridge/README.md`.
- `tests/` (di luar build): uji unit JVM untuk `UrlClassifier`, `UrlRules`, `EndpointSpec`, `MediaJsonPicker`, `PinterestProvider`, `DownloadSummary`. Cara memasang saat digabung: `tests/README.md`.
- Kode aplikasi tidak berubah selain versi.

### 1.2.0 — Part 4: Foreground service & notifikasi (versionCode 14)
- `core/downloader/DownloadService`: foreground service (`dataSync`) yang menyala otomatis saat ada item QUEUED/RESOLVING/RUNNING/VERIFYING dan berhenti sendiri saat antrean tidak aktif
  (PAUSED tidak menahan service). Notifikasi progres (judul jumlah berkas, nama + persen, throttle 1 s); ketuk membuka aplikasi. Hanya mengamati `QueueStore`, tanpa logika unduh.
- Izin: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS` (diminta sekali di Android 13+; ditolak = unduhan tetap jalan).
- Android 12+ melarang start FGS dari latar: kegagalan ditelan, unduhan tetap jalan selama proses hidup. Batasan lama "tanpa foreground service" di `docs/DOWNLOADER.md` kini tidak berlaku.

### 1.1.9 — Part 3: Resolving, Pinterest, manajer endpoint (versionCode 13)
- **Status `RESOLVING` ("Mencari")**: enum tersendiri di `DownloadStatus`. Strategi Provider menandai item `RESOLVING` saat rantai
  API utama → cadangan → Bridge berjalan, lalu `RUNNING` begitu URL media ditemukan (`FetchContext.setPhase`). Dipulihkan ke `QUEUED` setelah proses mati; panel menghitungnya sebagai "berjalan".
- **`PinterestProvider`** (`provider/PinterestProvider.kt`): pin tunggal `pinterest.*/pin/<id>` & `pin.it/…` dibaca langsung dari halaman (og:video / og:image,
  gambar dinaikkan ke `/originals/`, kandidat video 720p dulu, validasi `ftyp`), tanpa API pihak ketiga. Gagal/privat → rantai lanjut ke API.
- **YouTube**: `UrlClassifier.canonicalize` menyeragamkan `youtu.be`, `/shorts`, `/live`, `/embed`, `m.`/`music.` → `https://www.youtube.com/watch?v=ID` (+`t=`/`list=`) sebelum dikirim ke API.
- **Manajer endpoint** (`ui/EndpointManagerScreen`): Settings → *API Endpoints…* — tambah, aktif/nonaktif, ▲▼ urutan, hapus, **Tes** per baris / semua (tautan contoh bisa diganti). Format teks sama dengan kolom lama.
- Urutan AUTO: `github-release` → `direct-http` → `pinterest` → `configurable-api` → `backup-endpoints` → `termux-bridge` (manual).
- Belum: pencarian Pinterest per kata kunci (`.pin <query>` di bot WA), uji instrumentasi di perangkat, foreground service.

### 1.1.6 — Ikuti tema sistem (versionCode 10)
- Tema terang bawaan **Vails Daylight** (`assets/themes/vails-daylight`, kontras teks ≥ 5,4:1).
- Switch **Ikuti tema sistem (gelap/terang)** di Settings: app berganti tema otomatis mengikuti mode HP (slot gelap/terang, lihat `docs/THEME_SPEC.md`).
  Default mati, jadi pilihan tema yang sudah ada tidak berubah. Status bar/navigation bar ikut menyesuaikan lewat `ThemeApplier.applyWindow`.

### 1.1.5 — Ikon aplikasi (versionCode 9)
- Ikon launcher baru dari huruf "V" kaligrafi ganda (gradasi lavender → biru): adaptive icon (`mipmap-anydpi-v26`, foreground V transparan + background gradasi,
  plus layer monochrome untuk ikon bertema Android 13+), PNG lama untuk API 24–25 (persegi + bulat), dan `docs/brand/ic_launcher_512.png` (Play Store).
- `AndroidManifest.xml`: `android:icon` dan `android:roundIcon` → `@mipmap/ic_launcher[_round]`; vektor lama `drawable/ic_launcher.xml` dihapus.

### 1.1.4 — Multi-provider Downloader (versionCode 8)
- `core/downloader/provider/`: `DownloadProvider` (canHandle/resolve/download), `DirectHttpProvider`, `ConfigurableApiProvider` (API gaya Cobalt, baseUrl di Settings,
  fallback & alasan galat jelas), `TermuxBridgeProvider` (opsional), `ProviderRegistry` (otomatis/manual).
- Settings → **Provider Downloader** (drawer kanan): mode otomatis/manual, endpoint API + API key + kualitas, tombol Tes endpoint, status tiap provider.
- Termux **tidak wajib**: tanpa Termux, berkas langsung dan API tetap berjalan. `DirectHttpStrategy`/`TermuxBridgeJobStrategy` digantikan `ProviderStrategy`.
- Item gagal menampilkan alasan lengkap (ketuk → Lihat alasan); baris antrean menampilkan provider yang dipakai.
- Detail: `docs/DOWNLOADER.md`.

### 1.1.3 — Metadata rilis & keamanan (versionCode 7)
- `release/manifest.json` dan `app/build.gradle.kts` selaras: versionName `1.1.3`, versionCode `7` (naik dari 6).
- Perbaikan build (AAPT): `Vails.Drawer.Row` dan `Vails.Drawer.RowIcon` diberi `parent=""` — tanpa itu notasi titik membuat AAPT mencari induk `Vails.Drawer` yang tidak ada.
- Pemeriksaan paket: tidak ada `.jks`, `.keystore`, `keystore.properties`, `secrets.properties`, atau kredensial di dalam zip;
  `.gitignore` memblokir semuanya. Cakupan fitur sama dengan 1.1.2 part 3 (tanpa perubahan kode).

### 1.1.2 — part 3: Arsitektur inti Downloader (versionCode 6)
- Tiga lapisan: `core/downloader/ui` (state-driven: Idle/Queued/Running/Paused/Verifying/Done/Failed, chip target Auto/Media/Archive/Plugin,
  toggle SHA-256, tombol Paste/Clear/Queue, tabel antrean mengikuti SurfaceTokens tema), `engine` (JSON atomik `QueueStore`, `DownloadScheduler`:
  concurrency, retry backoff, jeda/lanjut, dedup; `StrategyRegistry`: DirectHttp, ManifestPackage, TermuxBridgeJob), `exec` (tulis `cacheDir/<id>.part`,
  SHA-256 + anti Zip Slip sebelum finalize, commit ke MediaStore/folder output, event ke `ModuleRouter`).
- Unduhan sungguhan (HTTPS, resume Range/If-Range, redirect divalidasi). `contract/`: tambah `BridgeJobType.FETCH_MEDIA`.
- Perbaikan build: `ThemeApplier` memakai `colors` di dalam `GradientDrawable.apply {}` yang terbaca sebagai `GradientDrawable.getColors()` (error kompilasi).
- Doc: `docs/DOWNLOADER.md`; `docs/BRIDGE.md` (fetch.media).

### 1.1.2 — part 2: Beranda Signature + Dual Edge Drawer (versionCode 5)
- **Ganti modul sungguhan**: memilih modul di drawer kiri (atau ketuk slot modul) menjadikannya *aktif* di beranda —
  nama, titik status, dan ringkasan di slot ikut berubah. Downloader tampil inline (default); Viewer/Converter/Editor/Art
  tampil sebagai kartu ringkasan (`core/ui/ModuleCardPanel`) dengan tombol **Buka**, diluncurkan hanya lewat `ModuleRouter`.
- Pintasan **Paste URL** otomatis kembali ke Downloader sebelum menempel; **Back** dari modul non-default kembali ke Downloader.
- Modul aktif tersimpan saat rotasi (`active_module`); setelah start dingin tetap default Downloader.
- Drawer: konten disembunyikan dari TalkBack saat panel terbuka; subjudul **Package Manager** menampilkan jumlah paket terpasang
  (`JsonInstalledRegistry.count()`, tambahan kecil di `contract/`).
- Tema: kartu modul mengikuti tema aktif lewat tag `vt:*` (tanpa token baru).
- Doc: `docs/UI.md` diperbarui. Bagian 3 (arsitektur inti Downloader) menyusul.

### 1.1.2 — part 1: Vails Theme & Font Engine (versionCode 4)
- **Kontrak tema** (`contract/ThemeContract.kt`, Kotlin murni): `VailsThemeSpec`, `ThemeColors`, `ThemeGradients`,
  `SurfaceTokens` (tableHeaderBg, tableRowEven, tableRowOdd, tableBorder, domeImage), `FontSlots` (signature, display, body, mono),
  `VailsThemeDefaults` (#0D0E14 dark dome + aksen #7C8CFF & #38BDF8).
- **Engine** (`core/theme/`): `ThemeMdParser` (frontmatter `---`), `ThemeRegistry` (bawaan di assets + terpasang), `ThemeImporter`
  (.zip/.md; anti Zip Slip, whitelist tipe, SHA-256 opsional), `TypefaceCache` (TTF/OTF kustom + fallback sistem), `ThemeApplier`
  (builder kubah/card/chip/tombol/drawer/tabel: header gradien, zebra, border), `ThemeManager` (tema aktif + callback + `bind`).
- **Tema berlaku langsung** di beranda, drawer, Downloader (tabel antrean zebra), Viewer, Impor Paket; pilih lewat
  *Settings → Theme Pack* (ketuk = terapkan, tekan lama = hapus, "Impor…" = .zip/.md).
- Tema bawaan: `vails-midnight` (default) & `vails-aurora`. Contoh: `docs/examples/theme.md`. Spesifikasi: `docs/THEME_SPEC.md`.
- Bagian 3 (arsitektur inti Downloader) menyusul di part berikutnya.

### 1.1.2
- **Beranda baru** (dark indigo): header kubah + signature "Vails" (vektor), slot indikator modul aktif
  (default `DOWNLOADER`) + ringkasan status (antrean · Bridge · mode router).
- **Dual Edge Drawer** (`core/ui/DualEdgeDrawerLayout`, tanpa dependensi baru): kiri = modul + pintasan
  (Paste URL, Open Output, Bridge Status); kanan = Settings, Package Manager, Termux Bridge, About.
  Dibuka dari tombol ⋮ atau swipe dari tepi layar; tombol Back menutup drawer.
- **Downloader** inline di beranda: URL + tombol Tempel, chip Format/Kualitas, tombol Queue, antrean.
  `DownloaderPanel` dipakai bersama `DownloaderScreen`. Entri berstatus Selesai bisa dibuka ke Viewer lewat
  `ModuleRouter` (payload `inputUris`, URI divalidasi `VailsFiles`).
- Aset: `ic_vails_v_mark.xml`, `ic_vails_signature.xml`, `bg_dome_header.xml`, ikon peluncur baru.
- `DownloadEntry` + `format`/`quality` (opsional, kompatibel dengan `downloads_queue.json` lama).
- Detail desain: lihat `docs/UI.md`.

### 1.1.1
- `ModuleRouter` kini melayani **semua** modul (Viewer, Downloader, Converter, Editor, Art); UI menampilkan status
  (Tersedia / Placeholder / Belum terpasang). Switch "Mode Split" mensimulasikan rilis terpisah.
- Viewer MVP: daftar media lokal via MediaStore (filter Gambar/Video/Audio), izin runtime.
- Downloader MVP: URL (https saja) + SHA-256 opsional dicatat ke antrean lokal (`downloads_queue.json`); belum mengunduh.
- Impor paket ZIP: SHA-256 wajib + ekstraksi anti Zip Slip (`PackageImporter`), dilayani `ImportScreen`.
- `VailsFiles`: folder FileProvider (cache/ekspor) dibuat saat start dan `uriFor` menolak berkas di luar folder yang diizinkan.
- `TermuxBridge` stub (job.json -> inbox, status.json <- outbox), lihat `docs/BRIDGE.md`.
- `release/manifest.json`: versionName 1.1.1, versionCode 2.
