#!/usr/bin/env python3
"""
Анализ дампов микрофонов (raw6ch_*.pcm: s16le, 16000 Гц, 6 каналов: 4 микрофона + 2 опорных) для настройки
зоны говорящего и проверки опорных каналов AEC.

Метка места — в имени файла: raw6ch_<время>_<метка>.pcm
  front_left / front_right / second_left / second_right — речь с этого места
  silence — никто не говорит (шум салона);  music — музыка из динамиков (проверка ch4/ch5)
Запись: adb shell am broadcast -a ru.voboost.voice.DUMP_AUDIO --ei seconds 15 --es label front_left
Снятие: scripts\\tools\\pull-audio-dumps.bat

Запуск: python analyze_mic_dumps.py <папка или файлы> [--speech-db 10] [--max-lag 32]

Для каждой записи: шум и уровень речи по каналам, разница микрофонов в речи (dB), задержки между парами
микрофонов (GCC-PHAT, отсчёты 1/16000 с; 1 отсчёт ≈ 2,1 см пути звука), сходство микрофонов с ch4/ch5.
Итог: различаются ли места по громкости (>= 3 dB) и по задержкам (>= 1 отсчёт устойчиво).
"""

import argparse
import itertools
import re
import sys
from pathlib import Path

import numpy as np

RATE = 16000
CHANNELS = 6
MICS = 4
FRAME = 320            # 20 мс — уровни
GCC_WIN = 1024         # 64 мс — задержки
GCC_HOP = 512
SOUND_CM_PER_SAMPLE = 34300 / RATE
SEATS = ["front_left", "front_right", "second_left", "second_right"]
PAIRS = list(itertools.combinations(range(MICS), 2))
LABEL_RE = re.compile(r"raw6ch_\d{8}_\d{6}(?:_(\w+))?\.pcm$")


