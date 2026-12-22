package ru.voboost.voice.executor.handlers.config

import android.content.Context
import ru.voboost.voice.executor.handlers.config.actions.AcAdjustAction
import ru.voboost.voice.executor.handlers.config.actions.AcStateAction
import ru.voboost.voice.executor.handlers.config.actions.AcToggleAction
import ru.voboost.voice.executor.handlers.config.actions.BundleAction
import ru.voboost.voice.executor.handlers.config.actions.CommandAction
import ru.voboost.voice.executor.handlers.config.actions.HaQueryAction
import ru.voboost.voice.executor.handlers.config.actions.HaServiceAction
import ru.voboost.voice.executor.handlers.config.actions.IntentAction
import ru.voboost.voice.executor.handlers.config.actions.LaunchAppAction
import ru.voboost.voice.executor.handlers.config.actions.MediaKeyAction
import ru.voboost.voice.executor.handlers.config.actions.MediaPlayAction
import ru.voboost.voice.executor.handlers.config.actions.QgbusAction
import ru.voboost.voice.executor.handlers.config.actions.QueryAction
import ru.voboost.voice.executor.handlers.config.actions.SayAction
import ru.voboost.voice.executor.handlers.config.actions.SequenceAction
import ru.voboost.voice.executor.handlers.config.actions.VehicleStateAction
import ru.voboost.voice.executor.handlers.config.actions.VehicleToggleAction
import ru.voboost.voice.executor.handlers.config.query.createQuerySources
import ru.voboost.voice.services.canbus.CanBusServiceManager
import ru.voboost.voice.services.homeassistant.HomeAssistantClient
import ru.voboost.voice.services.qgbus.QGBusServiceManager

/** Все типы действий config.json. Новый тип — новый [IActionHandler] в этом списке. */
fun createActionHandlers(context: Context,
                         canBusManager: CanBusServiceManager,
                         qgbusManager: QGBusServiceManager,
                         homeAssistant: HomeAssistantClient,
                         mediaPlayback: MediaPlayback,
                         commandRunner: (String, String, Map<String, String>) -> Boolean): List<IActionHandler> = listOf(
    CommandAction(commandRunner),
    VehicleStateAction(canBusManager),
    VehicleToggleAction(canBusManager),
    AcStateAction(canBusManager),
    AcToggleAction(canBusManager),
    AcAdjustAction(canBusManager),
    BundleAction(canBusManager),
    IntentAction(context),
    LaunchAppAction(context),
    QgbusAction(context.packageName, qgbusManager),
    MediaKeyAction(mediaPlayback),
    MediaPlayAction(mediaPlayback),
    QueryAction(createQuerySources(canBusManager)),
    HaQueryAction(homeAssistant),
    HaServiceAction(homeAssistant),
    SequenceAction(),
    SayAction())
