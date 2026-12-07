"""
Ekspor HTDemucs 6 stem (htdemucs_6s) ke ONNX untuk aplikasi FuruMusic.

Yang diekspor hanya INTI jaringan (tanpa STFT/ISTFT, yang tidak bisa masuk ONNX):
  input : mix (1, 2, 343980)        gelombang suara ternormalisasi
          mag (1, 4, 2048, 336)     spektrogram "complex-as-channels"
  output: xt  (1, 6, 2, 343980)     keluaran cabang waktu
          zf  (1, 6, 4, 2048, 336)  keluaran cabang frekuensi
STFT/ISTFT dikerjakan aplikasi (DemucsDsp.java), identik dengan tools/demucs_numpy.py.

Skrip ini juga MEMVERIFIKASI: numpy-pra-proses -> ONNX -> numpy-pasca-proses harus sama
dengan model Demucs asli. Jika selisihnya besar, skrip gagal (exit 1).

Pemakaian:  python tools/export_demucs_onnx.py
"""
import os
import sys
import time

import numpy as np
import torch

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import demucs_numpy as dn  # noqa: E402

from demucs.apply import BagOfModels  # noqa: E402
from demucs.pretrained import get_model  # noqa: E402

OUT = "htdemucs_6s.onnx"
EXPECTED = ["drums", "bass", "other", "vocals", "guitar", "piano"]

# Hindari operator "fast path" MultiheadAttention yang tidak bisa diekspor ke ONNX.
if hasattr(torch.backends, "mha") and hasattr(torch.backends.mha, "set_fastpath_enabled"):
    torch.backends.mha.set_fastpath_enabled(False)

bag = get_model("htdemucs_6s")
model = bag.models[0] if isinstance(bag, BagOfModels) else bag
model.eval().cpu()

print("sources:", list(model.sources))
assert list(model.sources) == EXPECTED, f"urutan sumber berbeda: {model.sources}"
seg = int(model.segment * model.samplerate)
print("segment:", seg, "samplerate:", model.samplerate, "nfft:", model.nfft,
      "hop:", model.hop_length, "cac:", model.cac, "wiener_iters:", model.wiener_iters)
assert seg == dn.SEG, (seg, dn.SEG)
assert model.nfft == dn.NFFT and model.hop_length == dn.HOP and model.cac
assert model.samplerate == 44100 and model.audio_channels == 2

# ---- sinyal uji (mirip musik: nada + derau, dua kanal berbeda) ----
rs = np.random.RandomState(0)
t = np.arange(seg) / 44100.0
x = np.stack([
    0.15 * np.sin(2 * np.pi * 220 * t) + 0.10 * np.sin(2 * np.pi * 660 * t) + 0.05 * rs.randn(seg),
    0.12 * np.sin(2 * np.pi * 330 * t) + 0.10 * np.sin(2 * np.pi * 880 * t) + 0.05 * rs.randn(seg),
]).astype(np.float32)
wav = torch.from_numpy(x)[None]

# ---- referensi: model asli (HARUS dihitung sebelum model di-patch) ----
with torch.no_grad():
    ref = model(wav).numpy()[0]          # (6, 2, seg)
print("ref shape:", ref.shape, "ref std:", float(ref.std()))


class Core(torch.nn.Module):
    """Membungkus HTDemucs: STFT/ISTFT diganti masukan/keluaran luar."""

    def __init__(self, m):
        super().__init__()
        self.m = m
        self.z_in = None
        self.stash = None
        m._spec = lambda mix: self.z_in
        m._magnitude = lambda z: z

        def _mask(z, xf):
            self.stash = xf
            return xf

        def _ispec(z, length=None, scale=0):
            return torch.zeros(z.shape[0], z.shape[1], 2, length, dtype=z.dtype)

        m._mask = _mask
        m._ispec = _ispec

    def forward(self, mix, mag):
        self.z_in = mag
        xt = self.m(mix)
        return xt, self.stash


core = Core(model).eval()
mag_np = dn.spec(x)[None].astype(np.float32)           # (1, 4, 2048, 336)
mag = torch.from_numpy(mag_np)

with torch.no_grad():
    xt_t, zf_t = core(wav, mag)
print("xt:", tuple(xt_t.shape), "zf:", tuple(zf_t.shape))
assert tuple(xt_t.shape) == (1, 6, 2, seg)
assert tuple(zf_t.shape) == (1, 6, 4, dn.NB, dn.num_frames(seg))

# ---- cek 1: numpy pra/pasca + inti (torch) == model asli ----
post = xt_t[0].numpy() + np.stack([dn.ispec(zf_t[0, s].numpy(), seg) for s in range(6)])
d1 = float(np.abs(post - ref).max())
print(f"[cek 1] torch-inti + numpy pra/pasca vs model asli: selisih maks = {d1:.3e}")

# ---- ekspor ----
kwargs = dict(input_names=["mix", "mag"], output_names=["xt", "zf"],
              opset_version=17, do_constant_folding=True)
with torch.no_grad():
    try:
        torch.onnx.export(core, (wav, mag), OUT, dynamo=False, **kwargs)
    except TypeError:
        torch.onnx.export(core, (wav, mag), OUT, **kwargs)
print("ONNX ditulis:", OUT, f"{os.path.getsize(OUT) / 1e6:.1f} MB")

# ---- cek 2: ONNX Runtime == torch ----
import onnxruntime as ort  # noqa: E402

opts = ort.SessionOptions()
sess = ort.InferenceSession(OUT, opts, providers=["CPUExecutionProvider"])
t0 = time.time()
xt_o, zf_o = sess.run(None, {"mix": x[None], "mag": mag_np})
dt = time.time() - t0
d2 = max(float(np.abs(xt_o - xt_t.numpy()).max()), float(np.abs(zf_o - zf_t.numpy()).max()))
print(f"[cek 2] ONNX Runtime vs torch: selisih maks = {d2:.3e}   (waktu 1 segmen di runner: {dt:.1f} s)")

# ---- cek 3: alur lengkap ONNX == model asli ----
post_o = xt_o[0] + np.stack([dn.ispec(zf_o[0, s], seg) for s in range(6)])
d3 = float(np.abs(post_o - ref).max())
scale = float(ref.std())
print(f"[cek 3] alur lengkap ONNX vs model asli: selisih maks = {d3:.3e}  (std keluaran {scale:.3e})")

rel = d3 / max(scale, 1e-9)
print(f"selisih relatif = {rel:.3e}")
if rel > 0.02:
    print("GAGAL: hasil ONNX tidak cocok dengan model asli. Jangan pakai model ini.")
    sys.exit(1)
print("OK: model siap dipakai. Salin htdemucs_6s.onnx ke HP.")
