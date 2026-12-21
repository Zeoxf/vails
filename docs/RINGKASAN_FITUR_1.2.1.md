# Vails 1.2.1 (versionCode 31) — Ringkasan fitur dan struktur

Status: kode 1.2.1 (part 1–4) **belum dikompilasi dan belum diuji di perangkat**.
Android Kotlin, View + XML, minSdk 24, target/compile 34, dependensi: androidx.core.

## Baru di 1.2.1 (Downloader)
| Part | Fitur |
|---|---|
| 1 | Tempel multi-URL (maks 20), badge Raw Registry dan Manual Bridge, jejak rantai bertingkat, salin log tersensor |
| 2 | Header menciut, chip Format/Kualitas, tampilan Tabel/Kartu, tombol Catatan, halaman sosial tidak jatuh ke Direct |
| 3 | Sheet picker multi-item ("Tanya dulu"), sheet diagnostik + fallback, sheet dedup |
| 4 | Wi-Fi saja, paralel 1–4, batas kecepatan, redaksi ekspor, Export bundle |

## Sudah ada sebelumnya (dirangkum dari changelog, tidak diuji ulang)

### Downloader
- Antrean persisten, jeda/lanjut/batal, lanjut unduh (Range), percobaan ulang dengan backoff.
- Foreground service dan notifikasi; status Mencari/Berjalan/Verifikasi.
- Verifikasi SHA-256, pemeriksaan ZIP (Zip Slip/bomb), manifest paket.
- API chain + registry Raw/cache/bawaan, manajer endpoint, kesehatan endpoint.
- GitHub Release (pilih APK sesuai ABI), Pinterest, TikTok web, shortlink, slideshow foto.
- Termux Bridge (worker yt-dlp, folder bisa dipilih), fallback DownloadManager/browser/aplikasi lain.

### Viewer
- Video, foto, audio dalam satu layar (Floating Glass Stage); playlist.
- Kecepatan, loop A-B, zoom + radar, capture frame, bandingkan A/B, zona gestur.
- Waveform, transkrip/lirik, sampul dengan glow, Inspector tabel/kartu.
- Blur kaca (API 31+), kontras otomatis, layar recents hitam saat Redaksi.

### Notes, Pustaka, privasi
- Catatan per aset, per URL (draft), atau mandiri; bookmark waktu; pin.
- Deteksi duplikat sebelum dan sesudah unduh.
- Export bundle zip/folder (media, note.md, meta.json); redaksi URL/@handle/catatan privat.
- Salin log tersensor.

### Tema dan aplikasi
- Tema `.md`/zip (warna, gradien, font, tabel), pratinjau langsung, ikuti tema sistem, aksen per modul.
- Beranda signature, drawer ganda, badge kapabilitas modul, impor paket.
- Converter, Editor, Art: **masih placeholder**.

## Keterbatasan
- Picker: item pertama langsung diunduh; daftar tanpa thumbnail, filter, atau carousel.
- Header: dua keadaan, tanpa animasi bertahap.
- Wi-Fi saja dan batas kecepatan tidak berlaku untuk Termux Bridge atau DownloadManager manual.
- Unduhan yang dijeda karena pindah jaringan harus dilanjutkan manual.
- Export hanya untuk item yang tercatat di Pustaka.

