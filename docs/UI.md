# UI beranda (1.1.2 · part 2)

## Struktur layar
```
DualEdgeDrawerLayout            core/ui   (anak: [0] konten, [1] panel kiri, [2] panel kanan)
├─ konten: header kubah (bg_dome_header + ic_vails_signature + 2 tombol ⋮)
│          slot modul aktif (tvModuleName / tvModuleSummary / imgModuleDot)
│          ScrollView -> panelHost: DownloaderPanel (inline, default) ATAU ModuleCardPanel (modul lain)
├─ drawer_left   : Modul (Downloader, Viewer, Converter, Editor, Art) + Pintasan
└─ drawer_right  : Settings (Mode Split), Package Manager, Termux Bridge, About
```

## Modul aktif
`MainActivity.activeModule` (default `DOWNLOADER`) menentukan isi slot dan area bawah:

| Modul aktif | Area bawah | Ringkasan slot |
|---|---|---|
| Downloader | `DownloaderPanel` inline | antrean · Bridge · mode router |
| Viewer / Converter / Editor / Art | `ModuleCardPanel` (deskripsi, status, tombol Buka) | status · mode router |

Cara ganti: pilih di drawer kiri, atau ketuk slot modul (membuka drawer kiri). Tombol **Buka** memanggil
`ModuleRouter.route(...)`; `core/` tetap tidak meng-import `features/`. Back dari modul non-default = kembali ke Downloader.
State `active_module` disimpan di `onSaveInstanceState` (rotasi), bukan lintas sesi.

## Gestur
| Aksi | Hasil |
|---|---|
| Tombol ⋮ kiri / swipe kanan dari tepi kiri (24dp) | buka drawer kiri |
| Tombol ⋮ kanan / swipe kiri dari tepi kanan (24dp) | buka drawer kanan |
| Ketuk scrim, swipe balik, atau Back | tutup |

Hanya satu panel terlihat sekaligus. Panel tertutup = `INVISIBLE`. Di Android 10+ zona tepi
didaftarkan sebagai *system gesture exclusion* (maks ±200dp tinggi per sisi, batas OS); bila navigasi
gestur sistem masih merebut swipe di luar zona itu, tombol ⋮ tetap berfungsi.

## State drawer
`DualEdgeDrawerLayout.openSide: Side?` (null = tertutup), `Listener.onSlide/onStateChanged`.
`MainActivity` menyimpan sisi yang terbuka di `onSaveInstanceState`.
Baris modul aktif memakai `android:state_activated` (`bg_drawer_item.xml`).

## Batas arsitektur
- `core/` (MainActivity, DownloaderPanel, DualEdgeDrawerLayout, Viewer) tidak meng-import `features/`.
- Semua perpindahan modul & "buka hasil ke Viewer" lewat `contract.ModuleRouter.route(...)`.
- `contract/`: hanya tambahan `JsonInstalledRegistry.count()`. `features/` tidak berubah.

## Aset
`ic_vails_v_mark.xml` dan `ic_vails_signature.xml` adalah hasil trace vektor dari dua gambar referensi
(putih; dipakai di atas gradasi). `ic_launcher.xml` = V di atas gradasi lavender→indigo.
Palet: lihat `res/values/colors.xml`.

## Ikon (v1.1.8 part 2)

Tidak ada lagi emoji/simbol Unicode sebagai ikon. Semua ikon = vektor Material terisi (24dp, putih) yang diwarnai
lewat tint dari warna tema, sama seperti ikon drawer.

- `IconChip` (core/ui): chip berisi ikon di tengah; warna ikon = warna teks chip (ikut state `selected`). Dipakai Viewer: kembali, redaksi, info, menu, sebelumnya/putar-jeda/berikutnya.
- `IconTextView` (core/ui): untuk teks SISTEM; penanda `● ○ ✓ ✗ ⚠ ⏸` otomatis jadi ikon bertint (`ok/bad/warn` dari tema). Jangan dipakai untuk isian pengguna.
- `Icons.withPrefix(...)`: ikon di depan teks pengguna (pin, kunci, bookmark, putar pada Catatan/Viewer) — aman karena hanya awalan yang diganti.
- `Ui.iconButton(...)`: tombol ikon bulat bertema (token `iconbtn` + `tint`), dipakai urutan endpoint ▲/▼.
- Ikon baru: `ic_play`, `ic_pause`, `ic_skip_previous`, `ic_skip_next`, `ic_chevron_left`, `ic_close`, `ic_visibility(_off)`, `ic_bookmark`, `ic_pin`, `ic_lock`, `ic_check_circle`, `ic_cancel`, `ic_warning`, `ic_arrow_up/down`, `ic_circle_outline`.
