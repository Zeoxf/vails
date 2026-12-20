# Viewer — Floating Glass Stage: status implementasi (1.1.15)

Dasar: dokumen "Floating Glass Stage — Spesifikasi UI/UX" terhadap 1.1.8. ✓ selesai · ◐ sebagian · ○ belum.

| Bagian spesifikasi | Status | Catatan |
|---|---|---|
| §1 Stage first, chrome overlay | ✓ | |
| §2.2 Token Glass | ✓ | fill, stroke, sheen, elevasi, kontras otomatis; blur latar via `GlassBackdrop` (API ≥ 31, salinan stage yang dikaburkan; mati saat video diputar) |
| §2.3 Aksen per tipe + override | ✓ | `StageRenderer.accent` + override Aksen modul |
| §2.4 Dimensi & gerak | ✓ | snap sheet 260ms decelerate (Notes & Inspector), fit 220ms |
| §3.1 Micro-pill | ✓ | |
| §3.2 Dock ringkas/lengkap | ✓ | dibangun dari `DockSpec` renderer |
| §3.3 Aturan auto-hide | ✓ | sheet terbuka menahan chrome |
| §4.1 Video | ✓ | marker catatan, pita A-B, chip Fit animasi 220ms |
| §4.2 Foto | ✓ | zoom 8×; radar, curtain, snapshot komposit |
| §4.3 Audio | ✓ | |
| §5.1 Notes sheet | ✓ | pin → chip "edit cepat" di dock; saklar Jeda saat menulis di Menu [V] |
| §5.2 Inspector | ✓ | `InspectorSheet`; Resolusi · FPS |
| §6 Redact | ✓ | |
| §7–8.2 `StageRenderer`, `StageState` | ✓ | `stage/*Stage`; `ViewerHost` tidak lagi membuat view media |
| §9 Aksesibilitas | ◐ | urutan fokus pill → stage → dock diatur; belum diaudit dengan TalkBack di perangkat |

Catatan teknis: `StageState` adalah satu nilai utama (prioritas ERROR > LOADING > COMPARING > ZOOMED > PLAYING > REDACTED > IDLE); Redact dan zoom tetap bisa dibaca terpisah lewat `StageContext.redacted` / `StageInfo.zoomed`. Tidak ada item terbuka selain verifikasi visual di perangkat (blur, dock, InspectorSheet).
