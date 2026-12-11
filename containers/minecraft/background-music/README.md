# Фоновая музыка NexaPlay

`NexaBackgroundMusic` включает персональный плейлист из десяти оригинальных
инструментальных композиций. Игрок может открыть список через `/music list`,
выбрать номер через `/music play 1`, перейти к следующему треку через
`/music next` или выключить музыку через `/music off`. Настройка сохраняется
между входами. Громкость также регулируется ползунком «Музыка» в клиенте.

Стандартный режим `notes` воспроизводит партитуры звуками нотных блоков.
Для синтезированной версии используйте [набор ресурсов](tracks/NexaPlay-Music-1.21.4.zip).
Разместите ZIP по прямому URL для загрузки игровыми клиентами, добавьте URL
и SHA-1 в `server.properties`, установите `mode: studio` в настройках плагина
и перезапустите сервер. При наличии существующего набора ресурсов положите
содержимое `assets/nexaplay` в действующий ZIP и обновите его SHA-1.
Ограничение по мирам задаётся списком `worlds`.

| № | Композиция | Аудио |
| --- | --- | --- |
| 1 | Первый снег | [OGG](tracks/first_snow.ogg) |
| 2 | Свет часовой башни | [OGG](tracks/clocktower_glow.ogg) |
| 3 | Сумерки над дюнами | [OGG](tracks/dunes_at_dusk.ogg) |
| 4 | Морозные фонари | [OGG](tracks/frost_lanterns.ogg) |
| 5 | Северная стена | [OGG](tracks/north_wall.ogg) |
| 6 | Зимний базар | [OGG](tracks/winter_market.ogg) |
| 7 | Тихий оазис | [OGG](tracks/quiet_oasis.ogg) |
| 8 | Ледяная галерея | [OGG](tracks/ice_arcade.ogg) |
| 9 | Последний караван | [OGG](tracks/last_caravan.ogg) |
| 10 | Полночное небо | [OGG](tracks/midnight_sky.ogg) |

Партитуры и OGG воспроизводимо генерируются командой `python compose.py`,
для синтеза требуется FFmpeg с Vorbis. JAR собирается через `mvn package`
или `build-add-on.sh background-music /путь/NexaBackgroundMusic.jar`.
