"""
Прослушивание голосов TTS на компьютере: пишешь текст — он звучит.

Установка:  python -m pip install sherpa-onnx==1.13.2 sounddevice numpy
            (как в приложении; в 2.x голоса Piper не работают)
            python -m pip install "tiny-voca-ru[onnx]"     — для голоса tiny-voca-ru
Запуск:     python scripts/tools/tts_console.py

Голоса ищутся в models/sherpa/ и models/tts-test/ (скачать и распаковать туда):
https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models
tiny-voca-ru: файлы model.onnx и model.json из https://huggingface.co/egnch/tiny-voca-ru/tree/main/onnx

Ударение: tiny-voca-ru понимает плюс перед гласной ("зам+ок"), голоса Piper — нет; помогает буква ё ("стёкла", "ребёнок") или другое слово.
"""
import argparse
import re
import sys
import time
from pathlib import Path

import numpy as np
import sherpa_onnx

ROOT = Path(__file__).resolve().parents[2] / "models"
PHRASES = [
    "Включаю подогрев сиденья. Температура двадцать два градуса.",
    "Открываю бак, можно заправить тридцать пять литров.",
    "Давление в шинах в барах: передние два и четыре, задние два и пять.",
    "Подтверждаете?",
]
HELP = """Команды:
  /voices            список голосов        /voice N        выбрать голос
  /sid N             диктор внутри голоса (tiny-voca-ru: 0 женский, 1 мужской)
  /speed 1.0         скорость              /pause 300      пауза между предложениями, мс
  /silence 0.5       длина пауз внутри предложения (0.2 — как сейчас в машине)
  /noise 0.667       живость интонации     /noisew 0.8     разброс длительностей
  /steps 8           шаги Supertonic: больше — качественнее и медленнее
  /car               вкл/выкл звук «как сейчас в машине» (без пауз между предложениями, частота 24000)
  /demo              типовые фразы ассистента
  /all текст         одна фраза всеми голосами
  /save файл.wav     сохранить последнюю фразу
  /show  /help  /quit"""


def find_voices():
    dirs = {p.parent for base in ("sherpa", "tts-test") for p in (ROOT / base).glob("*/*.onnx")}
    return sorted(dirs, key=lambda d: d.name)


