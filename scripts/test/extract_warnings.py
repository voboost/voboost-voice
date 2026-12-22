#!/usr/bin/env python3
"""
Извлекает данные о предупреждениях из CAN логов.

Формат кадра 766 для speed_over_limit:
  d8 12 05 00 22 XX 0c 00
  где XX (байт 5) = скорость со знака

Вывод: JSON с временем, типом предупреждения и скоростью.
"""

import json
from pathlib import Path
from typing import List, Dict, Any


def parse_can_log(log_path: str) -> List[Dict[str, Any]]:
    """Парсит канлог и извлекает события из кадра 766."""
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
            
            # Ищем кадр 766
            if msg_type == 'RAW' and parts[2].strip() == '766':
                hex_bytes = [b.strip() for b in parts[3].split()]
                if len(hex_bytes) >= 6:
                    try:
                        byte0 = int(hex_bytes[0], 16)
                        byte4 = int(hex_bytes[4], 16)
                        byte5 = int(hex_bytes[5], 16)
                        
                        # Тип события по первому байту
                        event_type = None
                        speed = None
                        
                        if byte0 == 0xD8 and byte4 == 0x22:
                            # speed_over_limit: d8 12 05 00 22 XX 0c 00
                            event_type = 'speed_over_limit'
                            speed = byte5
                        elif byte0 == 0x9C:
                            # текущая скорость (просто информационный кадр)
                            event_type = 'current_speed'
                            speed = byte5
                        
                        if event_type:
                            events.append({
                                'timestamp': timestamp,
                                'event_type': event_type,
                                'speed': speed
                            })
                    except ValueError:
                        pass
    
    return events


def analyze_warnings(log_path: str) -> Dict[str, Any]:
    """Анализирует лог и группирует события."""
    events = parse_can_log(log_path)
    
    result = {
        'total_events': len(events),
        'current_speed_count': sum(1 for e in events if e['event_type'] == 'current_speed'),
        'speed_over_limit_count': sum(1 for e in events if e['event_type'] == 'speed_over_limit'),
        'speed_over_limit_events': [e for e in events if e['event_type'] == 'speed_over_limit']
    }
    
    return result


if __name__ == '__main__':
    # Пример использования
    import sys
    
    if len(sys.argv) < 2:
        print("Usage: python extract_warnings.py <can_log_file>")
        sys.exit(1)
    
    log_path = sys.argv[1]
    
    if not Path(log_path).exists():
        print(f"File not found: {log_path}")
        sys.exit(1)
    
    result = analyze_warnings(log_path)
    
    # Вывод на консоль
    print(f"\n=== Analysis of {Path(log_path).name} ===")
    print(f"Total CAN events (766): {result['total_events']}")
    print(f"Current speed events: {result['current_speed_count']}")
    print(f"Speed over limit events: {result['speed_over_limit_count']}")
    
    if result['speed_over_limit_events']:
        speeds = [e['speed'] for e in result['speed_over_limit_events']]
        print(f"\nSpeed values from speed_over_limit:")
        print(f"  Range: {min(speeds)} - {max(speeds)} km/h")
        print(f"  Unique values: {sorted(set(speeds))}")
        
        print("\nFirst 10 events:")
        for e in result['speed_over_limit_events'][:10]:
            print(f"  {e['timestamp']} | speed={e['speed']} km/h")
    
    # Сохранение в JSON
    output_path = Path(log_path).with_suffix('.json')
    with open(output_path, 'w', encoding='utf-8') as f:
        json.dump(result, f, indent=2, ensure_ascii=False)
    
    print(f"\nSaved to: {output_path}")
