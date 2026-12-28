# Audit Rilis Vails 1.5.19 (versionCode 136)

## Struktur
- `:contract`, `:core` selalu ada. `:app` pembungkus (`com.vails.core`), memuat juga kelas FFmpegKit dan Media3.
- `:features:art|converter|editor` tertanam di Universal; `vails.<nama>=false` untuk Core.
- `:plugin:art|converter|editor` hanya sumber paket modul `.vmod`, tidak untuk dipasang.

## Isi rilis
`Vails-Universal.apk`, `Vails-Core.apk`, `Vails-Art.vmod`, `Vails-Converter.vmod`, `Vails-Editor.vmod`, `manifest.json`, `SHA256SUMS`.

## Modul unduhan
Dimuat lewat DexClassLoader dan AppComponentFactory (Android 9+). Diterima hanya bila paket, versi, dan tanda tangan sama dengan aplikasi.
R8 harus tetap mati kecuali sudah ada aturan keep.

## Status uji
- Dikonfirmasi pemilik: build 1.5.7; modul Art (dari berkas) dan Converter jalan.
- Belum dikonfirmasi: modul Editor, unduhan modul dari GitHub, 1.5.17 sampai 1.5.19.

## Sebelum publish
1. Workflow `build` hijau.
2. Uji APK draft di HP: tiga modul, konversi, ekspor, cadangan proyek, pembaruan.
3. `THIRD_PARTY_NOTICES.md` memuat font, AndroidX/Media3, smart-exception, dan lisensi FFmpeg sesuai build yang benar-benar diunduh.
4. Jangan commit keystore atau password. Kunci tanda tangan tidak boleh diganti.
