"""
Server pemisah stem (Demucs).
Jalankan di PC/VPS:
    pip install flask demucs
    (pastikan ffmpeg terpasang)
    python server.py
Lalu isi URL server di aplikasi, mis. http://192.168.1.5:5000
(HP dan PC harus satu jaringan Wi-Fi).
"""
import os
import shutil
import subprocess
import sys
import tempfile

from flask import Flask, request, send_file, abort

app = Flask(__name__)
ALLOWED = {"htdemucs", "htdemucs_6s"}


@app.get("/")
def index():
    return "Stem server OK"


@app.post("/separate")
def separate():
    model = request.args.get("model", "htdemucs")
    if model not in ALLOWED:
        abort(400, "model tidak valid")

    work = tempfile.mkdtemp(prefix="stems_")
    try:
        src = os.path.join(work, "input_audio")
        with open(src, "wb") as f:
            shutil.copyfileobj(request.stream, f)

        out_dir = os.path.join(work, "out")
        cmd = [sys.executable, "-m", "demucs", "-n", model,
               "--out", out_dir, src]
        subprocess.run(cmd, check=True)

        track_dir = os.path.join(out_dir, model, "input_audio")
        zip_base = os.path.join(work, "stems")
        shutil.make_archive(zip_base, "zip", track_dir)
        return send_file(zip_base + ".zip", mimetype="application/zip")
    except subprocess.CalledProcessError:
        abort(500, "Demucs gagal")
    # catatan: folder temp dibiarkan; bersihkan manual / pakai cron


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=5000)
