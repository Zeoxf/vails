# Linked Notes, Export & Diagnostik (1.1.8 part 3)

## Laci Catatan — `core/notes/ui/NotesScreen`
| Cakupan | Dibuka lewat | Isi |
|---|---|---|
| Aset | `ModuleRouter.openNotesFor(id)`, Viewer ⋮ → *Laci catatan*, zona gestur *buka catatan*, menu antrean → *Catatan* | catatan aset, urut waktu bookmark |
| URL antrean | `openNotesForSource(url)`, menu antrean → *Catatan draft* | draft; otomatis tertaut saat aset di-commit |
| Semua | `NotesScreen.intentFor(ctx)` | seluruh catatan |

Fitur: template (Edit Idea, Caption Draft, Source Audit, Reference Breakdown), tag, waktu `mm:ss` (aset video/audio), privat, pin (maks 8, tampil sebagai dock),
**Terkait** = `NoteGraph.related` (URL / tag / kreator sama), ekspor, saklar Redaksi (satu preferensi dengan File Inspector).

## Downloader ↔ Pustaka
`DownloadEngine` mendaftarkan finish-listener: `DiagLog.downloadFinished` lalu, bila DONE dan berkas video/foto/audio, `LibraryBridge.onDownloadDone`
(id aset `dl-<idUnduhan>`). SHA-256 dihitung lokal bila pengguna tidak mengisinya. Arsip/plugin tidak masuk pustaka media.
Dedup pra-unduh: `JsonAssetIndex.findDuplicates(url)` (hanya kecocokan kuat: URL ternormalisasi atau SHA-256).

## Export Bundle
`ExportBundle.build(...)` → `Download/…/Export/vails-<judul>-<ts>.zip`:
`media/<judul>.<ext>`, `note.md`, `meta.json` (tanpa `content://` internal). Redaksi aktif: sumber & handle disamarkan, catatan privat dibuang (jumlahnya dilaporkan ke pengguna).
Tersedia juga bentuk folder (`asFolder = true`), tanpa tombol bagikan.

## Diagnostik
`DiagLog` = ring buffer 300 baris di memori. *Salin log (disanitasi)* memakai `LogSanitizer`. Tidak ada log yang ditulis ke disk atau dikirim keluar.

## Tema
- Hot-preview: *Theme Pack → Pratinjau…* memakai `ThemeManager.startPreview/commitPreview/cancelPreview` (dialog tidak bisa ditutup tanpa memilih Terapkan/Batal).
- Aksen modul: *Theme Pack → Aksen modul…* (`viewer`, `downloader`, `notes`) menyimpan `#RRGGBB` per modul; Reset = ikut tema.

## Batasan yang diketahui
- Belum diuji di perangkat/Code on the Go: hanya diperiksa kompilasi `kotlinc` (tanpa AAPT/Gradle).
- Durasi diisi saat unduhan selesai; bila codec tak terbaca tetap 0.
- Creator hanya heuristik dari URL (`/@handle/`); caption belum terisi (butuh provider mengembalikannya, 1.1.7).
- Tidak ada kunci/keystore/kredensial di paket.
