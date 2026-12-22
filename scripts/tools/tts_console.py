"""
Прослушивание голоса ассистента на компьютере: пишешь текст — он звучит.

Установка:  python -m pip install "tiny-voca-ru[onnx]" sounddevice
Запуск:     python scripts/tools/tts_console.py   (модель ~20 МБ скачается при первом запуске)

Ударение: буква ё ("стёкла") или плюс перед гласной ("зам+ок").
Исправления из config.json (tts.offline.pronunciation) учитываются.
"""
import json
import re
import sys
import time
from pathlib import Path

import numpy as np
import sounddevice
from tiny_voca_ru import Synthesizer

CONFIG = Path(__file__).resolve().parents[2] / "app/src/main/assets/config.json"
PHRASES = [
    "Включаю подогрев сиденья. Температура 22 градуса.",
    "Открываю бак, можно заправить 35 литров.",
    "Запас хода 340 километров.",
    "Подтверждаете?",
]
HELP = """Команды:
  /voice male|female   голос
  /rate 1.0            скорость
  /pitch 1.0           высота
  /intonation 1.0      живость: 0 — монотонно
  /pause 300           пауза между предложениями, мс
  /demo                типовые фразы ассистента
  /show  /help  /quit"""


def main():
    sys.stdin.reconfigure(encoding=sys.stdin.encoding if sys.stdin.isatty() else "utf-8")
    sys.stdout.reconfigure(encoding="utf-8")
    config = json.loads(CONFIG.read_text(encoding="utf-8"))["tts"]["offline"]
    params = {"voice": config["voice"], "rate": config["rate"], "pitch": config["pitch"],
              "intonation": config["intonation"], "pause": config["sentence_pause_ms"]}
    pronunciation = config["pronunciation"]
    tts = Synthesizer.from_pretrained("egnch/tiny-voca-ru", backend="onnx")

    def play(text):
        text = re.sub("[а-яё+]+", lambda m: pronunciation.get(m[0].lower(), m[0]), text, flags=re.I)
        started = time.perf_counter()
        result = tts.synthesize(text, voice="F" if params["voice"] == "female" else "M", speed=params["rate"],
                                pitch_shift=float(np.log(params["pitch"])), pitch_range=params["intonation"],
                                pause_seconds=params["pause"] / 1000)
        spent = time.perf_counter() - started
        print(f"  {len(result.audio) / result.sample_rate:.1f} с звука за {spent:.2f} с")
        # Тишина в конце, иначе проигрыватель может обрезать последний звук
        silence = np.zeros(int(result.sample_rate * 0.3), dtype=np.float32)
        sounddevice.play(np.concatenate([result.audio, silence]), result.sample_rate)
        sounddevice.wait()

    print(HELP)
    while True:
        try:
            line = input("> ").strip()
        except (EOFError, KeyboardInterrupt):
            break
        command, _, value = line.partition(" ")
        try:
            if command == "/quit":
                break
            elif command == "/help":
                print(HELP)
            elif command == "/show":
                print(" ", params)
            elif command == "/demo":
                for phrase in PHRASES:
                    print(" ", phrase)
                    play(phrase)
            elif command[:1] == "/" and command[1:] in params:
                params[command[1:]] = type(params[command[1:]])(value)
                print(" ", params)
            elif command[:1] == "/":
                print("  неизвестная команда, /help")
            elif line:
                play(line)
        except KeyboardInterrupt:
            sounddevice.stop()
        except ValueError as error:
            print("  ошибка:", error)


if __name__ == "__main__":
    main()
