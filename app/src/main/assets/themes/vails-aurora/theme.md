---
# Vails Aurora — contoh tema kedua (dark, teal + violet). Gradien & token tabel diturunkan otomatis dari warna.
id: vails-aurora
name: Vails Aurora
version: 1
author: Vails
dark: true

colors:
  background: #0A1014
  surface: #14212A
  surfaceHigh: #1B2D38
  surfaceInput: #0E171E
  outline: #24404F
  primary: #5EEAD4
  accent: #A78BFA
  onPrimary: #06201C
  onBackground: #E6F4F1
  muted: #8DA9B3

gradients:
  dome: #17414A #0B1A22 @270
  domeRing: #5EEAD4 #7DD3C0 #A78BFA @315
  primary: #5EEAD4 #A78BFA @0

fonts:
  display: sans-serif-medium
  body: sans-serif
  mono: monospace
---

# Vails Aurora

Hanya `colors`, dua gradien, dan `fonts` yang diisi. `tableHeader`, `drawer`, dan seluruh `surfaces.*`
diturunkan dari warna di atas (lihat bagian "Nilai turunan" di `docs/THEME_SPEC.md`).
