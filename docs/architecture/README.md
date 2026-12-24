# Границы слоёв и модулей

**Статус: принято 24 декабря 2026.** Ревизия сделана на `99d8f02`, после приёмки удаления. Разделы «Исходное состояние» и «Что нарушает границы» описывают этот коммит. Этап 2 выполнен 25 декабря 2026, этапы 3 и 4 впереди.

## Исходное состояние

| Проверка | Результат |
| --- | --- |
| Ядро, JVM | 103 теста, без ошибок |
| Ядро, macOS ARM64 | 103 теста, без ошибок |
| Android JVM | 51 тест, без ошибок |
| Android lint | 0 ошибок, 4 предупреждения |
| Swift, `macosApp/build.sh test` | FileTest и EditorTest проходят |

CI в репозитории нет, все проверки запускаются вручную.

### Как связано сейчас

```
androidApp: MainActivity.kt (Editor)      macosApp: Editor.swift
      │  команды, списки     │ файлы напрямую     │
      ▼                      ▼                    ▼
┌ :shared ────────────────────────────────────────────────────┐
│ views → workflow → knowledge → vault (WorkingVault, Document)│
│ views ─────────────────────────────→ WorkingVault            │
└──────────────────────────────────────────────────────────────┘
      ▲ WorkingFiles, ImportSource, ExportTarget
      │
PrivateFiles, FolderFiles, Tree (Android) · PrivateFiles, FolderFiles, LocalVault (macOS)
```

Между пакетами ядра циклов нет, платформенного кода в нём нет, кроме `nfc`. Файловые адаптеры уже подключаются через интерфейсы. Это сохраняем.

### Что нарушает границы

1. **Сценарии зависят от хранилища.** `Workspace` и `BoardController` принимают конкретный `WorkingVault`. Проверить правило без реестра SBV и поддельного диска нельзя.
2. **Сценарии знают формат файла.** `Workspace` сам собирает YAML для проекта, задачи и мысли и правит заголовок через `parseHeader` и `Header.patch`.
3. **`Document` и `WorkingVault` ссылаются друг на друга.** Хранилище создаёт `Document`, а тот через `Binding` пишет в хранилище. Внутри `Document` два режима, для демо и рабочего хранилища, они различаются по `null`.
4. **UI работает с хранилищем в обход сценариев.** `create`, `rename`, `read`, `readSource`, `initialize`, `exportTo`, `contents` вызываются прямо из `MainActivity.kt` (8 мест) и `Editor.swift` (9 мест). Там же создаются файловые адаптеры.
5. **Успех определяется по пустому тексту.** `ProjectState.kt:68`, `MainActivity.kt:406` и `Editor.swift:985` проверяют `result.message.isEmpty()`. Правка формулировки в ядре может изменить поведение приложения.
6. **Тексты для пользователя в ядре.** Около ста строк с русским текстом, больше всего в `Working.kt`, `Vault.kt` и `Workflow.kt`.
7. **Два больших класса.** `Editor` на Android занимает 1002 строки, на macOS 1165. В каждом хранилища, навигация, Inbox, проекты, корзина, формы и редактор.
8. **Остаток прототипа.** `demoActions` и `BoardAction` вычисляются при каждом чтении списка, но ни одна платформа их не показывает.

### Что повторяется на платформах

| Правило | Android | macOS | Расхождение |
| --- | --- | --- | --- |
| Имя файла карточки | `NewCard.path` | `Form.name` | macOS укорачивает длинное имя, Android показывает ошибку «длиннее 120 байт» |
| Проверка названия | `NewCard.titleError` | `Editor.problems` | Обе слабее ядра: U+2028 и BOM форма пропускает, а команда отклоняет без объяснения |
| Проверка пути | `pathProblem`, `badName` | `Editor.problems` | Разные тексты для одних причин |
| Повтор мысли | `Thought.command` | `BoardController.capture` | Две реализации одного ключа повтора |
| Разбор неудачного создания | `loadProject` | `run`, `finish` | Условия написаны дважды |
| Заголовок в вопросе об удалении | `askDelete` | `askDelete` | Совпадает, третья копия в `Trashed.title` |
| Список и открытие заметок | `interface Browser` | `protocol Browser` | Один контракт объявлен дважды |

