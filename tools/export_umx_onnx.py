"""
Ekspor Open-Unmix (umxhq) ke ONNX untuk aplikasi Stem Mixer.

Jalankan SEKALI di PC (butuh internet untuk mengunduh bobot):
    pip install torch openunmix onnx onnxruntime numpy
    python export_umx_onnx.py

Hasil: vocals.onnx, drums.onnx, bass.onnx, other.onnx (masing-masing sekitar 35 MB).
Salin keempatnya ke HP, lalu di aplikasi tekan "Impor Model UMX" dan pilih keempat file itu.

Bentuk input/output tetap: (1, 2, 2049, 601) = (batch, kanal, bin frekuensi, frame).
Input = magnitudo STFT (n_fft 4096, hop 1024), output = estimasi magnitudo target.
"""
import numpy as np
import torch
import onnxruntime as ort
from openunmix import utils

F, T = 2049, 601
TARGETS = ["vocals", "drums", "bass", "other"]

sep = utils.load_separator(
    model_str_or_path="umxhq",
    targets=TARGETS,
    niter=0,
    residual=False,
    device="cpu",
    pretrained=True,
)
sep.eval()

# --- Cek konvensi STFT (harus cocok dengan Dsp.java di aplikasi) ---
try:
    audio = torch.randn(1, 2, 44100 * 3)
    with torch.no_grad():
        ours = torch.stft(
            audio.reshape(2, -1), 4096, 1024,
            window=torch.hann_window(4096), center=True,
            pad_mode="reflect", normalized=False, return_complex=True,
        ).abs()
        ref = sep.stft(audio)
        ref = torch.sqrt(ref[..., 0] ** 2 + ref[..., 1] ** 2) if ref.shape[-1] == 2 else ref.abs()
    ref = ref.reshape(2, ours.shape[1], ours.shape[2])
    print("Cek STFT, selisih maks:", float((ours - ref).abs().max()))
except Exception as e:  # hanya pemeriksaan tambahan
    print("Cek STFT dilewati:", e)

# --- Ekspor ---
for name in TARGETS:
    model = sep.target_models[name].eval()
    x = torch.rand(1, 2, F, T) * 5.0
    with torch.no_grad():
        y = model(x).numpy()

    path = f"{name}.onnx"
    kwargs = dict(
        input_names=["mag"],
        output_names=["est"],
        opset_version=17,
        do_constant_folding=True,
    )
    try:
        torch.onnx.export(model, (x,), path, dynamo=False, **kwargs)
    except TypeError:  # torch lama tanpa argumen dynamo
        torch.onnx.export(model, (x,), path, **kwargs)

    sess = ort.InferenceSession(path, providers=["CPUExecutionProvider"])
    out = sess.run(None, {"mag": x.numpy()})[0]
    print(f"{path}: bentuk {out.shape}, selisih maks vs PyTorch = {np.abs(out - y).max():.2e}")

print("Selesai. Salin 4 file .onnx ke HP.")
