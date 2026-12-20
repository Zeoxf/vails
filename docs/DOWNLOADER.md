# Arsitektur inti Downloader (1.1.4: multi-provider)

```
core/downloader/
├─ DownloadModels.kt  DownloadSupport.kt  DownloadMime.kt   model bersama (entri, status, UrlRules, CancelToken)
├─ DownloadEngine.kt                                         titik rakit (satu instance per proses)
├─ ui/       DownloaderPanel · DownloaderScreen              state-driven, hanya membaca QueueStore & memerintah Scheduler
├─ engine/   QueueStore · JsonQueueStore · DownloadScheduler · StrategyRegistry
│            ManifestPackageStrategy · ProviderStrategy
├─ provider/ DownloadProvider · DirectHttpProvider · ConfigurableApiProvider · TermuxBridgeProvider · ProviderRegistry · ProviderSettings
└─ exec/     PartStore · HttpTransport · ZipGuard · DownloadFinalizer · OutputCommitter(+Android) · OutputDispatcher
```
Arah dependensi: `ui → engine → provider → exec → contract`. `exec` tidak meng-import `engine`; tidak ada import `features/*`.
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

## Strategi & Provider
`StrategyRegistry` (urutan): `manifest-package` (target Plugin atau URL `.json` bukan Media) → `provider` (cadangan, menerima semua).
Strategi `provider` mendelegasikan ke `ProviderRegistry` (`core/downloader/provider/`):

| id | Siap bila | Menangani | Catatan |
|---|---|---|---|
| `direct-http` | selalu | berkas langsung (ekstensi dikenal) atau target Archive/Plugin | `.part` + resume; SHA-256 diperiksa Finalizer; menolak halaman HTML |
| `configurable-api` | baseUrl https diisi di Settings | tautan halaman media (bukan berkas langsung, bukan host API itu sendiri) | POST gaya Cobalt (di bawah) |
| `termux-bridge` | Termux + folder bridge ada (**opsional**) | tautan halaman media | job `fetch.media`, lihat `BRIDGE.md` |

Antarmuka: `DownloadProvider { availability(); canHandle(url, options); resolve(url, options, token): ResolveResult; download(entry, resolved, ctx): FetchOutcome }`.
`ResolveResult`: `Resolved(url, fileName)` · `Unsupported(alasan)` (platform/konten tak didukung → provider berikutnya) · `Failed(pesan, retryable)` · `Interrupted`.

**Pemilihan** (Settings → Provider Downloader, tersimpan lokal):
- *Otomatis*: semua provider yang `canHandle` dicoba berurutan (Direct → API → Termux); HTTP langsung hanya menjadi cadangan bila tidak ada yang cocok. Provider yang dipakai disimpan di entri (`provider`) dan dicoba lebih dulu saat retry.
- *Manual*: hanya provider pilihan; bila belum siap/tidak cocok langsung gagal dengan alasan (tidak diam-diam pindah).
- Gagal sementara (jaringan, 429, 5xx) → retry dengan backoff; gagal permanen → `FAILED` dengan pesan gabungan semua provider, contoh:
  `Tidak bisa mengunduh dari sosmed.example.com. API (Cobalt-style): platform/tautan ini tidak didukung oleh server API. Tidak dipakai — Termux Bridge (opsional): Termux Bridge tidak aktif: …. Atur provider di Settings → Downloader.`
  Alasan lengkap bisa dibaca lewat ketuk item → **Lihat alasan**.

**API gaya Cobalt**: `POST <baseUrl>` dengan `{"url","videoQuality","downloadMode":"auto|audio","filenameStyle":"basic"}`,
header `Accept/Content-Type: application/json` dan `Authorization: Api-Key <kunci>` (opsional).
Respons: `tunnel|redirect` (+`stream|success` alias lama) → `url`,`filename`; `picker` → ambil item video pertama; `error.code` dipetakan ke alasan
(`link.unsupported`, `content.video.unavailable|age|live`, `auth.*`, `rate_exceeded`, `fetch.*` …); `local-processing` ditolak dengan alasan.
Endpoint kosong/tidak valid → provider "belum siap" (dilewati, tidak crash). Hanya https; redirect pada POST tidak diikuti; URL hasil API divalidasi https.
Tombol **Tes endpoint** memanggil `GET baseUrl` dan menampilkan versi Cobalt bila ada.
Kunci API disimpan di SharedPreferences privat aplikasi (tidak ikut zip/rilis) dan hanya dikirim ke baseUrl.

Format manifest (strategi `manifest-package`): `{"schemaVersion":1,"packages":[{"id":"pkg-a","versionCode":1,"url":"https://…/a.zip","sha256":"<64 hex>","fileName":"a.zip"}]}`

## Eksekusi & keamanan
1. Tulis ke `cacheDir/<id>.part` (id divalidasi, `safeResolve`). Hanya https; tiap redirect divalidasi (tanpa downgrade), maks 5.
2. `DownloadFinalizer`: SHA-256 (input pengguna dan/atau manifest; dua nilai berbeda ditolak) → `ZipGuard` (Zip Slip, zip bomb, batas entri/ukuran, tanpa ekstraksi) → commit.
3. Commit: Android 10+ & gambar/video/audio → MediaStore (`Pictures|Movies|Music/Vails`); selain itu `Download/` aplikasi + FileProvider. Nama unik, rename atomik.
4. Ditolak (SHA/Zip Slip) → `.part` dibuang. Gagal simpan (disk penuh) → dicoba ulang, `.part` dipertahankan.

## Batasan
Belum ada foreground service/notifikasi: unduhan berjalan selama proses aplikasi hidup, lalu dilanjutkan saat dibuka lagi.
Arsip non-ZIP (tar.gz, 7z) tidak bisa diperiksa isinya dan hanya diverifikasi SHA-256.
