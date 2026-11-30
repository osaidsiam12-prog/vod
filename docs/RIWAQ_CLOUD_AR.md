# سحابة رِواق — دليل الإعداد

## البنية

- **Supabase Postgres/Auth:** بيانات الكتالوج، الحسابات، المفضلة، وتقدم المشاهدة.
- **Cloudflare R2:** ملفات الفيديو الخاصة فقط.
- **Cloudflare Worker:** بوابة بث تتحقق من جلسة Supabase، وتتحقق من نشر العنصر وملف الوسائط، ثم تقدم الملف من R2 مع دعم HTTP Range اللازم للتقديم والاستئناف.
- **GitHub:** الكود والترحيلات وأدوات الاستيراد؛ لا تُرفع إليه ملفات الفيديو أو رموز البث.

لا تُخزّن روابط HLS الموقعة أو رموز الوصول المؤقتة في الكتالوج. جدول `media_assets` يحفظ مفتاح R2 الخاص، ولا يُتاح قراءته من جلسات العميل. مفتاح Supabase service-role يبقى سرًا داخل إعدادات Worker فقط.

## 1) إعداد Supabase

1. أنشئ مشروع Supabase.
2. شغّل الترحيل `supabase/migrations/202611300001_riwaq_cloud.sql` عبر Supabase CLI أو SQL Editor.
3. أنشئ مستخدمًا إداريًا، ثم عيّن له claim في **app_metadata**: `{"role":"admin"}`. لا تضع الدور في user_metadata القابل لتعديل المستخدم.
4. انسخ Project URL و anon/publishable key فقط إلى إعدادات العميل.
5. لا تشارك service-role key مطلقًا.

### استيراد الكتالوج

تجهيز المتغيرات:
- `SUPABASE_URL`
- `SUPABASE_SERVICE_ROLE_KEY`

نفّذ معاينة أولاً:
```sh
python3 scripts/publish_catalog_to_supabase.py
```
ثم بعد مراجعة العدد:
```sh
python3 scripts/publish_catalog_to_supabase.py --publish
```
الاستيراد يرفع metadata فقط، ويجعل العناصر منشورة. لا يرفع ملفات الفيديو ولا يحوّل الروابط غير الموثقة إلى روابط تشغيل.

## 2) إعداد Cloudflare R2 وWorker

1. أنشئ R2 bucket خاصًا باسم `riwaq-media` (لا تفعّل Public Development URL).
2. اربط Worker الموجود في `cloudflare/worker` بالـ bucket binding المسمى `VIDEO_BUCKET`.
3. اضبط المتغيرات: `SUPABASE_URL`, `SUPABASE_ANON_KEY`, `ALLOWED_ORIGIN`.
4. أضف `SUPABASE_SERVICE_ROLE_KEY` و`MEDIA_TOKEN_SECRET` (قيمة عشوائية قوية لا تقل عن 32 حرفًا) كـ **Secrets** في Worker، وليس كـ vars أو في wrangler.toml. عبر Wrangler: `npx wrangler secret put SUPABASE_SERVICE_ROLE_KEY` ثم `npx wrangler secret put MEDIA_TOKEN_SECRET`.
5. انشر Worker بعد ضبط النطاق. يطلب العميل أولًا `POST /token/{asset_uuid}` مع `Authorization: Bearer <Supabase access token>`، فيتحقق Worker من المستخدم والمحتوى ثم يعيد رابط `/media/{asset_uuid}?token=...` صالحًا لمدة 6 ساعات. الرابط المؤقت يُنشأ وقت التشغيل فقط ولا يُحفظ في الكتالوج أو GitHub. يدعم مسار `/media/` طلبات Range/206، ويمكن استخدام عنوانه مباشرةً في HTML5 video وMedia3.
6. ارفع فقط ملفات تملك حق استضافتها، ثم أضف سجل `media_assets` من لوحة الإدارة مع مفتاح R2 الخاص ومعرّف عنصر الكتالوج، واجعل `is_published=true` بعد التحقق.

إصدار الرابط المؤقت يتطلب Bearer access token صالحًا من Supabase؛ بعد الإصدار يمكن لمشغل الفيديو استخدام الرابط دون ترويسة مخصصة. يلزم إكمال شاشة تسجيل الدخول وربط طلب إصدار الرابط بجلسة المستخدم قبل تفعيل تشغيل R2 في التطبيقات.

## 3) إعداد الويب

ضع Supabase Project URL و anon/publishable key في `cloud-config.js`. هذه قيم عميل عامة وليست أسراراً. اتركها فارغة لتعطيل السحابة والرجوع إلى `catalog.json`.

## 4) إعداد Android

مرّر الخاصيتين إلى Gradle محليًا (لا ترفع ملف الأسرار):
```properties
SUPABASE_URL=https://YOUR_PROJECT_REF.supabase.co
SUPABASE_ANON_KEY=YOUR_PUBLIC_ANON_KEY
```
ضعهما في `~/.gradle/gradle.properties` (أو مرّر القيم عبر `-P` عند البناء). لا تضعها في `android/local.properties` لأن Gradle لا يقرأه تلقائيًا كخصائص مشروع، بعد التأكد أن Git يتجاهله. عند تركهما فارغتين، يستخدم التطبيق الكتالوج العام كخطة بديلة.

## الحالة الحالية والحدود

هذه الدفعة توفر مخطط قاعدة البيانات، سياسات RLS، استيراد metadata، وممر بث R2 خاص. لم يتم إنشاء موارد Supabase/Cloudflare الفعلية لأن ذلك يتطلب حساباتك ومفاتيح مشروعك. لم يتم رفع فيديو أو تفعيل بث؛ لا تُعتبر الحلقة متاحة للتشغيل قبل إدخال ملف مصرح به واختباره.
