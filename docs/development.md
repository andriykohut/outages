# Development

Ukrainian power companies split their customers into outage groups and publish, several times a day, the hours each group will be without power (графіки погодинних відключень). This project reads those schedules, keeps every version, and tells phones by push notification when a group's schedule changes or tomorrow's appears. It covers Lvivoblenergo (Lviv oblast, groups 1.1 to 6.2), DTEK Kyiv Electric Grids (Kyiv city, 60 groups, 1.1 to 60.1), in Dnipropetrovsk oblast DTEK Dnipro Electric Grids (18 groups, 1.1 to 18.1) and ЦЕК (12 groups, 1.1 to 6.2), DTEK Odesa Electric Grids (Odesa oblast) and DTEK Kyiv Regional Electric Grids (Kyiv oblast without the city), each with groups 1.1 to 6.2, and Cherkasyoblenergo (Cherkasy oblast), Rivneoblenergo (Rivne oblast), Prykarpattiaoblenergo (Ivano-Frankivsk oblast), Kharkivoblenergo (Kharkiv oblast), Khmelnytskoblenergo (Khmelnytskyi oblast), Kirovohradoblenergo (Kirovohrad oblast), Volynoblenergo (Volyn oblast), Sumyoblenergo (Sumy oblast), Mykolaivoblenergo (Mykolaiv oblast), Zakarpattiaoblenergo (Zakarpattia oblast), Chernihivoblenergo (Chernihiv oblast), Poltavaoblenergo (Poltava oblast), Zaporizhzhiaoblenergo (Zaporizhzhia oblast) and Zhytomyroblenergo (Zhytomyr oblast), each with groups 1.1 to 6.2, Chernivtsioblenergo (Chernivtsi oblast, groups 1 to 12), Ternopiloblenergo (Ternopil oblast, groups 1.1 to 6.2, and five more for the south of the oblast), and Khersonoblenergo (the city of Kherson, groups 1.1 to 6.3). DTEK's companies in Kyiv city and Dnipropetrovsk oblast and ЦЕК are read through YASNO, those in Odesa oblast and Kyiv oblast and Zhytomyroblenergo from files that a separate program makes from their sites, Kharkivoblenergo and Kirovohradoblenergo from their public Telegram channels, Chernihivoblenergo from the pictures and the messages in its channel, Volynoblenergo, Sumyoblenergo and Zakarpattiaoblenergo from the pictures on their sites, Khersonoblenergo from a PDF on its site and the Telegram channel of Kherson's city council, and the others from their own sites. Only for the three read through YASNO and the three read from files does it also tell when emergency shutdowns replace the schedule. Kharkivoblenergo, Kirovohradoblenergo, Chernihivoblenergo and Poltavaoblenergo announce in their channels, Sumyoblenergo among the news on its site, and Zaporizhzhiaoblenergo next to its schedules, emergency shutdowns during which their schedules may not hold, and the app says so next to the hours. It does the same when the banner on the site of one of the two DTEK companies read from files names only some places, or uses words that are not known, and when DTEK announces emergency shutdowns in their region in its Telegram channel. The other companies' schedule data does not report them. Mykolaivoblenergo and the sites of these two DTEK companies also mark hours in which an outage is only possible. They travel apart from the outages, a switch in the app shows them, and they cause no push, alert or countdown. The half-hour of switching after an outage at Poltavaoblenergo, when "there may be no power", is a possible outage too, because the operator does not count it as a part of the outage. Mykolaivoblenergo's site also shows which queues are under emergency shutdowns, which is not read. Chernihivoblenergo publishes a picture for each day and then changes it in sentences, some of them only for a few districts. The hours of such a change count as possible outages too, because the groups are the same in the whole oblast. So do the hours that Zaporizhzhiaoblenergo publishes only for some districts. Chernivtsioblenergo marks the half-hour after an outage as possibly with power («МЗ»); its announcements leave it out of the hours with power, so it counts as a part of the outage. So does the half-hour of switching that Ternopiloblenergo has on each side of an outage. The south of Ternopil oblast has its own groups 1.1, 3.1, 4.2, 6.1 and 6.2 with other hours, so it is a source of its own, `ternopil-south`. Khersonoblenergo has one table of hours for every day, in which outages are only possible, and announces each outage shortly before it starts; the council's channel passes these announcements on. The table's hours are possible outages and the announced ones are outages. A day without announcements says nothing about the outages to come, so the source is marked `announcesLate`: the app always shows its possible hours, without the switch, and neither the server nor the app reports a day that has no announced outage as a published schedule. An announcement that cannot be read makes the source fail for an hour after it was posted, and the table's hours stay possible. Another company is added as a schedule source in `core` and the server. The app takes its region list from the server, so it offers an added source without an update, but it can read directly only the sources it was built with. The Telegram channels and the files are read by the server alone, and the sites of Poltavaoblenergo and Zaporizhzhiaoblenergo can be reached only from Ukraine.

## How the operators are read

