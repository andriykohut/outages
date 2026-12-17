#!/usr/bin/env bash
# Starts the server image with an empty database, checks that it serves /v1/sources and that the container uses at
# most 100 MiB after 30 seconds, then removes the container. Exits non-zero, printing the server's log, on any failure.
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

# LOE's API host resolves to the container itself, so the test neither depends on LOE nor sends it any requests.
container=$(docker run --detach --memory=128m --mount type=volume,dst=/data \
  --add-host=api.loe.lviv.ua:127.0.0.1 --publish 127.0.0.1::8080 "$image")

url="http://$(docker port "$container" 8080/tcp | head -n 1)/v1/sources"
deadline=$((SECONDS + 20))
until [ "$(curl --silent --max-time 2 --output "$body" --write-out '%{http_code}' "$url" || true)" = 200 ]; do
  if [ "$SECONDS" -ge "$deadline" ]; then
    echo "FAIL: $url did not answer 200 within 20 s" >&2
    exit 1
  fi
  sleep 0.5
done
if ! grep -q '"loe"' "$body"; then
  echo "FAIL: /v1/sources does not list loe: $(cat "$body")" >&2
  exit 1
fi
echo "OK: /v1/sources answers 200 and lists loe"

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
