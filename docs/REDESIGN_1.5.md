# Redesign UI (bertahap, mulai 1.4.39)

## Audit 1.4.38
- Bar atas memakai warna tetap di Simple/Timeline; dua gaya berbeda antar tier.
- Dock menghabiskan satu baris teks (Buka/Undo/Redo/Reset) sehingga preview kecil.
- Simple/Timeline penuh baris chip bergulir; semua efek memakai slider "Kekuatan" yang sama.
- Landscape hanya Studio yang berdampingan.

## Arsitektur komponen
- EditorUi: header, tiles (grid tanpa gulir), adjust (kartu parameter), trim.
- EditorTopBar: navigasi tier, Undo/Redo, Ekspor. EditorDock: kartu alat dan panel.
- FxStack.param: arti parameter per efek. State tetap milik EditorEngine.

## Tata letak
- Portrait: bar atas, preview, playback, dock (kartu alat + panel).
- Landscape: preview kiri, dock kanan (semua tier).

## Peta aksi
| Aksi | Lokasi baru |
|---|---|
| Undo, Redo | Bar atas (semua tier) |
| Buka Media, Reset | Header panel (Studio: tetap di inspector) |
| Ekspor | Dock (Simple), bar atas (Timeline/Studio) |
| Tambah efek | Grid kartu di tab Efek |

## Tahap berikutnya
1. Timeline: thumbnail klip, ruler, inspector klip, kurva.
2. Studio: kartu adjustment, navigasi, stack.
3. Effect Library layar khusus dengan pencarian.
4. Converter dan header modul.

Screenshot sebelum/sesudah harus diambil di perangkat.
