# Kontrak bersama 1.1.8

## Model
- `MediaAsset(id, uri, mimeType, kind, title, caption, sourceUrl, providerUsed, sha256, durationMs, sizeBytes, capturedAt, clipInMs?, clipOutMs?)`
- `MediaNote(noteId, targetAssetId?, targetSourceUrl?, title, bodyMd, tags, templateId?, timestampMs?, updatedAt, isPrivate)`
- `AssetKind`: VIDEO | PHOTO | AUDIO. Semua Kotlin murni (siap pindah ke `shared-contract`).

## ModuleRouter
| Metode | Aksi | Penerima |
|---|---|---|
| `openAsset(id, positionMs?)` | `open_asset` | ViewerHost (jalan, termasuk posisi awal) |
| `openNotesFor(id)` / `openNotesForSource(url)` | `open_notes` | `ViewerEntry` → `NotesScreen` (aktif sejak part 3) |
| `captureFrame(id, positionMs)` | `capture_frame` | ViewerHost (jalan bila aset sedang terbuka) |
| `handoffToFeature(id, target)` | `convert` / `edit` / `open` / chooser | Converter, Editor, Art, Share |
| `getCapabilities(ctx)` | — | semua modul |

Resolusi id → aset memakai `ModuleRouter.defaultAssetResolver` (dipasang `Library.init` di `VailsApp`).

## Capability badge
`READY`, `UPDATE_AVAILABLE`, `BRIDGE_ONLY`, `NOT_INSTALLED`. `ModuleStatus` lama tetap; badge dihitung dari status + `CapabilityContext`
(versi terpasang/tersedia, `bridgeEnabled`, modul yang bisa lewat Bridge). Isi `bridgeEnabled` dari Settings 1.1.7 saat merge.

## Titik merge dengan 1.1.7
- `MediaUrlKey.of()` → delegasikan ke `UrlClassifier` 1.1.7.
- `CapabilityContext.bridgeEnabled` ← `Settings.bridgeEnabled`.
- Saat unduhan selesai (`DownloadFinalizer`): buat `AssetRecord` → `Library.index.put`, lalu `Library.notes.linkDraftsToAsset(asset, now)`.
- Saat enqueue: `Library.index.findDuplicates(url)` untuk menawarkan `DedupAction`.

## Status merge dengan 1.1.7 (setelah part 3)
- Selesai di sisi 1.1.8: hook `DownloadEngine` → `LibraryBridge` (sidecar + Draft Queue Link) dan dedup saat Queue (`DownloaderPanel`).
- Masih tersisa saat merge: ganti isi `MediaUrlKey.of()` dengan `UrlClassifier`; isi `CapabilityContext.bridgeEnabled` dari `Settings.bridgeEnabled`;
  ganti `DuplicateMatch` pra-unduh dengan URL hasil expand shortlink 1.1.7.

## Checklist merge 1.1.7 (yang tersisa)
1. `MediaUrlKey.of()` → delegasikan ke `UrlClassifier` (pemanggil tidak berubah).
2. `Settings.bridgeEnabled` → simpan di SharedPreferences "vails" kunci `bridge_enabled` (dibaca `CapabilityPrefs`).
3. `ApiResolverChain` → isi `FetchedFile`/provider dengan `creator` & `caption` bila tersedia, lalu teruskan ke `LibraryBridge` (field `AssetRecord.creator`, `MediaAsset.caption`).
4. Naikkan `versionCode` di `app/build.gradle.kts` & `release/manifest.json` bersamaan (sekarang 12 → mis. 13).

## Editor

| Tier | `EditorFeature` | Cara terbuka |
|---|---|---|
| `SIMPLE` | FILTER, ADJUST, EFFECT, CROP_TRIM | selalu |
| `TIMELINE` | MULTITRACK, LAYER, KEYFRAME, CURVE, PROJECT | paket / param |
| `STUDIO` | GRADING, AUDIO_MASTER, BLEND_MASK, EXPORT_PROFILE, PRESET_PACK | paket / param |

- `EditorCapabilities.resolve(sumber...)` = gabungan aditif; nama asing diabaikan; `fallback()` kembali ke `SIMPLE`.
- Paket `EDITOR_PRESET` membuka tier lewat `"tiers": ["TIMELINE","STUDIO"]` di `editor-presets.json`.
- Pemanggil: `route(ModuleId.EDITOR, ModulePayload(ModuleActions.EDIT, listOf(uri), mapOf(EditorCapabilities.PARAM_TIERS to "TIMELINE")))`.
- Core mengisi `ModuleRouter.defaultAssetSink` (commit ke `AssetIndex`) dan `ModuleRouter.defaultViewStyler` (tema tag `vt:*`).

Lapisan `features/editor/`: `EditorEngine` (state, undo/redo, ekspor atomik) · `RenderGraph`/`PhotoRenderer` (preview = ekspor foto) ·
`EditorSession` (media & pekerjaan latar) · `EditorStage` (host) · `SimplePanel`, `TimelinePanel`, `StudioPanel`.

Profil ekspor dari paket (opsional, maks. 8):
`"exportProfiles":[{"id":"reel","label":"Reel","format":"jpg","maxSide":1920,"quality":90,"videoMbps":8,"videoHeight":1920}]`
- Efek paket (`effects[]`): `id` unik, `label`, `stack[]` hanya berisi `type` dan `amount` (0..1), `minEngine` opsional, `preview` opsional (PNG/JPEG/WEBP, maks. 512 KB).
