#!/usr/bin/env bash
# Starts the server image with an empty database and every operator unreachable, checks that it serves /v1/sources,
# an empty schedule for loe and cek, 404 for an unknown source and /metrics with every source, and that the container
# uses at most 100 MiB after 30 seconds, then removes the container. Exits non-zero, printing the server's log, on any
# failure.
#
# Usage: server/scripts/smoke.sh <image>
set -euo pipefail

image=${1:?usage: smoke.sh <image>}
max_mib=100

container=
body=$(mktemp)
cleanup() {
  local status=$?
  if [ -n "$container" ]; then
    if [ "$status" -ne 0 ]; then
      docker logs "$container" >&2 || true
    fi
    docker rm --force --volumes "$container" >/dev/null
  fi
  rm -f "$body"
  exit "$status"
}
trap cleanup EXIT

# The hosts of the operators resolve to the container itself, so the test neither depends on them nor sends them any
# requests. The files of DTEK's and Zhytomyroblenergo's pages are looked for there too, which makes the server offer their
# three regions.
container=$(docker run --detach --memory=128m --mount type=volume,dst=/data \
  --add-host=api.loe.lviv.ua:127.0.0.1 --add-host=app.yasno.ua:127.0.0.1 \
  --add-host=www.cherkasyoblenergo.com:127.0.0.1 --add-host=www.roe.vsei.ua:127.0.0.1 \
  --add-host=be-svitlo.oe.if.ua:127.0.0.1 --add-host=t.me:127.0.0.1 \
  --add-host=hoe.com.ua:127.0.0.1 --add-host=api-voe-poweron.inneti.net:127.0.0.1 \
  --add-host=www.soe.com.ua:127.0.0.1 --add-host=off.energy.mk.ua:127.0.0.1 \
  --add-host=oblenergo.cv.ua:127.0.0.1 --add-host=api-poweron.toe.com.ua:127.0.0.1 \
  --add-host=api-outage-zakarpat-energy.inneti.net:127.0.0.1 --add-host=www.poe.pl.ua:127.0.0.1 \
  --add-host=www.zoe.com.ua:127.0.0.1 --add-host=ksoe.com.ua:127.0.0.1 \
  --env DTEK_FILES_URL=http://127.0.0.1:1 --env ZHYTOMYR_FILE_URL=http://127.0.0.1:1/zhytomyr.json \
  --publish 127.0.0.1::8080 "$image")

base="http://$(docker port "$container" 8080/tcp | head -n 1)"
deadline=$((SECONDS + 20))
until [ "$(curl --silent --max-time 2 --output "$body" --write-out '%{http_code}' "$base/v1/sources" || true)" = 200 ]; do
  if [ "$SECONDS" -ge "$deadline" ]; then
    echo "FAIL: $base/v1/sources did not answer 200 within 20 s" >&2
    exit 1
  fi
  sleep 0.5
done
ids="loe dtek-kem dtek-dnem cek cherkasy rivne prykarpattia kharkiv khmelnytskyi kirovohrad volyn sumy mykolaiv chernivtsi ternopil ternopil-south zakarpattia chernihiv poltava zaporizhzhia kherson dtek-oem dtek-krem zhytomyr"
for id in $ids; do
  if ! grep -q "\"$id\"" "$body"; then
    echo "FAIL: /v1/sources does not list $id: $(cat "$body")" >&2
    exit 1
  fi
done
echo "OK: /v1/sources answers 200 and lists $ids"

# Fails unless GET <path> answers <status>, leaving the response body in $body.
expect_status() {
  local path=$1 expected=$2 actual
  actual=$(curl --silent --max-time 5 --output "$body" --write-out '%{http_code}' "$base$path" || true)
  if [ "$actual" != "$expected" ]; then
    echo "FAIL: $path answered $actual instead of $expected: $(cat "$body")" >&2
    exit 1
  fi
}

# This route needs the native image's time-zone data (today in Kyiv) and date serializers. With no schedule ever
# fetched it must answer an empty schedule that was never checked, not an error.
expect_status /v1/sources/loe/schedule 200
if ! grep -q '"checkedAt":null' "$body" || ! grep -q '"days":\[\]' "$body"; then
  echo "FAIL: /v1/sources/loe/schedule is not empty and unchecked: $(cat "$body")" >&2
  exit 1
fi
echo "OK: /v1/sources/loe/schedule answers 200 with no days"

expect_status /v1/sources/cek/schedule 200
if ! grep -q '"days":\[\]' "$body"; then
  echo "FAIL: /v1/sources/cek/schedule has days: $(cat "$body")" >&2
  exit 1
fi
echo "OK: /v1/sources/cek/schedule answers 200 with no days"

expect_status /v1/sources/x/schedule 404
echo "OK: /v1/sources/x/schedule answers 404"

expect_status /metrics 200
for id in $ids; do
  for metric in outages_source_last_success_timestamp_seconds outages_source_last_poll_info; do
    if [ "$(grep -c "^$metric{source=\"$id\"," "$body")" != 1 ]; then
      echo "FAIL: /metrics does not have one $metric for $id: $(cat "$body")" >&2
      exit 1
    fi
  done
done
echo "OK: /metrics answers 200 with every source"

sleep 30
if [ "$(docker inspect --format '{{.State.Running}}' "$container")" != true ]; then
  echo "FAIL: the container stopped" >&2
  exit 1
fi
usage=$(docker stats --no-stream --format '{{.MemUsage}}' "$container" | cut -d / -f 1 | tr -d ' ')
mib=$(awk -v u="$usage" 'BEGIN {
  n = u + 0
  if (u ~ /GiB$/) n *= 1024; else if (u ~ /KiB$/) n /= 1024; else if (u !~ /MiB$/) n /= 1048576
  printf "%.1f", n
}')
if awk -v m="$mib" -v max="$max_mib" 'BEGIN { exit !(m > max) }'; then
  echo "FAIL: memory after 30 s is $mib MiB, above $max_mib MiB" >&2
  exit 1
fi
echo "OK: memory after 30 s is $mib MiB (limit $max_mib MiB)"
