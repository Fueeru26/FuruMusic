# FuruMusic

Mixer multi-stem + pemisah 6 stem (vocals, drums, bass, guitar, piano, other) **langsung di HP**
memakai HTDemucs (`htdemucs_6s`) lewat ONNX Runtime.

## 1. Build APK
Push ke GitHub -> tab **Actions** -> **Build Debug APK** -> unduh artifact `FuruMusic-debug-apk`.

## 2. Buat model (sekali, tanpa PC)
Actions -> **Export Demucs model (ONNX)** -> Run workflow. Skrip memverifikasi hasil ONNX terhadap
Demucs asli; jika lolos, unduh artifact `htdemucs_6s-onnx` (berisi `htdemucs_6s.onnx`), ekstrak di HP.

## 3. Pakai
1. **Impor Model Demucs** -> pilih `htdemucs_6s.onnx` (sekali saja).
2. **Pisahkan (di HP)** -> pilih lagu MP3/FLAC. Berjalan sebagai foreground service (ada notifikasi,
   aman jika layar mati / pindah aplikasi). Tombol **Batal** tersedia.
3. Keenam stem otomatis masuk ke mixer (volume, Mute/Solo, seek, kecepatan).

## Cara kerja
- Inti jaringan HTDemucs diekspor ke ONNX; STFT/ISTFT dikerjakan Java (`DemucsDsp`), identik dengan
  `tools/demucs_numpy.py`.
- Lagu dipotong 7,8 detik dengan overlap 25%, bobot segitiga (sama seperti `demucs.apply_model`),
  hasil ditulis streaming ke WAV 16-bit.
- Lagu didekode ke 44,1 kHz stereo; FLAC butuh Android 8.1+.

## Opsional
- `Separate song (6 stems, Demucs)`: pemisahan di server GitHub (cadangan jika di HP terlalu lambat).
- `server/`: server Demucs untuk PC; isi URL-nya di aplikasi lalu **Pisahkan (Server)**.
