"""
Implementasi numpy dari pra/pasca-proses HTDemucs.
Sama persis dengan DemucsDsp.java di aplikasi, dan dipakai skrip ekspor untuk memverifikasi
bahwa (pra-proses numpy) -> (inti jaringan ONNX) -> (pasca-proses numpy) == model Demucs asli.
"""
import math

import numpy as np

SEG = 343980            # 7,8 detik @ 44,1 kHz
NFFT = 4096
HOP = 1024
NB = NFFT // 2          # 2048 bin dipakai model
PAD = HOP // 2 * 3      # 1536
SCALE = math.sqrt(NFFT)  # 64 (torch.stft normalized=True)

WIN = 0.5 * (1.0 - np.cos(2.0 * np.pi * np.arange(NFFT) / NFFT))  # Hann periodik


def num_frames(length=SEG):
    return int(math.ceil(length / HOP))


def spec(x):
    """x: (2, L) -> (4, NB, T) dengan urutan kanal [re L, im L, re R, im R] (cac)."""
    _, length = x.shape
    t_frames = num_frames(length)
    out = np.zeros((4, NB, t_frames), np.float32)
    n = np.arange(NFFT)
    for f in range(t_frames):
        pos = f * HOP - PAD + n
        pos = np.where(pos < 0, -pos, pos)
        pos = np.where(pos >= length, 2 * (length - 1) - pos, pos)
        seg = x[:, pos].astype(np.float64) * WIN
        sp = np.fft.rfft(seg, axis=1)[:, :NB] / SCALE
        out[0::2, :, f] = sp.real
        out[1::2, :, f] = sp.imag
    return out


def ispec(zf, length=SEG):
    """zf: (4, NB, T) untuk satu sumber -> (2, length)."""
    t_frames = zf.shape[-1]
    total_frames = t_frames + 4
    tot = NFFT + HOP * (total_frames - 1)
    u0 = NFFT // 2 + PAD
    env = np.zeros(tot)
    for f in range(total_frames):
        env[f * HOP:f * HOP + NFFT] += WIN ** 2
    out = np.zeros((2, length), np.float32)
    for c in range(2):
        sp = zf[2 * c].astype(np.float64) + 1j * zf[2 * c + 1].astype(np.float64)
        full = np.zeros((NB + 1, total_frames), np.complex128)
        full[:NB, 2:2 + t_frames] = sp
        frames = np.fft.irfft(full, n=NFFT, axis=0) * SCALE
        y = np.zeros(tot)
        for f in range(total_frames):
            y[f * HOP:f * HOP + NFFT] += frames[:, f] * WIN
        out[c] = y[u0:u0 + length] / env[u0:u0 + length]
    return out
