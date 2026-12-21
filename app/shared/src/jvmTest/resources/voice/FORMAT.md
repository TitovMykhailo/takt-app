# Voice test sets: format

Plain text files, UTF-8. Each file holds cases for one language. They test what the app «Такт» (a day planner)
should write down from one spoken phrase. The phrase is what speech recognition returned, so it has no reliable
punctuation, may have recognition errors, fillers, self-corrections and run-on speech.

## Fixed context for every case

- Today is **Friday, 18 December 2026**. Now is **10:00**. Time zone Europe/Kyiv.
- Day offsets: 0 = today Fri 18, 1 = Sat 19, 2 = Sun 20, 3 = Mon 21, 4 = Tue 22, 5 = Wed 23, 6 = Thu 24,
  7 = Fri 25, 8 = Sat 26, 9 = Sun 27, 10 = Mon 28 … 14 = Fri 1 Jan 2027.
- A weekday name means the nearest such day **after** today: «в пятницу» = 7, «в субботу» = 1, «в понедельник» = 3.
- «На следующей неделе» without a day = any day from Monday 21 to Sunday 27: write `day=3-9`.
- «На выходных» without a day: `day=1-2`.
- A phrase without any day goes to today: `day=0`.

## Case layout

```
## ru-a-017 ordinary multi
> завтра в девять стоматолог а потом заехать в сервис
task: Стоматолог / К стоматологу | day=1; time=09:00
task: Заехать в сервис | day=1; after
```

- The header line: `## <id> <ordinary|hard> <tags…>`. **ordinary** = a phrase a typical person would say
  to a planner on a normal day (most cases). **hard** = deliberately tricky.
- `> phrase` — exactly one line, the recognised speech.
- Then one line per task the app must create, in the order they were said: `task: <title> | key=value; key; …`
  - Title: short, as a careful assistant would write it in the same language as the phrase, without the day, time,
    duration, priority words. Give alternatives separated by ` / ` when several are equally good.
    Keep the person's object: «позвонить маме», not «звонок».
  - Keys (leave a key out when the phrase says nothing about it — it is then not checked):
    - `day=N` or `day=N-M` (any day in the range is right).
    - `time=HH:MM` — an exact clock time was said (24-hour).
    - `time=-` — no time at all was said (no clock, no part of the day).
    - `time=morning|afternoon|evening|night` — only a part of the day was said («вечером», «после обеда» =
      afternoon, «перед сном» = night). Any time in that part is right; the app must not claim an exact time.
    - `time=ask:06:30/18:30` — the clock time is genuinely ambiguous (morning or evening) and a mistake could make
      the person miss something; the app should ask with these two options instead of guessing. Use it only when
      a sensible person really could not tell from the phrase («позвонить в половине седьмого»). «В 3 встреча»
      is not ambiguous (15:00 — nobody meets at 3 am), «в 7 ужин» is not ambiguous (19:00), «в 8 пробежка» is
      not ambiguous (08:00).
    - `dur=M` — a duration was named, in minutes.
    - `by=N` — a deadline day («до пятницы» = by=7, «к понедельнику» = by=3). `by_time=HH:MM` — a deadline hour
      («до обеда» = by_time=13:00, «до 18» = by_time=18:00).
    - `repeat=daily|weekdays|weekly:mon,wed|monthly|yearly` — a repeat was said.
    - `important` — urgent / important / обязательно / срочно / терміново was said.
    - `optional` — «если успею / если будет время / по возможности / if I have time» was said.
    - `after` — «потом / после этого / сразу после / then / after that» ties it to the previous task.
- `none` instead of task lines: the phrase holds nothing to plan (cancelled, small talk, «отмена, ничего не надо»).
- Replanning commands about the existing day use one `intent:` line instead of tasks:
  - `intent: late 60` — «я задерживаюсь на час» (minutes).
  - `intent: postpone_optional 1` — «перенеси всё необязательное на завтра» (day offset).
  - `intent: free 120 evening` — «освободи мне два часа вечером» (minutes, part of the day or `-`).
  - `intent: give_up_today` — «сегодня ничего не успеваю», «день пропал».
  - `intent: ended_early` — «встреча закончилась раньше», «освободился раньше».
  - `intent: break 15` — «мне нужен перерыв» (minutes; 15 when not said).
  - An addition that must not remove anything («добавь спортзал, но не убирай остальное») is an ordinary `task:`.

## Tags (any that apply)

multi, stream (long run-on speech), filler, correction (self-correction), negation, relative (relative dates or
times), ambiguous, deadline, repeat, priority, relation, duration, colloquial, incomplete, contradiction,
asr (speech-recognition errors), mixed (words from another language), replan.
