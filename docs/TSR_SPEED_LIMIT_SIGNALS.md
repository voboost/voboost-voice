# Знаки ограничения скорости: сигналы приборки и путь данных

Дата анализа: 2026-10-18
Источники: MM 6.11.1 firmware (extracted), CanBusService export, канлоги drive_20261018_115720

## 1. Сигнал и его путь

- Сигнал: `mpc_isaSpeedLimit` (PPS-нода: `Cabin/RSFoutputspeedlimit/mpc_isaSpeedLimit`)
- Vehicle property: `Vehicle.ADAS.SpeedLimit`
- Путь: ADAS-камера (MPC) → CAN-шина → QNX (CAN-шлюз) → PPS → приборка
- Android НЕ получает этот сигнал через стандартный CAN-путь:
  - в Android-коде метод `onMPC_REQUEST_Data` определён, но НИКОГДА не вызывается;
  - в CAN-логах отсутствуют кадры, несущие значение ограничения (только скорость авто и MPC-статус).

## 2. Обработка в приборке (pps-connector-config.json)

Обработчик `adas_isa`, тип `gate`:

1. Comparator: `isa_src != 0` — gate открывается, когда знак активен (значение не ноль).
2. Sub-handler (`mapper`) — таблица соответствия «индекс → скорость»:

```
индекс:  0   1   2   3   4   5   6   7   8   9  10  11  12  13  14  15
скорость:0   1   5  10  15  20  25  30  35  40  45  50  55  60  65  70
индекс: 16  17  18  19  20  21  22  23  24  25  26  27
скорость:75  80  85  90  95 100 105 110 115 120 125 130
```

Сырое значение сигнала — ИНДЕКС (0–27) в эту таблицу, а не скорость напрямую.
Примеры: индекс 9 → 40 км/ч, индекс 13 → 60 км/ч.

## 3. Связанные сигналы (qnx_mcu_signals.txt)

| Сигнал | Роль |
|---|---|
| `ADCU_isaSpeedLimit` | значение ограничения (сам сигнал) |
| `TSR_Textinfo` | текстовая информация о знаке |
| `TSR_SysSts` | статус системы TSR |
| `ADCU_ISLCSpdCtlLamp` | лампа управления скоростью ISLC (мигание) |
| `ADCU_OverspdWarning` | предупреждение о превышении скорости (триггер мигания) |
| `ADCU_ISA_ISLC_Sts` | статус ISA/ISLC |
| `ADCU_ISLCStatus` | статус ISLC |
| `cfg_traffic_sign` | конфигурация: включение/отключение распознавания знаков |
| `cfg_isa` | конфигурация: включение/отключение ISA |

## 4. Кадры в Android-коде (для справки)

| CAN ID | Метод | Содержимое |
|---|---|---|
| 0x10D | `onMPC_FucState1` | TSR switch state (on/off), биты 3–4 |
| 0x21A | `onMPC_state` | `mpc_isaOnOffSts` (биты 48–49), lane assist, TJA |
| 0x2FE (766 dec) | `onICMGeneralBeenTravelingMileageStatusData` | скорость автомобиля (9 бит, биты 40–48) |
| 0x395 | `onADCU_Statefeedback` | ISLC status, overspeed warning, speed offset |

Ни один из этих кадров НЕ несёт значение ограничения скорости. Данные идут другим
путём — через PPS напрямую в приборку, минуя Android.

ВАЖНО: в логах идентификатор кадра `766` — это DECIMAL (0x2FE hex), а НЕ `0x766` hex.
Ранее кадр `0x766` hex (1894 dec) рассматривался ошибочно — это другой кадр.

## 5. Мигание при превышении

- Сигнал `ADCU_OverspdWarning` (1 бит) — триггер мигания.
- В Android-коде аналог: `mTSR_WARNNING` (бит 46 в раскладке `onMPC_REQUEST_Data`).
- В логах бит активен в 895 из 7437 кадров (~12%) — эпизоды превышения.

## 6. Битовая раскладка (из DongfengCanBusComponentImpl.java, onMPC_REQUEST_Data)

Определён, но в H97C-варианте не вызывается. Раскладка для справки:

| Сигнал | Биты | Размер |
|---|---|---|
| `mHMA_STATUS` | 2–4 | 3 |
| `mTSR_SPEED_LIMIT` | 7–11 | 5 |
| `mLKS_TORQUE_REQ_STATUS` | 12–13 | 2 |
| `mLANE_LEFT_TRACKING_STS` | 25–26 | 2 |
| `mLANE_RIGHT_TRACKING_STS` | 27–28 | 2 |
| `mLKS_SENSITIVITY` | 29–30 | 2 |
| `mTSR_OPERATING_STATUS` | 34–36 | 3 |
| `mLKS_STATUS` | 37–39 | 3 |
| `mLDW_RDP_LKS_FUNC_ENABLE` | 39–40 | 2 |
| `mTSR_SPEED_LIMIT_UNIT` | 41–42 | 2 |
| `mIACC_STATUS` | 44–46 | 3 |
| `mTSR_WARNNING` | 46 | 1 |
| `mHANDOFF_WARNING` | 47 | 1 |
| `mTSR_SIGN_TYPE` | 55–57 | 3 |

