# Origin-Weapon — правила для работы над проектом

Paper 26.3, Java 25, Gradle 9 (Kotlin DSL). Пакет: `dev.yukio.originweapon`.
Общаемся и пишем комментарии/сообщения в конфиге на русском.

## Как устроен проект

- Пользователь присылает идеи предметов — на **каждый предмет отдельный класс**
  в `src/main/java/dev/yukio/originweapon/item/` (при необходимости подпакет по расе),
  реализующий `OriginItem`.
- Каждый предмет имеет уникальный `id()`; это ключ секции `items.<id>` в `config.yml`.
- Предмет помечается через PDC (ключ `originweapon:item_id`), не по имени/лору.
- Все механики предмета проверяют `items.<id>.enabled` — выключенный предмет
  не срабатывает вообще (и не выдаётся командой).
- Все числа (урон, радиус, кулдаун, длительность эффектов), имя и лор берутся из
  конфига, а не хардкодятся. Тексты — MiniMessage.

## config.yml — обязательное правило

При добавлении нового предмета **всегда** добавлять его секцию в
`src/main/resources/config.yml` со всеми параметрами и комментариями.
На сервере конфиг должен дополняться автоматически: недостающие ключи из
дефолтного конфига дописываются в существующий файл, пользовательские значения
не перезаписываются (поднимать `config-version` при изменении структуры).

## Каркас (готово)

- `OriginWeapon` — главный класс; новый предмет регистрировать в `onEnable()`
  (`registry.register(new ...(this))`)
- `item/ItemRegistry` — регистрация предметов; если предмет реализует `Listener`,
  слушатель регистрируется автоматически; `loadAll()` перечитывает секции конфига
- `item/AbstractOriginItem` — база предмета: `enabled`, `permission`, `name`, `lore`,
  `material`, `itemsadder.{ids,give-id,override-name-lore}`, `matches()`, `createItem()`;
  свои параметры предмет читает в `loadSettings()`
- `item/AbilityItem` — база для предметов со способностью по ПКМ: секция `ability`
  (руки, `cooldown-ticks`, `cooldown-on-item`, `cooldown-message`), сама логика — в `activate()`
- `cooldown/CooldownManager` — все перезарядки: серверные (не сбрасываются выходом/миром/смертью)
  + ванильный КД на предмете через свою группу `use_cooldown` (`originweapon:<id>`)
- `util/Targets` — выбор целей и проверка PvP/регионов пробным `EntityDamageByEntityEvent`
  (работает с WorldGuard и любой защитой без зависимости); урон — `Targets.damage`;
  `Targets.isSynthetic()` — обработчики урона должны пропускать пробы и урон самого плагина
- `util/MeleeHits` — способности «по удару» (ЛКМ): `meleeAttacker(event)` и сила замаха `charge()`
- Помощники чтения конфига в `AbstractOriginItem`: `readParticles/readSounds/readEffects(section, "a.b")`
- Мобы/сущности плагина — `setPersistent(false)` + PDC-метка, удалять в `shutdown()`
- `hook/ItemsAdderHook` — ItemsAdder через рефлексию (softdepend, без compile-зависимости)
- `hook/CosmeticsHook` — косметика HMCCosmetics (рефлексия, softdepend): `strip()` снимает косметику
  из слотов брони/рук (HMC подменяет эти слоты в пакетах экипировки самому игроку), `restore()` надевает обратно
- `effect/ParticleEffect` (частицы, в т.ч. BLOCK/DUST, кольца и линии), `effect/SoundEffect`,
  `effect/PotionSpec` (эффекты зелий), `effect/FreezeController` (заморозка экрана) — из конфига
- `config/ConfigUpdater` — дописывает недостающие ключи с комментариями, делает `config.yml.bak`;
  устаревшие ключи удаляются через `OBSOLETE_KEYS` (по `config-version`)
- Полёт/невидимость не делать через `allowFlight`/`setFlying` — их перебивают другие плагины
  (Origins-Reborn); полёт — гравитация off + скорость по `getCurrentInput()`
- `command/OriginWeaponCommand` — `/originweapon give|list|reload` (Brigadier, алиас `/ow`)
- Таблицу предметов в README обновлять при добавлении каждого предмета

## Issues

Шаблоны в `.github/ISSUE_TEMPLATE/`: «Новый предмет» (метка `item`), «Баг» (`bug`),
«Идея» (`enhancement`). Новый предмет из issue — отдельный PR с `Closes #N` в описании.

## Версии и релизы

Процесс обновления: ветка → PR → мерж в `main` → workflow `release.yml` сам
собирает jar и публикует релиз `v<version>` (заметки генерируются из PR).
Поэтому **в каждом PR с изменениями плагина поднимать `version` в
`build.gradle.kts`** (SemVer, пока проект в 0.x):

- patch (`0.1.0 → 0.1.1`) — исправления багов, правки дефолтных значений/текстов конфига
- minor (`0.1.0 → 0.2.0`) — новый предмет, новая механика или новые параметры конфига
- major (`→ 1.0.0`, далее `1.x → 2.0.0`) — несовместимые изменения: переименование/удаление
  ключей конфига, id предметов, команд или прав

Если версия не поднята, релиз не создаётся (в PR будет предупреждение CI).
В описании PR указывать новую версию и почему выбран такой уровень.

## Сборка

Gradle wrapper не закоммичен: локально `gradle build` (Gradle 9.x на Java 25) (или сгенерировать wrapper
командой `gradle wrapper`). CI — `.github/workflows/build.yml`.
