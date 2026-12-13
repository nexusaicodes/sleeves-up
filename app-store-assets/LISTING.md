# App Store listing copy

The App Store Connect text for **Sleeves Up** on iPhone and iPad, in English (U.K.), the primary
language, and Arabic. Kept beside the app for the same reason as the Play listing
(`play-store-assets/LISTING.md`): a change to the app and a change to the words describing it land in
one commit.

**The Play listing's two rules and its vocabulary table bind every line here.** Nothing grades a day
and hours rank nothing; and a privacy claim is one to re-verify, not to assume. On iOS that claim
reads differently, because iOS has no internet permission to point at:

- **No network request.** The app opens no connection of its own: no `URLSession`, no networking
  library (GRDB is SQLite), and its only outside links are the privacy policy, opened in Safari, and
  the feedback email, opened in Mail. Re-check before every submission:
  `grep -rln "URLSession\|NWConnection\|Network\b" ios/SleevesUp ios/Common ios/SleevesUpWidgets`
  should list nothing.
- **No photo.** The gate reads `AVCaptureMetadataOutput`'s face objects (`FaceWatcher`): the camera
  reports a face's bounds and the app never receives a frame.
- **Backup.** The record is in the app group container, which the iPhone's own backup (iCloud or a
  computer) includes when the user has it on. The copy names that backup, as Android's names
  Android's, and never says the record cannot leave the phone.

---

## Name (30 max)

```
Sleeves Up
```

No published app holds the name today (the nearest is "SleeveUp", a trading-card app), but App
Store Connect confirms availability only when the name is reserved. If it is refused, use
`Sleeves Up: Show Up Daily` (25).

## Subtitle (30 max)

```
A day counts when you show up
```

## Promotional text (170 max)

Editable at any time without a new submission.

```
No account, no server, no photo. Check in with a face check that runs on your iPhone, and see every day you showed up, counted the same however long it was.
```

## Description (4000 max)

```
Sleeves up or sleeves down. There is no third state, and that is the whole app: a day counts because you showed up for it, not because its hours cleared a bar.

Sleeves Up is a private, on-device check-in tracker for solopreneurs, freelancers and remote workers — no account, no sign-in, no server.

A day counts because it has a session — no target to meet, no half-day tier, no deficit to fall into. A 45-minute day counts as a day you showed up for exactly as much as a nine-hour one. Your hours stay visible everywhere — totals, charts, the calendar, the CSV export — as a quantity, never as a grade.

HOW IT WORKS
• Check in to start a session, check out to end it. Your time for the day is the sum of your completed sessions.
• Every check-in and check-out is confirmed by a face check that runs on your iPhone. If it cannot complete, Face ID, Touch ID or your passcode confirms it instead.
• While you are checked in, the session runs as a Live Activity on your Lock Screen and in the Dynamic Island. Nothing is ever subtracted from a session.
• Sessions are immutable by design — no editing, no deleting, no manual entry.
• Forget to check out and the session closes at midnight, on the day it began.

WHAT YOU SEE
• A calendar that marks every day you showed up — one mark, the same for a short day and a long one
• Tap any day to see the sessions it held, start to finish, and what the day came to
• Reports with daily and monthly hours, when in the day your sessions start, and how many you run a day
• CSV export through the share sheet
• A Home Screen widget that opens the same face check, for the habit you pick
• In English or Arabic, following your iPhone's language

PRIVATE BY DESIGN
• Your session data lives on your iPhone. There is no account, no server and no sync. It leaves only in a CSV you export, or in your iPhone's own backup if you have that turned on.
• The app makes no network requests of its own, so it has nothing to upload anything to.
• No photo is ever taken. Your camera reports where a face is in view, as an outline, and the app reads only that outline — it never receives an image, so there is nothing to store, show, delete or leak.
• Face detection, not face recognition: the check confirms someone is there. It identifies no one and matches nothing.
• No ads. No analytics. No tracking.

HABITS
• Keep a separate record for each thing you are showing up for — the gym, the writing, the practice.
• Switch between them from the top of the screen. Each has its own calendar, reports and export.
• Nothing compares one habit with another. Each is its own record.

REMINDERS
• If you have not checked in to a habit, Sleeves Up reminds you around the time you picked for it, then again after 10 minutes (or the interval you choose for that habit), less often each time it is left alone, until you check in or skip the day.
• Check In, Snooze and Skip today sit on the reminder itself. Skipping is recorded nowhere; it only quiets that habit until tomorrow.
• Each habit has its own reminder time; two habits cannot share one.
• Each habit's reminder has its own switch in the habit's settings.
• A session left running gets a "Still checked in?" reminder every two hours, with a Check Out button that opens the face check.

WHO IT'S FOR
Solopreneurs, freelancers, consultants, students, and anyone working without external oversight who wants to build a consistent habit of showing up. Every day counts the same.

Sleeves Up is a self-discipline tool, not a substitute for any employer or legal time-keeping system.
```