## Struktur lengkap
```
vails/
  .gitignore
  README.md
  build.gradle.kts
  gradle.properties
  gradlew
  gradlew.bat
  local.properties
  settings.gradle.kts
  app/
    build.gradle.kts
    src/main/
      AndroidManifest.xml
      assets/themes/
        vails-aurora/
          theme.md
        vails-daylight/
          theme.md
        vails-midnight/
          theme.md
      java/com/vails/
        contract/
          Capability.kt
          JsonInstalledRegistry.kt
          MediaContract.kt
          MediaJson.kt
          MediaUrlKey.kt
          ModuleContract.kt
          ModuleRouter.kt
          PackageImporter.kt
          Privacy.kt
          SecurityUtils.kt
          TermuxBridge.kt
          TermuxBridgeFactory.kt
          ThemeContract.kt
          VailsFiles.kt
        core/
          CapabilityPrefs.kt
          MainActivity.kt
          RouterPrefs.kt
          VailsApp.kt
          diag/
            DiagLog.kt
          downloader/
            BatchUrls.kt
            ChainTrace.kt
            DownloadEngine.kt
            DownloadMime.kt
            DownloadModels.kt
            DownloadService.kt
            DownloadSupport.kt
            DownloaderEntry.kt
            NetPrefs.kt
            PickerOffers.kt
            UrlClassifier.kt
            engine/
              DownloadScheduler.kt
              DownloadStrategy.kt
              JsonQueueStore.kt
              ManifestPackageStrategy.kt
              ProviderStrategy.kt
              QueueStore.kt
            exec/
              AndroidOutputCommitter.kt
              DownloadFinalizer.kt
              FallbackLauncher.kt
              HttpTransport.kt
              OutputCommitter.kt
              OutputDispatcher.kt
              PackageInstaller.kt
              PartStore.kt
              SpeedCap.kt
              ZipGuard.kt
            provider/
              ApiResolverChain.kt
              BackupEndpointProvider.kt
              CobaltV1Adapter.kt
              ConfigurableApiProvider.kt
              DirectHttpProvider.kt
              DownloadProvider.kt
              EndpointSpec.kt
              GenericJsonAdapter.kt
              GitHubReleaseProvider.kt
              MediaItemExtractor.kt
              MediaModel.kt
              PinterestProvider.kt
              ProviderRegistry.kt
              ProviderSettings.kt
              ShortlinkExpander.kt
              TermuxBridgeProvider.kt
              TikTokWebProvider.kt
            registry/
              BuiltInProviders.kt
              EndpointHealth.kt
              HostPolicy.kt
              ProviderDescriptor.kt
              RawProviderRegistry.kt
              RegistryCache.kt
              RegistryValidator.kt
              UserOverlay.kt
            ui/
              DownloadFormat.kt
              DownloadPrefs.kt
              DownloaderPanel.kt
              DownloaderScreen.kt
              EndpointManagerScreen.kt
              ProviderSettingsScreen.kt
              RegistryScreen.kt
              Sheet.kt
          export/
            ExportBundle.kt
          library/
            AssetIndex.kt
            FrameBookmarkStore.kt
            Library.kt
            LibraryBridge.kt
          notes/
            JsonNoteStore.kt
            NoteGraph.kt
            NoteTemplates.kt
            ui/
              NotesScreen.kt
          pkg/
            ImportScreen.kt
          theme/
            DomeDrawable.kt
            ModuleAccentDialog.kt
            ModuleAccentPrefs.kt
            ThemeApplier.kt
            ThemeImporter.kt
            ThemeManager.kt
            ThemeMdParser.kt
            ThemePaths.kt
            ThemePickerDialog.kt
            ThemeRegistry.kt
            TypefaceCache.kt
          ui/
            DualEdgeDrawerLayout.kt
            IconChip.kt
            IconTextView.kt
            Icons.kt
            ModuleCardPanel.kt
            Ui.kt
          viewer/
            CompareView.kt
            FileInspector.kt
            FrameCapture.kt
            GestureZones.kt
            MarkerSeekBar.kt
            MediaProbe.kt
            MediaRepository.kt
            PlayerController.kt
            RadarView.kt
            TranscriptMarkers.kt
            ViewerEntry.kt
            ViewerHost.kt
            ViewerScreen.kt
            WaveformExtractor.kt
            WaveformView.kt
            ZoomLayout.kt
            chrome/
              ChromeController.kt
            glass/
              GlassBackdrop.kt
              GlassContrast.kt
              GlassStyle.kt
            sheet/
              InspectorSheet.kt
              NotesSheet.kt
              TranscriptSheet.kt
            stage/
              AmbientGlowView.kt
              AudioStage.kt
              CoverColor.kt
              DockLabels.kt
              PhotoStage.kt
              StageRenderer.kt
              VideoStage.kt
        features/
          art/
            ArtEntry.kt
          converter/
            ConverterEntry.kt
          editor/
            EditorEntry.kt
      res/
        color/
          chip_text.xml
        drawable/
          bg_btn_ghost.xml
          bg_btn_primary.xml
          bg_card.xml
          bg_chip.xml
          bg_divider.xml
          bg_dome_header.xml
          bg_drawer_item.xml
          bg_drawer_left.xml
          bg_drawer_right.xml
          bg_icon_button.xml
          bg_input.xml
          bg_module_slot.xml
          bg_pill_action.xml
          bg_row.xml
          bg_vmark_tile.xml
          ic_arrow_down.xml
          ic_arrow_up.xml
          ic_art.xml
          ic_bookmark.xml
          ic_bridge.xml
          ic_cancel.xml
          ic_capture.xml
          ic_check_circle.xml
          ic_chevron_left.xml
          ic_chevron_right.xml
          ic_circle_outline.xml
          ic_close.xml
          ic_converter.xml
          ic_download.xml
          ic_editor.xml
          ic_folder_open.xml
          ic_info.xml
          ic_lock.xml
          ic_menu_dots_vertical.xml
          ic_package.xml
          ic_paste.xml
          ic_pause.xml
          ic_pin.xml
          ic_play.xml
          ic_settings.xml
          ic_skip_next.xml
          ic_skip_previous.xml
          ic_status_dot.xml
          ic_vails_signature.xml
          ic_vails_v_mark.xml
          ic_viewer.xml
          ic_visibility.xml
          ic_visibility_off.xml
          ic_warning.xml
        drawable-nodpi/
          ic_launcher_background.png
          ic_launcher_foreground.png
        layout/
          activity_main.xml
          drawer_left.xml
          drawer_right.xml
          item_queue.xml
          view_downloader_panel.xml
          view_module_card.xml
        mipmap-anydpi-v26/
          ic_launcher.xml
          ic_launcher_round.xml
        mipmap-hdpi/
          ic_launcher.png
          ic_launcher_round.png
        mipmap-mdpi/
          ic_launcher.png
          ic_launcher_round.png
        mipmap-xhdpi/
          ic_launcher.png
          ic_launcher_round.png
        mipmap-xxhdpi/
          ic_launcher.png
          ic_launcher_round.png
        mipmap-xxxhdpi/
          ic_launcher.png
          ic_launcher_round.png
        values/
          colors.xml
          strings.xml
          themes.xml
        xml/
          file_paths.xml
  docs/
    BRIDGE.md
    CONTRACT.md
    DOWNLOADER.md
    DOWNLOADER_UIUX_SPEC.md
    NOTES.md
    RINGKASAN_FITUR_1.2.1.md
    THEME_SPEC.md
    UI.md
    VIEWER.md
    VIEWER_GLASS_STAGE.md
    VIEWER_UX.md
    brand/
      ic_launcher_512.png
    examples/
      theme.md
  gradle/wrapper/
    gradle-wrapper.jar
    gradle-wrapper.properties
  release/
    manifest.json
    providers.json
  tools/registry-selftest/
    README.md
    RegistrySelfTest.kt
```

Aturan batas: `core/` memanggil `features/` hanya lewat `contract.ModuleRouter`.
