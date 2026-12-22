# Находки в прошивке Voyah (FW 6.11.1)

**Дата:** 2026-10-09
**Источники:** декомпилированные приложения `D:\Projects\Android\MM\6.11.1\export`, дамп ФС `D:\Projects\Android\MM\6.11.1\system_extracted`
**Статус:** результаты статического анализа. Пункты с пометкой ⚠ требуют проверки на машине.

---

## 1. Протокол CAN: машина работает по H97C

CanBusService выбирает реализацию протокола по внутреннему типу машины (`VehicleHelper.getVehicleTypeID()`), а не по модели:

| Тип | Реализация | Модели |
|---|---|---|
| 101 | `dongfeng_h56/DongfengH56CanBusComponentImpl` | Free (H56) |
| 143, 14301–14303 | `dongfeng_h56b/DongfengH56BCanBusComponentImpl` | Free H56Y/H56X/H56Z PHEV |
| 134, 13401, 13402 | `dongfeng_h97c/DongfengH97CCanBusComponentImpl` | Dreamer (H97) |

**Наша машина (Voyah Free 2024+) работает по H97C.** Доказательство: режим мойки (`CAR_CLEANING_MODE_SWITCH = 1`) работает, а кодирует его только H97C.
⚠ Подтвердить: `adb logcat -d | findstr mCarType` (ожидается 134 / 13401 / 13402).

**Правила работы с сигналами:**
- Сверять сигналы с `protocol/dongfeng_h97c/DongfengH97CCanBusComponentImpl.java` и штатным голосовым кодом `VehicleAir-release-signed/.../vehiclebase/model97/voice/`.
- У одного сигнала бывает несколько псевдонимов в `DFVehicleState` (`IHBC_SWITCH = VehicleState.IHBCFunction`, `LOW_BEAM_SWITCH = VehicleState.LOW_BEAM`…). Искать нужно по всем псевдонимам.
- `setVehicleSceneMode()` — заглушка во **всех** реализациях (возвращает 0).
- Команды, которые работали в исходной версии приложения, не менять без проверки на машине: практика важнее статического анализа.

### Особенности H97C

| Что | Как на самом деле |
|---|---|
| Окна | Поле 3 бита: 1 закрыть, 3 открыть, 5 стоп, 6 проветривание. Старые 51/97 = те же 3/1 (`& 7`) |
| Режимы фар | Кнопки (значение 1): `AUTO_LAMP_SWITCH`, `LOW_BEAM`, `POSITION_LAMP_SWITCH`, `OUT_LAMP_OFF`. Текущий режим в `LAMP_SWITCH_POSITION_FB`: 0 авто, 1 ближний, 2 габариты, 3 выкл |
| Автодальний | `IHBC_SWITCH` (`IHBCFunction`): 1 вкл, 2 выкл |
| Задний противотуманный | Кнопка: `REAR_FOG_LIGHT = 1` в обе стороны; состояние в `LightStatus.getFogRear()` |
| Синхронизация климата | **Инвертирована**: `getAirDUALStatus() != 0` — зоны раздельные. Включить синхронизацию — нажать при DUAL ≠ 0 |
| Ионизатор | `AC_ION_SWITCH` только читается; очистка воздуха — кнопка `AC_AIR_CLEANER` (`getAcAirCleanerMode`) |
| Ароматизатор | `FCM_SW_REQ`: кодировщик делает `state − 1`, отправлять 2 вкл / 1 выкл |
| Обогрев заднего стекла | `AC_REAR_DEFROST_SWITCH`: H97C сам перекодирует 1→2, 0→1 |
| Температура | ×10 (`state / 10.0f`), диапазон 15.5–30.5 с шагом 0.5 |
| Нет в H97C | `READ_LAMP_*` (лампы для чтения), вентиляция и массаж задних сидений |

---

## 2. Сигналы для голосовых предупреждений (H97C)

Смысл значений взят из `DFVehicleState` и штатных потребителей (VehicleAir `model97/voice/adas/ADASManager`, SoulMate).

