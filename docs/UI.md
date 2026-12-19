# UI beranda (1.1.2)

## Struktur layar
```
DualEdgeDrawerLayout            core/ui   (anak: [0] konten, [1] panel kiri, [2] panel kanan)
├─ konten: header kubah (bg_dome_header + ic_vails_signature + 2 tombol ⋮)
│          slot modul aktif (tvModuleName / tvModuleSummary / imgModuleDot)
│          ScrollView -> DownloaderPanel (view_downloader_panel)
├─ drawer_left   : Modul (Downloader, Viewer, Converter, Editor, Art) + Pintasan
└─ drawer_right  : Settings (Mode Split), Package Manager, Termux Bridge, About
```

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
- `contract/` tidak berubah. `features/` tidak berubah.

## Aset
`ic_vails_v_mark.xml` dan `ic_vails_signature.xml` adalah hasil trace vektor dari dua gambar referensi
(putih; dipakai di atas gradasi). `ic_launcher.xml` = V di atas gradasi lavender→indigo.
Palet: lihat `res/values/colors.xml`.