## Keywords (100 max, comma-separated, no spaces after commas)

Words already in the name or subtitle are indexed without being repeated here.

```
habit tracker,check in,check out,time log,focus,freelancer,solopreneur,routine,discipline,private
```

## What's New

App Store Connect asks for it from the first update on; 1.0 had none. The text below is the first
update's, and is replaced wholesale at the next one. It follows the Play note's rules: written for
someone updating, and bound by the vocabulary table as a denial as much as a boast. It says
"cleared" where Play says "swiped away", the iOS word for dismissing a notification; on both, a
dismissed reminder counts as one left alone.

```
Habit reminders now carry Check In, Snooze and Skip today. A snoozed reminder rings again after 10 minutes — choose 10 to 45 minutes for each habit — and one cleared or left alone waits longer each time, up to an hour, until you check in or skip the day. Skipping is recorded nowhere. Two habits can no longer share a reminder time; where two did, the newer one moved to the nearest free time. Your record carries over as it is.
```

---

## Arabic (ar)

Entered under the Arabic localization in App Store Connect. Modern Standard Arabic in the app's own
words (الحضور for showing up, عادة for a habit, never هدف), with Latin digits, as on screen; the
product name stays in Latin script.

### Name

```
Sleeves Up
```

### Subtitle (30 max)

```
يُحتسب اليوم لأنك حضرت
```

### Promotional text (170 max)

```
بلا حساب، وبلا خادم، ولا تُلتقط أي صورة. سجّل حضورك بفحص للوجه يجري على iPhone، وشاهد كل يوم حضرت فيه، يُحتسب بالقدر نفسه مهما طال.
```

### Description (4000 max)

