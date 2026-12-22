"""
Патч штатной libSpeechRecord4Mic.so (soname libSpeechRecord.so) из QGSpeechService для работы в нашем приложении.

1. Пресет записи (необязательный аргумент, по умолчанию штатный 3 = VOICE_RECOGNITION).
   libwilhelm прошивки H97C отображает пресеты в источники: 0/1 -> DEFAULT, 2 -> CAMCORDER,
   3 -> AUDIO_SOURCE_HOTWORD (1999), 4 -> VOICE_COMMUNICATION, 5 -> UNPROCESSED.
   Все 4 микрофона + 2 опорных канала HAL отдаёт только для HOTWORD, а он требует привилегированного
   CAPTURE_AUDIO_HOTWORD (приложение должно быть privileged: см. scripts/install/stub).
   Без разрешения getInputForAttr возвращает BAD_VALUE (-22). С пресетом 1 (MIC) запись открывается
   без привилегий, но живой только один микрофон (канал 2).

2. AudioRecorder_startRecord() при ошибке OpenSL ES (create / android config / realize /
   buffer queue / record itf / register callback) пишет лог и продолжает с NULL-интерфейсами -> SIGSEGV.
   Все эти обработчики перенаправлены в общий блок: выставить флаг «запущено», вызвать
   AudioRecorder_stopRecord() (освобождает объекты OpenSL и сбрасывает флаг) и выйти.

Использование: python patch_speech_record.py <путь к .so> [пресет]   (повторный запуск безопасен)
"""
import struct
import sys

TEXT_DELTA = 0x0        # .text: vaddr == file offset
DATA_DELTA = 0x10000    # .data: vaddr 0x51000 -> file offset 0x41000

STOP_RECORD = 0x72C0
START_EPILOGUE = 0x6E84  # проверка канарейки и ret в AudioRecorder_startRecord
FAIL_BLOCK = 0x7274      # был обработчик "realize recorder error"


def b(pc, target, link=False):
    return (0x94000000 if link else 0x14000000) | (((target - pc) >> 2) & 0x3FFFFFF)


# Общий блок отказа (6 инструкций на месте обработчика realize error)
FAIL_CODE = [
    0x91028280,                         # add  x0, x20, #0xa0   (x20 = страница 0x51000, состояние рекордера)
    0x52800021,                         # mov  w1, #1
    0x39008001,                         # strb w1, [x0, #0x20]  (флаг «запущено», иначе stopRecord ничего не делает)
    b(FAIL_BLOCK + 12, STOP_RECORD, link=True),  # bl AudioRecorder_stopRecord
    b(FAIL_BLOCK + 16, START_EPILOGUE),           # b  эпилог startRecord
    0xD503201F,                         # nop
]

# (адрес, исходная инструкция) -> новая: хвостовые переходы обработчиков ошибок
TEXT_PATCHES = [
    (0x72B8, b(0x72B8, 0x706C), b(0x72B8, FAIL_BLOCK)),  # create audio record error
    (0x72A0, b(0x72A0, 0x7090), b(0x72A0, FAIL_BLOCK)),  # get android config error
    (0x7270, b(0x7270, 0x70FC), b(0x7270, FAIL_BLOCK)),  # get buffer queue error
    (0x7258, b(0x7258, 0x7128), b(0x7258, FAIL_BLOCK)),  # get record interface error
    (0x7240, b(0x7240, 0x717C), b(0x7240, FAIL_BLOCK)),  # register callback error
]

PRESET_ADDR = 0x51008
PRESET_DEFAULT = 3
VALID_PRESETS = range(0, 6)


def read_u32(buf, off):
    return struct.unpack_from("<I", buf, off)[0]


def write_u32(buf, off, value):
    struct.pack_into("<I", buf, off, value)


def main(path, preset=PRESET_DEFAULT):
    buf = bytearray(open(path, "rb").read())

    off = PRESET_ADDR - DATA_DELTA
    cur = read_u32(buf, off)
    if cur not in VALID_PRESETS:
        sys.exit(f"preset: unexpected value {cur}")
    write_u32(buf, off, preset)

    for addr, old, new in TEXT_PATCHES:
        cur = read_u32(buf, addr - TEXT_DELTA)
        if cur not in (old, new):
            sys.exit(f"0x{addr:x}: unexpected instruction 0x{cur:08x}")
        write_u32(buf, addr - TEXT_DELTA, new)

    orig_fail_first = 0xD0000182  # adrp x2, 0x39000 — начало исходного обработчика realize error
    cur = read_u32(buf, FAIL_BLOCK - TEXT_DELTA)
    if cur not in (orig_fail_first, FAIL_CODE[0]):
        sys.exit(f"0x{FAIL_BLOCK:x}: unexpected instruction 0x{cur:08x}")
    for i, insn in enumerate(FAIL_CODE):
        write_u32(buf, FAIL_BLOCK - TEXT_DELTA + i * 4, insn)

    open(path, "wb").write(buf)
    print(f"patched {path}")


if __name__ == "__main__":
    main(sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else PRESET_DEFAULT)
