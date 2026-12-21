# Paket modul FFmpeg (opsional)

ZIP dengan `module.json` di akar:

```json
{
  "id": "ffmpeg",
  "versionCode": 1,
  "engine": "jni",
  "abis": { "arm64-v8a": "lib/arm64-v8a/libvailsffmpeg.so" },
  "files": { "lib/arm64-v8a/libvailsffmpeg.so": "<sha256 berkas itu>" }
}
```

Aturan: `id` harus `ffmpeg`; path relatif tanpa `..`; setiap entri `abis` wajib punya checksum di `files`;
ABI harus cocok dengan CPU perangkat. Penerbit membagikan SHA-256 dari ZIP; pengguna menempelkannya saat impor.

Impor: Converter → chip "Modul FFmpeg" → Impor paket. Alur: periksa module.json → SHA-256 ZIP → ekstrak aman
(anti Zip Slip) → pindah atomik ke `packs/ffmpeg` → verifikasi hash tiap berkas → gagal = dihapus.

Status saat ini: pemasangan, deteksi, verifikasi, dan pencopotan selesai. Pemuat backend
(`FfmpegBackendLoader`) belum ada, jadi paket yang terpasang belum dieksekusi.