```
الأكمام مشمّرة أو منزلة، ولا حالة ثالثة بينهما — وهذا هو التطبيق كله: يُحتسب اليوم لأنك حضرت له، لا لأن ساعاته تجاوزت حدًّا ما.

Sleeves Up متتبّع خاص لتسجيل الحضور يعمل على جهازك، لروّاد الأعمال المستقلين والعاملين لحسابهم الخاص والعاملين عن بُعد — بلا حساب، وبلا تسجيل دخول، وبلا خادم.

يُحتسب اليوم لأن فيه جلسة — لا حدّ عليك بلوغه، ولا نصف يوم، ولا عجز تقع فيه. اليوم الذي حضرت فيه خمسًا وأربعين دقيقة يُحتسب تمامًا كاليوم الذي حضرت فيه تسع ساعات. وتبقى ساعاتك ظاهرة في كل مكان — في المجاميع والرسوم البيانية والتقويم وملف التصدير CSV — مقدارًا، لا تقديرًا.

كيف يعمل
• سجّل حضورك لتبدأ جلسة، وسجّل انصرافك لتنهيها. وقتك في اليوم هو مجموع جلساتك المكتملة.
• يُؤكَّد كل تسجيل حضور وانصراف بفحص للوجه يجري على iPhone. وإن تعذّر إتمامه، يؤكّده Face ID أو Touch ID أو رمز الدخول بدلًا منه.
• ما دمت مسجّلًا حضورك، تظهر الجلسة نشاطًا مباشرًا على شاشة القفل وفي Dynamic Island. ولا يُطرح شيء من أي جلسة أبدًا.
• الجلسات ثابتة عن قصد — لا تعديل، ولا حذف، ولا إدخال يدوي.
• إن نسيت تسجيل الانصراف، تُغلق الجلسة عند منتصف الليل، في اليوم الذي بدأت فيه.

ما تراه
• تقويم يضع علامة على كل يوم حضرت فيه — علامة واحدة، هي نفسها لليوم القصير والطويل
• انقر أي يوم لترى جلساته من بدايتها إلى نهايتها، وما بلغه ذلك اليوم
• تقارير بالساعات اليومية والشهرية، وبالوقت الذي تبدأ فيه جلساتك من اليوم، وبعدد الجلسات في اليوم
• تصدير CSV عبر قائمة المشاركة
• أداة على الشاشة الرئيسية تفتح فحص الوجه نفسه، للعادة التي تختارها
• بالعربية أو الإنجليزية، تبعًا للغة iPhone

خاص بطبيعته
• بيانات جلساتك محفوظة على iPhone. لا حساب، ولا خادم، ولا مزامنة. ولا تغادره إلا في ملف CSV تصدّره بنفسك، أو في النسخة الاحتياطية الخاصة بجهازك إن كانت مفعّلة.
• لا يُجري التطبيق أي اتصال بالشبكة من تلقاء نفسه، فلا جهة لديه يرفع إليها شيئًا.
• لا تُلتقط أي صورة. تُبلغ الكاميرا بموضع الوجه أمامها على هيئة حدود فقط، ولا يقرأ التطبيق سوى تلك الحدود — لا تصله أي صورة، فلا يوجد ما يُحفظ أو يُعرض أو يُحذف أو يتسرّب.
• كشفٌ عن وجود وجه، لا تعرّفٌ عليه: يتأكد الفحص من وجود شخص، ولا يحدد هوية أحد ولا يطابق شيئًا.
• لا إعلانات. لا تحليلات. لا تتبّع.

العادات
• احتفظ بسجل منفصل لكل شيء تحضر من أجله — النادي، أو الكتابة، أو التمرين.
• بدّل بينها من أعلى الشاشة. لكل عادة تقويمها وتقاريرها وتصديرها.
• لا شيء يقارن عادة بأخرى. كل عادة سجلّ قائم بذاته.

التذكيرات
• إن لم تسجّل حضورك في عادة ما، يذكّرك Sleeves Up قرابة الوقت الذي اخترته لها، ثم مجددًا بعد 10 دقائق (أو المدة التي تختارها لتلك العادة)، وتقلّ وتيرته كلما تركته، حتى تسجّل حضورك أو تتخطّى اليوم.
• تسجيل الحضور والغفوة وتخطّي اليوم على التذكير نفسه. ولا يُسجَّل التخطّي في أي مكان، وإنما يُسكت تلك العادة حتى الغد.
• لكل عادة وقت تذكيرها الخاص، ولا تشترك عادتان في وقت واحد.
• لتذكير كل عادة مفتاحه الخاص في إعدادات العادة.
• الجلسة التي تبقى مفتوحة يصلها تذكير «ما زلت مسجّلًا حضورك؟» كل ساعتين، مع زر لتسجيل الانصراف يفتح فحص الوجه.

لمن هذا التطبيق
لروّاد الأعمال المستقلين، والعاملين لحسابهم الخاص، والمستشارين، والطلاب، وكل من يعمل دون رقابة خارجية ويريد أن يبني عادة الحضور بانتظام. كل يوم يُحتسب بالقدر نفسه.

Sleeves Up أداة للانضباط الذاتي، وليس بديلًا عن أي نظام لتسجيل الوقت لدى صاحب عمل أو لأغراض قانونية.
```

### Keywords (100 max)

```
متتبع العادات,تسجيل الحضور,تسجيل الانصراف,وقت,تركيز,عمل حر,روتين,انضباط,خصوصية
```

### What's new

The first update's note, as the English one (مسحته, cleared, where Play says أزحته).

```
صارت تذكيرات العادات تحمل تسجيل الحضور والغفوة وتخطّي اليوم. ويرنّ التذكير المؤجَّل مجددًا بعد 10 دقائق — اختر من 10 إلى 45 دقيقة لكل عادة — أما الذي تمسحه أو تتركه فينتظر أطول في كل مرة، حتى ساعة، إلى أن تسجّل حضورك أو تتخطّى اليوم. ولا يُسجَّل التخطّي في أي مكان. ولم يعد بإمكان عادتين أن تشتركا في وقت تذكير واحد، وحيث اشتركتا انتقلت الأحدث إلى أقرب وقت متاح. وسجلّك باقٍ كما هو.
```

### Screenshot captions

The Arabic set, in the English table's order. A list rather than a table, because
`generate_screenshots.py` parses every table row of that shape as an English caption.

