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

`url`/`sha256` boleh ditulis di `download.{url,sha256,sizeBytes}` (diutamakan) atau di akar entri. Opsional: `packageType` (`THEME_PACK`, `PROVIDER_BUNDLE`, `CONVERTER_PRESET`; `ENGINE_MODULE` dipasang lewat Paket yang Didukung), `minAppVersionCode`, `abi`/`abis`.
`PROVIDER_BUNDLE` = `providers.json` (format registry; dipasang nonaktif). `CONVERTER_PRESET` = `presets.json` `{"schemaVersion":1,"presets":[{"id","label","group":"VIDEO|AUDIO|PHOTO","targetExt","params":{}}]}`.

## Eksekusi & keamanan
1. Tulis ke `cacheDir/<id>.part` (id divalidasi, `safeResolve`). Hanya https; tiap redirect divalidasi (tanpa downgrade), maks 5.
2. `DownloadFinalizer`: SHA-256 (input pengguna dan/atau manifest; dua nilai berbeda ditolak) → `ZipGuard` (Zip Slip, zip bomb, batas entri/ukuran, tanpa ekstraksi) → commit.
3. Commit: Android 10+ & gambar/video/audio → MediaStore (`Pictures|Movies|Music/Vails`); selain itu `Download/` aplikasi + FileProvider. Nama unik, rename atomik.
4. Ditolak (SHA/Zip Slip) → `.part` dibuang. Gagal simpan (disk penuh) → dicoba ulang, `.part` dipertahankan.

## Batasan
Sejak 1.2.0 ada foreground service + notifikasi progres (`DownloadService`); bila OS menolak menyalakannya, unduhan berjalan selama proses hidup lalu dilanjutkan saat aplikasi dibuka lagi.
Arsip non-ZIP (tar.gz, 7z) tidak bisa diperiksa isinya dan hanya diverifikasi SHA-256.


## 1.1.7 — Part 1: URL, Bridge manual, endpoint cadangan
Rantai AUTO sekarang: `direct-http` → `configurable-api` (utama, Cobalt-style) → `backup-endpoints` (baru) → `termux-bridge` (manual, default OFF).

- **UrlClassifier** (`core/downloader/UrlClassifier.kt`, murni JVM): `extractUrl` (ambil tautan dari teks tempelan, tambah `https://`),
  `clean` (buang `_r,_t,is_copy_url,utm_*,igsh,si,fbclid,…`; `v=`/`t=` tetap), `classify` → `TikTok | SocialConfigurable | DirectOrGitHub | Unsupported`,
  `prepare(raw, expand)` (clean → expand shortlink vt/vm/`/t/` → clean → classify). Antrean (`JsonQueueStore.add`) memakainya; tautan berkas langsung/GitHub tidak diubah.
- **Bridge manual**: `ProviderSettings.bridgeEnabled` (default `false`). OFF = `TermuxBridgeProvider` "belum siap", folder bridge tidak disentuh. Batas tunggu job 10 menit.
- **Endpoint cadangan** (`BackupEndpointProvider`, `EndpointSpec`, `MediaJsonPicker`): satu baris per endpoint GET, `{url}` diganti tautan ter-encode.
  `#` = nonaktif, `tiktok|` = khusus TikTok. Default: `tiktok|https://www.tikwm.com/api/?url={url}&hd=1` (API publik pihak ketiga, ±1 permintaan/detik; bisa berubah/mati).
  URL media dicari generik di JSON (`hdplay` > `nowm` > `play` > `video` > `url`; berwatermark paling akhir; `music` bila "Hanya audio"; foto pertama untuk slideshow).
  Satu endpoint gagal → lanjut endpoint berikutnya; "rate limit" → tunggu 1,2 s lalu ulang sekali.
- **Settings → Downloader**: kolom daftar endpoint, tombol *Pulihkan default*, switch *Termux Bridge manual*, tombol *Tes endpoint cadangan*.

Belum (Part 2+): fallback Android `DownloadManager`/Intent browser, log ringkas per tahap di UI, status `Resolving` terpisah.


## 1.1.9 — Part 3: Resolving, Pinterest, manajer endpoint
Urutan AUTO: `github-release` → `direct-http` → `pinterest` → `configurable-api` → `backup-endpoints` → `termux-bridge` (manual, default OFF).

- **Status**: `QUEUED → RESOLVING → RUNNING → VERIFYING → DONE`. `ProviderStrategy` memanggil `ctx.setPhase(RESOLVING)` di awal dan `setPhase(RUNNING)` setelah provider mengembalikan `Resolved`.
  `setPhase` hanya mengubah item yang masih RUNNING/RESOLVING (jeda/batal tidak tertimpa). Strategi lain (manifest) tetap langsung RUNNING.
