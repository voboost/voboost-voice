#!/usr/bin/env python3
"""
Парсер кадров 0x766 из CAN логов voboost-voice.

Формат кадра (QNX -> Android):
  byte0: тип события (d8 = speed_over_limit, 9c = current_speed)
  byte1: 0x12
  byte2: 0x05
  byte3: 0x00
  byte4: идентификатор (22 для speed_over_limit, 20 для current_speed)
  byte5: скорость со знака (км/ч)
  byte6: 0x0c
  byte7: 0x00

Примеры:
  d8 12 05 00 22 2b 0c 00 -> speed_over_limit, скорость=43 км/ч
  9c 12 05 00 20 27 0c 00 -> current_speed, скорость=39 км/ч
"""

import json
from pathlib import Path
from typing import List, Dict, Any


def parse_can_766_khz(log_path: str) -> List[Dict[str, Any]]:
    """
    Парсит лог CAN и извлекает кадры 0x766.
    
    Возвращает список событий с полями:
      - timestamp
      - event_type: 'speed_over_limit' или 'current_speed'
      - speed: скорость в км/ч (со знака для over_limit, текущая для current)
    """
    events = []
    
    with open(log_path, 'r', encoding='utf-8') as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            
            parts = line.split('\t')
            if len(parts) < 4:
                continue
            
            timestamp = parts[0]
            msg_type = parts[1]
            
            # Ищем RAW кадр 766
            if msg_type == 'RAW' and parts[2].strip() == '766':
                hex_bytes_str = parts[3].strip()
                hex_bytes = [b.strip() for b in hex_bytes_str.split()]
                
                if len(hex_bytes) >= 6:
                    try:
                        byte0 = int(hex_bytes[0], 16)
                        byte4 = int(hex_bytes[4], 16)
                        byte5 = int(hex_bytes[5], 16)
                        
                        event_type = None
                        
                        # d8 12 05 00 22 XX 0c 00 -> speed_over_limit
                        if byte0 == 0xD8 and byte4 == 0x22:
                            event_type = 'speed_over_limit'
                        # 9c 12 05 00 20 XX 0c 00 -> current_speed
                        elif byte0 == 0x9C and byte4 == 0x20:
                            event_type = 'current_speed'
                        
                        if event_type:
                            events.append({
                                'timestamp': timestamp,
                                'event_type': event_type,
                                'speed': byte5
                            })
                    except ValueError:
                        pass
    
    return events


def analyze_can_766(log_path: str) -> Dict[str, Any]:
    """Анализирует кадры 0x766 и группирует по типам."""
    events = parse_can_766_khz(log_path)
    
    speed_over_limit = [e for e in events if e['event_type'] == 'speed_over_limit']
    current_speed = [e for e in events if e['event_type'] == 'current_speed']
    
    speeds_over_limit = sorted(set(e['speed'] for e in speed_over_limit))
    speeds_current = sorted(set(e['speed'] for e in current_speed))
    
    return {
        'file': log_path,
        'total_events': len(events),
        'speed_over_limit_count': len(speed_over_limit),
        'current_speed_count': len(current_speed),
        'speeds_over_limit': speeds_over_limit,
        'speeds_current': speeds_current,
        'first_10_over_limit': speed_over_limit[:10],
        'first_10_current': current_speed[:10]
    }


def main():
    import sys
    
    if len(sys.argv) < 2:
        print("Usage: python parse_766.py <can_log_file>")
        print("\nПримеры:")
        print("  python parse_766.py can_20261017_223038_809.log")
        sys.exit(1)
    
    log_path = sys.argv[1]
    
    if not Path(log_path).exists():
        print(f"File not found: {log_path}")
        sys.exit(1)
    
    result = analyze_can_766(log_path)
    
    # Вывод на консоль
    print(f"\n=== Анализ кадров 0x766 из {Path(log_path).name} ===")
    print(f"Всего событий: {result['total_events']}")
    print(f"  speed_over_limit: {result['speed_over_limit_count']}")
    print(f"  current_speed:    {result['current_speed_count']}")
    
    if result['speeds_over_limit']:
        print(f"\nСкорости со знака (speed_over_limit): {result['speeds_over_limit']}")
        print("Первые 10 событий:")
        for e in result['first_10_over_limit']:
            print(f"  {e['timestamp']} | speed={e['speed']} км/ч")
    
    if result['speeds_current']:
        print(f"\nТекущие скорости (current_speed): {result['speeds_current']}")
        print("Первые 10 событий:")
        for e in result['first_10_current']:
            print(f"  {e['timestamp']} | speed={e['speed']} км/ч")
    
    # Сохранение в JSON
    output_path = Path(log_path).with_suffix('.json')
    with open(output_path, 'w', encoding='utf-8') as f:
        json.dump(result, f, indent=2, ensure_ascii=False)
    
    print(f"\nРезультат сохранён в: {output_path}")


if __name__ == '__main__':
    main()
