# دليل إضافة الأعمال إلى مكتبة VOD

هذا الدليل يشرح إدخال بيانات وصفية وروابط تشغيل مصرح بها فقط.

## 1. إضافة عمل إلى catalog.json

أضف كائناً داخل المصفوفة `items`:

```json
{
  "id": "movie-example-2026",
  "title": "اسم الفيلم",
  "original_title": "Original title",
  "type": "movie",
  "year": 2026,
  "genres": ["دراما", "غموض"],
  "country": ["فلسطين"],
  "audio_language": ["ar"],
  "subtitle_language": ["ar"],
  "poster": "https://example.org/poster.jpg",
  "synopsis": "ملخص قصير من صياغتك أو من مصدر يسمح بإعادة استخدامه.",
  "source_name": "اسم المصدر",
  "source_page_url": "https://example.org/title-page",
  "stream_url": null,
  "stream_authorized": false,
  "last_verified": null
}
```

### الحقول الأساسية

- `id`: معرّف فريد وثابت، ويفضل أحرفاً صغيرة وأرقاماً وشرطات.
- `title`: اسم العرض.
- `type`: إحدى القيم `movie` أو `series` أو `episode`.
- `stream_url`: اختياري. لا تضع فيه رابط صفحة العمل؛ يجب أن يكون رابط تشغيل مباشر HTTP(S) مصرحاً لك باستخدامه.
- `stream_authorized`: اجعله `true` فقط إذا كنت تملك الحق أو الإذن باستخدام رابط البث.
- `source_page_url`: صفحة معلومات العمل، وليست رابط تشغيل.

بقية الحقول اختيارية. استخدم `subtitle_language: ["ar"]` فقط عند توفر ترجمة عربية فعلية. للمسلسلات والحلقات يمكن إضافة `season`, `episode`, و`series_id`.

## 2. تسجيل مصدر

أضف مصدراً إلى `sources.json`:

```json
{
  "id": "source-example",
  "name": "اسم المصدر",
  "homepage": "https://example.org/",
  "content_types": ["metadata"],
  "authorization": "metadata-permitted",
  "checked_at": "2026-11-29",
  "notes": "وصف مختصر لنطاق البيانات وشروط استخدامها."
}
```

لا تسجل مصدراً على أنه يتيح البث أو إعادة التوزيع دون تحقق واضح من الإذن.

## 3. قائمة M3U

أضف إلى `playlist.m3u` روابط البث المباشر المصرح بها فقط:

```m3u
#EXTM3U
#EXTINF:-1 group-title="أفلام" tvg-name="اسم العمل",اسم العمل
https://example.org/authorized-stream.m3u8
```

لا تضع رابط صفحة ويب أو رابط صورة داخل M3U. لا يمكن ضمان أن كل صيغة VOD أو خاصية metadata مدعومة بالطريقة نفسها في جميع إصدارات MyTVOnline+؛ يلزم اختبارها على الجهاز.

## 4. التحقق والتحديث

- افتح Pull Request أو أرسل التغييرات إلى المستودع.
- فحص GitHub Actions يتحقق من بنية M3U وJSON ويحاول فحص روابط التشغيل الموجودة.
- نتائج HTTP لا تثبت وحدها امتلاك حقوق المحتوى، كما أن بعض الخوادم تمنع الفحص الآلي.
- الفحص اليومي لا يجلب أفلاماً أو حلقات تلقائياً ولا يستخرج روابط بث من مواقع خارجية.
