# Unified Viewer — Spesifikasi UI/UX (1.1.8)

Dokumen desain untuk `core/viewer/ViewerHost` (Video · Foto · Audio dalam satu shell). Tiap bagian diberi status:
**✓ sudah ada** · **◆ ditambah di revisi ini** · **○ belum (rencana)**. Implementasi memakai View programatik (tanpa Compose/AppCompat),
semua warna/font dari `ThemeManager.current`; batas modul: `core/viewer` hanya memanggil fitur lewat `contract/ModuleRouter`.

## 1. Identitas visual & token

Dasar: **Vails Signature Dark** = tema bawaan `vails-midnight`. Viewer TIDAK menulis warna sendiri; semua dari token aktif (fallback = Midnight).

| Elemen | Token tema | Midnight | Fallback bila token kosong |
|---|---|---|---|
| Latar viewport video/foto | hitam tetap (`#000`) | `#000000` | sama |
| Latar viewport audio | `colors.background` | `#0D0E14` | `#0D0E14` |
| Top chrome / dock | `colors.surface` @ α 0xE6 | `#1B1E2C` | `#1B1E2C` |
| Chip / tombol | `chip()` + `chipTextColors()` | surfaceHigh `#252941` | turunan `surface` |
| Tombol utama (Play) | `buttonPrimary()` + `onPrimary` | gradien `#7C8CFF→#38BDF8` | `primary` solid |
| Aksen seekbar/waveform/badge tipe | `ThemeManager.accentFor("viewer")` | `#7C8CFF` (override per modul) | `colors.accent` |
| Penanda catatan | `colors.warn` | `#FBBF24` | sama |
| Teks judul / sekunder | `onBackground` / `muted` | `#E8EAF6` / `#98A0BD` | sama |
| Inspector: header tabel | `surfaces.tableHeaderBg` (+ `gradients.tableHeader`) | `#252B5E` | surfaceHigh+primary |
| Inspector: baris | `tableRowEven` / `tableRowOdd`, garis `tableBorder` | `#1B1E2C` / `#171A28` / `#2C3150` | turunan `surface` |
| Font judul | `fonts.display` | sans-serif-medium | sans-serif |
| Font isi / chip | `fonts.body` | sans-serif | sans-serif |
| Font waktu, SHA-256, badge tipe | `fonts.mono` | monospace | monospace |
| Font "Vails" (header kubah) | `fonts.signature` | sans-serif-medium bold | sans-serif |

Radius: chip 12dp (dari tema), overlay status 16dp, hint 14dp. Spasi dasar 4dp (kelipatan 4/8/12/16).
Hot-preview tema & *Aksen modul…* (override warna indikator Viewer) ikut otomatis karena Viewer memakai `ThemeManager.bind`. ✓

### Header kubah "Vails" ringkas
- ○ Di Viewer header kubah **tidak** ditampilkan penuh. Rencana: strip 24dp di atas Top Chrome berisi monogram **V** (`fonts.signature`) + gradien `dome` @ α 0.6,
  tampil hanya saat chrome terlihat dan bisa dilipat (ketuk monogram = lipat/buka). Alasan ditunda: perlu aset/ukuran dari `DomeDrawable` dan uji tampilan nyata.
- ◆ Pengganti saat ini: **badge tipe** `VIDEO | PHOTO | AUDIO` (+ `2/5` bila playlist) di bawah judul, berwarna aksen modul, font mono; dan chip **`Notes: N`**.

## 2. Shell & wireframe

Tinggi chrome: Top 56dp (touch 48dp) · Dock bergantung tipe. Chrome translusen (α 0xE6) di atas viewport; ketuk 1× = tampil/sembunyi.
◆ Video yang sedang diputar: chrome **auto-hide 3,5 dtk**; jeda/berhenti = chrome muncul lagi.

