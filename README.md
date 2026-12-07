# File Downloader

تطبيق أندرويد بينزّل ملفات من روابط عامة (http/https)، وبيستخرج روابط الوسائط
(فيديو/صوت) من صفحات الوسائط العامة اللي مش بتنزّل ملف مباشر. البناء بيتم تلقائيًا
عبر GitHub Actions ويرفع الـAPK كـArtifact وكـRelease.

## المميزات
- حقل رابط + زر تحميل + زر لصق + زر استخراج، مؤشر تقدم ونسبة، وحالة واضحة، وزر إلغاء.
- تحقق من الرابط (مش فاضي + http/https).
- **فحص Content-Type صارم:** لو السيرفر رجّع `text/html` أو `application/xhtml+xml`
  (يعني رابط صفحة ويب زي `watch?v=...` مش ملف)، التحميل بيتوقف قبل ما يتكتب أي بايت
  على القرص، مفيش ملف .html بيتحفظ، وبيظهر تنبيه بالخيار إنه يحاول يستخرج الوسائط.
- **استخراج تدفقات الوسائط** من الصفحات العامة عبر yt-dlp (مكتبة
  [youtubedl-android](https://github.com/yausername/youtubedl-android) 0.18.1
  مع وحدة ffmpeg للدمج):
  - بيفحص كل صيغة (vcodec / acodec / الامتداد / الارتفاع / الـbitrate) ويصنّف الخيارات:
    **فيديو + صوت** (مدمج)، **فيديو فقط** بالدقة، **صوت فقط** بالـkbps.
  - بيمنع التكرار (خيار واحد لكل دقة، وأفضل bitrate).
  - الاختيار الافتراضي = أعلى دقة فيها فيديو.
  - لو المستخدم اختار "فيديو فقط" (تدفق DASH)، بينزّل أفضل مسار صوت ويدمجهم
    بـffmpeg في ملف MP4 واحد، وبعدها بيتحفظ في Downloads ويتشال المؤقت.
  - لو الدمج فشل: رسالة واضحة، ومفيش ملفات جزئية بتفضل.
  - بيشتغل على التدفقات العامة غير المشفّرة (non-DRM) ووفق شروط استخدام كل موقع.
- التنزيل في الخلفية (coroutines) بواجهة مش بتتجمّد، مع إلغاء.
- قراءة البيانات على شكل chunks (64KB) لتقليل استهلاك الذاكرة مع الملفات الكبيرة،
  متابعة التحويلات (redirects)، مهلة اتصال 20 ثانية وقراءة 30 ثانية.
- استخراج اسم الملف من `Content-Disposition` أو من الرابط، مع اسم افتراضي مناسب،
  وللاستخراج بيستخدم عنوان المقطع + الجودة.
- الحفظ في `Download/FileDownloader` عن طريق MediaStore على أندرويد 10+، ومسار مباشر
  على الإصدارات الأقدم مع صلاحية التخزين.
- رسائل أخطاء واضحة: مفيش إنترنت، انتهاء المهلة، 403/404، انقطاع الاتصال، مفيش تدفق.
- سجل بسيط للملفات المحمّلة: فتح الملف، ومعرفة/نسخ مساره.

## ملاحظات
- الـAPK بيتبني لمعمارية `arm64-v8a` فقط (كل أجهزة أندرويد الحديثة)، لأن محرك
  الاستخراج بيشحن python و yt-dlp و ffmpeg كـnative libs؛ الحجم الحالي ~45 ميجا.
- النسخة دي debug (موقّعة بمفتاح debug) ومخصصة للاستخدام الشخصي.

## البناء
`.github/workflows/build-apk.yml` بيبني عند كل push على `main` أو يدويًا:
JDK 17 + Gradle 8.7 + AGP 8.5.2 + Kotlin 1.9.24، وبعد البناء:
- يرفع الـAPK كـArtifact اسمه `file-downloader-debug-apk`.
- ينشر Release فيها الـAPK وملف `sha256` للتحميل المباشر.

محليًا: `gradle assembleDebug`.

## هيكل المشروع
```
app/src/main/java/com/nova/filedownloader/MainActivity.kt     الواجهة والتدفقات
app/src/main/java/com/nova/filedownloader/FileDownloader.kt   محرك التنزيل + فحص نوع المحتوى
app/src/main/java/com/nova/filedownloader/StreamExtractor.kt  استخراج روابط الوسائط (yt-dlp)
app/src/main/java/com/nova/filedownloader/HistoryStore.kt     تخزين سجل التحميلات
app/src/main/java/com/nova/filedownloader/HistoryAdapter.kt   قائمة السجل
app/src/main/res/...                                          الواجهات والنصوص والألوان
.github/workflows/build-apk.yml                               البناء + Artifact + Release
```
