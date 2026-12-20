# Unified Viewer (1.1.8 part 2)

`core/viewer/ViewerHost` = satu Activity untuk **Video, Foto, Audio**. Hanya API platform (MediaPlayer, TextureView, MediaCodec) — tanpa dependensi baru.

## Masuk
- `ModuleRouter.openAsset(id, positionMs?)` / `route(VIEWER, OPEN + uri)` → `ViewerEntry` → `ViewerHost`.
- `ModuleRouter.captureFrame(id, positionMs)` → `ViewerHost.requestCapture` (hanya jika aset itu sedang terbuka).
- Tanpa berkas → daftar media lokal lama (`ViewerScreen`); ketuk item sekarang membuka ViewerHost.
- Aset yang tidak ada di indeks dibuatkan `MediaAsset` sementara (`AssetFactory`), id stabil dari hash URI.

## Kontrol
| Fitur | Video | Foto | Audio |
|---|---|---|---|
| Play/pause, scrub, ±N detik | ✓ | – | ✓ |
| Kecepatan 0.5–2x | ✓ | – | ✓ |
| Ulang satu / Loop A-B (+ klip `clipIn/Out`) | ✓ | – | ✓ |
| Zoom cubit, geser, fit | ✓ | ✓ | – |
| Capture frame / screenshot (PNG + thumbnail) | ✓ | ✓ | – |
| Bookmark + Filmstrip (tap = lompat, tahan = hapus) | ✓ | – | ✓ |
| Bandingkan A/B (geser / ketuk, zoom bersama = crop compare) | ✓ | ✓ | – |
| Waveform + penanda lirik/transkrip | – | – | ✓ (penanda juga di video) |
| File Inspector + SHA-256 + salin | ✓ | ✓ | ✓ |
| Handoff Converter / Editor / Bagikan | ✓ | ✓ | ✓ |

## Zona gestur satu tangan
Layar dibagi tiga (kiri/tengah/kanan). **Ketuk dua kali** menjalankan aksi zona: mundur, maju, putar/jeda (foto: zoom), reset zoom,
buka catatan, aset berikutnya, atau tidak ada. Atur di ⋮ → *Zona gestur…* (+ lompatan seek 5/10/15/30 detik).
Ketuk satu kali = tampil/sembunyi kontrol.

## Lirik / transkrip
Impor lewat ⋮ → *Impor lirik/transkrip*. Format: LRC `[mm:ss.xx] teks`, atau `mm:ss teks` / `h:mm:ss teks`.
Disimpan sebagai `MediaNote` bertag `transcript` yang menempel ke aset. Catatan bertanda waktu (`+ Note`) ikut jadi penanda.

## Privasi
File Inspector punya saklar **Redaksi** (default aktif): link sumber, @handle, dan path perangkat disamarkan di tampilan *dan* hasil salin.
Capture hanya mengambil area media (bukan panel kontrol/inspector).

## Tema
Semua warna/font dari `ThemeManager.current` dan ikut hot-preview. Aksen seekbar/waveform = `ThemeManager.accentFor("viewer")`.

## Batasan yang diketahui
- Seek presisi-frame memakai `SEEK_CLOSEST` (API 26+); di API 24–25 mengikuti keyframe terdekat.
- Waveform memakai 20 menit pertama; format yang tak bisa didekode hanya menampilkan garis datar.
- Kecepatan memakai `PlaybackParams`; sebagian perangkat/codec menolak dan tetap 1x.
- Capture disimpan di folder aplikasi (`Download/captures`) dan terdaftar sebagai aset foto; belum disalin ke Galeri.
- Laci catatan penuh (`openNotesFor`) menyusul di part 3; sementara ada `+ Note` cepat dan daftar penanda.
