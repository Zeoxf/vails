# Arsitektur inti Downloader (1.1.2 · part 3)

```
core/downloader/
├─ DownloadModels.kt  DownloadSupport.kt  DownloadMime.kt   model bersama (entri, status, UrlRules, CancelToken)
├─ DownloadEngine.kt                                         titik rakit (satu instance per proses)
├─ ui/       DownloaderPanel · DownloaderScreen              state-driven, hanya membaca QueueStore & memerintah Scheduler
├─ engine/   QueueStore · JsonQueueStore · DownloadScheduler · StrategyRegistry
│            DirectHttpStrategy · ManifestPackageStrategy · TermuxBridgeJobStrategy
└─ exec/     PartStore · HttpTransport · ZipGuard · DownloadFinalizer · OutputCommitter(+Android) · OutputDispatcher
```
Arah dependensi: `ui → engine → exec → contract`. `exec` tidak meng-import `engine`; tidak ada import `features/*`.
Membuka hasil ke Viewer hanya lewat `ModuleRouter` (`OutputDispatcher`, payload `event=download.done`).

## State
Item: `QUEUED → RUNNING → VERIFYING → DONE`; cabang `PAUSED ⇄ QUEUED`, `QUEUED` (retry, `nextRetryAt`) → `FAILED`, `CANCELED`.
Panel: `IDLE · QUEUED · RUNNING · PAUSED · VERIFYING · DONE · FAILED` (`DownloadSummary.of(entries)`).

## Scheduler
- Concurrency 2, FIFO. Deduplikasi per URL ternormalisasi selama item masih aktif.
- Retry: backoff eksponensial 2 s → 60 s (maks), hormati `Retry-After`; 5 kegagalan berturut-turut **tanpa kemajuan** → `FAILED`
  (berkas `.part` dipertahankan; **Ulangi** melanjutkan). Kemajuan byte mereset hitungan.
- Jeda kooperatif (`CancelToken`), `.part` dipertahankan; lanjut memakai `Range` + `If-Range` (validator di `<id>.part.meta`).
- Setelah proses mati: `RUNNING/VERIFYING → QUEUED` saat engine dibuat; `.part` yatim dibersihkan.

## Strategi (urutan prioritas)
| id | Cocok bila | Cara kerja |
|---|---|---|
| `manifest-package` | target Plugin, atau URL berakhiran `.json` (bukan Media) | baca manifest (≤256 KB), pilih paket (`#<id>` bila >1), unduh, SHA-256 manifest wajib; Plugin dipasang lewat `PackageImporter` |
| `termux-bridge-job` | target Media, URL tanpa ekstensi berkas, Bridge siap | job `fetch.media` (lihat `BRIDGE.md`) |
| `direct-http` | cadangan | HTTPS langsung; menolak halaman HTML bila bukan `.html` |

Format manifest: `{"schemaVersion":1,"packages":[{"id":"pkg-a","versionCode":1,"url":"https://…/a.zip","sha256":"<64 hex>","fileName":"a.zip"}]}`

## Eksekusi & keamanan
1. Tulis ke `cacheDir/<id>.part` (id divalidasi, `safeResolve`). Hanya https; tiap redirect divalidasi (tanpa downgrade), maks 5.
2. `DownloadFinalizer`: SHA-256 (input pengguna dan/atau manifest; dua nilai berbeda ditolak) → `ZipGuard` (Zip Slip, zip bomb, batas entri/ukuran, tanpa ekstraksi) → commit.
3. Commit: Android 10+ & gambar/video/audio → MediaStore (`Pictures|Movies|Music/Vails`); selain itu `Download/` aplikasi + FileProvider. Nama unik, rename atomik.
4. Ditolak (SHA/Zip Slip) → `.part` dibuang. Gagal simpan (disk penuh) → dicoba ulang, `.part` dipertahankan.

## Batasan
Belum ada foreground service/notifikasi: unduhan berjalan selama proses aplikasi hidup, lalu dilanjutkan saat dibuka lagi.
Arsip non-ZIP (tar.gz, 7z) tidak bisa diperiksa isinya dan hanya diverifikasi SHA-256.
