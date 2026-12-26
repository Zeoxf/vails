# Audit Rilis Vails 1.4.67 (versionCode 116)

Dokumen ini untuk asisten (Gemini) yang akan membantu push dan rilis.

## 1. Struktur

| Modul | Isi | File .kt | File test | Di APK |
|---|---|---|---|---|
| `:contract` | kontrak modul, ModuleRouter | 33 | 0 | selalu |
| `:core` | MainActivity, Viewer, Downloader, album, library, pkg, recovery, tema, UI, resource | 163 | 5 | selalu |
| `:features:art` | Art | 4 | 1 | opsional |
| `:features:converter` | Converter, jar FFmpegKit, smart-exception | 19 | 3 | opsional |
| `:features:editor` | Editor, Media3 1.4.1 | 55 | 19 | opsional |
| `:app` | pembungkus (applicationId `com.vails.core`) | 0 | 0 | - |

minSdk 24, compile/target 35, Java 17, Gradle wrapper 8.7, AGP 8.5.2.
Flag: `vails.art`, `vails.converter`, `vails.editor` (`false` = tidak ikut).
Downloader dan Viewer sengaja tetap di `:core`.

## 2. Status uji

- Dikonfirmasi pemilik di Code on the Go: test core, app, art setelah tahap 3; APK tanpa Art terpasang tanpa Art.
- Belum dikonfirmasi: 1.4.64 sampai 1.4.67 (pemisahan Converter, Editor, dependency), ukuran APK.
- `release.yml` belum pernah dijalankan. `assembleRelease` belum pernah dikonfirmasi lolos.

## 3. Penghalang rilis (selesaikan dulu)

1. **File `LICENSE` tidak ada.** Tambahkan teks MIT dengan nama pemegang hak cipta dari pemilik. Jangan mengarang nama.
2. **Catatan pihak ketiga tidak ada.** Buat `THIRD_PARTY_NOTICES.md`: FFmpegKit/FFmpeg (periksa lisensi build yang diunduh, umumnya LGPL atau GPL), smart-exception, AndroidX/Media3. Periksa juga kecocokannya dengan MIT.
3. **Secret GitHub** (Settings > Secrets and variables > Actions): `KEYSTORE_B64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. Keystore dibuat dan disimpan pemilik.
4. Build dan uji 1.4.67 di HP.

## 4. Risiko dan batasan

- R8/minify mati (`isMinifyEnabled = false`).
- Universal dan Core memakai applicationId sama: saling menimpa, bukan berdampingan.
- Belum ada APK plugin atau Module Manager. Jangan klaim "install modul dari aplikasi".
- Engine FFmpeg diunduh dari repo pihak ketiga (DryreL/ffmpeg-kit-android-16KB). Verifikasi sumber dan hash-nya.
- `ModuleRouter` memuat fitur lewat nama kelas (teks). Jika R8 diaktifkan, perlu aturan keep.
- Dokumen lama di `docs/` mungkin belum menggambarkan struktur baru.

## 5. Langkah push dan rilis

1. Pastikan tidak ada file lama: `app/src/main` hanya berisi manifest, dan `app/libs`, `core/libs` tidak ada.
2. `git status`. Jangan commit `*.jks`, `*.keystore`, `local.properties`, atau password.
3. Pastikan `gradle.properties` tidak berisi baris `vails.*=false`.
4. `git add -A && git commit -m "release: 1.4.67"` lalu `git push`.
5. Tunggu workflow `build` hijau.
6. `git tag v1.4.67 && git push origin v1.4.67`.
7. Workflow `release` membuat **draft** berisi `Vails-Universal.apk`, `Vails-Core.apk`, `manifest.json`, `SHA256SUMS`.
8. Unduh, uji di HP, baru tekan Publish.

## 6. Aturan untuk asisten

Jangan menyatakan lolos tanpa log. Jangan menghapus fitur atau memakai placeholder agar build hijau. Jangan meminta atau menampilkan isi keystore dan password. Minta persetujuan pemilik sebelum push paksa atau publish.