class Voice:
    def __init__(self, path, noise=0.667, noise_w=0.8):
        self.path = path
        self.supertonic = (path / "vector_estimator.int8.onnx").exists()
        if self.supertonic:
            model = sherpa_onnx.OfflineTtsModelConfig(
                supertonic=sherpa_onnx.OfflineTtsSupertonicModelConfig(
                    duration_predictor=str(path / "duration_predictor.int8.onnx"),
                    text_encoder=str(path / "text_encoder.int8.onnx"),
                    vector_estimator=str(path / "vector_estimator.int8.onnx"),
                    vocoder=str(path / "vocoder.int8.onnx"),
                    tts_json=str(path / "tts.json"),
                    unicode_indexer=str(path / "unicode_indexer.bin"),
                    voice_style=str(path / "voice.bin")),
                num_threads=2)
        else:
            model = sherpa_onnx.OfflineTtsModelConfig(
                vits=sherpa_onnx.OfflineTtsVitsModelConfig(
                    model=str(next(path.glob("*.onnx"))),
                    tokens=str(path / "tokens.txt"),
                    data_dir=str(path / "espeak-ng-data"),
                    noise_scale=noise,
                    noise_scale_w=noise_w),
                num_threads=2)
        self.tts = sherpa_onnx.OfflineTts(sherpa_onnx.OfflineTtsConfig(model=model))

    def say(self, text, sid=0, speed=1.0, silence=0.5, steps=8, pause=0):
        config = sherpa_onnx.GenerationConfig()
        config.sid = sid
        config.speed = speed
        config.silence_scale = silence
        config.num_steps = steps
        if self.supertonic:
            config.extra = {"lang": "ru"}
        started = time.perf_counter()
        parts = [p for p in re.split(r"(?<=[.!?…])\s+", text) if p] if pause else [text]
        chunks = []
        for part in parts:
            audio = self.tts.generate(part, config)
            if chunks:
                chunks.append(np.zeros(audio.sample_rate * pause // 1000, dtype=np.float32))
            chunks.append(np.array(audio.samples, dtype=np.float32))
        return np.concatenate(chunks), audio.sample_rate, time.perf_counter() - started


class TinyVoca:
    """tiny-voca-ru: сеть без sherpa, текст готовит пакет автора."""

    def __init__(self, path):
        import onnxruntime
        from tiny_voca_ru.infer import OnnxSynthesizer
        self.tts = OnnxSynthesizer(path / "model.onnx")
        # Два потока, как у остальных голосов: иначе скорость не сравнить
        options = onnxruntime.SessionOptions()
        options.intra_op_num_threads = 2
        self.tts.session = onnxruntime.InferenceSession(
            str(path / "model.onnx"), options, providers=["CPUExecutionProvider"])

    def say(self, text, sid=0, speed=1.0, silence=0.5, steps=8, pause=0):
        started = time.perf_counter()
        result = self.tts.synthesize(text, voice=sid, speed=speed, pause_seconds=pause / 1000)
        return result.audio, result.sample_rate, time.perf_counter() - started


def main():
    sys.stdin.reconfigure(encoding=sys.stdin.encoding if sys.stdin.isatty() else "utf-8")
    sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--voice", default="irina-medium", help="часть имени папки голоса")
    args = parser.parse_args()

    voices = find_voices()
    if not voices:
        sys.exit(f"Голоса не найдены в {ROOT}")
    import sounddevice

    params = {"sid": 0, "speed": 1.0, "silence": 0.5, "pause": 300, "noise": 0.667, "noisew": 0.8, "steps": 8}
    loaded = {}
    car = False
    last = None
    current = next((v for v in voices if v.name.endswith(args.voice)), None) \
        or next((v for v in voices if args.voice in v.name), voices[0])

    def get(path):
        key = (path, params["noise"], params["noisew"])
        if key not in loaded:
            loaded[key] = TinyVoca(path) if path.name == "tiny-voca-ru" \
                else Voice(path, params["noise"], params["noisew"])
        return loaded[key]

    def play(path, text):
        nonlocal last
        silence = 0.2 if car else params["silence"]
        samples, rate, spent = get(path).say(text, params["sid"], params["speed"], silence, params["steps"],
                                             0 if car else params["pause"])
        if not len(samples):
            print("  пустой звук")
            return
        rate = 24000 if car else rate
        print(f"  {path.name}: {len(samples) / rate:.1f} с звука за {spent:.2f} с")
        last = (samples, rate)
        # Тишина в конце, иначе проигрыватель может обрезать последний звук
        sounddevice.play(np.concatenate([samples, np.zeros(int(rate * 0.3), dtype=np.float32)]), rate)
        sounddevice.wait()

    def show_voices():
        for i, path in enumerate(voices, 1):
            print(f" {'*' if path == current else ' '}{i}. {path.name}")

    print(HELP)
    show_voices()
    while True:
        try:
            line = input("> ").strip()
        except (EOFError, KeyboardInterrupt):
            break
        if not line:
            continue
        command, _, value = line.partition(" ")
        try:
            if command == "/quit":
                break
            elif command == "/help":
                print(HELP)
            elif command == "/voices":
                show_voices()
            elif command == "/voice":
                current = voices[int(value) - 1]
                print(" ", current.name)
            elif command == "/car":
                car = not car
                print("  как в машине:", "да" if car else "нет")
            elif command == "/show":
                print(" ", current.name, params, "car" if car else "")
            elif command == "/demo":
                for phrase in PHRASES:
                    print(" ", phrase)
                    play(current, phrase)
            elif command == "/all":
                for path in voices:
                    play(path, value)
            elif command == "/save":
                if last is None:
                    print("  сначала произнеси что-нибудь")
                else:
                    sherpa_onnx.write_wave(value, last[0].tolist(), last[1])
                    print("  сохранено:", value)
            elif command[1:] in params and command[0] == "/":
                params[command[1:]] = type(params[command[1:]])(value)
                print(" ", params)
            elif command[0] == "/":
                print("  неизвестная команда, /help")
            else:
                play(current, line)
        except KeyboardInterrupt:
            sounddevice.stop()
        except (ValueError, IndexError) as error:
            print("  ошибка:", error)


if __name__ == "__main__":
    main()
