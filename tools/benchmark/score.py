"""Scores rendered audio against the clean speech it was made from.

Usage: python score.py <corpus folder> <rendered folder> [--by-condition] [--json file]

Every metric is computed on the span after the one-second noise lead-in, so the time the noise
estimator needs to settle is not counted.

"musical" is the change in log spectral kurtosis during pauses. Zero means the residual noise has
the same texture as the original; clearly positive values indicate musical noise.
"""

import argparse
import json
import warnings
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import numpy as np
from pesq import pesq
from pystoi import stoi
from scipy.io import wavfile
from scipy.signal import resample_poly

RATE = 48_000
METRICS = ["SI-SDR", "segSNR", "STOI", "PESQ-WB", "pause dB", "musical"]


def si_sdr(clean, x):
    clean = clean - clean.mean()
    x = x - x.mean()
    target = np.dot(x, clean) / (np.dot(clean, clean) + 1e-20) * clean
    return 10 * np.log10(np.sum(target**2) / (np.sum((x - target) ** 2) + 1e-20))


def frame_power(x, n):
    return np.mean(x[: len(x) // n * n].reshape(-1, n) ** 2, axis=1)


def log_kurtosis(x, pauses, frame):
    """Peakiness of the spectrum over time in pauses. Isolated tonal blips raise it."""
    size = 1024
    window = np.hanning(size)
    starts = [s for s in range(0, len(x) - size, size // 2) if pauses[s // frame] and pauses[min((s + size) // frame, len(pauses) - 1)]]
    if len(starts) < 20:
        return np.nan
    power = np.abs(np.fft.rfft(np.stack([x[s : s + size] * window for s in starts]))) ** 2
    power = power[:, 10:170]  # about 0.5 to 8 kHz
    centred = power - power.mean(axis=0)
    return float(np.mean(np.log(np.mean(centred**4, axis=0) / (np.mean(centred**2, axis=0) ** 2 + 1e-40))))


def score(job):
    clean_path, noisy_path, path = job
    warnings.filterwarnings("ignore")
    _, clean = wavfile.read(clean_path)
    _, x = wavfile.read(path)
    _, noisy = wavfile.read(noisy_path)
    n = min(len(clean), len(x))
    clean = clean[RATE:n].astype(np.float64)
    x = x[RATE:n].astype(np.float64)
    noisy = noisy[RATE:n].astype(np.float64)

    frame = RATE // 50
    speech_power = frame_power(clean, frame)
    active = speech_power > speech_power.max() * 1e-3
    segments = 10 * np.log10(speech_power / (frame_power(x - clean, frame) + 1e-12) + 1e-12)
    pauses = speech_power < speech_power.max() * 1e-6

    clean16, x16 = resample_poly(clean, 1, 3), resample_poly(x, 1, 3)
    return [
        si_sdr(clean, x),
        float(np.mean(np.clip(segments[active], -10, 35))),
        stoi(clean16, x16, 16_000),
        pesq(16_000, clean16, x16, "wb"),
        float(10 * np.log10(np.mean(frame_power(x, frame)[pauses]) + 1e-12)) if pauses.any() else np.nan,
        log_kurtosis(x, pauses, frame) - log_kurtosis(noisy, pauses, frame),
    ]


def table(rows, header):
    print("| " + " | ".join(header) + " |")
    print("| --- |" + " ---: |" * (len(header) - 1))
    for name, values in rows:
        print(f"| {name} | " + " | ".join(f"{v:.3f}" if m == "STOI" else f"{v:.2f}" for m, v in zip(header[1:], values)) + " |")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("corpus", type=Path)
    parser.add_argument("rendered", type=Path)
    parser.add_argument("--by-condition", action="store_true")
    parser.add_argument("--json", type=Path)
    args = parser.parse_args()

    items = json.loads((args.corpus / "corpus.json").read_text())
    variants = {"unprocessed": args.corpus / "noisy"}
    variants.update({p.name: p for p in sorted(args.rendered.iterdir()) if p.is_dir()})

    jobs = [(args.corpus / "clean" / f"{i['name']}.wav", args.corpus / "noisy" / f"{i['name']}.wav", folder / f"{i['name']}.wav") for folder in variants.values() for i in items]
    with ProcessPoolExecutor(8) as pool:
        scores = np.array(list(pool.map(score, jobs, chunksize=4))).reshape(len(variants), len(items), -1)

    noisy = np.array([i["condition"] != "quiet" for i in items])
    print("### Mean over all noisy files\n")
    table([(name, np.nanmean(scores[v][noisy], axis=0)) for v, name in enumerate(variants)], ["variant", *METRICS])
    print("\n### Mean over quiet files (checks that good input is not damaged)\n")
    table([(name, np.nanmean(scores[v][~noisy], axis=0)) for v, name in enumerate(variants)], ["variant", *METRICS])

    if args.by_condition:
        for condition in dict.fromkeys(i["condition"] for i in items):
            for snr in dict.fromkeys(i["snr"] for i in items if i["condition"] == condition):
                pick = np.array([i["condition"] == condition and i["snr"] == snr for i in items])
                print(f"\n### {condition}, {snr} dB SNR\n")
                table([(name, np.nanmean(scores[v][pick], axis=0)) for v, name in enumerate(variants)], ["variant", *METRICS])
    if args.json:
        args.json.write_text(json.dumps({"metrics": METRICS, "items": items, "scores": {n: scores[v].tolist() for v, n in enumerate(variants)}}))


if __name__ == "__main__":
    main()
