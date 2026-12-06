# Серверная часть «Морской бой» (Go + Docker + Nginx)

Авторитетный сервер для онлайн-режима на `makeit3d.ru/seabattle/`:
- Автоподбор случайных соперников (очередь + случайное распределение пар и первого хода).
- Закрытые комнаты с паролем (солёный SHA-256 + защита от перебора паролей).
- Серверная валидация флота (10 кораблей 4-3-3-2-2-2-1-1-1-1 без касаний) и расчёт выстрелов (клиент не видит доску соперника).
- Таймер хода 45 секунд (автовыстрел при бездействии, техпоражение после 3 пропусков).
- Глобальная турнирная таблица (`/seabattle/api/leaderboard`, хранится в `./data/leaderboard.json`).

## Развёртывание на сервере (makeit3d.ru)

1. Скопируйте папку `server/` на сервер (например, в `/opt/seabattle`):
   ```bash
   mkdir -p /opt/seabattle/data
   # перенесите файлы из папки server/ в /opt/seabattle/
   cd /opt/seabattle
   docker compose up -d --build
   ```
2. Проверьте, что контейнер запущен локально:
   ```bash
   curl -s http://127.0.0.1:8088/seabattle/health
   # Ожидаемый ответ: {"status":"ok"}
   ```
3. Добавьте блок из `nginx-seabattle.conf` в существующий конфиг Nginx для `makeit3d.ru` (внутри `server { listen 443 ssl; ... }`) и перезагрузите Nginx:
   ```bash
   sudo nginx -t && sudo systemctl reload nginx
   ```
4. Проверьте внешний HTTPS-маршрут:
   ```bash
   curl -s https://makeit3d.ru/seabattle/health
   # Ожидаемый ответ: {"status":"ok"}
   ```
