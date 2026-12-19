AUDIO STORY GENERATOR - native version
=====================================

Build (double-click, in this order is not required - each one is independent):
  build-windows.bat   ->  artifacts\windows\AudioStory-Setup-1.0.0-x64.exe   (Windows installer)
  build-android.bat   ->  AudioStory.apk                                      (Android, arm64)

Both builds use the SAME interface as the browser file (web\app.html).
The difference: transcription runs on whisper.cpp (native code) instead of the browser's WebAssembly,
so it is tens of times faster. If the native engine ever fails, the app falls back to the browser engine
automatically (slow, but it works).

Requirements (same as your Sajel project): Node.js 22 LTS. For Android also Android Studio (SDK) once.
Internet is needed during the build and for the first model download (inside the app).

Models (downloaded once inside the app, stored on the device):
  tiny ~75MB | base ~140MB | small ~470MB | large-v3-turbo (q5) ~570MB  <- best for Arabic poetry

Windows tips:
  - Settings > NVIDIA GPU checkbox (step 2): downloads the CUDA build of whisper.cpp (~700MB) once.
  - Keep this folder at a SHORT path (C:\audiostory).
If a build fails, send the log file it creates (build-windows-log.txt / build-android-log.txt).

ALIGNMENT UPDATE (text + audio -> reader file)
----------------------------------------------
- Desktop: word times now come from whisper.cpp DTW (token-level timing) - much more precise word starts.
  If an engine version does not support it, it falls back to the normal timing automatically.
- Mobile: fixed the time unit bug (times were 10x too small -> tracking raced ahead of the voice).
- Parts the engine skipped are listened to again on their own (short window = it does not skip them).
- Words the engine still did not hear are placed only on real speech (not on silences),
  and each line starts exactly where the voice starts after a pause.
- Words written in the text but not recited get a tiny slot, so tracking passes them instead of waiting.
- Rebuild both apps (build-windows.bat / build-android.bat) and re-create the reader files to get the new timing.

TRACKING UPDATE v3 (poetry / text + audio alignment)
----------------------------------------------------
- New aligner: every word of your text is compared with the engine's words using Arabic-aware similarity
  (confusable letters like ث/س ذ/ز/د ط/ت ق/ك count as small errors; و/ف/ال prefixes are compared separately),
  then ONE global best path is chosen that rejects impossible reading speeds.
  => A word repeated in two verses and skipped by the reciter in the first verse is no longer pulled
     to the second verse (that was what made the tracking stop and then rush).
- Words the engine did not hear are fitted onto the real speech bursts between pauses, and verse/hemistich
  starts land on the first voice after a pause. Words written but not recited get a tiny slot inside the pause.
- Reciter repeats a verse or hemistich => detected, and the tracking runs over the same words again while it is repeated.
- Separators (… *** /) are never highlighted.
- Reader: the highlight box updates every frame (60/s) instead of 4 times per second.
  New "⏱" button = sync offset for Bluetooth headphones (they delay the sound); it is remembered.
- Rebuild both apps and re-create the reader files to get the new tracking.

PRECISE ALIGNMENT (v4) — text + audio, manual transcription
-----------------------------------------------------------
- New choice under the text box: "⚡ عادية" (Whisper, as before) or "🎯 دقيقة".
  "دقيقة" = everything from the normal mode, then an Arabic wav2vec2 model
  (onnx-community/wav2vec2-base-arabic-without-reused-en-token-ids-v1-ONNX, Apache-2.0)
  force-aligns every verse letter by letter to set the exact start/end of each word (also inside repeats).
- The model (~95MB) downloads once (internet needed the first time), is stored on the device (IndexedDB),
  and works offline afterwards. Works the same in the desktop app, the Android app and the browser.
