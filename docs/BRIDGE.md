# Termux Bridge (stub, opsional)

Kelas: `com.vails.contract.TermuxBridge`. Aplikasi **tetap berjalan penuh tanpa Termux**:
bila Termux tidak terpasang atau folder tidak bisa ditulis, `submit()`/`readStatus()` mengembalikan `Unavailable`.

## Folder bersama (`baseDir`)

```
inbox/<jobId>/in/<inputName>    berkas masukan (ditulis app via stageInput)
inbox/<jobId>/job.json          ditulis app (atomik: job.json.tmp -> rename)
outbox/<jobId>/status.json      ditulis worker Termux, dibaca app
outbox/<jobId>/<outputName>     hasil
```

Default `baseDir` = `getExternalFilesDir("bridge")` (lihat `VailsFiles.bridgeDir`).

> Catatan: pada Android 11+ aplikasi lain (termasuk Termux) umumnya **tidak bisa** membaca
> `Android/data/<paket>/`. Untuk uji nyata, arahkan `TermuxBridge(baseDir = …)` ke folder yang
> bisa diakses kedua sisi (mis. folder di penyimpanan bersama setelah `termux-setup-storage`),
> atau gunakan Android 10 ke bawah. Bagian ini sengaja masih stub.

## job.json (schemaVersion 1)

```json
{
  "schemaVersion": 1,
  "jobId": "job-1a2b3c4d5e6f7a8b",
  "type": "convert.media",
  "createdAt": 1766102400000,
  "input": "video.mp4",
  "output": "video.mkv",
  "params": { "preset": "fast" }
}
```

- `type` dibatasi enum (`convert.media`, `probe.media`, `fetch.media`). Worker memetakan tiap jenis ke perintah **tetap**;
  tidak ada baris perintah/shell string dari app. Worker harus memperlakukan semua nilai sebagai data
  dan memanggil program dengan argumen terpisah (bukan lewat `sh -c`).
- `input`/`output`: hanya nama berkas polos (`[A-Za-z0-9._-]`, tanpa `/` dan `..`).
- `params`: kunci `[a-z][a-z0-9_]{0,31}`, maks 16 entri, nilai ≤ 256 karakter tanpa karakter kontrol.

## status.json (schemaVersion 1)

```json
{
  "schemaVersion": 1,
  "jobId": "job-1a2b3c4d5e6f7a8b",
  "state": "running",
  "progress": 42,
  "message": "Encoding…",
  "output": "video.mkv"
}
```

`state`: `queued | running | done | error` (selain itu dibaca `unknown`). App menolak status.json
yang >64 KB, skemanya salah, `jobId`-nya tidak cocok, atau `output`-nya bukan nama berkas polos;
`progress` dijepit 0–100 dan `message` dibersihkan serta dipotong 500 karakter.

## Worker siap pakai
`bridge/vails-worker.sh` (repo root, bukan bagian APK) mengimplementasikan `fetch.media` dengan yt-dlp. Lihat `bridge/README.md`
(termasuk batasan akses `Android/data` pada Android 11+).

## fetch.media (dipakai Downloader, 1.1.2 part 3)

Dipakai oleh `TermuxBridgeProvider` (opsional) untuk tautan **halaman** media (tanpa ekstensi berkas):

- App menulis `inbox/<jobId>/in/url.txt` (satu baris, URL https) lalu `job.json` dengan `type: "fetch.media"`,
  `input: "url.txt"`, `params: {"target":"media"}`. URL sengaja tidak ditaruh di `params` (batas 256 karakter).
- Worker membaca `url.txt` sebagai **data**, memanggil alat unduh dengan argumen tetap & terpisah (bukan `sh -c`),
  menulis hasil ke `outbox/<jobId>/<nama>` dan `status.json` (`state: done`, `output: <nama>`), atau `state: error` + `message`.
- App menyalin hasil ke `cacheDir/<id>.part`, lalu memeriksa SHA-256 (bila diisi), Zip Slip, dan commit seperti unduhan biasa.
  Job dibersihkan setelah selesai/gagal/dibatalkan. Bila bridge tidak tersedia, strategi ini dilewati.

## Heartbeat & pembatalan (1.2.2 part 9, opsional untuk worker)

Agar Bridge Watchdog bisa membedakan "worker mati" dari "worker sibuk":

- Worker menulis `outbox/heartbeat.json` secara berkala (mis. tiap 15 dtk), atomik (`.tmp` lalu `mv`):
  `{"schemaVersion":1,"ts":<epoch milidetik>}`. Berkas > 4 KB diabaikan. Lewat 90 dtk tanpa pembaruan = status "tidak terdengar".
- Tanpa heartbeat, app memakai umur `status.json` terbaru sebagai petunjuk kasar (status "belum ada tanda hidup" bila tidak ada).
- Pembatalan: app menulis berkas kosong `inbox/<jobId>/cancel`. Worker yang paham boleh menghentikan job dan menulis
  `status.json` `state: error`. Worker lama cukup mengabaikannya; hilangnya folder `inbox/<jobId>/` juga boleh dianggap batal.
- Impor manual: job `state: done` dengan `output` valid dapat disalin app ke `Export/bridge-import/` dari layar Watchdog.
