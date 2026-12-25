# Протокол Waymark v1

WebSocket, текстовые кадры, один JSON-объект на кадр, поле `t` задаёт тип.
Первым сообщением клиент обязан прислать `hello` (за 10 секунд).

## Клиент → relay
```json
{"t":"hello","v":1,"uuid":"<uuid>","name":"Steve","token":"<из прошлого welcome, необязательно>"}
{"t":"context","server":"play.example.net","dimension":"minecraft:overworld"}
{"t":"context","server":null,"dimension":null}
{"t":"party.create"}
{"t":"party.join","code":"AB3K9Q"}
{"t":"party.invite","target":"Alex | <uuid>"}
{"t":"party.kick","uuid":"<uuid>"}
{"t":"party.leave"}
{"t":"marker.add","marker":{"id":"<uuid>","kind":"ping","type":"NORMAL|ENEMY|LOOT|GATHER",
  "x":1.5,"y":64,"z":-3,"name":"Creeper","ttl":10,"entity":"<uuid, необязательно>"}}
{"t":"marker.add","marker":{"id":"<uuid>","kind":"waypoint","x":1,"y":64,"z":2,"name":"База"}}
{"t":"marker.remove","id":"<uuid>"}
```
`marker.add` с существующим id обновляет свою метку.

## Relay → клиент
```json
{"t":"welcome","v":1,"token":"<resume token>"}
{"t":"party.state","party":{"code":"AB3K9Q","leader":"<uuid>",
  "members":[{"uuid":"<uuid>","name":"Steve","online":true,"sameContext":true}]}}
{"t":"party.state","party":null}
{"t":"party.invited","code":"AB3K9Q","from":"Steve","expiresIn":120000}
{"t":"marker.sync","markers":[{"...":"поля метки","owner":"<uuid>","ownerName":"Steve","remaining":8200}]}
{"t":"marker.add","marker":{"...":"как в marker.sync"}}
{"t":"marker.remove","id":"<uuid>"}
{"t":"error","code":"forbidden","message":"..."}
{"t":"info","code":"invite_sent|kicked","message":"..."}
```
Коды ошибок: `bad_hello`, `uuid_in_use`, `bad_request`, `bad_code`, `party_full`,
`no_party`, `not_found`, `already_member`, `forbidden`, `rate_limited`, `limit`.

## Правила
- Метки получают только участники той же пати с тем же `server` и `dimension`.
- Кик и повторное приглашение кикнутого — только лидер. После кика код меняется.
- Удалить метку может владелец или лидер; изменить — только владелец.
- Лимиты: 20 сообщений/с (всплеск 100); пинги 2/с (всплеск 6, до 8 активных);
  общие вейпоинты до 64 на игрока; 5 попыток входа по коду, затем 1 в 5 с;
  кадр до 8 КБ; 16 участников; 8 соединений с одного IP.
- Время пинга 3–60 с. Отключившийся игрок 60 с остаётся в пати.
- Личность: UUID сообщает сам клиент, relay не проверяет его через Mojang.
  `token` защищает только уже открытую сессию. Запускайте relay для своих.