- If the model can't load, or it isn't confident about a verse, that verse simply keeps the Whisper timing.
- Arabic only for now (English texts use the normal timing).
- Every verse start is snapped to the first sound of the verse (2 ms resolution) in BOTH modes.
- Reader: the box moves to the next verse 1 ms before its first letter (a playback clock fills the gaps
  between the browser's time updates). Timings are stored to the millisecond.
- Poem mode: every verse stays on one line (only that verse's font shrinks to fit); a very long verse
  breaks at the hemistich separator, never in the middle of a hemistich.
- Android: package.json now includes "buffer" (newer whisper.rn needs it) so the build doesn't fail.

MOBILE BIG MODEL (v5.1) — MMS-300M forced aligner running natively on the phone (ONNX Runtime 1.27: 8-bit MatMulNBits works on ARM64; 1.22 only had 4-bit)
------------------------------------------------------------------------------
- On Android, "🎯 دقيقة" now uses MMS-300M forced aligner (stxpan/mms-300m-fa-onnx-int8, ~364MB, CC-BY-NC-4.0:
  non-commercial use only) running directly on the phone with Microsoft ONNX Runtime (not inside the web view).
- New native module: modules/onnx-fa (local Expo module, picked up automatically by autolinking; no manual steps).
- Safety limits: 4 CPU cores max, one verse at a time (max 25 s), free-memory check before loading
  (< 900 MB free => uses the light model instead), model unloaded right after alignment, screen kept awake while working,
  2-minute timeout per verse, stops after 5 errors and keeps Whisper timing.
- Download resumes if the connection drops and is verified with its SHA-256 before use.
- If anything fails on the phone, it falls back to the light model, then to Whisper timing. The desktop app keeps the
  light model (better for a weak PC).
- Arabic text is converted to Latin letters for this model (sun-letter assimilation, long vowels, tashkeel if present).

PROJECTS + RESUME + BACKGROUND (v5.2, mobile)
------------------------------------------------------------------------------
- Home screen on open: "+ مشروع جديد" and the list of projects (name, size, status, live progress).
  Everything in a project (audio, text, settings, log, results) is saved automatically on the phone.
- Size of every project + total used space. Delete => goes to "المحذوفات" (trash) and is removed for good
  automatically after 3 days (restore or delete forever any time before that).
- Resume: the long file is processed in 1-minute pieces and each piece is saved as soon as it finishes,
  same for re-listened parts and for every verse of the precise alignment. If the app is closed or killed,
  open the project and press "▶ كمّل من آخر نقطة" -> it continues from the last saved piece (max ~1 minute redone).
  The result is identical to a run that was never interrupted. Changing the audio/text/model/language starts fresh.
- "⏸ إيقاف" button (and a "إيقاف" button in the notification): stops after the current step and saves everything.
- Background: while working, a notification with the progress keeps Android from stopping the app; the phone
  stays awake (partial wake lock). First run asks once to allow "unrestricted battery" (Samsung needs it).
  The web page gets high priority so it isn't killed in the background; if Android still kills it, the page
  reloads by itself and the project is marked "paused" to resume.
- Android 15 limits this kind of background work to ~6 hours a day; at the limit it pauses and saves cleanly.
- Fully closing the app (swipe away) still stops the work in this version; reopen + "كمّل" continues it.
- Downloads go straight to Download/AudioStory (no share sheet); if that fails, the share sheet is used.
- "🐢 وضع خفيف": same quality, slower: 2 cores instead of 4 + short pauses between pieces/verses, so the phone
  stays cool and usable. Can be switched on/off while it is running.
- After installing this version run a new Android build (new native code: notification service + downloads).

v5.2.1 fixes
- Background: page <-> app messages now use a direct native channel (AsBridge + evaluateJavascript) instead of
  react-native-webview messages, which Android pauses as soon as the app leaves the screen. The work keeps going
  with the app in the background. The remaining waits in the work path no longer use page timers (slowed in background).
- Resume: the audio file is recognised by its content (not its date), so saved pieces are reused even if the same
  file is picked again. On resume the log says that reading the audio + loading the model are redone first, then
  every saved piece is skipped.

v5.2.4 — 5.1 ENGINE + PROJECTS + NEW LOOK
- Transcription and alignment are exactly the 5.1 code (Whisper + optional MMS precise alignment, 5-minute pieces).
  Verified: the reader file is identical to 5.1 (normal and precise, 4-minute and 25-minute files), including after
  the app is closed in the middle and resumes.
- Kept: projects home screen, autosave, trash (auto-delete after 3 days), background notification + stop button,
  battery prompt, Download/AudioStory saving, light mode (2 cores + short pauses, same result).
- Resume: a project interrupted by closing the app opens and continues by itself from the last saved piece.
- Removed: the "MMS only" fast mode and the piece-by-piece reading of huge files.
- New look: no emoji, clean Samsung-Notes-like design (light/dark), orange accent, smooth animations.
  The reader page is unchanged from 5.1.
- Needs a new Android build (native code for the background channel).

v5.2.6
- Precise alignment speed (button under "دقيقة", phone only):
  * الأضمن: exactly 5.1 (your selected Whisper model). Verified identical to 5.1.
  * أسرع جداً: Whisper Tiny (q5_1, 6 cores) only locates the verses; MMS sets the timing like the safe mode.
- Big files (>100 MB) on the phone: Android decodes the audio once to a PCM file in the app's cache (any format,
  sample-accurate). Transcription AND precise MMS alignment read only the pieces they need, so precise alignment now
  works for any length, every 5-minute piece is saved, and a resume reuses the decoded file. Verified against the
  normal path on a 25-minute file: 1918/1920 words identical, the other 2 within 2 ms. The PCM file is deleted when
  the project finishes or is deleted (it takes ~115 MB per hour while working).
- Downloads with Arabic file names go to Download/AudioStory (fixed); if sharing opens instead, it says why.
- Needs a new Android build (new native code: PcmTools.kt).

== v5.2.7 ==
- الملفات الكبيرة: فك الصوت بيشتغل في خيط لوحده (الشاشة مابقتش بتقف على "نقل الملف 100%").
- فك الصوت أسرع بكتير: الكتابة والتحويل دفعة واحدة بدل عينة عينة، ومن غير انتظار زيادة بين أجزاء الملف.
- نقل الملف أسرع: فك الـ base64 والكتابة بقوا في أندرويد نفسه.
- الشاشة بتعرض كل ثانية فك الصوت وصل لحد فين، والسجل بيكتب وقت كل خطوة.
- حماية: لو فك الصوت ماتحركش دقيقة كاملة أو حصل خطأ ⇒ يكمّل بطريقة الملفات الكبيرة القديمة (من غير المحاذاة الدقيقة) بدل ما يعلق.
- لازم بيلد جديد (فيه تعديل في الكود الأصلي).

== v5.2.8 ==
- تثبيت بداية الأبيات في الملفات الكبيرة: بيقرا نص ثانية حوالين كل بيت بس (كان بيقرا دقيقة كاملة لكل بيت وده كان بيوقّع التطبيق)، وبيتحفظ كل 400 بيت، ولو وقع فيه 3 مرات بيعدّيه.
- كل خطوة بتكتب تحت الشريط هي فين ووصلت لحد فين (أماكن الكلام، المطابقة، إعادة السماع، التكرارات، تثبيت الأبيات، كتابة الملف).
- إعداد «أنوية المعالج» في الصفحة الرئيسية (2/4/6/8) — الافتراضي 6 — لـ Whisper و MMS وتجهيز الصوت. الوضع الخفيف لسه 2.
- تجهيز الصوت بيشتغل على كذا نواة (نفس الناتج بالظبط، اتجرّب عينة بعينة).
- تصغير الشاشة / تقسيمها / تدويرها مابقاش بيقفل التطبيق (plugins/withNoRestart.js).
- لازم بيلد جديد. نزّله فوق القديم ومتمسحش التطبيق — كل الشغل المتحفظ هيفضل.

== v5.2.8 + «MMS فقط (بدون Whisper)» ==
- اختيار جديد تحت «طريقة المحاذاة» (وضع المحاذاة + تفريغ يدوي): «MMS فقط (بدون Whisper)».
  Whisper مابيتحمّلش ولا بيشتغل خالص. الأوضاع القديمة (عادية / دقيقة / الأضمن / أسرع جداً) زي ما هي بالظبط.
- إزاي بيشتغل (موديل MMS لوحده):
  1) مخرجات CTC للصوت كله مرة واحدة: نوافذ 20 ث + 1.5 ث سياق من كل ناحية (23 ث، أقل من حد الـ 25 ث الآمن)، وكل نافذة بتتحفظ أول ما تخلص.
  2) فك جشع (greedy) لنفس المخرجات = نص تقريبي بأزمنته.
  3) مطابقة النص التقريبي مع نصك بعد التطبيع: نقاط ارتكاز (تسلسلات حروف فريدة، أو نادرة لو النص بيتكرر) + محاذاة تسلسلية
     ⇒ مدى زمني لكل سطر من نصك.
  4) محاذاة إجبارية دقيقة لكل سطر على مداه بس، من نفس المخرجات (الموديل مابيشتغلش تاني). حالة «كلام غريب» (زي <star>)
     في الأول والآخر وبين السطور بتبلع أي كلام مالوش نص من غير ما تبوّظ التوقيت.
  الزمن: الثانية = رقم الإطار × 0.02 (320 عينة / 16000) + بداية المقطع.
