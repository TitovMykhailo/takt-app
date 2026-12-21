package app.takt.logic

/**
 * Phrases written after the parser was tuned on the main corpora and never used to tune it: the honest measure of
 * how it does on speech it has not seen. First run, before any fix: ru 13/20, uk 13/20, en 13/20 (written later, same kinds of gaps) (approximate times «часов в
 * пять», «к десяти», «напомни …», asides «это на час где-то», «в 10 30»). Those gaps were then fixed, so this set
 * is no longer blind: the next batch of unseen phrases goes below it with its own first-run score.
 */
val heldOutRussian = listOf(
    c("Завтра к десяти к нотариусу", "К нотариусу@1@10:00"),
    c("Послезавтра часов в пять забрать ребёнка из садика", "Забрать ребёнка из садика@2@17:00"),
    c("В субботу утром на рынок, а потом к бабушке", "Рынок@1@09:00", "К бабушке@1"),
    c("Напомни в среду оплатить коммуналку", "Оплатить коммуналку@5"),
    c("ну это самое в четверг созвон с Димой в 11", "Созвон с Димой@6@11:00"),
    c("В понедельник в 8:15 планёрка на 45 минут", "Планёрка@3@08:15/45"),
    c("сегодня ещё постирать и погладить рубашки", "Постирать@0", "Погладить рубашки@0"),
    c("Через пару дней проверить анализы", "Проверить анализы@2"),
    c("Каждую среду в 19 хор", "Хор@5@19:00*"),
    c("Вечером, часов в восемь, ужин с Аней", "Ужин с Аней@0@20:00"),
    c("Завтра в 7 утра пробежка, в 9 работа, в 13 обед", "Пробежка@1@07:00", "Работа@1@09:00", "Обед@1@13:00"),
    c("до вечера отправить счёт клиенту", "Отправить счёт клиенту@0"),
    c("Срочно, сегодня, позвонить сантехнику", "Позвонить сантехнику@0"),
    c("Поменять резину, это на час где-то", "Поменять резину@0/60"),
    c("Завтра в обед встреча с Игорем", "Встреча с Игорем@1@13:00"),
    c("В пятницу, нет, в субботу поход в кино", "Поход в кино@1"),
    c("Позвонить маме. Позвонить маме.", "Позвонить маме@0"),
    c("Записаться к стоматологу на следующей неделе", "Записаться к стоматологу@3"),
    c("В 10 30 созвон", "Созвон@0@10:30"),
    c("в восемь вечера тренировка полтора часа", "Тренировка@0@20:00/90"),
)

val heldOutUkrainian = listOf(
    c("Завтра до десятої до нотаріуса", "До нотаріуса@1"),
    c("Післязавтра годині о п'ятій забрати дитину з садочка", "Забрати дитину з садочка@2@17:00"),
    c("У суботу вранці на ринок, а потім до бабусі", "Ринок@1@09:00", "До бабусі@1"),
    c("Нагадай у середу сплатити комуналку", "Сплатити комуналку@5"),
    c("ну це в четвер дзвінок з Дімою об 11", "Дзвінок з Дімою@6@11:00"),
    c("У понеділок о 8:15 планірка на 45 хвилин", "Планірка@3@08:15/45"),
    c("сьогодні ще попрати і попрасувати сорочки", "Попрати@0", "Попрасувати сорочки@0"),
    c("Через пару днів перевірити аналізи", "Перевірити аналізи@2"),
    c("Щосереди о 19 хор", "Хор@5@19:00*"),
    c("Ввечері, десь о восьмій, вечеря з Анею", "Вечеря з Анею@0@20:00"),
    c("Завтра о 7 ранку пробіжка, о 9 робота, о 13 обід", "Пробіжка@1@07:00", "Робота@1@09:00", "Обід@1@13:00"),
    c("до вечора надіслати рахунок клієнту", "Надіслати рахунок клієнту@0"),
    c("Терміново, сьогодні, подзвонити сантехніку", "Подзвонити сантехніку@0"),
    c("Поміняти шини, це десь на годину", "Поміняти шини@0/60"),
    c("Завтра в обід зустріч з Ігорем", "Зустріч з Ігорем@1@13:00"),
    c("У п'ятницю, ні, в суботу похід у кіно", "Похід у кіно@1"),
    c("Подзвонити мамі. Подзвонити мамі.", "Подзвонити мамі@0"),
    c("Записатися до стоматолога наступного тижня", "Записатися до стоматолога@3"),
    c("О 10 30 дзвінок", "Дзвінок@0@10:30"),
    c("о восьмій вечора тренування півтори години", "Тренування@0@20:00/90"),
)

val heldOutEnglish = listOf(
    c("Tomorrow around 10 the notary", "Notary@1@10:00"),
    c("Day after tomorrow at about five pick up the kids from school", "Pick up the kids from school@2@17:00"),
    c("Saturday morning farmers market and then grandma", "Farmers market@1@09:00", "Grandma@1"),
    c("Remind me on Wednesday to pay the utilities", "Pay the utilities@5"),
    c("uh so on Thursday a call with Dima at 11", "Call with Dima@6@11:00"),
    c("Monday 8:15 planning for 45 minutes", "Planning@3@08:15/45"),
    c("today also do the laundry and iron shirts", "Do the laundry@0", "Iron shirts@0"),
    c("In a couple of days check the test results", "Check the test results@2"),
    c("Every Wednesday at 7 pm choir", "Choir@5@19:00*"),
    c("In the evening, around eight, dinner with Anna", "Dinner with Anna@0@20:00"),
    c("Tomorrow 7 am run, 9 am work, 1 pm lunch", "Run@1@07:00", "Work@1@09:00", "Lunch@1@13:00"),
    c("send the invoice to the client by end of day", "Send the invoice to the client@0"),
    c("Urgent, today, call the plumber", "Call the plumber@0"),
    c("Change the tyres, should take an hour or so", "Change the tyres@0/60"),
    c("Tomorrow at lunch meeting with Igor", "Meeting with Igor@1@12:00"),
    c("Friday, no, Saturday movie night", "Movie night@1"),
    c("Call mum. Call mum.", "Call mum@0"),
    c("Book a dentist appointment next week", "Book a dentist appointment@3"),
    c("At 10 30 call", "Call@0@10:30"),
    c("eight pm workout for an hour and a half", "Workout@0@20:00/90"),
)