This is an independent project. It is not affiliated with or endorsed by Lvivoblenergo (ПрАТ «Львівобленерго»), DTEK, ЦЕК, YASNO, Cherkasyoblenergo (АТ «Черкасиобленерго»), Rivneoblenergo (ПрАТ «Рівнеобленерго»), Prykarpattiaoblenergo (АТ «Прикарпаттяобленерго»), Kharkivoblenergo (АТ «Харківобленерго»), Khmelnytskoblenergo (АТ «Хмельницькобленерго»), Kirovohradoblenergo (ПрАТ «Кіровоградобленерго»), Volynoblenergo (ПрАТ «Волиньобленерго»), Sumyoblenergo (АТ «Сумиобленерго»), Mykolaivoblenergo (АТ «Миколаївобленерго»), Chernivtsioblenergo (АТ «Чернівціобленерго»), Ternopiloblenergo (АТ «Тернопільобленерго»), Zakarpattiaoblenergo (ПрАТ «Закарпаттяобленерго»), Chernihivoblenergo (АТ «Чернігівобленерго»), Poltavaoblenergo (АТ «Полтаваобленерго»), Zaporizhzhiaoblenergo (АТ «Запоріжжяобленерго»), Zhytomyroblenergo (АТ «Житомиробленерго») or Khersonoblenergo (АТ «Херсонобленерго»), nor with Kherson's city council. It reads the schedules from the public web pages and channels of these companies and the public APIs behind their websites, which are not documented and can change without notice. The companies' own websites and channels are the official sources.