def load(path: Path) -> np.ndarray:
    data = np.fromfile(path, dtype="<i2")
    data = data[: len(data) // CHANNELS * CHANNELS]
    return data.reshape(-1, CHANNELS).astype(np.float64) / 32768.0


def frame_db(x: np.ndarray) -> np.ndarray:
    """Уровень по кадрам 20 мс, dBFS: (кадры, каналы)"""
    n = len(x) // FRAME
    frames = x[: n * FRAME].reshape(n, FRAME, -1)
    return 10 * np.log10(np.mean(frames ** 2, axis=1) + 1e-12)


def gcc_phat(a: np.ndarray, b: np.ndarray, max_lag: int) -> tuple[float, float]:
    """Задержка b относительно a (отсчёты, с параболической интерполяцией) и острота пика"""
    n = 2 * len(a)
    spec = np.fft.rfft(a, n) * np.conj(np.fft.rfft(b, n))
    spec /= np.abs(spec) + 1e-12
    cc = np.fft.irfft(spec, n)
    cc = np.concatenate((cc[-max_lag:], cc[: max_lag + 1]))
    k = int(np.argmax(cc))
    shift = 0.0
    if 0 < k < len(cc) - 1:
        y0, y1, y2 = cc[k - 1], cc[k], cc[k + 1]
        denom = y0 - 2 * y1 + y2
        if denom != 0:
            shift = 0.5 * (y0 - y2) / denom
    peak = cc[k] / (np.mean(np.abs(cc)) + 1e-12)
    # пик при отрицательном сдвиге — b позже a; наружу: + значит b позже
    return -(k - max_lag + shift), float(peak)


def analyze(path: Path, speech_db: float, max_lag: int, ref_db: float) -> dict:
    x = load(path)
    db = frame_db(x)
    mix = 10 * np.log10(np.mean(10 ** (db[:, :MICS] / 10), axis=1))
    noise_floor = np.percentile(mix, 20)
    speech = mix > noise_floor + speech_db
    quiet = mix <= np.percentile(mix, 30)

    res = {"file": path.name, "seconds": len(x) / RATE, "speech_frames": int(speech.sum()),
           "noise": np.median(db[quiet], axis=0) if quiet.any() else np.full(CHANNELS, np.nan)}
    if speech.sum() >= 5:
        lin = np.mean(10 ** (db[speech, :MICS] / 10), axis=0)
        res["speech"] = 10 * np.log10(lin)
        res["rel"] = res["speech"] - res["speech"].mean()
        # задержки по окнам 64 мс, где почти все кадры — речь
        lags = {p: [] for p in PAIRS}
        for start in range(0, len(x) - GCC_WIN, GCC_HOP):
            f0, f1 = start // FRAME, (start + GCC_WIN) // FRAME
            if speech[f0:f1].mean() < 0.8:
                continue
            seg = x[start: start + GCC_WIN, :MICS] * np.hanning(GCC_WIN)[:, None]
            for i, j in PAIRS:
                lag, peak = gcc_phat(seg[:, i], seg[:, j], max_lag)
                if peak > 4:          # пик заметно выше фона корреляции
                    lags[(i, j)].append(lag)
        res["lags"] = {p: (np.median(v), np.subtract(*np.percentile(v, [75, 25])), len(v)) if v else None
                       for p, v in lags.items()}
    res["ref"] = ref_check(x, db, ref_db)
    return res


def ref_check(x: np.ndarray, db: np.ndarray, threshold_db: float) -> dict:
    """Похожи ли микрофоны на ch4/ch5 (тогда это сигнал динамиков): пик нормированной корреляции и задержка"""
    ref_db = 10 * np.log10(np.mean(10 ** (db[:, MICS:] / 10), axis=1))
    active = ref_db > threshold_db
    out = {"ref_level": float(np.median(db[:, MICS:])), "active_share": float(active.mean())}
    if active.mean() < 0.2:
        return out
    n = min(len(x), RATE * 10)
    ref = x[:n, MICS:].sum(axis=1)
    mic = x[:n, :MICS].mean(axis=1)
    size = 2 * n
    cc = np.fft.irfft(np.fft.rfft(mic, size) * np.conj(np.fft.rfft(ref, size)), size)
    cc /= np.sqrt(np.sum(ref ** 2) * np.sum(mic ** 2)) + 1e-12
    window = cc[: int(0.2 * RATE)]           # микрофон позже опоры на 0..200 мс
    k = int(np.argmax(np.abs(window)))
    out.update(corr=float(abs(window[k])), delay_ms=k * 1000 / RATE)
    return out


def fmt(v, width=7, prec=1):
    return f"{v:{width}.{prec}f}" if v is not None and not np.isnan(v) else " " * (width - 1) + "-"


def report(results: list[tuple[str, dict]]):
    print(f"\n{'метка':<13}{'сек':>6}{'речь':>6}   шум по каналам ch0..ch5, dBFS")
    for label, r in results:
        print(f"{label:<13}{r['seconds']:6.1f}{r['speech_frames'] * FRAME / RATE:6.1f}  "
              + "".join(fmt(v) for v in r["noise"]))

    print("\nРечь: уровень микрофонов относительно их среднего, dB (+ громче)")
    print(f"{'метка':<13}" + "".join(f"{'mic' + str(i):>7}" for i in range(MICS)) + "   громче всех")
    for label, r in results:
        if "rel" in r:
            print(f"{label:<13}" + "".join(fmt(v) for v in r["rel"]) + f"   mic{int(np.argmax(r['rel']))}")

    print("\nЗадержки пар микрофонов в речи, отсчёты (медиана ±межквартиль, окон); + — второй микрофон позже")
    print(f"{'метка':<13}" + "".join(f"{f'{i}-{j}':>16}" for i, j in PAIRS))
    for label, r in results:
        if "lags" not in r:
            continue
        cells = []
        for p in PAIRS:
            v = r["lags"][p]
            cells.append(f"{v[0]:+6.2f}±{v[1]:4.2f}({v[2]:3d})" if v else f"{'-':>16}")
        print(f"{label:<13}" + "".join(f"{c:>16}" for c in cells))

    print("\nОпорные каналы ch4/ch5")
    for label, r in results:
        ref = r["ref"]
        line = f"{label:<13}уровень {ref['ref_level']:6.1f} dBFS, активны {ref['active_share'] * 100:3.0f}% времени"
        if "corr" in ref:
            line += f", сходство с микрофонами {ref['corr']:.2f} при задержке {ref['delay_ms']:.1f} мс"
        print(line)

    seats = [(label, r) for label, r in results if label in SEATS and "rel" in r]
    if len(seats) < 2:
        print("\nДля сравнения мест нужны записи минимум с двух мест (метки " + ", ".join(SEATS) + ")")
        return
    print("\nСравнение мест")
    for (la, ra), (lb, rb) in itertools.combinations(seats, 2):
        level = float(np.max(np.abs(ra["rel"] - rb["rel"])))
        lag_diffs = []
        for p in PAIRS:
            va, vb = ra["lags"].get(p), rb["lags"].get(p)
            if va and vb:
                spread = max(va[1], vb[1], 0.5)
                lag_diffs.append(abs(va[0] - vb[0]) / spread)
        lag = max(lag_diffs) if lag_diffs else 0.0
        verdict = []
        verdict.append("громкость различает" if level >= 3 else "громкость почти равна")
        verdict.append("задержки различают" if lag >= 2 else "задержки не различают")
        print(f"  {la} / {lb}: разница громкости до {level:.1f} dB, задержек до {lag:.1f} разбросов — "
              + ", ".join(verdict))
    print("\n1 отсчёт задержки ≈ {:.1f} см разницы пути звука до микрофонов".format(SOUND_CM_PER_SAMPLE))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("paths", nargs="+", help="папка с дампами или файлы raw6ch_*.pcm")
    ap.add_argument("--speech-db", type=float, default=10, help="речь: громче шума на столько dB")
    ap.add_argument("--max-lag", type=int, default=32, help="поиск задержки ±отсчётов (32 ≈ 69 см)")
    ap.add_argument("--ref-db", type=float, default=-50, help="ch4/ch5 активны (звук в динамиках) выше, dBFS")
    args = ap.parse_args()

    files = []
    for p in map(Path, args.paths):
        files += sorted(p.glob("raw6ch_*.pcm")) if p.is_dir() else [p]
    if not files:
        sys.exit("Нет файлов raw6ch_*.pcm")

    order = {name: i for i, name in enumerate(SEATS + ["silence", "music"])}
    results = []
    for f in files:
        m = LABEL_RE.search(f.name)
        label = (m.group(1) if m else None) or f.stem
        results.append((label, analyze(f, args.speech_db, args.max_lag, args.ref_db)))
    results.sort(key=lambda lr: order.get(lr[0], 99))
    report(results)


if __name__ == "__main__":
    main()
