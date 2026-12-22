"""
Проверка поля "action" команд в config.json:
имена VehicleState / AirConditionState и геттеры AirCondition должны существовать.

Запуск из корня проекта:
    python scripts/tools/validate_config_actions.py [путь/к/config.json]
"""
import json
import re
import sys

SRC = 'app/src/main/java/com/qinggan/canbus/'
AC_TYPES = ('ac_state', 'ac_toggle', 'ac_adjust')


def enum_names(file_name):
    text = open(SRC + file_name, encoding='utf-8').read()
    return set(re.findall(r'^\s{4}(\w+)\(', text, re.M))


def main():
    config_path = sys.argv[1] if len(sys.argv) > 1 else 'app/src/main/assets/config.json'
    vehicle_states = enum_names('VehicleState.java')
    ac_states = enum_names('AirConditionState.java')
    getters = set(re.findall(r'public \w+ (get\w+)\(\)', open(SRC + 'AirCondition.java', encoding='utf-8').read()))
    light_getters = set(re.findall(r'public \w+ (get\w+)\(\)', open(SRC + 'LightStatus.java', encoding='utf-8').read()))
    config = json.load(open(config_path, encoding='utf-8'))
    errors = []

    def check(action, where):
        state = action.get('state')
        if state:
            known = ac_states if action.get('type') in AC_TYPES else vehicle_states
            if state not in known:
                errors.append(f'{where}: unknown state {state}')
        status = action.get('status')
        if status and action.get('type') == 'vehicle_toggle':
            if action.get('status_source') == 'light_status':
                if status not in light_getters:
                    errors.append(f'{where}: unknown LightStatus getter {status}')
            elif status not in vehicle_states:
                errors.append(f'{where}: unknown VehicleState {status}')
        elif status and status not in getters:
            errors.append(f'{where}: unknown AirCondition getter {status}')
        errors.extend(f'{where}: unknown VehicleState {k}' for k in action.get('vehicle') or {} if k not in vehicle_states)
        errors.extend(f'{where}: unknown AirConditionState {k}' for k in action.get('air') or {} if k not in ac_states)
        for zone, override in (action.get('zones') or {}).items():
            merged = {k: v for k, v in action.items() if k != 'zones'}
            merged.update(override)
            check(merged, f'{where}[{zone}]')
        for i, step in enumerate(action.get('steps') or []):
            check(step, f'{where}.steps[{i}]')

    actions = 0
    for command in config['commands']:
        if 'action' in command:
            actions += 1
            check(command['action'], command['id'])

    print(f'commands: {len(config["commands"])}, actions: {actions}')
    for error in errors:
        print('ERROR', error)
    sys.exit(1 if errors else 0)


if __name__ == '__main__':
    main()