- الكلام المكتوب ومش مقروء (ثقة واطية / مدة قصيرة جداً / جزء مالوش أي تطابق) — بنفس زرار «الأضمن / أسرع جداً»:
  * الأضمن: السكون اللي حواليه بيتقسم عليه بالتساوي، والتتبع يمشي عليه بانتظام.
  * أسرع جداً: مابياخدش وقت، والتتبع مابيعدّيش عليه.
  بدايات الكلمات دايماً غير متناقصة على طول الملف.
- مابيقفش أبداً: نافذة فشلت (ذاكرة/خطأ ONNX/وقت) ⇒ نفس النافذة على جزئين أقصر (لحد 5 ث)؛ سطر فشل ⇒ نفس السطر على أجزاء أقصر؛
  لو كل المحاولات فشلت ⇒ كلماته تتوزّع على مداه بطريقة «الأضمن» والباقي يكمّل. الموديل مااتحمّلش خالص ⇒ توزيع احتياطي كامل.
  كل حاجة من دي بتتكتب في السجل بسببها.
- السجل بيكتب زمن كل مرحلة: قراية الصوت، تحميل الموديل، مخرجات MMS، الفك الجشع، المطابقة، المحاذاة الدقيقة، الكلمات غير المقروءة.
- الاستكمال: لو التطبيق اتقفل أو دوست «إيقاف»، «كمّل» بيبدأ من أول نافذة ناقصة (النتيجة نفسها بالظبط). نفس الملف + نص متغيّر ⇒ المخرجات المحفوظة
  بتتستخدم تاني والمحاذاة بتخلص في ثواني.
