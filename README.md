# File Downloader

تطبيق أندرويد بسيط بينزّل ملفات من روابط عامة (http/https) على وحدة تخزين الجهاز،
وبيتبني تلقائيًا عن طريق GitHub Actions ويرفع الـAPK كـArtifact.

## المميزات
- حقل رابط + زر تحميل + مؤشر تقدم/حالة.
- تحقق من الرابط (لازم http أو https).
- التنزيل في الخلفية (coroutines) بواجهة مش بتتجمّد، مع إمكانية الإلغاء.
- قراءة البيانات على شكل chunks (64KB) لتقليل استهلاك الذاكرة مع الملفات الكبيرة.
- استخراج اسم الملف من `Content-Disposition` أو من الرابط، مع اسم افتراضي مناسب.
- الحفظ في `Download/FileDownloader` عن طريق MediaStore على أندرويد 10+، ومسار مباشر
  على الإصدارات الأقدم مع صلاحية التخزين.
- رسائل أخطاء واضحة: مفيش إنترنت، انتهاء المهلة، 403/404، انقطاع الاتصال.
- سجل بسيط للملفات المحمّلة: فتح الملف، ومعرفة/نسخ مساره.

## البناء
الـworkflow في `.github/workflows/build-apk.yml` بيبني APK تجريبي عند كل push على `main`
أو يدويًا من تبويب Actions، ويرفعه كـArtifact اسمه `file-downloader-debug-apk`.

محليًا: `gradle assembleDebug` (JDK 17، Gradle 8.7، AGP 8.5.2، Kotlin 1.9.24).

## هيكل المشروع
```
app/src/main/java/com/nova/filedownloader/MainActivity.kt   واجهة التطبيق
app/src/main/java/com/nova/filedownloader/FileDownloader.kt منطق التنزيل والتحقق والحفظ
app/src/main/java/com/nova/filedownloader/HistoryStore.kt   تخزين سجل التحميلات
app/src/main/java/com/nova/filedownloader/HistoryAdapter.kt قائمة السجل
app/src/main/res/...                                        الواجهات والنصوص والألوان
.github/workflows/build-apk.yml                             بناء الـAPK ورفعه
```
