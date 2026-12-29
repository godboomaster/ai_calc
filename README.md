# SmartCalc

**Калькулятор с ИИ для Android.** Напишите условие в чате, сфотографируйте задачу или загрузите документ.
ИИ покажет решение по шагам. Если приложить образец, он повторит ваш способ решения.

**[Скачать APK](https://github.com/godboomaster/ai_calc/releases/latest/download/Calculator.apk)**

В версии 1.8.0 изменилась подпись APK. [Как перейти с 1.7.0 и сохранить нужные данные](docs/guide.md#готовый-apk)

| [Обзор за минуту](docs/demo/overview.mp4) | [Графики и схемы · 24 с](docs/demo/graphs.mp4) |
| :---: | :---: |
| [![Диалог с ИИ и решение по образцу в SmartCalc](docs/demo/overview.webp)](docs/demo/overview.mp4) | [![Пометки на графике и замена напряжения на схеме](docs/demo/graphs.webp)](docs/demo/graphs.mp4) |
| Задаём вопрос, выбираем оформление ответа и открываем прошлые решения в истории. | Обводим точки пересечения, подписываем прямую `y = 3` и меняем напряжение на схеме с 12 до 24 В. |

## Видео по функциям

| Видео | Что показано |
| --- | --- |
| [Чат с ИИ · 36 с](docs/demo/chat.mp4) | «А если сторона 8 см?» ИИ помнит, что речь о квадрате, и пересчитывает площадь. |
| [Решение по шаблону · 50 с](docs/demo/template.mp4) | ИИ повторяет три шага из образца. При цене 3 000 ₽ и скидке 15% получаем 2 550 ₽. |
| [Шаги решения · 23 с](docs/demo/steps.mp4) | Зажимаем цифру с точкой, чтобы открыть нужный шаг, или `=`, чтобы увидеть всё решение. |
| [Библиотека · 34 с](docs/demo/smartcalc.mp4) | Без интернета находим задачу по числу `45` из условия и открываем второй шаг. |
| [Фоновая работа · 34 с](docs/demo/background.mp4) | Пока ИИ решает задачу, считаем 7 × 8. Точка на ✦ сообщает о готовом ответе. |
| [Возврат к решению · 39 с](docs/demo/hide.mp4) | Сворачиваем решение и возвращаемся к тому же шагу свайпом вверх или удержанием ✦. |
| [Скрытие ИИ · 58 с](docs/demo/code.mp4) | Одним нажатием скрываем все функции ИИ. Чтобы вернуть их, вводим свой код и нажимаем `=`. |
| [Черновик и уведомления · 41 с](docs/demo/privacy.mp4) | Прячем и восстанавливаем черновик. Проверяем, что видно в уведомлениях Android, пока ИИ скрыт. |

Время ожидания ответа ИИ в роликах сокращено.

## Как устроен SmartCalc

**Kotlin · Android 8.0+ (API 26) · Jetpack Compose · Material 3**

Код приложения собран в одном модуле [`:app`](app/build.gradle.kts).
Экраны получают состояние из [`SolutionViewModel`](app/src/main/java/com/smartcalc/app/SolutionViewModel.kt) через `StateFlow`.

| Компонент | Реализация |
| --- | --- |
| [Калькулятор](app/src/main/java/com/smartcalc/app/ui/calculator/ExpressionParser.kt) | `ExpressionParser` вычисляет выражения со скобками, десятичными дробями и процентами прямо на устройстве. |
| [Чат с ИИ](app/src/main/java/com/smartcalc/app/data/api/OpenAiClient.kt) | Клиент на OkHttp передаёт условие, вложения и образец через API, совместимый с OpenAI Chat Completions. Ответ разбивается на шаги и итог. |
| [Фоновые запросы](app/src/main/java/com/smartcalc/app/data/request) | Запрос выполняется в корутине. [`GenerationService`](app/src/main/java/com/smartcalc/app/GenerationService.kt) позволяет свернуть приложение, не прерывая запрос. |
| [Поиск](app/src/main/java/com/smartcalc/app/data/search) | `TaskSearch` ищет задачи по словам, числам и формулам в локальной библиотеке, образцах и истории. |
| [Данные](app/src/main/java/com/smartcalc/app/AppDependencies.kt) | DataStore хранит настройки. История, шаблоны и текущая сессия сохраняются на устройстве в JSON-файлах. |
| [Графики и схемы](app/src/main/java/com/smartcalc/app/data/plot) | `PlotBuilder` строит графики по формулам и точкам. JLaTeXMath выводит формулы, AndroidSVG отображает схемы, ML Kit распознаёт числа на рисунках. |

### [Скачать APK](https://github.com/godboomaster/ai_calc/releases/latest/download/Calculator.apk)