- «تسريع: تخطّي الأجزاء الصامتة تماماً»: اختياري ومقفول افتراضياً لأنه قد يغيّر النتيجة قليلاً.
- على الموبايل بيستخدم MMS الكبير (نفس تحميل «دقيقة»)؛ لو مش متاح (الكمبيوتر/المتصفح أو الذاكرة قليلة) بيستخدم موديل المحاذاة الخفيف بنفس الطريقة (عربي بس).
- مفيش تعديل في الكود الأصلي (Kotlin) ولا في ملفات البناء: build-android.bat / build-windows.bat زي ما هم، بس لازم بيلد جديد عشان الواجهة الجديدة تدخل التطبيق.

== v5.2.9 — اختيار الموديل في «MMS فقط»: MMS / العربي / الاتنين مع بعض ==
- تحت «MMS فقط» بقى فيه «الموديل اللي بيسمع الصوت»:
  * MMS: زي ما كان بالظبط (نفس الكود، نفس النتيجة، نفس نقاط الاستكمال). ده الافتراضي.
  * العربي: XLSR-53 العربي (jonatasgrosman/wav2vec2-large-xlsr-53-arabic) بصيغة ONNX int8 من parseh/aligner-ar
    (356MB، Apache-2.0، بصمة SHA-256 b9829586…5b75 بيتأكد منها بعد التنزيل). نفس حجم ومعمارية MMS ونفس دقة الإطار 0.02 ث،
    ونفس الخطوات بالظبط (مخرجات ← فك جشع ← مطابقة ← محاذاة إجبارية ← الكلمات غير المقروءة بـ«الأضمن / أسرع جداً»).
    بيشتغل على الموبايل بالمحرك الأصلي زي MMS. على الكمبيوتر/المتصفح أو لو الذاكرة قليلة ⇒ موديل المحاذاة العربي الخفيف (زي ما كان).
  * الاتنين مع بعض: MMS الأول وبعده العربي — كل واحد لوحده وموديل واحد بس في الذاكرة — وبعدين مقارنة كلمة كلمة:
    متفقين (فرق البداية ≤ 0.06 ث) ⇒ المتوسط؛ مختلفين ⇒ اللي مكانه متسق مع الكلمات اللي حواليه، ولو الاتنين متسقين ⇒ الأعلى ثقة؛
    واحد بس سمعها ⇒ نتيجته؛ الاتنين قالوا مش مقروءة ⇒ مش مقروءة. السجل بيكتب عدد الكلمات المتفق عليها والمختلف فيها وأرقام السطور.
    الوقت تقريباً الضعف. موديل فشل ⇒ نتيجة التاني لوحده. الاتنين فشلوا ⇒ نفس التوزيع الاحتياطي.
- الاختيار بيتحفظ مع المشروع وبيرجع معاه.
- الكود الأصلي: App.js بقى يعرف موديلين (كل واحد في فولدر لوحده: models/mmsfa و models/arfa)، و Kotlin زي ما هو من غير تعديل.
- لازم بيلد جديد بنفس build-android.bat.

== v5.3.0 — المجموعات: لحد 100 مشروع في صفحة واحدة ==
- في الشاشة الرئيسية زرار جديد «＋ مجموعة». المجموعة فيها لحد 100 مشروع عادي (نفس المحرك ونفس الحفظ ونفس الاستكمال)، كلهم في صفحة واحدة.
- إضافة الملفات (الخطوة 1):
  * «ملفات صوت / فيديو» و«ملفات نص TXT»: تختار كذا ملف مرة واحدة.
  * «ملف ZIP»: بيفكه لوحده (أسماء عربي UTF-8 أو ويندوز، وبيتجاهل ملفات الماك المخفية).
  * «مجلد كامل»: بياخد كل الصوت والفيديو والنصوص اللي فيه وفي المجلدات اللي جواه (الموبايل بيسأل عن إذن المجلد مرة).
  * أو تسحب الملفات والمجلدات على الصفحة (الكمبيوتر).
  * النصوص بتتقري UTF-8 أو UTF-16 أو ترميز ويندوز العربي القديم.
- الربط (الخطوة 2): 3 أعمدة — النصوص | المربوطين | الصوت والفيديو — كل عمود مترتّب بالاسم (1، 2، 10 مش 1، 10، 2).
  دوس على نص وبعدين على صوته (أو العكس) ⇒ الاتنين يتربطوا ويتشالوا من العمودين. دوس على زوج ⇒ يتفك ويرجع.
  «ربط تلقائي بالاسم» (نفس الاسم، أو نفس الرقم: «درس 01.txt» مع «lesson-1.mp3»)، «ربط بالترتيب»، «الباقي من غير نص» (تفريغ ذاتي)، «فك الكل».
- الإعدادات (الخطوة 3): الوضع (قصة / محادثة / محاذاة) + اللغة + طريقة المحاذاة (عادية / دقيقة / MMS فقط) لكل المشاريع.
  «إنشاء المشاريع» بيعمل مشروع لكل زوج (اللي ليه نص = تفريغ يدوي، واللي من غيره = تفريغ ذاتي).