The YASNO endpoints were found with the help of [ukraine-energy-monitor](https://github.com/fastiuk/ukraine-energy-monitor) (MIT).

The server identifies itself to every operator with its own User-Agent. It sends LOE one request at a time, polls the current schedules every two minutes, and fetches the larger menu only when it needs to and the archive at most every six hours. It polls YASNO every three minutes, one request at a time. It polls the sites of Cherkasyoblenergo, Rivneoblenergo, Prykarpattiaoblenergo, Khmelnytskoblenergo, Volynoblenergo, Sumyoblenergo, Mykolaivoblenergo, Chernivtsioblenergo, Ternopiloblenergo, Zakarpattiaoblenergo, Poltavaoblenergo, Zaporizhzhiaoblenergo and Khersonoblenergo and the channels of Kharkivoblenergo, Kirovohradoblenergo, Chernihivoblenergo and Kherson's council every five minutes, each source with one request at a time: up to three for Cherkasy, plus one for each earlier schedule of the day the first time it is needed, one for Rivne, for Ivano-Frankivsk one, or one per group while a schedule is published, one for Kharkiv, up to three for Khmelnytskyi, one for Kirovohrad, for Mykolaiv three, or one while no schedule is published, two for Chernivtsi, for Poltava two, and one more for the operator's channel while today has a schedule, one for Zaporizhzhia, for Kherson two, or one for 15 minutes after the operator's site failed, and after a start one more for each earlier page of the council's channel back to midnight, for Ternopil one per group while a schedule is published and two otherwise, for Volyn and for Zakarpattia one, for Chernihiv one, or up to three when the schedules of yesterday and today are not among the newest messages, and for Sumy one for each page of news up to the first post from before today, mostly one or two, and for these four plus one for each picture that it has not read yet. When a source (one of the twenty operators, of which Ternopiloblenergo is two sources) answers with an error or asks it to slow down, it backs off from that source alone. It never tries to get around bot protection.

Odesa region and Kyiv oblast are different: the server asks nothing of DTEK's sites. Every five minutes it reads one file for each of the two, which a separate program makes from DTEK's shutdowns page. That program is not part of this repository, and how it gets the pages is up to whoever runs it. With each file the server also reads the public page of DTEK's Telegram channel, because the banner on the site does not show all emergency shutdowns. Without the files (`DTEK_FILES_URL` below) the server does not offer the two regions.

Zhytomyr region is read in the same way, every five minutes from one file (`ZHYTOMYR_FILE_URL` below), without which the server does not offer it. The operator's site gives some programs, this server among them, a table with other hours that looks as valid as the real one. So the separate program has to read the site in two ways and renew the file only when both agree.

## What is in the repository

- `core/`: a Kotlin library shared by the server and the Android app. It holds the schedule model, the plug-in interface for schedule sources, the sources for Lvivoblenergo, YASNO, Cherkasyoblenergo, Rivneoblenergo, Prykarpattiaoblenergo, Kharkivoblenergo, Khmelnytskoblenergo, Kirovohradoblenergo, Volynoblenergo, Sumyoblenergo, Mykolaivoblenergo, Chernivtsioblenergo, Ternopiloblenergo, Zakarpattiaoblenergo, Chernihivoblenergo, Poltavaoblenergo, Zaporizhzhiaoblenergo, Khersonoblenergo and the files of DTEK's and Zhytomyroblenergo's pages with their strict parsers, the per-group comparison of two schedules, and the JSON models of the HTTP API and the push messages.
- `server/`: a Ktor server, built as a GraalVM native image. It polls the operators, stores every published version for twelve months in SQLite, serves the current schedules over a small read-only HTTP API, and sends Firebase Cloud Messaging pushes.
- `app/`: the Android app, built with Jetpack Compose and the Metro dependency injection framework. It shows the current power status and schedules of the places you add, notifies you of schedule changes, announced emergency shutdowns, upcoming outages, power return and a morning summary, pins a countdown to an outage and to its end, syncs in the background with push, reads the operator directly when the server gives no fresh answer, and provides a home-screen widget.
- `docs/design/`: the approved mockups of the app.
- `store/`: the script that builds the app's Google Play graphics (icon, feature graphic, screenshots) from the current code.

## Build and test

You need JDK 25. Gradle uses an installed JDK 25 and does not download one.

```sh
./gradlew check
```

This runs the tests of all three modules, the Android lint and the ktlint formatting check; `./gradlew ktlintFormat` fixes most formatting problems.

Building the app needs the Android SDK (`ANDROID_HOME`, or `sdk.dir` in `local.properties`). `app/google-services.json`, your Firebase project's client configuration, is optional: without it the app builds and runs but gets no push. To work on the server alone, add `-Poutages.serverOnly=true` to skip the app.

## Run the server

The server starts polling the operators as soon as it runs. With Gradle:

```sh
DB_PATH=/tmp/outages.db ./gradlew :server:run
```

With Docker, building the native image from the repository root (this needs several GB of memory):

```sh
docker build -f server/Dockerfile -t outages-server .
docker run --rm -p 127.0.0.1:8080:8080 -v outages-data:/data outages-server
```

The image runs as the distroless `nonroot` user (uid 65532). A named volume on `/data` works as is; a bind-mounted directory must be writable by that user. To send pushes, mount a Firebase service-account key, for example with `--mount type=bind,src=/path/to/key.json,dst=/run/secrets/fcm-service-account.json,readonly`. CI builds, smoke-tests and publishes the image to this repository's GitHub Container Registry when a change to `main` touches the server or its build.

The server reads these environment variables; an unset or blank variable takes its default:

| Variable | Default | Meaning |
| --- | --- | --- |
| `PORT` | `8080` | TCP port to listen on. |
| `DB_PATH` | `/data/outages.db` | SQLite database file, created on first start. |
| `FCM_SERVICE_ACCOUNT` | `/run/secrets/fcm-service-account.json` | Firebase service-account key. Without a file at this path, pushes are only logged; a file that is not a usable key stops the server at startup. |
| `POLL_INTERVAL_SECONDS` | `120` | Time between polls of LOE, at least 60. |
| `USER_AGENT` | `outages-server/0.1 (+https://github.com/andriykohut/outages)` | Sent with every request to the operators. |
| `POLTAVA_URL` | `https://www.poe.pl.ua` | Address at which the server reaches the site of Poltavaoblenergo, which can be reached only from Ukraine. A server elsewhere needs one that leads there. The certificate has to be the one of the host in this address. |
| `ZAPORIZHZHIA_URL` | `https://www.zoe.com.ua` | Address at which the server reaches the site of Zaporizhzhiaoblenergo, which can be reached only from Ukraine. A server elsewhere needs one that leads there. The certificate has to be the one of the host in this address. |
| `DTEK_FILES_URL` | none | Address of the folder with `odesa.json` and `kyiv-region.json`, whose form `DtekFileParser` describes. Without it the server does not offer Odesa region and Kyiv oblast. |
| `ZHYTOMYR_FILE_URL` | none | Address of the file with Zhytomyroblenergo's hours, whose form `ZhytomyrFileParser` describes. Without it the server does not offer Zhytomyr region. |

The HTTP API:

- `GET /v1/sources`: the supported sources and their groups.
- `GET /v1/sources/{id}/schedule`: the latest schedule of each day from today (in Kyiv) on, and when the source was last fetched successfully.
- `GET /v1/sources/{id}/groups/{group}/history`: the hours without power of one group on each day of the last year on which the source was read, whether it was under emergency that day, and every version of today's schedule for it.
- `GET /health`: each source's last success and last error, with the addresses that the server asked left out, and whether pushes go to FCM or only to the log. It answers 503 when no source at all has been fetched successfully in the last 30 minutes.
- `GET /metrics`: when each source was last read and how its last poll ended, in Prometheus' text format. Block it in your reverse proxy if it should not be public.

## Release the app

Raise `versionCode` and `versionName` in `app/build.gradle.kts`, and build with `./gradlew :app:assembleRelease`. The build signs with the key that the Gradle properties `outages.upload.storeFile` and `outages.upload.password` name, and with the debug key when they are not set. Every release must have the same signing key, because Android refuses an update signed with another one, and `app/google-services.json`, without which the app gets no push.

Attach the APK to a GitHub release as `outages.apk`: the download button in the README and Obtainium take the file from the latest release, and the button expects this name.
