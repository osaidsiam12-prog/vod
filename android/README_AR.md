# تطبيق رِواق Android / Android TV

هذه نواة تطبيق أصلية باستخدام AndroidX Media3 (ExoPlayer)، وليست APK جاهزة بعد.

## ما تم تضمينه
- تشغيل روابط HTTP/HTTPS المباشرة بصيغ MP4 وHLS عبر Media3.
- واجهة عربية أولية، إدخال رابط، عناصر تحكم Media3.
- نقطة تشغيل عبر Intent extra باسم `stream_url`.
- إدراج فئة `LEANBACK_LAUNCHER` لظهور التطبيق ضمن مشغلات التلفاز المتوافقة.
- رفض الروابط ذات المخططات غير HTTP(S).

## البناء
يتطلب JDK 17 وAndroid SDK Platform 35 وGradle 8.9 أو إصداراً متوافقاً مع Android Gradle Plugin 8.7.3:

```sh
cd android
gradle assembleDebug
```

الناتج المتوقع:
`android/app/build/outputs/apk/debug/app-debug.apk`

## ملاحظات مهمة
- لم يتم بناء APK أو اختبار التطبيق على Formuler Zx 5G في هذه المرحلة.
- Media3 لا يضمن دعم كل ترميزات الفيديو أو كل خوادم HLS.
- لا يوجد بعد تكامل مع catalog.json أو اختيار المواسم والحلقات؛ هذه المرحلة التالية.
- استخدم فقط روابط بث مباشر مصرحاً باستخدامها. لا يتجاوز التطبيق DRM أو قيود الوصول.
- لا يوجد cleartext HTTP مفعل افتراضياً؛ يفضل HTTPS.