- المشاريع (الخطوة 4): قائمة بكل المشاريع وحالة ونسبة كل واحد، بحث بالاسم أو الرقم، و«التالي اللي لسه».
  جوه أي مشروع: شريط فيه «السابق / التالي» و«طبّق على الكل» (بينقل كل إعدادات المشروع ده لكل المجموعة، من غير ما يغيّر الأسماء والنصوص)،
  و«‹ المجموعة» بيرجعك للصفحة.
  «شغّل الكل»: مشروع ورا مشروع بنفس المحرك. في وضع القصة/المحادثة ملف القصة بيتعمل لوحده بعد التفريغ.
  «إيقاف» بيقف بعد الخطوة الحالية ويحفظ. لو التطبيق اتقفل وهو شغال، بيكمّل لوحده لما تفتحه.
- التنزيل (الخطوة 5):
  * «تنزيل في الجهاز (مجلدات)»: الموبايل ⇒ Download/AudioStory/<اسم المجموعة>/<اسم المشروع>/ ؛ الكمبيوتر ⇒ تختار المكان.
    تنزيل نفس المجموعة تاني بيبدّل الملفات بدل ما يعمل نسخ (1).
  * «تنزيل ملف ZIP واحد» فيه نفس المجلدات.
  * اختيارات: كل مشروع في مجلد لوحده، حط ملف الصوت/الفيديو الأصلي جنبه، حط ملف النص جنبه.
- المحذوفات: المجموعة بتتنقل بكل مشاريعها وبترجع بكل مشاريعها.
- لازم بيلد جديد (فيه تعديل في الكود الأصلي: الحفظ في مجلدات + اختيار مجلد كامل على الموبايل).

== v5.3.1 ==
- «احفظ جنب الصوتيات (في نفس مجلدها)» في خطوة التنزيل بتاعة المجموعة: كل ملف ناتج بيتحفظ في نفس مجلد الصوتية وبنفس اسمها
  (درس 1.mp3 ⇒ درس 1.html جنبه). ده للصوتيات اللي جت من «مجلد كامل» على الموبايل، ولأي ملف على الكمبيوتر.
  الصوتية اللي اتاختارت ملف لوحدها (مش من مجلد) ملفها بيتحفظ في Download/AudioStory/<اسم المجموعة>.
- رقم الإصدار ظاهر تحت «مشاريعي» في الشاشة الرئيسية (AudioStory 5.3.1) عشان تتأكد إن التطبيق اتحدّث.
- build-android.bat بيكتب رقم الإصدار اللي بيبنيه، وبيوقف برسالة واضحة لو الواجهة اللي في المجلد نسخة قديمة.
  مهم: فك الملف الجديد في مجلد جديد فاضي، وشغّل build-android.bat من جوه المجلد ده نفسه.

== v5.3.2 — نص بس TXT ==
- في المجموعة (الخطوة 3) اختيار جديد «الملف الناتج»: «ملف قراءة HTML» أو «نص بس TXT».
- «نص بس TXT» = تفريغ بس: كل صوتية/فيديو بيطلع لها ملف TXT بنفس اسمها، مرتب في سطور وفقرات حسب سكتات المتكلم (سطر جديد عند سكتة أو آخر جملة، وفقرة جديدة عند سكتة طويلة). عربي أو إنجليزي.
- كل مميزات المجموعة زي ما هي: كذا صوتية مرة واحدة أو مجلد كامل أو ZIP، «شغّل الكل»، كل واحد في مجلد لوحده، «احفظ جنب الصوتيات» (درس 1.mp3 ⇒ درس 1.txt جنبه)، أو ZIP واحد.
- النص بيتحفظ لوحده، فمابيضيعش لو فتحت المشروع وعدّلت فيه.


== v5.3.3 — نص بس TXT: يشتغل من غير ربط ==
- في وضع «نص بس TXT»، زرار «إنشاء المشاريع» بيشتغل على طول: أي صوت/فيديو مالوش نص بيتفرّغ ذاتي (Whisper) ويطلع TXT بنفس اسمه.
- مش لازم تدوس «الباقي من غير نص» الأول. لو ضفت ملفات TXT وربطتها يدوي، المربوط بيستخدم نصه والباقي بيتفرّغ.
- لازم تنزّل موديل التفريغ مرة واحدة من جوه التطبيق (الأفضل للعربي: large-v3-turbo).

== v5.3.4 — نص بس TXT: دقة عالية على الموبايل ==
- في «نص بس TXT» اختيار جديد «دقة التفريغ»: «عالية» (الافتراضي) = موديل Whisper large-v3-turbo (q5، حوالي 570 ميجا، بيتنزّل مرة واحدة وبعدها أوفلاين) + beam search. بيطلّع نص بنقط وفواصل وعلامات استفهام.
- «سريعة» = الموديل المختار في المشروع زي ما كان.
- التفريغ كله محلي على الموبايل (مفيش سيرفر ولا اشتراك). أبطأ من الموديلات الصغيرة والموبايل بيسخن، فيفضّل الشاحن وشاشة مفتوحة.
- لازم بيلد جديد (فيه تعديل في App.js و bridge.js).

