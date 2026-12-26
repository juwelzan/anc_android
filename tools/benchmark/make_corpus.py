"""Builds the noisy speech corpus used by the quality benchmark.

Speech comes from the voices built into macOS (`say`), so nothing is downloaded and no recording
of a real person is involved. Noise is synthesised from fixed random seeds. The generated audio is
for local measurement only and is not part of the app or the repository.

Usage: python make_corpus.py <output folder> [--seed N] [--held-out]
"""

import argparse
import json
import subprocess
import tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import numpy as np
from scipy.io import wavfile
from scipy.signal import butter, lfilter, sosfilt

RATE = 48_000
SPEECH_DB = -26.0
LEAD_S = 1.0  # noise only at the start, as when the engine has just been switched on

TALKERS = {
    "Daniel": "The birch canoe slid on the smooth planks. Glue the sheet to the dark blue background. It is easy to tell the depth of a well.",
    "Karen": "These days a chicken leg is a rare dish. Rice is often served in round bowls. The juice of lemons makes fine punch.",
    "Moira": "The box was thrown beside the parked truck. The hogs were fed chopped corn and garbage. Four hours of steady work faced us.",
    "Eddy (English (US))": "A large size in stockings is hard to sell. The boy was there when the sun rose. A rod is used to catch pink salmon.",
}
HELD_OUT_TALKERS = {
    "Aman": "The stray cat gave birth to kittens. The young girl gave no clear response. The meal was cooked before the bell rang.",
    "Flo (English (US))": "What joy there is in living. A king ruled the state in the early days. The ship was torn apart on the sharp reef.",
    "Reed (English (UK))": "Sickness kept him home the third week. The wide road shimmered in the hot sun. The lazy cow lay in the cool grass.",
    "Grandma (English (US))": "Lift the square stone over the fence. The rope will bind the seven books at once. Hop over the fence and plunge in.",
}
BABBLE = [
    ("Flo (English (UK))", "Well, I told them the meeting was moved to Thursday, but nobody had read the message, so we waited for almost an hour."),
    ("Reed (English (US))", "If you take the second road on the left, you will see the old station, and the market is just behind it."),
    ("Grandma (English (UK))", "We used to buy bread there every morning, before the bakery closed and the new shops opened."),
    ("Rocko (English (US))", "The forecast said it would rain all weekend, so we are thinking of staying at home and cooking something."),
    ("Sandy (English (UK))", "Did you see what happened at the end of the game? I could not believe they missed that chance."),
    ("Shelley (English (US))", "The train was late again today, and there was no space to sit down, but at least it was warm inside."),
]


def say(voice, text, folder):
    path = Path(folder) / f"{abs(hash((voice, text)))}.wav"
    subprocess.run(["say", "-v", voice, "-o", str(path), "--data-format=LEF32@48000", text], check=True)
    _, audio = wavfile.read(path)
    return np.asarray(audio, dtype=np.float64)


def level(x):
    return np.sqrt(np.mean(x**2) + 1e-20)


