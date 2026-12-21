# Uji Converter (versionCode 46)
Build: (opsional) taruh AAR di app/libs, lalu ./gradlew assembleDebug
1. Social MP4 dan Audio Only dari satu video pendek.
2. Studio video: mp4, tinggi 480, bitrate 1000, FPS 24, trim 2-6 detik.
3. Studio foto: redaksi 10,10,30,30 + crop 0,0,80,80; periksa area tertutup.
4. Batch: centang sebagian, Mulai; Batal di tengah konversi video.
5. Ulangi konversi yang sama: sheet duplikat muncul.
6. Dari Library, Handoff, Impor hasil.
7. Ganti tema, scroll tabel.
8. Build tanpa AAR: chip "FFmpeg ✗", video menampilkan "Perlu modul".
9. Termux: atur folder Bridge di Settings, jalankan tools/termux/vails_convert_worker.py, hapus AAR, chip Termux, konversi video.
10. Jeda saat FFmpeg berjalan: Lanjut mengulang berkas itu dari awal.
