<div align="center">
  <p>
    <img src="https://github.com/romanvht/ByeDPIAndroid/raw/master/.github/images/app.svg" alt="Логотип ByeDPI" width="200" />
  </p>
  <h1>ByeByeDPI Android</h1>
  <p>
    Русский |
    <a href="README-en.md">English</a> |
    <a href="README-tr.md">Türkçe</a>
  </p>
  <p>
    <a href="https://github.com/romanvht/ByeByeDPI/releases/latest"><img src="https://img.shields.io/github/v/release/romanvht/ByeByeDPI" alt="Latest Release" /></a>
    <a href="https://github.com/romanvht/ByeByeDPI/releases"><img src="https://img.shields.io/github/downloads/romanvht/ByeByeDPI/total" alt="Downloads" /></a>
    <a href="https://github.com/romanvht/ByeByeDPI/blob/master/LICENSE"><img src="https://img.shields.io/github/license/romanvht/ByeByeDPI" alt="License" /></a>
    <a href="https://github.com/romanvht/ByeByeDPI"><img src="https://img.shields.io/github/languages/code-size/romanvht/ByeByeDPI" alt="GitHub code size in bytes"/></a>
  </p>
</div>

## Custom GUI 1.8.4

При первом запуске выберите нативный интерфейс или WebUI. Выбор сохраняется. В настройках внешнего вида доступны 19 стилей и выключатель анимации.

* **Стратегии → Цели проверки**. Выберите установленные приложения с известными веб-адресами или впишите домены без пути и порта. Сайты открываются по HTTPS. Кнопка «Все списки» возвращает активные списки. Выбор действует для ручной проверки, автоподбора и фонового контроля. Отдельная проверка TikTok использует собственный список.
* **Быстро**. Ручная проверка сравнит до шести команд по одному запросу на адрес. Полный режим использует настройки теста. На время теста подключение приостанавливается, другой трафик может идти напрямую. Проверка веб-адресов через SOCKS5 не подтверждает работу всех функций приложения.
* **Задержка в мс** измеряется до получения HTTP-заголовков успешных ответов 2xx через SOCKS5. В списке показана медиана по сайтам. При одинаковой доступности подбор учитывает неудачные попытки и медленные ответы. Автоподбор повторно проверяет до двух финалистов и меняет равноценную стратегию при выигрыше от 20 мс и 10% по оценке задержки. Оценка на 75% состоит из медианы и на 25% из 90-го процентиля. Время ответа сайта отличается от игрового пинга.
* **VPN**. Android направляет трафик по правилам фильтра. Выбранные приложения находятся в начале списка. В режиме «Только выбранные» нужен хотя бы один установленный пакет.
* **Proxy**. В клиенте с поддержкой SOCKS5 укажите адрес и порт с главного экрана, обычно `127.0.0.1` и `1080`. Прокси доступен только на этом устройстве. Фильтр приложений действует в режиме VPN.
* **Скорость**. Четыре загрузки с Cloudflare расходуют около 20 МБ. Показаны прямой маршрут и локальный SOCKS5. Проценты в подборе отражают результаты HTTP, а не пропускную способность.

### Переход с Preview

Экспортируйте настройки через меню нативных настроек Preview, затем импортируйте JSON в основной версии. Android хранит данные этих пакетов отдельно. Сетевые профили и логи не переносятся. Если подпись старого APK отличается, Android не установит обновление поверх него. Перед удалением приложения сохраните резервную копию и убедитесь, что файл доступен.

### Сборка

Для проверки выполните `bash gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease` с JDK 17 и Android SDK 36. В GitHub Actions отладочный APK доступен как артефакт. Для подписи release задайте в защищённом окружении `BYEDPI_KEYSTORE` (абсолютный путь к постоянному хранилищу), `BYEDPI_KEY_ALIAS`, `BYEDPI_STORE_PASSWORD` и `BYEDPI_KEY_PASSWORD`. Без этих данных release остаётся неподписанным. Перед публикацией проверьте сертификат через `apksigner verify --print-certs` и установку поверх предыдущей версии.


Для стабильной работы может потребоваться изменить настройки. Подробнее о различных настройках можно прочитать в [документации ByeDPI](https://github.com/hufrea/byedpi/blob/main/README.md).

Приложение не является VPN. Оно использует VPN-режим на Android для перенаправления трафика, но не передает ничего на удаленный сервер. Оно не шифрует трафик и не скрывает ваш IP-адрес.

У приложения есть единственный официальный сайт -> https://byebyedpi.xyz

---

### Возможности
* Автозапуск сервиса при старте устройства
* Сохранение списков параметров командной строки
* Улучшена совместимость с Android TV/BOX
* Раздельное туннелирование приложений
* Импорт/экспорт настроек

### Использование
* Для работы автозапуска активируйте пункт в настройках.
* Рекомендуется подключится один раз к VPN, чтобы принять запрос.
* После этого, при загрузке устройства, приложение автоматически запустит сервис в зависимости от настроек (VPN/Proxy)
* Комплексная инструкция от комьюнити [ByeByeDPI-Manual](https://byebyedpi.xyz)

### Сборка
1. Клонируйте репозиторий с сабмодулями:
```bash
git clone --recurse-submodules
```
2. Запустите скрипт сборки из корня репозитория:
```bash
./gradlew assembleRelease
```
3. APK будет в `app/build/outputs/apk/release/`

> P.S.: hev_socks5_tunnel не соберется под Windows, вам нужно будет использовать WSL

### Хеш подписи
SHA-256:
`77:45:10:75:AC:EA:40:64:06:47:5D:74:D4:59:88:3A:49:A6:40:51:FA:F3:2E:42:F7:18:F3:F9:77:7A:8D:FB`

### Зависимости
- [ByeDPI](https://github.com/hufrea/byedpi)
- [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel)

### Благодарность
- [hufrea](https://github.com/hufrea) - за [ByeDPI](https://github.com/hufrea/byedpi)
- [dovecoteescapee](https://github.com/dovecoteescapee) - за изначальную реализацию [ByeDPIAndroid](https://github.com/dovecoteescapee/ByeDPIAndroid)