### 2a. Video
```
┌──────────────────────────────────────────┐
│ ‹  Judul video…           [Notes: 3] ◉ ⓘ ⋮│  Top chrome (48dp)
│    VIDEO · 2/5                             │
├──────────────────────────────────────────┤
│                                            │
│            ┌────────────────┐              │
│            │   frame video  │  ← pinch zoom│
│            │   (fit screen) │    double-tap│
│            └────────────────┘    zona L/C/R│
│                                            │
│      (overlay: Memuat… / error + aksi)     │
├──────────────────────────────────────────┤
│ ▢ ▢ ▢ ▢ ▢   filmstrip (capture/bookmark)   │  tap=lompat, tahan=hapus
│ 00:42 ━━━━●━━━━━◆━━━━━━━━━━━━━━  03:10     │  ◆ = marker catatan  ○ clip in/out
│   ⏮   −10s    ▶    +10s   ⏭                │
│ 1x │ Loop │ A-B │ Capture │ Bookmark │     │
│ Bandingkan │ + Note @ 00:42 │ Catatan      │  (scroll horizontal)
└──────────────────────────────────────────┘
```
### 2b. Foto
```
┌──────────────────────────────────────────┐
│ ‹  IMG_2031.jpg            [Notes: 0] ◉ ⓘ ⋮│
│    PHOTO · 7/20                            │
├──────────────────────────────────────────┤
│        gambar (FIT_CENTER)                 │
│   pinch/geser · double-tap: fit ⇄ 100%     │
│   Bandingkan A/B: geser atau ketuk         │
├──────────────────────────────────────────┤
│ Screenshot │ Bandingkan │ + Note │ Catatan │
└──────────────────────────────────────────┘
```
### 2c. Audio
```
┌──────────────────────────────────────────┐
│ ‹  Judul lagu              [Notes: 5] ◉ ⓘ ⋮│
│    AUDIO                                   │
├──────────────────────────────────────────┤
│            ┌──────────┐                    │
│            │ artwork  │  220dp             │
│            └──────────┘                    │
│            Judul lagu                      │
│   ♪ baris lirik/transkrip aktif (ketuk→daftar)
├──────────────────────────────────────────┤
│ ▁▂▅▇▅▃▂▁▂▄▆▇▅▃▁  waveform (ketuk=seek)     │  ◆ marker = warn
│ 01:12 ━━━━●━━━━━━━━━━━━━━━━━━  04:03       │
│   ⏮   −10s    ▶    +10s   ⏭                │
│ 1x │ Loop │ A-B │ + Note @ 01:12 │ Catatan │
└──────────────────────────────────────────┘
```
Keterangan chip kanan-atas: **Notes: N** = buka Laci Catatan (aset ini) · **◉/○** = Redaksi aktif/mati · **ⓘ** = File Inspector · **⋮** = menu (Inspector, Zona gestur, Impor lirik, Daftar penanda, Converter, Editor, Bagikan, Reset zoom, Laci catatan, Buka di aplikasi lain).

### Status per fitur shell
| Fitur | Status |
|---|---|
| Satu Activity, renderer per tipe (TextureView / ImageView / panel audio) | ✓ |
| Top chrome: kembali, judul, Inspector, menu, Notes | ✓ (Notes ◆ kini chip dengan hitungan) |
| Badge tipe `VIDEO/PHOTO/AUDIO` + `Notes: N` | ◆ |
| Toggle Redaksi cepat di Top chrome | ◆ (`◉/○`, status sama dengan saklar di Inspector) |
| Auto-hide chrome saat video diputar | ◆ |
| `+ Note @ MM:SS` (label mengikuti posisi, ketuk = catatan bertimestamp) | ◆ |
| Touch target ≥ 48dp (semua chip) | ◆ (`minWidth/minHeight = 48dp`) |
| Overlay status Memuat / Corrupt-Unsupported + jalur keluar | ◆ |
| Marker catatan & clip in/out **di scrubber** | ○ (kini marker tampil di waveform audio dan teks penanda; bar seek video belum) |
| Swipe vertikal volume/kecerahan | ○ (opsional; butuh perluasan `ZoomLayout`) |
| Header kubah Vails ringkas/collapsible | ○ (lihat §1) |
| Background playback + notifikasi media | ○ (butuh service; kini jeda di `onPause`) |
| State *Buffering* | ○ (`MediaPlayer` lokal tidak melaporkan; relevan bila nanti ada sumber jaringan) |

