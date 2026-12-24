# Vails Theme & Font Engine — spesifikasi (1.1.2)

Tema = satu berkas `theme.md` (frontmatter bertag) atau **theme pack** `.zip` berisi `theme.md` + font/gambar.
Kontrak data ada di `contract/ThemeContract.kt` (Kotlin murni); implementasi di `core/theme/`.

```
contract/ThemeContract.kt    VailsThemeSpec · ThemeColors · ThemeGradients · SurfaceTokens · FontSlots · VailsThemeDefaults
core/theme/ThemeMdParser     baca frontmatter `--- ... ---` → VailsThemeSpec (toleran, kembali ke default)
core/theme/ThemePaths        kebijakan path aman (anti traversal), whitelist ekstensi, batas ukuran
core/theme/ThemeRegistry     tema bawaan (assets/themes/*) + terpasang (filesDir/themes/<id>); ThemePrefs = id aktif
core/theme/ThemeImporter     impor .zip/.md (anti Zip Slip, whitelist tipe, SHA-256 opsional)
core/theme/TypefaceCache     TTF/OTF kustom + fallback family sistem (cache per tema)
core/theme/ThemeApplier      builder Drawable/Gradient (kubah, card, tabel…) + apply tag `vt:*` ke pohon View
core/theme/ThemeManager      tema aktif + listener perubahan + bind(activity, root) (re-render otomatis)
core/theme/ThemePickerDialog pemilih Theme Pack (Settings → Theme Pack)
```

## Format `theme.md`

Berkas harus diawali `---`, ditutup `---`. Sisa dokumen (markdown) bebas dan diabaikan.
Sintaks: `kunci: nilai`; bagian bersarang dengan indentasi (`colors:` + `  background: #0D0E14`)
atau kunci bertitik (`colors.background: #0D0E14`). Baris berawalan `#` = komentar. Kunci tidak peka huruf besar/kecil.
Ukuran maksimum 64 KB.

### Metadata
| Kunci | Aturan |
|---|---|
| `id` | **wajib**; `[a-z0-9][a-z0-9._-]{1,47}`; = nama folder pack |
| `name`, `author` | teks ≤ 48 karakter (default: id / "Anonim") |
| `version` | bilangan bulat 1–9999 (default 1) |
| `dark` | `true`/`false` — memilih ikon status bar terang/gelap |

### `colors` (format `#RGB`, `#RRGGBB`, `#AARRGGBB`)
`background surface surfaceHigh surfaceInput outline primary accent onPrimary onBackground muted ok warn bad ripple`
— kunci yang hilang/tak valid memakai nilai Vails Midnight (+ peringatan bila tak valid).

### `gradients` — `#warna1 #warna2 [... maks 6] [@sudut]`
Sudut kelipatan 45 (dibulatkan): `0` kiri→kanan, `90` bawah→atas, `270` atas→bawah, `315` kiri-atas→kanan-bawah.

| Kunci | Dipakai untuk |
|---|---|
| `dome` | permukaan dalam kubah header |
| `domeRing` | cincin luar kubah |
| `primary` | tombol utama, (turunan) ubin ikon V |
| `tableHeader` | header tabel antrean (1 warna = solid) |
| `drawer` | latar panel drawer kiri/kanan |

### `surfaces`
`tableHeaderBg`, `tableRowEven`, `tableRowOdd` (zebra), `tableBorder` — warna; `domeImage` — path **relatif** gambar
(`png/webp/jpg`, ≤ 4 MB) di dalam pack, digambar di dalam kubah (centerCrop).

### `fonts` — empat slot: `signature`, `display`, `body`, `mono`
Nilai: `fonts/Nama.ttf | sans-serif-medium bold italic`
- bagian berekstensi `.ttf`/`.otf` = berkas di pack (≤ 8 MB, path relatif);
- token lain = family sistem fallback (`sans-serif`, `serif`, `monospace`, `sans-serif-medium`, …);
- `bold`/`italic` = gaya. Berkas hilang/rusak → fallback sistem, tanpa crash.
- `signature` kustom → beranda menampilkan teks "Vails" dengan font itu (menggantikan vektor signature).

### Nilai turunan
Jika `gradients.*` / `surfaces.*` tidak diisi, diturunkan dari `colors` (campuran warna): `tableHeaderBg` ← surfaceHigh+primary;
`tableHeader` ← tableHeaderBg→lebih gelap; `tableRowEven` = surface; `tableRowOdd` = surface sedikit lebih gelap;
`tableBorder` = outline; `domeRing` = primary→accent; `primary` = primary→accent; `drawer` = surface→background.
Tema dengan `colors` saja sudah utuh.

## Theme pack (.zip)

```
mytheme.zip
├── theme.md            # wajib, di root (atau di satu folder teratas tunggal)
├── fonts/Signature.ttf
└── images/dome.webp
```