## 7. Доказательства этой сессии (закрытие вопроса)

- **Скорость авто подтверждена корреляцией**: биты 40–48 кадра `766`(dec)=0x2FE совпадают с полем `speed=` лога в 200/200 проверенных паттернов, ноль расхождений. Кадр несёт только скорость авто, не знак.
- **Оverspeed доходит до Android**: в логе WARN-записи `speed_over_limit` (speed=52–70), озвучены. Android получает ФАКТ превышения, но НЕ значение знака.
- **Кадр `538` (0x21A)**: биты 15–47 всегда нули, биты 48–63 — checksum/counter. Значения знака нет.
- **Нативные библиотеки — чистый транспорт**: `libqg_canbus_jni.so` (socket/FIFO/потоки), `libuhab_sys.so` (IPC-мультиплексор), `libqg_hal.so` (аудио/периферия). Ни в одной нет логики протокола, маппингов кадров или sign/TSR/ISA-контента. Решение «что доходит до Android» принимается на стороне гейтвея/QNX.
- **Рекордер пишет все байты** пришедших кадров (дедупликация только неизменённых). Отсутствие знака в логе — подлинное, не артефакт фильтрации.
- **STATE-сигналы идут из других кадров** (каждый парсится отдельно); среди них нет сигнала значения знака — только switch-состояния.

## 8. Что НЕ подтверждено

- Точный CAN-кадр, несущий `mpc_isaSpeedLimit` — определён только на стороне QNX, не в Android-коде.
- Битовая раскладка в этом кадре — нет в доступных файлах.
- Код отображения знака в приборке (scene library `libclusterscene_withoutfaceid.so.0.1`) — бинарный файл, не декомпилирован.

## 9. Путь получения значения знака (через QNX)

Значение знака живёт на QNX-стороне и оттуда доступно. Документ с полным планом:
`MM/6.11.1/firmware/docs/HUD_ADAS_DATA.md` (раздел «Путь 1: доступ к QNX»).

Подтверждено по прошивке (всё на месте):
- `inetd.conf` — ftp/rsh/telnet/ssh включены на QNX; `sshd_config` — `PermitRootLogin yes`, `PermitEmptyPasswords yes`.
- `startup.sh:862` — `common_netdbgservices` при старте.
- `mcudatadump` (`system_la/usr/bin`) — подписчик на `RPCIF_MSG_GAUGE_NOTIFY`/`MCURAWDATA_NOTIFY`, печатает `=====MSG in:<имя>` + `сигнал=значение` (778 сигналов MCU, вкл. `ADCU_isaSpeedLimit`).
- `librpcif.so.0.1` — API подписки (`rpcif_init`, `rpcif_startSession`, `rpcif_subscribe_msg`, ...).
- Python 3.8 + ctypes на QNX; виртуальная сеть Android↔QNX через `devnp-vdevpeer-net.so` (peer `/dev/qvm/la/la_to_host`).

Исполнение (нужен подключённый девайс): из Android определить IP QNX (`adb shell ip addr`, `netstat -tn`, `nc -z` пробы — IP не захардкожен в прошивке), затем telnet/ssh → `mcudatadump` (или подписчик на `librpcif`) → захват потока сигналов → пересылка в ММ. Только чтение, приборку не трогать.

## 10. Ключевые файлы

| Файл | Содержание |
|---|---|
| `MM/6.11.1/firmware/extracted/fs/system_la/usr/etc/pps-connector-config.json` | обработчик `adas_isa`, mapper-таблица, Vehicle.ADAS.SpeedLimit |
| `MM/6.11.1/firmware/docs/qnx_mcu_signals.txt` | полный список MCU-сигналов (778 строк) |
| `MM/6.11.1/firmware/extracted/fs/system_la/etc/linecfg.conf` | `cfg_traffic_sign` (ID 51), `cfg_isa` (ID 52) |
| `MM/6.11.1/firmware/extracted/fs/system_la/etc/hmimgr.conf` | слои/поверхности дисплея приборки |
| `MM/6.11.1/firmware/docs/HUD_ADAS_DATA.md` | план доступа к QNX (telnet/ssh/`mcudatadump`/`librpcif`), цепочка ADAS-данных |
| `MM/6.11.1/firmware/extracted/fs/system_la/usr/bin/mcudatadump` | подписчик на все MCU-сигналы, печатает `сигнал=значение` |
| `MM/6.11.1/firmware/extracted/fs/system_la/lib64/librpcif.so.0.1` | API подписки на QNX-сообщения |
| `MM/6.11.1/firmware/extracted/fs/system_la/etc/inetd.conf` | ftp/rsh/telnet/ssh на QNX |
| `MM/6.11.1/firmware/extracted/fs/system_la/scripts/startup.sh` | запуск net-отладочных сервисов при старте |
| `MM/6.11.1/export/CanBusService-release/.../dongfeng/DongfengCanBusComponentImpl.java` | `onMPC_REQUEST_Data` (раскладка TSR-сигналов) |
| `MM/6.11.1/export/CanBusService-release/.../dongfeng_h97c/DongfengH97CCanBusComponentImpl.java` | dispatch-таблица кадров, `onADCU_Statefeedback` (0x395) |
