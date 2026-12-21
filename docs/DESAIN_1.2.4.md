# Vails 1.2.4 — Album, Floating Glass Stage, PiP, Modal

## Wireframe

```text
ALBUM HOME                        STAGE VIDEO
+------------------------------+  +------------------------------+
| V · ALBUM        Grid · Cari |  | [V · VID · 2N]         [PiP] |
| (Semua)(TikTok)(IG)(Pin)...  |  |                              |
| +------------+ +-----------+ |  |        video (pinch)         |
| |00:42 · 2N  | |IMG        | |  |                              |
| |tiktok.mp4  | |pin.jpg    | |  | [frame][frame][frame]        |
| +------------+ +-----------+ |  | ━━━━━━|━━━━━───────  ticks   |
| |AUD         | |HILANG     | |  | ( ▶  1.0x  Frame  Note )     |
+------------------------------+  +------------------------------+

STAGE FOTO                        STAGE AUDIO
+------------------------------+  +------------------------------+
|                  ┊   [RADAR] |  |        ( ambient glow )      |
|      A           ┊     B     |  |             [ V ]            |
|                  ┊           |  |  ▮▮▯▮▮▯▮▮   01:18 / 03:04   |
| ( Fit  A/B  Snap  Note )     |  | ( ⏮  ▶  ⏭  A-B  Note )      |
+------------------------------+  +------------------------------+

MINI PiP (snap 4 tepi)            MODAL (bawah, naik di atas IME)
+----------------------+          +------------------------------+
|                  [✕] |          | Ganti nama                   |
|        video         |          | [ tiktok_edit.mp4          ] |
| [❚❚]             [⤢] |          | Simpan                       |
+----------------------+          | Batal                        |
                                  +------------------------------+
```

## State machine

```text
ALBUM --ketuk (thumbnail membesar)--> STAGE --Back (menyusut)--> ALBUM
ALBUM --tahan--> PILIH MASSAL --selesai--> ALBUM
ALBUM --item hilang--> SHEET RELINK/BERSIHKAN --> ALBUM

STAGE: CHROME TAMPIL <--ketuk / auto-hide--> CHROME SEMBUNYI
STAGE --zoom > 1.05x--> GESTURE GUARD --reset--> STAGE
STAGE --Mini--> MINI PiP --⤢--> STAGE
                  └--✕--> TUTUP
STAGE VIDEO --Home / PiP--> SYSTEM PiP --ketuk--> STAGE
                              └--✕--> JEDA
AUDIO + latar aktif --keluar--> MediaSession (notifikasi)
Redaksi ON/OFF berlaku di semua keadaan
```

## Struktur kelas (paket com.vails)

| Area | Kelas utama |
|---|---|
| core/album | AlbumScreen, AlbumAdapter, Thumbs |
| core/viewer | ViewerHost, StageTransition, MiniPip, ZoomLayout, CompareView, WaveformView |
| core/viewer/stage | VideoStage, PhotoStage, AudioStage, StageRenderer |
| core/viewer/sheet | NotesSheet, InspectorSheet, TranscriptSheet |
| core/ui | VailsModalHost, VailsConfirmSheet, VailsInputSheet, VailsDialog, VailsSheet, VailsToast, Redaction |
| contract | ModuleRouter, ModuleContract, Redactor |
| features | ConverterEntry, EditorEntry, ArtEntry (masih placeholder) |

Modul features dimuat hanya lewat ModuleRouter.

## Belum selesai / catatan jujur
- Belum di-compile maupun diuji di perangkat.
- Dialog lama masih memakai VailsDialog/VailsSheet; belum dipindah ke VailsModalHost.
- VailsToastPill tidak dibuat terpisah; perannya dipegang VailsToast.
- Teks/watermark di dalam gambar video tidak bisa disamarkan otomatis.
