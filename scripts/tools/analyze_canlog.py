"""
Разбор записи самописца CAN (can_*.log из /storage/emulated/0/Android/data/ru.voboost.voice/files/canlog/).

    adb pull /storage/emulated/0/Android/data/ru.voboost.voice/files/canlog .
    python scripts/tools/analyze_canlog.py canlog/can_20261009_190000.log [--raw 538] [--state ISA_ISLC_STATUS]

Показывает:
  1. сводку сигналов STATE: какие значения принимал каждый и сколько раз менялся;
  2. для сырого кадра (по умолчанию 538 — камера MPC_state 0x21A): какие биты меняются,
     и все изменения во времени — чтобы сопоставить с проеханными знаками/светофорами.
     Биты нумеруются как в CanBusService (IntelByteOrderUtils): номер = байт * 8 + бит (0 — младший).
"""
import argparse
import sys
from collections import Counter, defaultdict


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("log")
    ap.add_argument("--raw", type=int, default=538, help="CAN id сырого кадра (538 = 0x21A MPC_state)")
    ap.add_argument("--state", help="показать изменения одного сигнала во времени")
    args = ap.parse_args()

    states = defaultdict(Counter)
    timeline = []
    raws = []
    for line in open(args.log, encoding="utf-8", errors="replace"):
        parts = line.rstrip("\n").split("\t")
        if len(parts) < 3:
            continue
        t, kind = parts[0], parts[1]
        if kind == "STATE":
            name, value = parts[2], parts[3]
            states[name][value] += 1
            if args.state == name:
                timeline.append((t, value, parts[4] if len(parts) > 4 else ""))
        elif kind == "RAW" and int(parts[2]) == args.raw:
            raws.append((t, [int(b, 16) for b in parts[3].split()], parts[4] if len(parts) > 4 else ""))

    print("=== Сигналы STATE (значение: число изменений)")
    for name in sorted(states):
        values = ", ".join(f"{v}:{n}" for v, n in sorted(states[name].items(), key=lambda kv: int(kv[0])))
        print(f"  {name:45s} {values}")

    if timeline:
        print(f"\n=== {args.state} во времени")
        for t, v, speed in timeline:
            print(f"  {t}  {v:>4}  {speed}")

    if raws:
        bits = len(raws[0][1]) * 8
        changing = [b for b in range(bits)
                    if len({(frame[b // 8] >> (b % 8)) & 1 for _, frame, _ in raws}) > 1]
        print(f"\n=== RAW {args.raw}: {len(raws)} разных кадров, меняются биты: {changing}")
        print("  время          байты                    | изменившиеся биты относительно предыдущего кадра")
        prev = None
        for t, frame, speed in raws:
            diff = []
            if prev:
                diff = [b for b in range(bits) if ((frame[b // 8] ^ prev[b // 8]) >> (b % 8)) & 1]
            print(f"  {t}  {' '.join(f'{x:02x}' for x in frame)}  {speed:10s} | {diff}")
            prev = frame


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
