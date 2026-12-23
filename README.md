# Ukrainian power-outage schedules

Ukrainian power companies split their customers into outage groups and publish, several times a day, the hours each group will be without power (графіки погодинних відключень). This project reads those schedules, keeps every version, and tells phones by push notification when a group's schedule changes or tomorrow's appears. It starts with Lvivoblenergo (Lviv oblast, groups 1.1 to 6.2); other regions' companies can be added as schedule sources.

Status: in development.

## Not affiliated with Lvivoblenergo

This is an independent project. It is not affiliated with or endorsed by Lvivoblenergo (ПрАТ «Львівобленерго»). It reads the schedules from the public API behind LOE's website, which is not documented and can change without notice. LOE's own website and channels are the official source.

Towards LOE the server identifies itself with its own User-Agent, sends one request at a time, polls the current schedules every two minutes, fetches the larger menu only when it needs to and the archive at most every six hours, and backs off when LOE answers with an error or asks it to slow down. It never tries to get around bot protection.

## What is in the repository

- `core/`: a Kotlin library shared by the server and the Android app. It holds the schedule model, the plug-in interface for schedule sources, the Lvivoblenergo source with its strict parser, the per-group comparison of two schedules, and the JSON models of the HTTP API and the push messages.
- `server/`: a Ktor server, built as a GraalVM native image. It polls Lvivoblenergo, stores every published version for twelve months in SQLite, serves the current schedules over a small read-only HTTP API, and sends Firebase Cloud Messaging pushes.
- `app/`: the Android app, built with Jetpack Compose and the Metro dependency injection framework. It shows the current power status and schedules of the places you add, notifies you of schedule changes, upcoming outages, power return and a morning summary, pins a countdown to an outage and to its end, syncs in the background with push and an LOE fallback, and provides a home-screen widget.
- `docs/design/`: the approved mockups of the app.
- `store/`: the script that builds the app's Google Play graphics (icon, feature graphic, screenshots) from the current code.

## Build and test

You need JDK 21. Gradle uses an installed JDK 21 and does not download one.

```sh
./gradlew check
```

This runs the tests of all three modules, the Android lint and the ktlint formatting check; `./gradlew ktlintFormat` fixes most formatting problems.

Building the app needs the Android SDK (`ANDROID_HOME`, or `sdk.dir` in `local.properties`). `app/google-services.json`, your Firebase project's client configuration, is optional: without it the app builds and runs but gets no push. To work on the server alone, add `-Poutages.serverOnly=true` to skip the app.

## Run the server

The server starts polling LOE as soon as it runs. With Gradle:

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
| `USER_AGENT` | `outages-server/0.1 (+https://github.com/andriykohut/outages)` | Sent with every request to LOE. |

The HTTP API:

- `GET /v1/sources`: the supported sources and their groups.
- `GET /v1/sources/{id}/schedule`: the latest schedule of each day from today (in Kyiv) on, and when the source was last fetched successfully.
- `GET /health`: each source's last success and last error, and whether pushes go to FCM or only to the log. It answers 503 when a source has not been fetched successfully in the last 30 minutes.

## Privacy

The app's privacy policy is in [PRIVACY.md](PRIVACY.md). In short:

- No accounts and no sign-in.
- No analytics, tracking or ads.
- Pushes go only to topics, one per outage group (for example `loe-3.1`). The app will subscribe to the topics of the groups you choose; the server sends each change to a topic, holds no device tokens and does not know who is subscribed. Delivery goes through Google's Firebase Cloud Messaging.
- The server stores the published schedules and the fetch status of each source, nothing about the people who use it.

## Licence

This program is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version. It is distributed without any warranty. See [LICENSE](LICENSE) for the full text.

SPDX-License-Identifier: `GPL-3.0-or-later`
