# Vails — Konsep Teknis

## Alur pemanggilan modul

```
UI core ──► ModuleRouter.route(ModuleRequest)
              ├─ MONOLITH: MonolithRegistry → Class.forName(handlerClass) → FeatureHandler.handle()
              └─ SPLIT   : cek paket terpasang
                             ├─ belum  → ModuleResult.NotInstalled → buka Package Manager
                             └─ sudah  → Intent eksplisit (ComponentName) + FLAG_GRANT_READ_URI_PERMISSION
```

- `core` hanya bergantung **compile-time** pada `shared-contract`.
  Modul `features/*` dipasang sebagai `runtimeOnly` dan dimuat lewat nama kelas di `ModuleCatalog`,
  sehingga import langsung ke kelas fitur tidak mungkin dilakukan dari `core`.
- Aktivitas modul dilindungi permission `com.vails.permission.MODULE_ACCESS`
  (`protectionLevel=signature`), jadi hanya APK dengan keystore yang sama yang boleh memanggilnya.

## Package Manager

1. Ambil `manifest.json` (cache ke `filesDir/manifest_cache.json` untuk offline).
2. Bandingkan `versionCode`: APK via `PackageManager`, ZIP via `installed_packages.json`.
3. Unduh ke `cacheDir/<id>.part` → verifikasi SHA-256 → instal APK (installer sistem) atau ekstrak ZIP (`SafeZip`) ke `filesDir/packs/<id>`.
4. Bersihkan cache.

## Keamanan

- `Sha256.verify` menolak hash yang formatnya tidak valid (termasuk placeholder yang belum diisi akan gagal cocok).
- `SafeZip` memvalidasi **semua** entri lebih dulu (canonical path, path absolut, NUL) sebelum menulis apa pun, serta membatasi jumlah entri dan total ukuran.
- Tidak ada pemuatan `.dex` dari internet. Hanya HTTPS; cleartext dimatikan.

## Belum diimplementasi (rencana)

- Viewer: album/tag.
- Downloader: format picker nyata (extractor), resume.
- Converter / Editor / Art: masih placeholder.
- Termux Bridge (`job.json` / `status.json`).