== v5.3.5 — الاتنين TXT + HTML، إيقاف حقيقي، نسبة حقيقية ==
- «الملف الناتج» فيه اختيار تالت: «الاتنين TXT + HTML». التفريغ بيتعمل مرة واحدة وبيطلع لكل صوتية ملف TXT وملف قراءة HTML (متحاذي) بنفس اسمها.
- «احفظ جنب الصوتيات» بيحط الاتنين (107.txt و107.html) جنب 107.mp3 في نفس المجلد (للصوتيات اللي جت من «مجلد كامل»).
- شيلنا beam search من الدقة العالية: نفس الموديل الكبير بس أسرع.
- «نص بس TXT» و«الاتنين» على أندرويد: الصوت بيتقطع قطع 60 ثانية بدل 5 دقايق: النسبة حقيقية (جوه وفي قايمة المجموعة) وكل قطعة بتتحفظ أول ما تخلص.
- زرار الإيقاف بيقطع الموديل الشغّال نفسه (كل أوضاع التطبيق). القطعة اللي كانت شغالة ماتتحفظش، وكل اللي قبلها محفوظ وبيكمّل من عنده.
- لازم بيلد جديد (فيه تعديل في App.js و bridge.js).

== v5.4.0 — وضع NPU (معالج الذكاء الاصطناعي) ==
- زرار «وضع NPU» في أعلى الشاشة الرئيسية: بيقلب التطبيق بين العادي و«وضع NPU».
  في وضع NPU الشكل بنفس ألوان التطبيق العادية (من 5.4.1 مابقاش أبيض وأسود)، وبس علامة «NPU» جنب اسم التطبيق والزرار ملوّن، عشان تعرف إنه شغال.
  الاختيار بيتحفظ ويفضل زي ما هو بعد قفل التطبيق وفتحه. (نفس المفتاح موجود كمان في «الإعدادات»).
- في وضع NPU التفريغ والمحاذاة بيحاولوا يشتغلوا على معالج الذكاء الاصطناعي، كله على الموبايل من غير أي سحابة:
  أ) محرك الكلام اللي في النظام (SpeechRecognizer.createOnDeviceSpeechRecognizer):
     * الصوت بيتحول لـ PCM 16-bit mono 16kHz (أي صيغة: MediaExtractor + MediaCodec) ويتبعت للمحرك كملف عن طريق EXTRA_AUDIO_SOURCE
       (جلسة مقطّعة EXTRA_SEGMENTED_SESSION). الطويل بيتقطع قطع 30 ثانية عند أهدى نقطة (مابيقطعش في نص كلمة).
     * بيطلب وقت كل كلمة (EXTRA_REQUEST_WORD_TIMING، أندرويد 14+). الكلمات اللي مالهاش وقت بتاخد وقتها من اللي قبلها واللي بعدها.
     * لو فيه نص يدوي: كلمات المحرك بتتطابق مع نصك بنفس المطابقة كلمة بكلمة اللي في التطبيق (مسار واحد شامل بمقارنة حروف
       مراعية للعربي، زي Levenshtein على مستوى الكلمة)، والكلمات اللي ماتطابقتش بتاخد وقتها من اللي قبلها واللي بعدها على الكلام الحقيقي.
     * اللغة الافتراضية عربي (ar) وتتغيّر من «الإعدادات» (ar-EG، ar-SA، … أو أي كود). المشاريع الإنجليزي بتستخدم en-US.
  ب) لو المحرك مش موجود أو مش بيقبل ملف صوت أو مابيدّيش وقت الكلمات (أو اللغة مش متنزّلة): التفريغ بيرجع لـ Whisper،
     وموديلات ONNX الموجودة (MMS والعربي في «دقيقة» و«MMS فقط») بتشتغل على NNAPI Execution Provider في ONNX Runtime
     (FP16)، ولو NNAPI فشل في التحميل أو في التشغيل بيرجع لـ CPU لوحده ويعيد نفس الجزء.
     Whisper: بيطلب تسريع GPU من whisper.rn؛ النسخة الحالية من whisper.rn على أندرويد بتشتغل على المعالج بس، فالسجل بيقول كده وبيكمّل عادي.
  - أي حاجة فشلت ⇒ الطريقة العادية من غير ما التطبيق يقع، ورسالة في السجل وتحت الشاشة: «وضع NPU: رجعنا للطريقة العادية — السبب».
  - «إيقاف» بيقطع محرك الكلام كمان. نقاط الحفظ بتاعة وضع NPU منفصلة عن العادي (الاستكمال في الوضع العادي زي ما هو بالظبط).
