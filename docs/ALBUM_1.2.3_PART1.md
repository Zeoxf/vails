# Vails 1.2.3 part 1 — Beranda Album

    [V · ALBUM                    Grid 2]
    [ Cari judul, caption, URL, tag...  ]
    (Semua)(TikTok)(Instagram)(Pinterest)>
    [ thumb      ] [ thumb      ]
    [ judul      ] [ judul      ]
    [ Video 00:42] [ Foto       ]
    [ PIN · 2N   ] [ HILANG     ]
    [Rename|Pin|Export|Hapus|Batal]  (saat multi-select)

State: BROWSE -tahan-> SELECT -batal/back/aksi-> BROWSE
       BROWSE -ketuk-> Viewer | HILANG -> Relink / Bersihkan

Alur: ModuleRouter -> ViewerEntry -> AlbumScreen -> AlbumRepository -> Library.

## Uji manual
Empat mode tampilan; tiap rak; cari; ganti tema; rename; pin; export (redaksi aktif/mati);
hapus + urungkan; hapus berkas dari luar lalu relink/bersihkan.