## 3. Gestur

| Gestur | Video | Foto | Audio |
|---|---|---|---|
| Ketuk 1× | tampil/sembunyi chrome | sama | sama |
| Ketuk 2× zona kiri / tengah / kanan | aksi zona (default: −N dtk / putar-jeda / +N dtk) | kiri/kanan: aset sebelumnya/berikutnya (bisa diatur); tengah: zoom | – |
| Cubit | zoom 1–6× (fit = 1×) | sama | nonaktif |
| Geser (saat zoom) | pan | pan | – |
| Tahan thumbnail filmstrip | hapus bookmark | – | hapus bookmark |
| Ketuk waveform | – | – | seek |

Zona & lompatan seek (5/10/15/30 dtk) diatur di ⋮ → *Zona gestur…* (`GestureZonePrefs`). Aksi tersedia: mundur, maju, putar/jeda, reset zoom, buka catatan, aset berikutnya, tidak ada.
Swipe vertikal (kiri = kecerahan, kanan = volume) tetap **opsional/○** agar tidak bentrok dengan pan saat zoom; bila dibuat: aktif hanya pada zoom 1×.

## 4. Dock kontrol (adaptif)
- Video: seek + filmstrip + transport + alat (Kecepatan 0.5–2×, Loop OFF/1/A-B + klip, Capture, Bookmark, Bandingkan, + Note, Catatan).
- Audio: waveform + seek + transport + (Kecepatan, Loop, A-B, + Note, Catatan); tanpa Capture/Bandingkan.
- Foto: hanya Screenshot, Bandingkan, + Note, Catatan.
- **Bandingkan A/B** (`CompareView`): split-geser atau toggle ketuk; zoom bersama → crop compare. Sumber B = capture/bookmark atau aset lain.

## 5. File Inspector (bottom sheet)
Kartu/tabel mengikuti `surfaces.*`: baris genap/ganjil = `tableRowEven/Odd`, header = `tableHeaderBg`, garis = `tableBorder`; angka/hash = font mono.
Isi: judul, caption penuh, **sourceUrl**, **providerUsed**, **sha256**, ukuran, durasi, resolusi/codec (`MediaProbe`). Aksi satu ketuk: *Salin caption*, *Salin link*, *Salin/Verifikasi SHA-256*, *Buka di Converter/Editor*.
Saklar **Redaksi** (default aktif): link, @handle, path perangkat disamarkan di tampilan **dan** hasil salin. Capture hanya mengambil area media (panel/inspector tidak ikut).

## 6. Laci Catatan (`core/notes/ui/NotesScreen`)
Catatan menempel ke `assetId`, `sourceUrl` (termasuk **draft antrean**), atau mandiri. Bookmark waktu `▶ 00:42` melompat ke Viewer.
4 template (Edit Idea, Caption Draft, Source Audit, Reference Breakdown), tag, flag privat, **pin dock**, **Terkait/backlinks** (URL, tag, kreator sama).
Dari Viewer: chip **Notes: N** / **Catatan** / ⋮ → `router.openNotesFor(assetId)`; **+ Note @ MM:SS** = catatan cepat bertimestamp. Badge `N` diperbarui saat Viewer kembali aktif (`onResume`).

## 7. State & error

