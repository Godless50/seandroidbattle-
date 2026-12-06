# Морской бой v4.0 — Production & Security Hardened

## Основные обновления v4.0
- **Android (Store-Ready):** `compileSdk 36` / `targetSdk 36` (Android 16), `allowBackup="false"`, поддержка релизного ключа через GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`), сборка одновременно `app-release.apk` и `app-release.aab` (Google Play), R8-обфускация, быстрые морские эмоции в бою, восстановление активного боя (`STATE_SYNC`), виральная кнопка «Поделиться приглашением».
- **Сервер Go (Security Hardened):** 6-секундный таймаут рукопожатия `HELLO`, per-client token-bucket rate limiter (8 msg/s), строгий `CheckOrigin` против CSWSH, реальный 60-секундный реконнект с восстановлением поля, антифарм (минимум 10 выстрелов + не более 3 рейтинговых матчей в сутки между одной парой), ежемесячные сезоны с «Залом славы», асинхронный сброс БД + graceful SIGTERM shutdown, встроенные страницы `/seabattle/` и `/seabattle/privacy`.
- **Инфраструктура:** `systemd` cgroup-лимиты (`MemoryMax=256M`, `CPUQuota=60%`, `TasksMax=512`), Nginx rate/connection limiting (`limit_req` + `limit_conn`).