## Решение

### Модули

```
androidApp, macosApp ──→ :shared ──→ :core:data ──→ :core:application ──→ :core:domain
                            └────────────┴── export в один VaultCore.framework
```

| Модуль | Что внутри | Зависит от |
| --- | --- | --- |
| `:core:domain` | `DocumentId`, `Version`, `Paths`, `Status`, `Problem`, `KnowledgeNote`, `KnowledgeIndex`, `TaskStatus`, `Priority`, правила названий и имён файлов | — |
| `:core:application` | Команды, `Workspace`, `BoardController`, `Backlog`, правила форм `CardRules`, контракты `NoteStore`, `Notes`, `Document` | domain |
| `:core:data` | `WorkingVault`, реестр SBV, YAML, черновики SB1/SB2, `WorkingFiles`, импорт и экспорт, пример задач | application, domain |
| `:shared` | Сборка `VaultCore`, русские тексты | все три |

Модуль означает слой, пакет внутри него — функцию. Отдельных модулей на Vault, Knowledge, Views и Workflow не делаем: они меняются вместе, и границы между ними пока никого не защищают. DI-фреймворк не нужен, зависимости передаются в конструкторы.

### Контракты

```kotlin
/** Подтверждённые заметки. Устаревшая Version всегда отклоняется, документ публикуется целиком. */
interface NoteStore {
    val identity: String
    fun scan(visit: (KnowledgeNote) -> Unit): Scan
    fun create(noteId: String, path: String, content: NewNote): Written
    fun change(note: KnowledgeNote, fields: Map<NoteField, String>): Written
    fun delete(version: Version): Written
    fun restore(version: Version): Written
    fun purge(version: Version): Written
    fun trash(visit: (Version, Long, KnowledgeNote?) -> Unit): Scan
}

/** Файлы заметок для списка и редактора. */
interface Notes {
    val identity: String
    fun list(folder: String): VaultResult
    fun read(path: String): VaultResult
    fun readSource(path: String): VaultResult
    fun create(path: String, text: String): VaultResult
    fun rename(version: Version, path: String): VaultResult
}
```

- `NoteStore` получает содержимое и поля, YAML остаётся в data. Тестовое хранилище в памяти обходится без Markdown.
- `Document` становится интерфейсом с прежними именами методов. У него две реализации вместо режима по `null`: `WorkingDocument` и `StoredDocument` для демо.
- `Notes` реализует `WorkingVault`. Обёртки `Browser` на платформах пока остаются и заменяются на этапе 3.
- Результат команды типизирован: `BoardReply`, `SaveReply`, `RemovalOutcome`, `Reason` у `Problem`. Подтверждение команды — только `BoardResult.confirmed`. Русские слова к этим значениям лежат в `Texts.kt` модуля `:shared`, решения по тексту не принимаются.
- `CardRules` предлагает имя файла и называет ошибку названия или пути. Состояние формы остаётся на платформах: на Android путь вводится одной строкой, на macOS имя и папка раздельно. Поэтому общего класса формы нет, хотя сначала он планировался.
- Ключ повтора мысли выбирает `captureAgain`. Хранят его по-прежнему `Thought` на Android и `BoardController` на macOS: на Android он должен пережить повторное открытие хранилища.

Создание, импорт, экспорт и отключение хранилищ остаются на платформах: SAF и bookmark слишком разные. Этот код переезжает из `Editor` в отдельный класс.

### Граница со Swift

Проверено на копии проекта: `Paths`, `DocumentId`, `Version`, `Status`, `Problem`, `Item` и `nfc` вынесены в отдельный модуль.

