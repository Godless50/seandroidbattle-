# Морской бой v3.0 — Онлайн + Wi-Fi + Bluetooth + Бот

## Состав репозитория
- `app/` — Android-приложение (Kotlin, Material 3, OkHttp WebSocket, R8 обфускация, звуки, анимации, турнирная таблица).
- `server/` — Авторитетный игровой сервер на Go (`Dockerfile`, `docker-compose.yml`, `nginx-seabattle.conf`).
- `.github/workflows/build-apk.yml` — Автосборка обфусцированного `app-release.apk` с автоматической проверкой отсутствия открытого адреса сервера в DEX.