| Сигнал | Откуда | Значения |
|---|---|---|
| `MRR_ACC_MODE` | 0x219, биты 45–47 | 0 OFF, 1 PASSIVE, 2 STANDBY, **3 ACTIVE**, 4 OVERRIDE (газ водителя), 5 BRAKE_ONLY, 7 FAILURE. Штатно «включён» = 3/4/5/6 |
| `VOICE_ACC_SPEED` | 0x36F, байт 1 | установленная скорость круиза, км/ч |
| `ICA_STATUS` | 0x395, биты 12–14 | 0 OFF, 1 PASSIVE, 2 STANDBY, 3 активен по полосе, 4 активен за машиной, 5 только продольно, 6 ERROR, **7 MRC (возьмите управление)** |
| `ISA_ISLC_STATUS` | 0x395, биты 0–3 | 8 = FAILURE (остальные не расшифрованы; ⚠ 7 = превышение — наблюдение) |
| `DMS_WEARY_LEVEL_STS` | 0x3A9, биты 32–34 | 0 норма, 1/2/3 уровень усталости. Штатно повтор 10 / 3 / 1 мин |
| `DMS_DISTRACT_LEVEL_STS` | 0x3A9, биты 38–39 | 0 норма, 1 короткое, 2 длительное отвлечение |
| `DMS_DRV_BEHIVE_MON` | 0x3A9, биты 35–37 | 0 выкл, 1 норма, 2 телефон, 3 курение |
| `DMS_STATUS` | 0x3A9, биты 24–26 | 4 = FAILURE |
| `FRONT_MRR_SYSTEM_ERROR_STATUS` | 0x204, бит 4 | 1 = ошибка (и при пропавшем кадре — нужна задержка) |
| `MPC_LASSTS` | 0x21A, биты 10–12 | 1 выкл, 2 standby, 3 активен, 4 ошибка, **5 камера закрыта** |
| `acu_driverSeatBeltSts` / `acu_passengerSeatBeltSts` | 0x380 | 1 пристёгнут, 0 нет (⚠ проверить полярность) |
| `DoorStatus` | 0x2A1 | 1 открыто: капот, 4 двери |
| `VEHICLE_TUNK_FEEDBACK_STATUS` | POT_state | 0 открыт, 1 закрыт, 2 открывается, 3 закрывается, 4 остановлен |
| `TPMSInfo` | 0x411 / 0x421 | только давление (байт × 0.1, бар). Статусы и температура **не заполняются** |
| `Odometer.mCanTravelMileage` | — | запас хода, км; 2047 = нет данных |
| `ICM_ROAREMIND` | 0x3A9, биты 41–43 | 1 человек, 2 кошелёк, 3 животное в салоне |
| `POWER_SYSTEM_SMART_REMIND` | 0x330 | 9 = низкий заряд, мощность ограничена |
| `VCU_LONGTIME_START_WARN` | 0x301, бит 59 | 1 = генератор запускается на обслуживание |
| `DOW_STATE` / `RCW_STATE` | 0x2FB | 4 = ошибка (остальное ⚠ не расшифровано) |

**Это настройки, а не события:** `FVSR_WARNING`, `LDW_WARNING_TYPE`, `ISA_ISLC_MODE`, `GLA_SWITCH`, `GLA_LIGHT_CHANGE_SWITCH`.

Правила предупреждений — `config.json` → `"warnings"` (модуль `services/warnings`).

---

## 3. Знак ограничения скорости и светофоры

- **H97C не разбирает значение знака** (`TSR_SPEED_LIMIT`, `TSR_SIGN_TYPE`). Это делает только старая общая реализация `dongfeng` (`onMPC_REQUEST_Data`: лимит — биты 7–11, единицы 41–42, тип знака 55–57). Приборка получает знак от камеры напрямую.
- **Светофоры не передаются**: `GLA_*` — только включатели функции.
- **Зацепка:** CanBusService пересылает подписчикам (`onCanRawDataChanged`) два сырых кадра:
  - **538 = 0x21A `MPC_state`** — кадр фронтальной камеры. H97C читает только биты 4–14 (полоса), **биты 15–63 никто не разбирает**: там может быть знак или светофор;
  - **766 = 0x2FE** — точная скорость (её использует навигация Baidu).
- `ANP_VOICE_RMD` / `ANP_TXT_INFO` (0x308) — номера голосовых напоминаний ADAS, в прошивке не расшифрованы.
- **Метод исследования:** самописец `CanEventRecorder` + `scripts/tools/analyze_canlog.py` — сопоставить меняющиеся биты кадра 538 с проеханными знаками и светофорами.

```
adb shell am broadcast -a ru.voboost.voice.CAN_RECORD --ez on true
adb shell am broadcast -a ru.voboost.voice.CAN_RECORD --ez on false
adb pull /storage/emulated/0/Android/data/ru.voboost.voice/files/canlog .
python scripts/tools/analyze_canlog.py canlog/can_<время>.log --raw 538
```

---

## 4. Приборка (instrument cluster)