Aturan keamanan (semua diperiksa SEBELUM apa pun dipasang):
1. **Zip Slip / traversal** — tiap entri lewat `SecurityUtils.safeResolve` (tolak `..`, path absolut, drive, NUL). Satu entri berbahaya = pack ditolak seluruhnya.
2. **Whitelist tipe** — hanya `ttf otf png webp jpg jpeg md txt json`; selain itu (mis. `.dex`, `.so`, `.apk`, `.sh`) = pack ditolak.
3. **Batas** — ≤ 200 entri, ≤ 32 MB terekstrak, font ≤ 8 MB, gambar ≤ 4 MB.
4. **Path di theme.md** (`domeImage`, `fonts.*`) harus relatif & aman; dibaca lewat `ThemePaths.resolveAsset` (canonical path harus di dalam folder pack).
5. **SHA-256 opsional** — `ThemeImporter.installZip(..., expectedSha256)` menolak bila tidak cocok.
6. ID tema bawaan (`vails-midnight`, `vails-aurora`) tidak bisa ditimpa.

## Fallback otomatis

`ThemeManager.init` memuat tema tersimpan; bila hilang/rusak → `vails-midnight`. Bila asset bawaan pun rusak → `VailsThemeDefaults.spec`
(#0D0E14 dark dome + aksen #7C8CFF & #38BDF8). Pack terpasang yang tak bisa di-parse dilewati. Typeface gagal dimuat → family sistem.

## Perubahan tema langsung (callback)

```kotlin
// Activity apa pun (core/):
ThemeManager.bind(this, rootView) { t: ThemeApplier ->
    // bagian dinamis yang tidak bisa lewat tag: drawable kubah, tint status, rebuild baris tabel…
}
// Atau langganan manual:
val unsubscribe = ThemeManager.addListener { t -> /* main thread */ }
ThemeManager.select("vails-aurora")   // simpan + notifikasi semua listener
```
`bind` menerapkan window/status bar + tag `vt:*`, mendaftarkan listener, dan melepasnya otomatis saat Activity di-destroy.
(Dipilih callback ketimbang `StateFlow` agar tidak menambah dependensi kotlinx-coroutines.)

## Tag view (`android:tag="vt:… vt:…"`, dipisah spasi)

| Tag | Efek |
|---|---|
| `vt:window` `vt:card` `vt:input` `vt:btn.primary` `vt:btn.ghost` `vt:iconbtn` `vt:pill` `vt:vtile` `vt:divider` `vt:chip` | latar (+ warna teks bila relevan) |
| `vt:tile` `vt:nav` `vt:panel` `vt:seek` | kartu pilihan, navigasi mode/section, panel editor 16dp, warna slider |
| `vt:drawer.left` `vt:drawer.right` `vt:drawer.item` | panel & baris drawer (state `activated`) |
| `vt:table` `vt:table.header` | pembungkus tabel (border) & header gradien; baris zebra: `ThemeApplier.tableRow(index, last)` |
| `vt:text` `vt:text.muted` `vt:text.accent` `vt:text.primary` `vt:text.onprimary` | warna teks |
| `vt:tint` `vt:tint.muted` `vt:tint.primary` `vt:tint.accent` · `vt:drawtint.accent` | tint ImageView / drawable teks |
| `vt:font.signature` `vt:font.display` `vt:font.body` `vt:font.mono` | slot font (TextView tanpa tag font = `body`) |

TextView tanpa tag sama sekali (layar lama: Viewer, Impor Paket) otomatis memakai warna `onBackground` dan font `body`.

## Cakupan & batasan 1.1.2 (part 1)
- Ikon vektor merek (`ic_vails_v_mark`, `ic_vails_signature`, launcher) tidak ikut berganti warna; ubin di belakang V mengikuti tema.
- Dialog sistem (`AlertDialog`) memakai tema gelap bawaan framework; tema `dark: false` memengaruhi beranda, drawer, Downloader, Viewer, Impor.
- Switch/ripple sistem memakai `colorAccent` statis dari `Theme.Vails`.

## Ikuti tema sistem (gelap/terang)
Drawer kanan → Settings → **Ikuti tema sistem**. Saat aktif, Vails memakai tema *slot gelap* atau *slot terang* sesuai mode HP dan berganti
otomatis begitu mode HP berubah (tanpa membuka ulang app).
- Bawaan: gelap = `vails-midnight`, terang = `vails-daylight` (dua-duanya ada di `assets/themes/`).
- Memilih tema di Theme Pack saat mode ini aktif menyimpannya ke slot sesuai kunci `dark:` milik tema itu. Tema pack buatan sendiri
  dengan `dark: false` otomatis menjadi pilihan mode terang.
- Bila tema slot dihapus/rusak, jatuh ke tema bawaan yang sesuai. Saat dimatikan, kembali ke tema yang terakhir dipakai.
