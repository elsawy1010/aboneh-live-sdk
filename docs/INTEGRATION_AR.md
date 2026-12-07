# دليل تكامل «أبونيه لايف» (للمطوّر)

> **النسخة الإنجليزية هي المرجع:** `docs/INTEGRATION.md` و`docs/API.md` (ومعاهم PDFs). الملف ده عربي مختصر ومحدّث على إصدار 0.2.0.

خدمة بث مباشر بالفيديو من كاميرا موبايل السواق لأولياء الأمور، من داخل تطبيق أبونيه نفسه.
الفيديو WebRTC. أنت بتتعامل مع حاجتين بس: **API من سيرفرك** و**SDK كوتلن في التطبيق**.

## الفكرة في 6 خطوات
1. الولي يدوس «شوف لايف» في تطبيقكم.
2. **سيرفركم** يتأكد إن الولي ليه حق يشوف الرحلة، وينادي على `POST /v1/watch-requests` بالمفتاح السري.
3. الخدمة تسجّل الطلب وتبعت لسيرفركم `viewer_token` (مشاهدة فقط، صالح 10 دقايق) و`url`، ويتبعتوا لتطبيق الولي.
4. السواق يستلم الطلب من تطبيقكم (إشعار FCM من عندكم) ويوافق، وسيرفركم ينادي `POST /v1/token` ياخد `driver token`، والتطبيق يبدأ البث بالـSDK.
5. تطبيق الولي يدخل بالـSDK بـ`viewer_token` ويشوف الفيديو. أي ولي تاني بنفس الطريقة يدخل نفس الغرفة.
6. كل طلب بيتسجّل (مين طلب، لأنهي سواق، لأنهي رحلة وطالب). مفيش تسجيل فيديو افتراضي.

> **قاعدة أمان:** المفتاح السري (`x-api-key`) يفضل على سيرفركم فقط. ممنوع يتحط في التطبيق. التطبيق بياخد توكن قصير العمر بس.

## ما الذي يقرره سيرفركم
- مين الولي المسموح له يشوف رحلة أو طالب (الخدمة بتثق في سيرفركم).
- إشعار السواق بطلب المشاهدة (FCM). الخدمة بتوفر `GET /v1/watch-requests?trip_id=&driver_id=` لو عايزين polling.

## تركيب الـSDK (أندرويد)
المتطلبات: minSdk 24، Kotlin، إذن `CAMERA` (يطلبه تطبيقكم من المستخدم قبل بث السواق).

في `settings.gradle.kts` أضف المستودعين:
```kotlin
repositories { google(); mavenCentral(); maven("https://jitpack.io") }
```
وفي `build.gradle.kts` للتطبيق:
```kotlin
dependencies { implementation("com.aboneh:live:0.2.0") }   // من مستودع Maven الخاص بكم أو mavenLocal
```
أو انسخ ملف `aboneh-live-0.2.0.aar` لـ`libs/` وأضف: `implementation(files("libs/aboneh-live-0.2.0.aar"))` و`implementation("io.livekit:livekit-android:2.31.0")` و`implementation("androidx.core:core-ktx:1.13.1")`.

## نسخة Compose (0.2.0)
الـSDK بقى فيه سطح Compose جاهز: `rememberAbonehDriverSession()` و`AbonehDriverPreview` للسواق، و`rememberAbonehViewerSession()` و`AbonehViewerSurface` لولي الأمر، ومعاهم `stateAsState()` و`hasVideoAsState()` و`viewersAsState()`. الكود بالتفصيل في الدليل الإنجليزي (`INTEGRATION.md`). الـAPI القديم (View) شغال زي ما هو.

## كود السواق
```kotlin
val session = AbonehDriverSession(context)
// videoView من النوع AbonehVideoView في الـlayout (معاينة كاميرا السواق)
session.attachPreview(videoView)

// driverToken و serverUrl جايين من سيرفركم
lifecycleScope.launch { session.start(serverUrl, driverToken, frontCamera = true) }

session.switchCamera()   // أمامية <-> خلفية
session.stop()
// session.state (IDLE/CONNECTING/LIVE/ENDED/ERROR) و session.viewers: StateFlow
```

## كود ولي الأمر
```kotlin
val session = AbonehViewerSession(context)
session.attach(videoView)
lifecycleScope.launch { session.join(serverUrl, viewerToken) }   // viewerToken من سيرفركم
// session.hasVideo = true لما السواق يبدأ، session.state، session.participants
session.leave()
```
لو الولي دخل قبل ما السواق يبدأ، الصورة بتظهر لوحدها لما السواق يشغّل الكاميرا.

## الإنتاج والتشغيل
- الخدمة بتشتغل على سيرفر (LiveKit + API) يديره صاحب الخدمة. عنوان الاتصال (`url`) بيرجع في كل رد.
- شهادة HTTPS لازم تكون صالحة (الكاميرا والـWebSocket محتاجين اتصال آمن).
- افتح للإنترنت: المنفذ HTTPS الخاص بالخدمة، و7881/TCP و7882/UDP للوسائط.
- الجودة الافتراضية 540p (4:3) وتتخفض تلقائي مع ضعف الشبكة.

## أخطاء شائعة
| الرسالة | السبب |
|---|---|
| 401 invalid key | المفتاح السري غلط أو ناقص (`x-api-key`) |
| 400 missing: viewer_id | حقل ناقص في الطلب |
| `CAMERA permission is not granted` | التطبيق ما طلبش إذن الكاميرا قبل `start` |
| `Could not join the stream` | التوكن انتهى (10 دقايق للمشاهد) أو الرحلة غلط. اطلب توكن جديد |

## حدود النسخة الأولى (صراحةً)
- طلبات المشاهدة محفوظة في ذاكرة الخدمة (بتتمسح لو اتعملها restart) ولا يوجد إشعار FCM من الخدمة نفسها.
- لا يوجد تسجيل فيديو بعد. (قرار قادم: تسجيل للأدمن فقط.)
- لا يوجد iOS SDK حاليا.
