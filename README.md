# Waymark

Пинги, вейпоинты и пати для Minecraft Java 26.2 (Fabric) без серверного мода.

## Структура
```
client-mod/
  src/main/java/dev/waymark/core/     логика без Minecraft: конфиг, JSON, сеть, пати, проекция, иконки
  src/main/java/dev/waymark/client/   клиент: запуск, HUD-метки, пинги, колесо, меню
  src/main/resources/                 fabric.mod.json, ru_ru / en_us
  src/test/java/                      тесты core
  test-core.sh                        тесты core без Gradle
relay-server/
  src/      index.js, relay.js, validate.js, ratelimit.js
  test/     тесты (node --test)
PROTOCOL.md   JSON-протокол
```

## Relay-сервер
Нужен Node.js 20+.
```bash
cd relay-server
npm install
npm start                      # ws://127.0.0.1:8765 (только этот компьютер)
```
Для друзей: `HOST=0.0.0.0 npm start` (PowerShell: `$env:HOST="0.0.0.0"; npm start`),
откройте TCP-порт 8765 и укажите в моде `ws://<ваш IP>:8765`.
Порт меняется переменной `PORT`. Для публичного сервера поставьте перед relay
reverse proxy с TLS (`wss://`); за прокси все клиенты приходят с одного IP, поэтому
увеличьте `MAX_PER_IP`.

## Сборка мода
Нужны JDK 25 и интернет.
```bash
cd client-mod
./gradlew build                # Windows: gradlew.bat build
```
Готовый jar: `client-mod/build/libs/waymark-1.0.0.jar`. Положите его в `mods/`
вместе с Fabric API. Без локальной настройки: загрузите проект в GitHub,
вкладка Actions → build → артефакт `waymark-jar`.

## Управление
`G` — пинг (удерживать — колесо типов; центр — отмена), `B` — вейпоинт здесь,
`M` — меню. Настройки: `config/waymark.json`, точки: `config/waymark/waypoints/`.

Если друзья заходят на сервер по разным адресам (IP и домен), впишите всем один
«Общий ID сервера» во вкладке «Сеть и клавиши». То же нужно для игры через LAN.

## Проверить в игре после первой сборки
1. Метка остаётся на блоке при повороте камеры, смене FOV, спринте и в F5.
2. Колесо: удержать `G`, выбрать, отпустить.
3. Вкладка «Сеть и клавиши»: переназначение клавиши.
4. Два клиента: код, пинг, смена измерения, кик.
