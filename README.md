# Kompres Foto

Aplikasi Android ringan untuk mengecilkan foto ke JPG, hingga 20 foto sekaligus.

- Target ukuran: **Low < 100 KB**, **Medium < 300 KB**, **Bagus < 1 MB**
- Kualitas dijaga: kualitas JPG dipertahankan tinggi, resolusi hanya dikecilkan seperlunya
- Hasil langsung masuk galeri (album `KompresFoto`), di memori internal atau kartu memori
- Bisa juga lewat tombol Bagikan di galeri, pilih banyak foto lalu bagikan ke Kompres Foto
- Android 10 ke atas, tanpa izin penyimpanan, tanpa library tambahan

## Build lewat GitHub Actions

1. Unggah semua isi folder ini ke repository, branch `main`.
2. Buka tab **Actions**, jalankan **Build APK** (otomatis jalan saat push).
3. Setelah selesai, unduh artefak **KompresFoto-apk**, ekstrak, dan pasang `KompresFoto.apk`.

Keystore penandatangan ada di `keystore/kompres.jks` (sandi `kompresfoto`) agar versi baru bisa menimpa versi lama tanpa uninstall.