- **PinterestProvider**: hanya pin tunggal. GET halaman (UA browser seluler, redirect manual maks 4, host harus pinterest/pin.it), lalu video `v*.pinimg.com/videos/*.mp4`
  (`og:video` dulu, lalu skor 720p > exp > 480p > 360p) atau `og:image` → `/originals/` (cadangan: resolusi asli dari meta). Video wajib `ftyp` & > 10 KB.
  Bila Pinterest meminta login/mengubah markup → `Unsupported`, rantai lanjut ke API.
- **YouTube**: `UrlClassifier.canonicalize` (dipanggil di `prepare`) → `watch?v=ID`; parameter lain dibuang kecuali `t`/`list`.
- **Manajer endpoint**: Settings → *API Endpoints…*. Baris mentah dipertahankan (komentar `#` tidak hilang), urutan = prioritas, tombol Tes memakai `BackupEndpointProvider.probeSpec`
  dan memberi catatan bila `platform|` endpoint tidak cocok dengan tautan contoh. *Tes semua* memberi jeda 1,2 s antar-endpoint (batas API gratis).
: pola bot WA, GitHub, log tahap, fallback
Urutan AUTO: `github-release` → `direct-http` → `configurable-api` → `backup-endpoints` → `termux-bridge` (manual).

- **Dari bot WA (`func/ttdl.js`)**: tikwm dipanggil POST form (`url`, `hd=1`) dengan UA browser seluler; kena "limit" → ulang sampai 3× dengan jeda 1,3/2,6/3,9 s;
  kandidat `hdplay` lalu `play` (lalu `wmplay`) dicoba berurutan; video wajib lolos magic byte `ftyp` + > 10 KB (jika tidak, kandidat berikutnya).
- **Endpoint**: format baris `[#][platform|][post|]https://…{url}…`. Default: tikwm POST+GET (TikTok) dan `backend1.tioo.eu.org/{ttdl,igdl,fbdown,twitter,youtube,aio}`
  (backend yang sama dengan paket `btch-downloader` di bot; tautan Anda ikut terkirim ke server pihak ketiga itu; bentuk JSON dicari generik).
- **GitHubReleaseProvider**: `github.com/o/r[/releases[/latest|/tag/T]]` → API rilis → aset (fragmen `#nama` > `.apk` arm64 > `.zip` > `manifest.json` > pertama);
  `digest` sha256 dari GitHub diteruskan ke Finalizer (verifikasi SHA-256).
- **Log tahap**: `DownloadEntry.log` (mis. `API utama ✗ → API cadangan ✓ → Unduh ✓`, UI menambah `→ Disimpan`) + `resolvedUrl`. Menu item → *Lihat log tahap*.
- **Fallback manual** (menu item FAILED, tidak otomatis): *Unduh via DownloadManager* (→ `Download/Vails`, tanpa verifikasi SHA/ZipGuard),
  *Buka di browser*, *Kirim ke aplikasi downloader lain* (menu bagikan sistem → APK downloader apa pun).
- Belum: status `Resolving` sebagai enum tersendiri (saat ini terlihat di log), Pinterest/YouTube khusus, uji instrumentasi di perangkat.


## 1.1.7 — Part 6: TikTok & fallthrough
Urutan AUTO: `github-release` → `direct-http` → `pinterest` → `configurable-api` → `backup-endpoints` → `tiktok-web` → `termux-bridge` (manual).

- **Header unduhan**: UA browser seluler + Referer (+ Cookie untuk TikTok web). Tanpa itu CDN TikTok sering 403.
- **Fallthrough**: bila provider menemukan URL tetapi unduhan gagal (Fatal/Retry), `ProviderStrategy` membuang `.part` dan mencoba provider berikutnya; Retry (jaringan) disimpan untuk backoff Scheduler bila tak ada yang berhasil. Dengan satu kandidat, hasil dikembalikan apa adanya.
- **`tiktok-web`**: GET halaman video (redirect manual maks 4, host harus `*.tiktok.com`), kumpulkan `Set-Cookie`, parse JSON `__UNIVERSAL_DATA_FOR_REHYDRATION__`/`SIGI_STATE`. Kandidat video: `bitrateInfo` (Bitrate turun) › `playAddr` › `downloadAddr`; foto dari `imagePost.images[].imageURL.urlList`; audio `music.playUrl`. Video wajib `ftyp` + > 10 KB.
- **Slideshow**: bila semua kandidat API hanya audio dan JSON punya `images`, foto pertama dipilih.
- **Migrasi endpoint**: preferensi yang sama persis dengan `EndpointSpec.LEGACY_DEFAULT_LINES` diganti `DEFAULT_LINES` baru; daftar buatan pengguna dihormati.
- **Slideshow**: foto pertama lewat provider yang resolve; foto 2..N (maks `DownloadScheduler.MAX_EXTRA` = 30) diantrekan otomatis sebagai item `MEDIA` setelah foto pertama selesai diunduh.


