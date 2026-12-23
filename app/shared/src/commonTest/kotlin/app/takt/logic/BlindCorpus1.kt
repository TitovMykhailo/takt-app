package app.takt.logic

/**
 * Blind set 1 (2026-12-23), written by Claude before running the parser on it. The answers are what a careful person
 * would write down. RULE: neither the parser nor these answers are tuned on this set. When a phrase from here gets
 * fixed on purpose, copy its kind (other words) to the main corpora and measure the next version on a new blind set.
 * Notation: see [VoiceCorpus]. Today is Friday, 18 December 2026. Scores: `docs/agents/METRICS.md`.
 */
val blindRussian1 = listOf(
    c("Завтра в девять забежать в банк, потом в двенадцать тридцать обед с Катей", "Забежать в банк@1@09:00", "Обед с Катей@1@12:30"),
    c("Надо бы разобрать шкаф и полить цветы", "Разобрать шкаф@0@-", "Полить цветы@0@-"),
    c("Через три дня в шесть вечера родительское собрание", "Родительское собрание@3@18:00"),
    c("Двадцать третьего декабря корпоратив в семь вечера", "Корпоратив@5@19:00"),
    c("По вторникам и четвергам бассейн в восемь утра", "Бассейн@4@08:00*", "Бассейн@6@08:00*"),
    c("Во вторник с двух до четырёх семинар", "Семинар@4@14:00/120"),
    c("Завтра маникюр в три, ой, в четыре", "Маникюр@1@16:00"),
    c("Купить молоко, хотя нет, молоко не надо, купить хлеб", "Купить хлеб@0"),
    c("Завтра без пятнадцати девять такси в аэропорт", "Такси в аэропорт@1@08:45"),
    c("слушай, запиши пожалуйста, что в понедельник мне надо сдать отчёт", "Сдать отчёт@3@-"),
    c("Завтра после обеда заехать на почту", "Заехать на почту@1"),
    c("В воскресенье на двадцать минут позвонить бабушке", "Позвонить бабушке@2@-/20"),
    c("Каждый день в десять вечера читать полчаса", "Читать@0@22:00/30*"),
    c("Сегодня в пять тренировка и сразу после неё душ", "Тренировка@0@17:00", "Душ@0"),
    c("Помыть машину на выходных", "Помыть машину@1@-"),
    c("завтра в полдень созвон с Meta по дизайну", "Созвон с Meta по дизайну@1@12:00"),
    c("В четверг вечером кино с Олей, билеты на восемь сорок", "Кино с Олей@6@20:40"),
    c("Завтра три часа на диплом с утра", "Диплом@1@09:00/180"),
    c("Первого января поздравить родителей", "Поздравить родителей@14@-"),
    c("Забрать посылку до шести", "Забрать посылку@0"),
)

val blindUkrainian1 = listOf(
    c("Завтра о дев'ятій забігти в банк, потім о дванадцятій тридцять обід з Катею", "Забігти в банк@1@09:00", "Обід з Катею@1@12:30"),
    c("Треба б розібрати шафу і полити квіти", "Розібрати шафу@0@-", "Полити квіти@0@-"),
    c("Через три дні о шостій вечора батьківські збори", "Батьківські збори@3@18:00"),
    c("Двадцять третього грудня корпоратив о сьомій вечора", "Корпоратив@5@19:00"),
    c("По вівторках і четвергах басейн о восьмій ранку", "Басейн@4@08:00*", "Басейн@6@08:00*"),
    c("У вівторок з другої до четвертої семінар", "Семінар@4@14:00/120"),
    c("Завтра манікюр о третій, ой, о четвертій", "Манікюр@1@16:00"),
    c("Купити молоко, хоча ні, молоко не треба, купити хліб", "Купити хліб@0"),
    c("Завтра за п'ятнадцять дев'ята таксі в аеропорт", "Таксі в аеропорт@1@08:45"),
    c("слухай, запиши будь ласка, що в понеділок мені треба здати звіт", "Здати звіт@3@-"),
    c("Завтра після обіду заїхати на пошту", "Заїхати на пошту@1"),
    c("У неділю на двадцять хвилин подзвонити бабусі", "Подзвонити бабусі@2@-/20"),
    c("Щодня о десятій вечора читати пів години", "Читати@0@22:00/30*"),
    c("Сьогодні о п'ятій тренування і одразу після нього душ", "Тренування@0@17:00", "Душ@0"),
    c("Помити машину на вихідних", "Помити машину@1@-"),
    c("завтра опівдні дзвінок з Meta по дизайну", "Дзвінок з Meta по дизайну@1@12:00"),
    c("У четвер ввечері кіно з Олею, квитки на восьму сорок", "Кіно з Олею@6@20:40"),
    c("Завтра три години на диплом зранку", "Диплом@1@09:00/180"),
    c("Першого січня привітати батьків", "Привітати батьків@14@-"),
    c("Забрати посилку до шостої", "Забрати посилку@0"),
)

val blindEnglish1 = listOf(
    c("Tomorrow at nine pop into the bank, then at twelve thirty lunch with Kate", "Pop into the bank@1@09:00", "Lunch with Kate@1@12:30"),
    c("I should really sort the closet and water the plants", "Sort the closet@0@-", "Water the plants@0@-"),
    c("In three days at six pm parents' meeting", "Parents' meeting@3@18:00"),
    c("December twenty third office party at seven in the evening", "Office party@5@19:00"),
    c("Swimming on Tuesdays and Thursdays at eight in the morning", "Swimming@4@08:00*", "Swimming@6@08:00*"),
    c("Tuesday seminar from two to four", "Seminar@4@14:00/120"),
    c("Tomorrow manicure at three, oops, at four", "Manicure@1@16:00"),
    c("Buy milk, actually no, no milk, buy bread", "Buy bread@0"),
    c("Tomorrow at quarter to nine taxi to the airport", "Taxi to the airport@1@08:45"),
    c("hey, please write down that on Monday I have to hand in the report", "Hand in the report@3@-"),
    c("Tomorrow afternoon stop by the post office", "Stop by the post office@1"),
    c("On Sunday call grandma for twenty minutes", "Call grandma@2@-/20"),
    c("Every day at ten pm read for half an hour", "Read@0@22:00/30*"),
    c("Today at five workout and a shower right after", "Workout@0@17:00", "Shower@0"),
    c("Wash the car at the weekend", "Wash the car@1@-"),
    c("tomorrow at noon call with Meta about design", "Call with Meta about design@1@12:00"),
    c("Thursday evening movies with Olga, tickets are for eight forty", "Movies with Olga@6@20:40"),
    c("Tomorrow three hours on my thesis in the morning", "Thesis@1@09:00/180"),
    c("On January first congratulate my parents", "Congratulate my parents@14@-"),
    c("Pick up the parcel before six", "Pick up the parcel@0"),
)
