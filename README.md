# FuruMusic (AndroidIDE)

Mixer multi-stem + pemisah stem **di HP** (Open-Unmix / ONNX Runtime) atau lewat server (Demucs).

## 1. Build di AndroidIDE
1. Ekstrak zip ke folder proyek AndroidIDE, buka lewat "Open saved project".
2. Tunggu Gradle sync (internet dibutuhkan untuk mengunduh ONNX Runtime), lalu Run / Build APK.
   `gradlew` yang disertakan tidak butuh `gradle-wrapper.jar`: ia memakai Gradle >= 8.2 yang sudah ada,
   atau mengunduh Gradle 8.2 sekali saja (butuh internet + curl/wget). Jika muncul "Permission denied",
   jalankan `chmod +x gradlew` di terminal. Build ini butuh JDK 17 (gradlew mencarinya otomatis; jika belum ada: `apt install openjdk-17-jdk`).

## 2. Siapkan model UMX (sekali, di PC)
    pip install torch openunmix onnx onnxruntime numpy
    python tools/export_umx_onnx.py
Hasil: vocals.onnx, drums.onnx, bass.onnx, other.onnx. Salin ke HP.

## 3. Pakai
- **Impor Model UMX**: pilih keempat file .onnx sekaligus (nama file harus memuat vocals/drums/bass/other).
- **Pisahkan (di HP)**: pilih lagu MP3/FLAC/AAC dari penyimpanan. Biarkan aplikasi terbuka sampai selesai.
- **Buka Stem**: muat stem yang sudah ada.
- **Pisahkan (Server)**: opsi Demucs lewat `server/server.py`.

## Catatan teknis
- Audio didekode dengan MediaCodec ke 44.1 kHz stereo; FLAC butuh Android 8.1+.
- Lagu diproses per segmen ~14 detik (overlap 1 detik), jadi memori kecil untuk lagu panjang.
- Hasil memakai soft mask (tanpa Wiener filtering), kualitasnya di bawah Demucs.

## Build lewat GitHub Actions
Upload ISI folder proyek ini (bukan folder pembungkusnya) ke repo GitHub, termasuk `.github/workflows/build.yml`.
Tiap push/commit, GitHub membangun APK debug. Unduh dari tab **Actions** -> pilih run -> **Artifacts** -> `FuruMusic-debug-apk`.
File model `.onnx` tidak masuk repo (ada di `.gitignore`); salin langsung ke HP.

## Model UMX tanpa PC
Di GitHub: tab **Actions** -> **Export UMX models** -> **Run workflow**. Setelah selesai, unduh artifact `umx-models`
(zip berisi vocals/drums/bass/other .onnx), ekstrak di HP, lalu impor lewat aplikasi.