## 1.1.8 — Integrasi dengan Pustaka & Catatan
Rantai provider tidak berubah dari 1.1.7 Part 6. Tambahan dari 1.1.8:
- **Setelah unduhan DONE**: `DownloadEngine` memanggil `DiagLog.downloadFinished` dan `LibraryBridge.onDownloadDone` (sidecar `AssetRecord`, durasi, creator; Draft Queue Link ke catatan).
- **Sebelum antre**: `DownloaderPanel` memeriksa duplikat kuat (URL/SHA-256) di pustaka → *Buka yang lama / Catatan ke berkas lama / Unduh lagi*; pasca-unduh → *Pakai yang lama / Simpan keduanya*.
- **Menu item antrean**: *Catatan* (aset sudah ada) atau *Catatan draft* (masih antre), di samping *Lihat log tahap* dan fallback manual.

## Registry Raw + API Resolver Chain (id `api-chain`)

`api-chain` menggantikan `configurable-api` + `backup-endpoints` di rantai AUTO (kelas lamanya tetap dipakai tombol tes di Settings).
Urutan AUTO: `github-release` → `direct-http` → `pinterest` → **`api-chain`** → `tiktok-web` → `termux-bridge` (manual, default OFF; hanya jalan bila `bridgeEnabled == true`).

### Lapisan sumber daftar provider (fallback berlapis)
1. **Registry Raw** — JSON di GitHub Raw (URL di Settings → Downloader; kosong = nonaktif). `If-None-Match`/ETag, TTL (default 6 jam), sinkron otomatis saat TTL habis (jeda 10 menit setelah gagal agar offline tidak memperlambat unduhan) atau tombol **Sync Raw Registry**.
2. **Cache lokal** `filesDir/registry/` (SHA-256 diverifikasi; cache untuk URL lain/rusak diabaikan). Respons buruk TIDAK menimpa cache.
3. **Bawaan minimal** (`BuiltInProviders`, 9 entri).
Lapisan pengguna (`user_overlay.json`, lokal saja) diterapkan di atasnya: tambah / hapus (tombstone) / urutan / override endpoint / aktif-nonaktif / kunci API per provider. Settings lama (API utama Cobalt + baris cadangan kustom) ikut sebagai provider berprioritas tertinggi.

### Skema `schemaVersion: 1` (`release/providers.json`)
`id`, `name`, `adapter` (**hanya** `COBALT_V1` | `GENERIC_JSON_MEDIA` | `DIRECT_HTTP`, huruf besar persis), `endpoint`, `mode` (`GET`|`POST_FORM`|`POST_JSON`), `platforms[]`, `hosts[]` (DIRECT_HTTP), `priority`, `enabled`, `auth`, `minIntervalMs`, `notes`.
Placeholder: `{url}` (encoded), `{rawurl}` (hanya di query), `{id}` (ID post: pin/status/shortcode/video), `{user}`. Field tak dikenal diabaikan; `apiKey` dari registry **selalu diabaikan**.

### Validasi & anti-SSRF
Hanya https, port 443, tanpa userinfo/fragmen; host harus nama DNS publik (tolak IP literal desimal/hex/IPv6, `localhost`, satu-label, `.local/.internal/...`); path tanpa `..`, `%2e`, `%2f`, `%5c`, `//`, `\`; placeholder tidak boleh di host. URL registry hanya `raw.githubusercontent.com`/`gist.githubusercontent.com` kecuali diizinkan manual. Runtime: DNS di-resolve & ditolak bila ke alamat privat/CGNAT/ULA/loopback; redirect pada permintaan API/registry **tidak diikuti**; URL media dari API wajib https + host publik. Batas: tidak kebal terhadap DNS-rebinding setelah pengecekan.

### Resolusi
Berurutan menurut prioritas/urutan pengguna. Endpoint gagal 3× berturut-turut masuk *cooldown* (5 mnt, berlipat, maks 6 jam) dan hanya dicoba di pass terakhir (maks 3). "Platform tidak didukung" dan rate-limit tidak dihitung sebagai kegagalan. Respons tunggal maupun carousel/picker (video, foto, audio) → item pertama dipakai provider, sisanya diantrekan (maks 30) mewarisi metadata. Mode picker: semua / semua+audio / hanya pertama. Metadata (judul, caption, penulis, sumber) → `DownloadEntry` → sidecar Pustaka (`LibraryBridge`).
Semua API gagal → `direct-http`/`github-release` bila tautan cocok → (opsional, default OFF) `DownloadManager` otomatis; `ACTION_VIEW` tetap manual dari menu item (Android 10+ memblokirnya dari latar belakang).

### Diagnostik
Settings → Downloader → "Daftar provider · tes ping · log resolusi": status registry, daftar efektif + kesehatan/latensi, tes per provider (tautan contoh per platform), log tahap (`[resolve]`, `[registry]`). Jejak per-endpoint juga muncul di log tahap item (`API chain ✓ [TikWM ✗ → btch ✓]`).

### Menjalankan self-test (JVM, tanpa Android)
Lihat `tools/registry-selftest/README.md`. Mengunggah `release/providers.json` ke repo Anda lalu mengisi URL Raw-nya di Settings sudah cukup untuk menambah/ganti API tanpa merilis APK.