| State | Tampilan | Transisi |
|---|---|---|
| `Loading` | overlay "Memuat…" di tengah | → `Ready` saat `onPrepared` / gambar terdekode; 15 dtk tanpa hasil → `Corrupt/Unsupported` ◆ |
| `Ready` | overlay hilang, chrome tampil (video: auto-hide) | – |
| `Buffering` | ○ spinner kecil di tombol Play | (belum; sumber lokal) |
| `Zoomed/Comparing` | zoom >1× atau `CompareView` aktif; ⋮ → Reset zoom | tutup compare / double-tap reset |
| `Redacted` | chip `◉`; Inspector & hasil salin disamarkan | toggle `◉/○` |
| `Corrupt/Unsupported` ◆ | pesan + aksi: **Buka di aplikasi lain** (chooser `ACTION_VIEW`), **Bagikan** (`handoffToFeature SHARE`), **Unduh ulang (DM)** (DownloadManager bila `sourceUrl` = berkas langsung; selain itu pesan arahan) | aksi pengguna |
| Kosong (tanpa berkas) | toast "Berkas tidak ditemukan" lalu tutup | – |

Aksesibilitas: semua chip ≥ 48×48dp; kontras teks mengikuti token tema (tema Daylight/Aurora ikut); ikon teks (◉ ○ ⓘ ⋮ ▶ ⏸) disertai teks bantu di menu; `contentDescription` untuk chip ikon masih **○** (rencana berikutnya).

## 7b. Spesifikasi komponen (XML/Compose setara)
Viewer dibangun programatik; bila nanti dipindah ke XML/Compose, padanannya:

| Komponen | XML | Compose |
|---|---|---|
| `ViewerHost` | `FrameLayout` root | `Box(Modifier.fillMaxSize())` |
| Renderer slot | `ZoomLayout{ FrameLayout }` | `Box(Modifier.pointerInput{ detectTransformGestures })` |
| Top chrome | `LinearLayout` horizontal, `minHeight=56dp`, bg `surface@E6` | `Row(Modifier.height(56.dp).background(surface.copy(.9f)))` |
| Chip | `TextView` `minWidth/minHeight=48dp`, `padding 12/8dp`, bg `chip()` | `Surface(shape=RoundedCornerShape(12.dp), Modifier.sizeIn(48.dp,48.dp))` |
| Seek + marker | `SeekBar` (+ overlay marker view) | `Slider` + `Canvas` marker |
| Overlay status | `LinearLayout` pusat, bg scrim 16dp | `AnimatedVisibility{ Column }` |
| Inspector | bottom sheet, baris zebra `tableRowEven/Odd` | `ModalBottomSheet` + `LazyColumn` |

## 8. Handoff ke `ModuleRouter` (tanpa import `features/*`)
Viewer hanya memakai `contract.ModuleRouter`:
- Masuk: `route(VIEWER, OPEN, uri)`, `openAsset(id, positionMs?)`, `captureFrame(id, positionMs)` (hanya bila aset itu terbuka).
- Keluar: `openNotesFor(id)`, `handoffToFeature(id, CONVERTER | EDITOR | ART | SHARE)`, `getCapabilities()` (badge `Ready / UpdateAvailable / BridgeOnly / NotInstalled`).
- Fitur yang tidak terpasang → `ModuleResult.Failure` dengan alasan; Viewer menampilkannya lewat `Ui.report` (toast), bukan crash.
- Aset sementara (belum di indeks) → `AssetResolver` di router mengenali `asset` yang sedang terbuka.
- Tautan `core/viewer → core/downloader` hanya satu: `UrlRules` (validasi/nama berkas) untuk jalur *Unduh ulang (DM)*. Tidak ada import `features/*`.

## 9. Urutan pekerjaan berikutnya (usulan)
1. Marker catatan + clip in/out di bar seek video (view overlay di atas `SeekBar`).
2. `contentDescription` semua chip ikon; uji TalkBack.
3. Header kubah ringkas collapsible (§1).
4. Swipe vertikal volume/kecerahan (aktif hanya pada zoom 1×).
5. Background playback (service + notifikasi media) — keputusan arsitektur terpisah.
