# Vails 1.2.2 (versionCode 41) — Ringkasan status

Android Kotlin, View + XML, minSdk 24, target/compile 34, dependensi: androidx.core saja.
**Seluruh kode 1.2.2 (part 1–9) belum dikompilasi dengan Gradle dan belum diuji di perangkat.**
Batas modul dijaga: `core/` memanggil `features/` hanya lewat `contract.ModuleRouter`; tanpa keystore/kredensial.

Legenda: ✓ terhubung penuh · ◐ terhubung sebagian (batasan dicatat) · ○ belum dikerjakan

## 1. Alert, Modal, Toast sendiri
| Item | Status | Catatan |
|---|---|---|
| Toast pil bertema + severity Info/Success/Warning/Danger | ✓ | `VailsToast` |
| Undo bar ber-timer (5 dtk) | ✓ | `VailsToast.undo` |
| Dialog/bottom sheet, input sheet (galat tetap di form, naik di atas keyboard) | ✓ | `VailsDialog`, `VailsSheet`, `VailsInputSheet` |
| Tidak ada AlertDialog/Toast/PopupMenu bawaan di kode | ✓ | grep bersih di part 8 dan part 9 |
| Masking Redaksi di toast/sheet/dialog | ✓ | `Redaction.mask` |
| Satu "VailsModalHost" terpadu | ○ | tiga kelas terpisah dipakai; belum digabung |
| Spinner/Switch bawaan di layar Settings | ◐ | widget form, bukan alert; Spinner memakai popup sistem |

## 2. Anti-blink & animasi
| Item | Status |
|---|---|
| Baris antrean dipakai ulang, header beranda via transform/alpha/klip | ✓ |
| Cache Typeface | ✓ (`TypefaceCache`) |
| Latar baris antrean dibuat ulang hanya bila tema/gaya berubah | ✓ (part 11) |
| Stagger item baru | ✓ (part 11) |
| Shared-element/curtain ke Viewer | ◐ (part 12: transisi pudar saja) |

## 3. Downloader
| Item | Status |
|---|---|
| Rename inline + edit metadata sidecar | ✓ |
| Pin/prioritas, Jeda/Lanjut semua, Ulangi gagal, Pilih banyak (salin, jeda, lanjut, Sampah+Urungkan) | ✓ |
| Ekspor bundle massal, salin keterangan | ✓ (part 9) |
| Folder per platform | ◐ (Android 10+, unduhan baru; per tipe belum) |
| Archive Guard (pratinjau/ekstrak ZIP aman) | ✓ |
| Dedup SHA-256/URL + verifikasi ulang checksum | ✓ |
| Timeout/retry per provider | ✓ (part 9, hanya tahap resolve) |
| Dry-Run provider | ✓ (part 9) |
| Bridge Watchdog (heartbeat, batal, impor) | ✓ (part 9; heartbeat butuh dukungan worker) |
| Jadwal unduh + batas ruang kosong | ◐ (hanya saat proses aplikasi hidup) |
| Header ciut, filter/cari, Tabel/Kartu, Live Chain Trace, salin log tersensor | ✓ |

## 4. Unified Viewer
| Item | Status |
|---|---|
| Rename langsung, Sampah + Urungkan, Export bundle | ✓ |
| PiP sistem + putar/jeda (video, Android 8+) | ✓ (part 11) |
| In-App Mini PiP (drag, snap, play/jeda, expand, tutup; video) | ✓ (part 13, belum diuji) |
| Video: frame step, kecepatan 0.25–3x, loop A-B, putar/cermin, subtitle SRT/VTT, resume, capture | ✓ |
| Video: bisukan, trek audio, burst capture | ✓ (part 9) |
| Foto: zoom + radar, bandingkan A/B, EXIF, blok/mosaik + salinan, pipet | ✓ |
| Foto: loupe | ✓ (part 11) |
| Audio: waveform scrubbing, hook, lirik/transkrip + seek, loop A-B, glow sampul, timer tidur | ✓ |
| Audio: zoom puncak waveform (cubit), pencarian lirik | ✓ (part 12) |
| Audio: editor lirik | ✓ (part 14) |
| Audio: background playback + MediaSession | ◐ (part 10; pemutar tetap di Activity) |
| Linked Notes (+ Note @ MM:SS, template, backlink, pin, tirai Redaksi) | ✓ |

## Saran uji pertama di Code on the Go
1. `assembleDebug`; bila galat, kirim log — kemungkinan titik: `ProviderSettingsScreen` (lambda `return@show`), `PlayerController.audioTracks`, `DownloaderPanel.exportBundles`.
2. Settings → Downloader: simpan kebijakan provider, jalankan Dry-Run dengan tautan contoh.
3. Viewer video: menu `[V]` → Bisukan, Trek audio, Burst capture.

## Status final (part 15)
- ✓ Spinner memakai sheet Vails; berkas non-media dipisah Arsip/Lainnya bila folder per platform aktif.
- ○ Belum: VailsModalHost terpadu, background audio lepas dari Activity, shared-element ke Viewer.
- Belum pernah dikompilasi. Jalankan `assembleDebug`.
