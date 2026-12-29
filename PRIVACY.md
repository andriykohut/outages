# Політика приватності

[English below](#privacy-policy)

Застосунок «Відключення» (Outages, `io.github.andriykohut.outages`) показує графіки відключень світла. У ньому немає реєстрації, реклами, аналітики й стеження.

Чинна з 30 грудня 2026 року.

## Що зберігається на телефоні

Ваші місця (назва, регіон і група), налаштування та графіки за останні дні зберігаються на телефоні. Вони не потрапляють у резервні копії Android. Щоб їх стерти, видаліть застосунок. Що з них надсилається через інтернет, описано нижче. Доступу до геолокації застосунок не просить.

## Що надсилається через інтернет

- **Наш сервер.** Застосунок завантажує графіки з `outages.orlyk.party`. У запиті є оператор вашого регіону, а коли ви відкриваєте історію місця, ще й його група. Назв місць у запитах немає. Як і більшість сайтів, сервер записує в журнал IP-адресу, час, адресу запиту й версію застосунку. Журнал потрібен лише для захисту від зловживань і пошуку несправностей; записи стираються автоматично, зазвичай приблизно за три тижні. Запити проходять через Cloudflare, яка теж бачить IP-адресу ([політика Cloudflare](https://www.cloudflare.com/privacypolicy/)).
- **Сповіщення.** Їх доставляє Firebase Cloud Messaging від Google. Google отримує ідентифікатор встановлення застосунку, його версію та групи, на зміни яких він підписаний. Ми не отримуємо цього ідентифікатора й не знаємо, хто підписаний ([приватність у Firebase](https://firebase.google.com/support/privacy)).
- **Оператор вашого регіону.** Якщо наш сервер не дає свіжого графіка, застосунок бере його напряму: для Львівської області з `api.loe.lviv.ua` (Львівобленерго), для Києва й Дніпропетровської області з `app.yasno.ua` (YASNO), для Черкаської області з `www.cherkasyoblenergo.com` (Черкасиобленерго), для Рівненської області з `www.roe.vsei.ua` (Рівнеобленерго), для Івано-Франківської області з `be-svitlo.oe.if.ua` (Прикарпаттяобленерго), для Волинської області з `api-voe-poweron.inneti.net` (Волиньобленерго), для Сумської області з `www.soe.com.ua` (Сумиобленерго), для Миколаївської області з `off.energy.mk.ua` (Миколаївобленерго), для Хмельницької області з `hoe.com.ua` (Хмельницькобленерго), для Чернівецької області з `oblenergo.cv.ua` (Чернівціобленерго), для Тернопільської області з `api-poweron.toe.com.ua` (Тернопільобленерго), для Закарпатської області з `api-outage-zakarpat-energy.inneti.net` (Закарпаттяобленерго), для Полтавської області з `www.poe.pl.ua` (Полтаваобленерго), для Запорізької області з `www.zoe.com.ua` (Запоріжжяобленерго). Тоді ця компанія й ті, хто обслуговує її сайт, бачать IP-адресу телефона. Графіки Харківської, Кіровоградської, Чернігівської, Одеської, Київської та Житомирської областей і Херсона застосунок отримує лише від нашого сервера.

Усі з’єднання зашифровані (HTTPS). Ми не продаємо дані й не передаємо їх нікому, крім названих тут служб.

## Запитання

Пишіть на електронну адресу розробника, вказану на сторінці застосунку в Google Play, або [створіть звернення на GitHub](https://github.com/andriykohut/outages/issues), якщо запитання не особисте. Зміни цієї політики видно в [історії файлу](https://github.com/andriykohut/outages/commits/main/PRIVACY.md).

---

# Privacy policy

The app «Відключення» (Outages, `io.github.andriykohut.outages`) shows power-outage schedules. It has no sign-up, ads, analytics or tracking.

In effect from 30 December 2026.

## What stays on the phone

Your places (name, region and group), your settings and the schedules of the last few days are stored on the phone. They are not part of Android's backups. Uninstalling the app deletes them. The next section says which of them are sent over the internet. The app does not ask for access to your location.

## What is sent over the internet

- **Our server.** The app downloads the schedules from `outages.orlyk.party`. The request names your region's operator and, when you open a place's history, also its group. It never names your places. Like most websites, the server logs the IP address, the time, the address requested and the app's version. The log is used only to stop abuse and find faults; its entries are deleted automatically, usually after about three weeks. Requests pass through Cloudflare, which also sees the IP address ([Cloudflare's policy](https://www.cloudflare.com/privacypolicy/)).
- **Notifications.** Google's Firebase Cloud Messaging delivers them. Google receives an identifier of the app's installation, the app's version and the groups whose changes it is subscribed to. We do not receive that identifier and do not know who is subscribed ([privacy in Firebase](https://firebase.google.com/support/privacy)).
- **Your region's operator.** When our server cannot give a fresh schedule, the app reads it directly: for Lviv region from `api.loe.lviv.ua` (Lvivoblenergo), for Kyiv and Dnipropetrovsk region from `app.yasno.ua` (YASNO), for Cherkasy region from `www.cherkasyoblenergo.com` (Cherkasyoblenergo), for Rivne region from `www.roe.vsei.ua` (Rivneoblenergo), for Ivano-Frankivsk region from `be-svitlo.oe.if.ua` (Prykarpattiaoblenergo), for Volyn region from `api-voe-poweron.inneti.net` (Volynoblenergo), for Sumy region from `www.soe.com.ua` (Sumyoblenergo), for Mykolaiv region from `off.energy.mk.ua` (Mykolaivoblenergo), for Khmelnytskyi region from `hoe.com.ua` (Khmelnytskoblenergo), for Chernivtsi region from `oblenergo.cv.ua` (Chernivtsioblenergo), for Ternopil region from `api-poweron.toe.com.ua` (Ternopiloblenergo), for Zakarpattia region from `api-outage-zakarpat-energy.inneti.net` (Zakarpattiaoblenergo), for Poltava region from `www.poe.pl.ua` (Poltavaoblenergo), for Zaporizhzhia region from `www.zoe.com.ua` (Zaporizhzhiaoblenergo). That company and those who run its site for it then see the phone's IP address. The schedules of Kharkiv, Kirovohrad, Chernihiv, Odesa, Kyiv (the city of Kyiv aside) and Zhytomyr regions and of the city of Kherson come only from our server.

All connections are encrypted (HTTPS). We do not sell data, and we share it with no one but the services named here.

## Questions

Write to the developer's email address on the app's Google Play page, or [open an issue on GitHub](https://github.com/andriykohut/outages/issues) if the question is not personal. Changes to this policy are visible in the [file's history](https://github.com/andriykohut/outages/commits/main/PRIVACY.md).