### Архитектура
- `ro.qg.presentation=VirtualDisplay` → весь обмен идёт через системное приложение **`com.qinggan.cluster`** (InstrumentClusterService, priv-app, uid system). APK: `system_extracted\system\priv-app\InstrumentClusterService-release\` (декомпилирован, см. ниже).
- Транспорт: `libqg_cluster.so`, TCP-клиент по внутреннему Ethernet: `172.16.100.22`, `172.16.104.41`, `172.20.100.21` (выбор по `ro.build.product_3rdparty`, у нас `f6802h`). Приборка — отдельная ОС или ECU.
- Графика: внутри сервиса AOSP-подобный `ClusterActivity` с виртуальными дисплеями `Cluster-Navi-Display`, `Cluster-NaviAR-Display`, `Cluster-Media-Display`…

### API для приложений
Клиент `com.qinggan.cluster.InstrumentClusterManager` (копия в `export\Setting-release-signed\...\com\qinggan\cluster\`), AIDL `IInstrumentClusterManagerService`, bind action `com.qinggan.cluster.InstrumentClusterService`:

| Метод | Назначение |
|---|---|
| `updateNaviInfo(NaviInfo)` | стрелка (`tbtIconId`), расстояние, улица, остаток пути и времени, кольцо |
| `updateNaviLaneInfo(bool, Bundle)` | полосы |
| `startActivity(intent)` + `syncReadyState` / `notifyReadyToShow` / `requestPresentation` | показать Android-активность на приборке |
| `sendLanguageState(name, 3)` | язык приборки (ответ `ClusterState.SEND_LANGUAGE`: 5 ok, 6 ошибка) |
| `updateMediaSrcInfo`, `updatePhoneInfo`, `updateCallListInfo` | карточки медиа и телефона |
| `syncMenuCardInfo` | карточки меню (`NAVI_CARD`, `MEDIA_CARD`…) |

**⛔ Никогда не вызывать:** `switchToRecoveryMode`, `restoreFactory`, `requestExtractLog`.

### Карта на приборке
- Штатно: активность Baidu `com.baidu.naviauto.instrument.InstrumentClusterActivity` (`allowEmbedded="true"`, категория `qg.car.cluster.NAVI_FULL`). Сервис запускает её на виртуальном дисплее приборки (`FlavorCustomIntegrationManager.java:437`). Видеопотока нет — приборка показывает обычный Android-экран.
- Для Яндекс/Google: своё приложение-обёртка с картой (Yandex MapKit / Google Maps SDK), оформленное так же. ⚠ Риски: список разрешённых пакетов в сервисе (`com.baidu.naviauto`, `com.pateonavi.naviapp`), возможна нужна установка как системного приложения.
- Есть системный `TurnByTurnInfoService` (SystemService, action `android.intent.action.START_TURNBYTURN_SERVICE`, без разрешений) и события QGBus `Navi/NaviInfo` — но на приборку Voyah они, похоже, не идут.

### Сервис приборки изнутри (декомпилирован `InstrumentClusterService-release.apk`)
- Сервис **exported без разрешений**. `updateMediaSrcInfo`, `updateNaviInfo`, `updateNaviLaneInfo`, `startClusterActivity`, `requestPresentation`, `notifyReadyToShow` **не проверяют пакет** вызывающего.
- Белый список (`getAppName(Binder.getCallingPid())`) влияет только на «готовность» при `registerCallback`: NAVI — `com.baidu.naviauto`, `com.pateonavi.naviapp`, `com.nng.igo.primong`, `com.pateo.presentationtest`; MEDIA — `com.qinggan.instrumentcard` (в прошивке **нет**); REST/CAMP/UI_SHOW — штатные режимы. Готовность уходит на приборку только при входе в аккаунт (`isUserLogin`).
- `MediaSrcInfo` — только текст (тип источника, песня, исполнитель, альбом, состояние); **поля для обложки нет**.
- Медиа-окно: виртуальный дисплей `Cluster-Media-Display` (категория `qg.car.cluster.MEDIA`). Приборка просит открыть или закрыть его командой сокета 0x81 → `setPresentationState(MEDIA_SMALL, 1/2)`. Приложение запускает активность через `startClusterActivity` и отвечает `notifyReadyToShow(MEDIA_SMALL)` — так же Baidu делает с `NAVI_FULL`.
- Реализовано: приложение `D:\Projects\Android\voboost-cluster-media` и Frida-агент `voboost-script/agents/cluster-media-mod.js` (не проверено на машине).

### Стрелки манёвров (`tbtIconId`)
- `NaviInfo.tbtIconId` — **сырой код манёвра Baidu (turn kind)**. ГУ передаёт его на приборку как 16-битное число без преобразования (кадр 0x68: иконка, расстояние, единица, улица поворота — `VoyahInstrumentClusterInfoSync.handleNaviMsg`). Иконки рисует сама приборка.
- Источник таблицы: `dueros` `RouteGuideParams.gTurnKind` / `gTurnTypeDesc` и `ResourceProvider.gTurnIconID`. 109 кодов (0–97, 100, 101, 102, 150–155, 500, 501). Основные: 1 прямо, 2 плавно направо, 3 направо, 4 резко направо, 5 разворот, 6 резко налево, 7 налево, 8 плавно налево, 11/12 левее/правее, 24 финиш, 25–28 промежуточные точки, 31 платный пункт, 90–97 кольцо (прямо, плавно направо, направо, резко направо, разворот, резко налево, налево, плавно налево).
- Полная таблица с иконками: [`baidu_turn_kinds.html`](baidu_turn_kinds.html), данные: [`baidu_turn_kinds.json`](baidu_turn_kinds.json).
- `SystemPolicy` `InfoSyncSource.getTurnByTurnIconInfo` сводит те же коды к упрощённому enum `TurnByTurnIconInfo` для пути через CAN, но местами расходится с Baidu (например, 101 → TUNNEL). Для приборки важен сырой код.
- Остальные поля `NaviInfo` для приборки: `nextDistance` (м, сервис сам форматирует «м/км»), `turnRoadName`, `currentRoadName`, `guideState` (`ROAM` — без маршрута, показывается только текущая улица).

### Язык приборки
- **Русский поддерживается**: 24 языка, `ru → "russian"` (`LanguageMapKt.java`).
- Тексты приходят **файлом** `cluster_lang.zip` с головного устройства: импорт языкового пакета с USB в Настройках (`MultiLanguageImportActivity`, файл `Res*--<md5>.zip` с `values.json`, `cluster_lang.zip`, `HTMLResources.zip`, оверлеи APK; только на P). Передаёт `IpkUpdateService` `FileTransferService` чанками по 1 МБ.
- Формат `cluster_lang.zip` неизвестен — реальный источник: официальный RU/EU языковой пакет Voyah.

### HUD
- Штатного HUD нет (`NAVI_AR` — AR-карта на приборке).
- Свой HUD на Raspberry Pi реален без вмешательства в машину: данные (скорость, ADAS-предупреждения из CAN, манёвры из уведомлений навигатора) отдаёт наше приложение по Wi-Fi / USB.

### Проверить на машине (только чтение)
```
adb shell getprop | findstr /i "qg. presentation cluster icm product"
adb shell dumpsys display | findstr /i "Display Id name= uniqueId PRESENTATION virtual"
adb shell dumpsys package com.qinggan.cluster | findstr /i "exported permission Service"
adb shell service list | findstr /i cluster
```
Если дисплей приборки виден в `dumpsys display`: `adb shell am start --display <id> -n com.android.settings/.Settings` — проверка вывода любого экрана на приборку.

---

## 5. Микрофоны и зона говорящего

- Штатный ассистент — **iFlytek** (`ro.qg.voice_vendor=iflytek`), код в `QGSpeechService` (полная декомпиляция в кэше jadx).
- Запись: `libSpeechRecord4Mic.so` (`/system/lib64`) — обёртка над OpenSL ES. **6 каналов, 16 кГц, 16 бит**: 4 микрофона (1 водитель, 2 пассажир, 3 задний левый, 4 задний правый) + 2 опорных для AEC.
- JNI: только `registerRecordListener`, `unRegisterRecordListener`, `startAudioRecord`, `stopAudioRecord`. **`setChannelNum` не зарегистрирован** — вызов падает.
- Библиотеки нет в `public.libraries.txt` → обычное приложение её из `/system` не загрузит; копия лежит в нашем `jniLibs`.
- Зона в штатной системе: iFlytek SE (`libissse.so`) делит звук на 4 луча, движок активации (`libissmvw.so`) отдаёт `"Direction": 1..4`. Нужны лицензия (`/data/iflytek/lesl_demo.v2c`) и модели `/resc/...`.
- Наш подход: зона по громкости микрофонов (`EnergyZoneDetector`); дамп для калибровки — `adb shell am broadcast -a ru.voboost.voice.DUMP_AUDIO --ei seconds 20`.

---

## 6. Прочее полезное

- **Хранилище приложения:** `/storage/emulated/0/Android/data/ru.voboost.voice/files/` (не `/storage/emulated/0/voboost/`).
- **Smart-режимы** штатно запускаются intent `com.qinggan.app.vehiclesetting.SELECT_MODE` (`MODE_NAME`: «呵护宝宝», «party», имя пользовательской сцены), режим отдыха — activity `com.qinggan.app.REST_MODE`. Сервис `switch.DRIVE_MODE` не экспортирован.
- **Bundle-отправка:** `setVehicleAndAirConditionBundleState(air, vehicle)`, ключи — имена enum.
- **Штатный ответ голоса H97** на лампы для чтения, ручной дальний и т.п. — «не поддерживается».
- **Внутренняя сеть:** gRPC восприятия ADAS Baidu `172.16.104.90:50001` (`assets/navi/navicfg.json`).