- С `export(project(...))` все 541 имя в Swift и имена Objective-C совпали с нынешними. Swift-код не менялся, все тесты ядра, Android и macOS прошли.
- Без `export` имена меняются: `Version` становится `DomainVersion`. Поэтому `export` обязателен для каждого модуля ядра.
- `internal` не виден соседнему модулю, часть функций придётся открыть. От Swift их скрывает `@HiddenFromObjC`, проверено на `nfc`. На JVM-реализации `actual` аннотацию ставить нельзя, компилятор её отклоняет.
- Файлы с одинаковым именем и пакетом в разных модулях собираются в один класс JVM и ломают Android-сборку. Имена файлов в пределах пакета не повторяются.
- Функция-расширение для интерфейса в Swift выглядит иначе, чем для класса, поэтому `describe()` — метод `Document`, а текст есть у `OpenNotice`, не у `Document`.

### Защита границ

- Направление зависимостей ядра проверяет компилятор: обратный импорт между модулями не соберётся.
- Общий код ядра собирается для JVM и macOS, поэтому `java.*`, `android.*` и `platform.*` в нём не скомпилируются.
- Задача Gradle `checkBoundaries` входит в `check`, её же вызывает `macosApp/build.sh`. Она отклоняет лишние зависимости модулей, платформенный код в ядре (кроме `nfc`) файлы с одинаковым именем и пакетом в разных модулях и русские строки в domain и application. В data такие строки остаются: это имена файлов и пример задач.
- На платформах файловые адаптеры и сборка зависимостей лежат в отдельной папке `files`. Вне её та же проверка запретит `WorkingVault`, `WorkingFiles`, `FileManager`, `ContentResolver` и `java.io.File`. Это этап 4.

### Проверка

`:shared:allTests` запускает тесты всех модулей ядра, поэтому прежние команды из документов остаются полными.

```bash
./gradlew --parallel checkBoundaries :shared:allTests :androidApp:testDebugUnitTest :androidApp:assembleDebug :androidApp:lintDebug
```

```bash
macosApp/build.sh test
```

## План

Каждый пункт — отдельный коммит, после которого проходят все проверки. Формат Markdown, SBV1, SBV2 и черновиков не меняется.

**Этап 2. Ядро — выполнен**

1. `:core:domain`: перенос моделей и правил имён без изменения поведения, `export`.
2. `NoteStore`: YAML уходит из `Workspace`, тесты сценариев на хранилище в памяти.
3. `Document` и `Notes` как контракты, модули `:core:application` и `:core:data`, `checkBoundaries` для ядра.
4. Типизированные результаты вместо проверки пустого текста, тексты в `:shared`, удаление `demoActions`.
5. `CardRules`, общий ключ повтора мысли и заголовок для вопроса об удалении. Обе платформы переходят на них.

**Этап 3. Экраны**

6. Android: очередь одного писателя с записью черновика перед уходом — отдельный класс. Затем по одному выносятся хранилища, редактор, Inbox, проекты и корзина.
7. macOS: то же для `Editor.swift`. Очередь, `leave()` и порядок переходов переносятся первыми и без изменений.

**Этап 4. Приёмка**

8. `checkBoundaries` для платформ. Один сценарий на трёх хранилищах: в памяти, на адаптерах Android и на адаптерах macOS.
9. Проверка на эмуляторе и Mac с синтетическими данными, независимое ревью, правила добавления модулей и сценариев в этом документе.

Самый рискованный пункт — третий: `Document` отвечает за черновики и конфликты. Его тесты переносятся до изменения кода.

## Согласовано отдельно

1. **Тексты.** Ядро возвращает причины, русские тексты хранятся один раз в `:shared`. Платформа может заменить любой текст своим.
2. **Длинное имя файла.** Предложенное имя укорачивается до 120 байт на обеих платформах. На Android ошибка у длинных названий исчезает. Введённое вручную имя не меняется.
3. **CI.** Границы проверяет локальная сборка. GitHub Actions пока не добавляем.

## Чего не делаем

Новые функции, дизайн, Sync и AI, миграция данных, переписывание `WorkingVault`. Sync и MCP позже подключатся к тем же командам и `NoteStore`, отдельные интерфейсы для них сейчас не заводим.