def active_level(x):
    """RMS over 20 ms frames within 30 dB of the loudest one, so pauses do not count."""
    n = RATE // 50
    frames = x[: len(x) // n * n].reshape(-1, n)
    power = np.mean(frames**2, axis=1)
    return np.sqrt(np.mean(power[power > power.max() * 1e-3]))


def colored(rng, n, exponent):
    spectrum = np.fft.rfft(rng.standard_normal(n))
    f = np.fft.rfftfreq(n, 1 / RATE)
    f[0] = f[1]
    spectrum *= np.maximum(f, 20.0) ** (-exponent / 2)
    return np.fft.irfft(spectrum, n)


def slow(rng, n, cutoff):
    b, a = butter(1, cutoff / (RATE / 2))
    x = lfilter(b, a, rng.standard_normal(n + 4 * RATE))[4 * RATE :]
    return x / (np.std(x) + 1e-12)


def fan(rng, n):
    t = np.arange(n) / RATE
    air = colored(rng, n, 1.0)
    air /= level(air)
    blade = 24.0 * 5  # 24 turns a second, five blades
    tones = sum(np.sin(2 * np.pi * blade * h * t + rng.uniform(0, 6.28)) / h for h in range(1, 7))
    return air + 0.35 * tones * (1 + 0.05 * np.sin(2 * np.pi * 24 * t))


def traffic(rng, n):
    rumble = colored(rng, n, 2.0)
    rumble /= level(rumble)
    tyres = sosfilt(butter(2, [400, 2500], "band", fs=RATE, output="sos"), rng.standard_normal(n))
    tyres /= level(tyres)
    passing = np.exp(0.6 * slow(rng, n, 0.25))
    return rumble * np.exp(0.3 * slow(rng, n, 0.4)) + 0.5 * tyres * passing


def wind(rng, n):
    gusts = np.exp(1.0 * slow(rng, n, 1.5))
    low = sosfilt(butter(2, 220, "low", fs=RATE, output="sos"), colored(rng, n, 1.5))
    low /= level(low)
    hiss = colored(rng, n, 1.0)
    hiss /= level(hiss)
    return gusts * (low + 0.08 * hiss)


def hum(rng, n):
    t = np.arange(n) / RATE
    mains = rng.choice([50.0, 60.0])
    amplitudes = [1.0, 0.7, 0.6, 0.35, 0.3, 0.2, 0.2, 0.12, 0.1, 0.08]
    tones = sum(a * np.sin(2 * np.pi * mains * (i + 1) * t + rng.uniform(0, 6.28)) for i, a in enumerate(amplitudes))
    hiss = colored(rng, n, 0.5)
    return tones + 0.05 * hiss / level(hiss)


def impacts(rng, n):
    """Door slams, dishes and key presses over a faint room tone."""
    room = colored(rng, n, 1.0)
    out = 0.03 * room / level(room)
    position = int(0.4 * RATE)
    while position < n - RATE // 2:
        length = int(rng.uniform(0.02, 0.25) * RATE)
        burst = rng.standard_normal(length) * np.exp(-np.arange(length) / (length / 5))
        centre = rng.uniform(300, 4000)
        burst = sosfilt(butter(1, [centre * 0.5, centre * 1.8], "band", fs=RATE, output="sos"), burst)
        out[position : position + length] += burst / np.max(np.abs(burst)) * rng.uniform(0.5, 1.5)
        position += int(rng.uniform(0.25, 1.1) * RATE)
    return out


def loop_to(x, n, rng):
    return np.roll(np.tile(x, n // len(x) + 1), rng.integers(len(x)))[:n]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--seed", type=int, default=1)
    parser.add_argument("--held-out", action="store_true", help="use talkers and sentences that were not used for tuning")
    args = parser.parse_args()
    talkers = HELD_OUT_TALKERS if args.held_out else TALKERS
    (args.output / "clean").mkdir(parents=True, exist_ok=True)
    (args.output / "noisy").mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory() as folder, ThreadPoolExecutor(6) as pool:
        speech = list(pool.map(lambda kv: say(*kv, folder), talkers.items()))
        crowd = list(pool.map(lambda kv: say(*kv, folder), BABBLE))

    def babble(rng, n):
        return sum(loop_to(v / active_level(v), n, rng) for v in crowd)

    noises = {"fan": fan, "traffic": traffic, "wind": wind, "hum": hum, "impacts": impacts, "babble": babble}
    items = []

    def write(name, clean, noise, condition, snr):
        noisy = clean + noise
        peak = np.max(np.abs(noisy))
        scale = 0.98 / peak if peak > 0.98 else 1.0
        wavfile.write(args.output / "clean" / f"{name}.wav", RATE, (clean * scale).astype(np.float32))
        wavfile.write(args.output / "noisy" / f"{name}.wav", RATE, (noisy * scale).astype(np.float32))
        items.append({"name": name, "condition": condition, "snr": snr})

    for index, voice in enumerate(speech):
        voice = voice / active_level(voice) * 10 ** (SPEECH_DB / 20)
        clean = np.concatenate([np.zeros(int(LEAD_S * RATE)), voice, np.zeros(RATE // 2)])
        for number, (condition, make) in enumerate(noises.items()):
            for snr in (0, 10):
                rng = np.random.default_rng([args.seed, index, number, snr])
                noise = make(rng, len(clean))
                noise *= 10 ** ((SPEECH_DB - snr) / 20) / level(noise)
                write(f"{condition}_{snr:02d}db_{index}", clean, noise, condition, snr)
        quiet_rng = np.random.default_rng([args.seed, index, 99])
        room = colored(quiet_rng, len(clean), 1.0)
        write(f"quiet_{index}", clean, room * 10 ** (-62 / 20) / level(room), "quiet", 36)

    (args.output / "corpus.json").write_text(json.dumps(items, indent=1))
    print(f"{len(items)} files in {args.output}")


if __name__ == "__main__":
    main()