- «الإعدادات» ⇒ «اختبار NPU»: تختار ملف صوت (الاختبار على أول دقيقة منه، ومابينزّلش أي موديل) ويطلع تقرير:
  المحرك موجود ولا لأ واسمه، قِبل ملف الصوت ولا لأ، بيدّي وقت لكل كلمة ولا لأ، العربي مدعوم (متنزّل / مدعوم مش متنزّل / لا)،
  NNAPI اشتغل ولا رجع لـ CPU (MMS على أول 20 ثانية لو متنزّل)، والمدة مقارنة بالوضع العادي (Whisper لو فيه موديل متنزّل).
  زرار «نسخ التقرير»، وزرار «نزّل حزمة اللغة» لو العربي مدعوم بس مش متنزّل (النظام هو اللي بينزّلها).
- ملحوظة: NNAPI في أندرويد 15 بقى قديم (deprecated) وكتير من عمليات موديلات int8 مش مدعومة عليه، فممكن يرجع لـ CPU أو يبقى أبطأ —
  التقرير بيقولك اللي حصل فعلاً على موبايلك.
- كل الميزات القديمة زي ما هي: المجموعات ولوحة المطابقة و«اختار التسجيلات»، التصدير لمجلدات أو ZIP والحفظ جنب الصوت،
  HTML / نص بس TXT / الاتنين، الدقة العالية (large-v3-turbo)، الإيقاف الحقيقي وقطع 60 ثانية والنسبة الحقيقية، ووضع القصة بـ MMS.
- لازم بيلد جديد (فيه كود أصلي جديد: NpuSpeech.kt + NNAPI في OnnxFaModule.kt + أوامر جديدة في AsNativeModule.kt).
  التطبيق بيطلب إذن الميكروفون أول مرة تستخدم وضع NPU (بعض محركات الكلام بترفض من غيره حتى لو الصوت من ملف).

== v5.4.0 — المعالج (CPU / NPU / GPU) وترتيب المحاذاة ==
- ترتيب المحاذاة (على الموبايل): العربي ⇐ الموديل العربي الكبير (XLSR-53) بس، والإنجليزي ⇐ MMS-300M.
  «دقيقة» بقت شغالة للإنجليزي كمان (بـ MMS). و«MMS فقط» اسمها بقى «الموديل فقط» والموديل بيتحدد بلغة الصوت.
  مفيش نزول لموديل أضعف أبداً: لو الموديل القوي ماقدرش يشتغل (ذاكرة قليلة، تنزيل فشل، أخطاء متكررة) المشروع بيقف بالسبب
  وكل اللي خلص متحفظ ⇒ «▶ كمّل من آخر نقطة». (نسخة الكمبيوتر زي ما هي.)
- «الإعدادات» ⇒ «المعالج اللي يشغّل الموديلات» (أندرويد بس):
  • CPU: المعالج العادي — الأضمن.
  • NPU: معالج الذكاء الاصطناعي قدر المستطاع (محرك الكلام اللي في النظام للتفريغ، والموديل كله على NNAPI للمحاذاة)،
    واللي مايتعملش على الـ NPU يروح للاختيار التاني اللي تحدده: GPU أو CPU. «وضع NPU» في الشاشة الرئيسية = الاختيار ده.
  • GPU: كارت الشاشة (Vulkan) للمحاذاة.
- المحاذاة على الـ GPU (ncnn + Vulkan، fp32):
  • أول مرة بيتعمل جوه الموبايل نسخة GPU من نفس ملف الموديل اللي اتنزّل (~1.3GB للموديل، من غير أي تنزيل زيادة)،
    وبصمتها (SHA-256) بتتراجع — لو مختلفة مابتتستخدمش.
  • بتشتغل fp32 كامل: اتجربت هنا على Vulkan بنفس الكود اللي في التطبيق — توقيت كل كلمة مطابق للموديل الأصلي بالظبط
    (للعربي كمان أدق من نسخة الـ CPU المضغوطة int8 اللي ممكن تبعد لحد 180ms في بعض الكلمات).
  • لو الـ GPU وقع في التحميل أو في النص ⇒ نفس الجزء بيتعاد على CPU تلقائياً. لو التطبيق اتقفل فجأة مرتين وهو على الـ GPU
    ⇒ الـ GPU بيتقفل لوحده لحد ما تعمل «اختبار NPU و GPU».
- أي عملية ترجع للمعالج العادي (CPU) بدل اللي اخترته ⇒ إشعار أندرويد + رسالة + سطر في السجل بالسبب، دايماً.
  التفريغ بـ Whisper على أندرويد بيشتغل على الـ CPU بس (whisper.rn مافيهاش GPU على أندرويد)، فلو اخترت GPU هيطلع إشعار بكده.
- «اختبار NPU و GPU»: التقرير بقى فيه موديل المحاذاة (العربي الكبير للعربي، MMS للإنجليزي) على CPU و NPU و GPU:
  اشتغل ولا لأ والسبب، المدة أول مرة وبعد كده، ونسبة تطابق النتيجة مع الـ CPU، وأسرع واحد عندك.