1. يُحتسب اليوم لأنك حضرت.
2. سجّل حضورك بفحص للوجه لا يلتقط أي صورة.
3. 23 يومًا من 30. الساعات رقم، لا تقدير.
4. سجلّ لكل عادة. ولا شيء يقارن بينها.
5. مؤقّت مباشر ما دمت حاضرًا. ولا يُطرح منه شيء.
6. اعرف متى تبدأ فعلًا. لا توجد فترة هي الصحيحة.
7. انقر أي يوم لترى كل جلسة فيه.
8. صدّر كل شيء. تلك النسخة ملكك.

---

## Screenshots

Eight per device class and language, composited by `generate_screenshots.py` from the captures in
`screenshots/<locale>/raw/<device>/` (see `README.md`), captions parsed from the table below and the
Arabic list above. App Store Connect needs one iPhone set and, since the app runs on iPad, one iPad
set; it scales them to the smaller sizes itself.

| Device | Canvas | Captured on |
|---|---|---|
| iPhone 6.9" | 1320×2868 | iPhone 17 Pro Max simulator |
| iPad 13" | 2064×2752 | iPad Pro 13-inch (M5) simulator |

| # | File | Shows | Caption |
|---|---|---|---|
| 1 | `01-calendar.png` | History: the summary month, binary, its gaps mostly at weekends | A day counts because you showed up. |
| 2 | `02-face-check.png` | The tour's face-check page, in the app's words | Check in with a face check that takes no photo. |
| 3 | `03-summary.png` | Reports: days shown up against days tracked, hours below, plain | 23 days out of 30. Hours are a number, not a grade. |
| 4 | `04-habits.png` | The Habits screen: three habits, each with its reminder time and nothing else | One record per habit. Nothing compares them. |
| 5 | `05-running.png` | Check-In with a session running | A live timer while you're in. Nothing gets subtracted. |
| 6 | `06-start-times.png` | Reports: the morning / afternoon / evening split | See when you actually start. No bucket is the right one. |
| 7 | `07-day.png` | History: a day's sessions, start to finish | Tap a day to see every session it held. |
| 8 | `08-export.png` | The share sheet over the CSV | Export everything. That copy is yours. |

Slots 1–3 and 6 hold the Play set's pitch and reasons. Slot 2 is the tour's page rather than the gate
itself, because the simulator has no camera and the gate would show its no-camera message. Slot 7 has
no Play counterpart. Neither set shows a privacy screen: both apps state their privacy through the
policy link in Settings.

The same exclusions as the Play set: no ring or bar filling toward a best, no duration-shaded
calendar, no superlative, no streak, and no perfect month.

---

## App Store Connect settings

- **Primary language:** English (U.K.). **Localizations:** Arabic.
- **Category:** Productivity. **Secondary:** Lifestyle.
- **Price:** Free. No in-app purchases.
- **Age rating:** 4+. Every questionnaire answer is None or No: there is no user-generated content,
  no web access, no messaging, no gambling and no medical claim.
- **App Privacy:** Data Not Collected. True as long as the app makes no network request (see the
  top of this file); re-answer it the day that changes.
- **Encryption:** answered in the build (`ITSAppUsesNonExemptEncryption` is `NO` in
  `ios/project.yml`), so no upload asks.
- **Support URL:** `https://nexusai.world` · **Marketing URL:** `https://nexusai.world`
- **Privacy policy URL:** `https://nexusai.world/sleeves-up/privacy`, the same page as Play's and
  `SettingsView`'s link. **It must describe the iOS app too** before submission: the camera's face
  metadata, the iPhone's backup, and no network request.
- **Copyright:** `2026 AI Nexus Consulting FZ-LLC`
- **Contact email:** `saksham@nexusai.world`

### App Review notes

```
Sleeves Up needs no account or sign-in.

Every check-in and check-out passes a presence check: the front camera reports where a face is in view, as an outline only (no image is captured or stored). If no face is found within 10 seconds, or the camera cannot detect faces, the screen offers "Use device unlock", which asks for Face ID, Touch ID or the passcode instead.

To try it: name the first habit on launch, tap Check In, pass the check, then Check Out the same way. History and Reports fill from completed sessions. The Home Screen widget and the Live Activity open the same check.

The app makes no network requests and collects no data.
```