- لازم بيلد جديد (كود أصلي جديد: GpuFa.kt + OnnxToNcnn.kt + asgpu.cpp + مكتبة ncnn في modules/onnx-fa/android/ncnn).
  البناء بينزّل CMake 3.22.1 لوحده لو مش موجود (أول مرة بس).

== v5.4.1 — إصلاحات من التجربة على الموبايل ==
- «إيقاف» بقى فوري: الشغل بيقف على طول (مش بعد الخطوة الحالية) وكل اللي خلص بيتحفظ، وبعدها «كمّل من آخر نقطة».
  العملية اللي كانت شغالة على الجهاز وقت الإيقاف بتتقفل لوحدها، والتشغيل الجاي بيستناها تخلص الأول عشان مايحصلش تداخل.
  نفس الكلام في «تشغيل الكل» في المجموعة.
- مشروع جديد ⇒ نافذة فيها نفس اختيارات المجموعة بالظبط بس لمشروع واحد: الناتج (ملف قراءة HTML / نص بس TXT / الاتنين)،
  دقة التفريغ (Large-v3-turbo أو الموديل الحالي)، الوضع (قصة / محادثة / محاذاة)، عدد المتحدثين، اللغة، وطريقة المحاذاة.
  «الناتج» و«دقة تفريغ النص» موجودين كمان في الخطوة 1 تغيّرهم وقت ما تحب، وزرار «حمّل ملف النص (TXT)» بيظهر لما النص يجهز.
- وضع NPU: التفريغ كان بيفشل بـ «لم يتم العثور على كلام» لأن حزمة لغة محرك الكلام مش متنزّلة على الموبايل (خطأ 13).
  دلوقتي: التطبيق بيطلب من النظام ينزّل الحزمة (مرة واحدة) ويكمّل المرة دي بـ Whisper من غير ما يقف، ومن التشغيل الجاي
  التفريغ بيبقى على الـ NPU. أي خطأ تاني من المحرك (لغة مش مدعومة، إذن، المحرك رفض الصوت…) ⇒ نفس القطعة بتتعاد بـ Whisper.
  القطع اللي كانت اتحفظت فاضية من 5.4.0 مابتتستخدمش تاني.
- المحاذاة في وضع NPU: لو الـ NPU مابيدعمش كل عمليات الموديل بيتفتكر ده، والمرات الجاية بيروح على الاختيار التاني على طول
  (من غير ما يضيّع وقت في المحاولة كل مرة). «اختبار NPU و GPU» في الإعدادات بيجرّبه تاني ويحدّث ده.
- رسايل الأخطاء الإنجليزي الطويلة (ORT_FAIL…) بقت سبب قصير مفهوم بالعربي، والتنبيهات بقت لون برتقالي بدل الأحمر.
  بعد «إيقاف» مافيش رسايل أخطاء من الحاجات اللي اتقطعت.
- وضع NPU بقى بنفس شكل وألوان التطبيق العادية (اتشال الأبيض والأسود)؛ بس علامة «NPU» والزرار الملوّن.
- لازم بيلد جديد (تعديل في NpuSpeech.kt).

== v5.4.2 — واجهة أندرويد الجديدة (الويندوز لم يتغير) ==
  - الويندوز: نسخة مجمّدة من واجهة 5.4.1 في desktop/app-windows.html، ولا يتأثر بأي تعديل في web/app.html.
  - أُزيل وضع NPU واختيار المعالج نهائياً. المحاذاة على كرت الشاشة (GPU) دائماً؛ إذا تعذّر ⇒ المعالج المركزي مع إشعار وسبب.
    Whisper على المعالج المركزي فقط.
  - الإعدادات ⇐ «دقة المحاذاة على كرت الشاشة»: 32 (الافتراضي، الأدق) أو 16 (أخف). إن أخرجت دقة 16 أرقاماً تالفة على الكارت
    يرجع تلقائياً إلى 32 على كرت الشاشة نفسه (لا إلى المعالج المركزي).
  - مشروع جديد بأسئلة: ماذا تريد؟ (نص فقط / قارئ متزامن / قصة تفاعلية: سرد أو محادثة + عدد المتحدثين) ⇐ لغة الصوت ⇐ هل لديك النص؟ ⇐ ملف الصوت.
    القصة للصوت الإنجليزي فقط. بلا نص ⇒ تفريغ تلقائي ويُحفظ TXT. النموذج يُختار تلقائياً حسب اللغة (العربي الكبير / MMS)، والوضع دائماً «الأضمن».
  - الحفظ بجانب ملف الصوت الأصلي وبالاسم نفسه (HTML + TXT)، ويُستبدل الملف القديم. يُطلب إذن المجلد مرة واحدة لكل مجلد؛ بدونه ⇒ Download/AudioStory.
  - فك الصوت على عدة أنوية بالتوازي (مطابق بت ببت للفك التسلسلي؛ عند أي اختلاف يرجع للفك التسلسلي تلقائياً).
  - كل النصوص بالفصحى، وأيقونات خطية أحادية اللون بدل الإيموجي.
