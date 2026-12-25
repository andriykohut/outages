# Builds the server as a GraalVM native binary and ships it on distroless. Build from the repository root:
#   docker build -f server/Dockerfile -t outages-server .

FROM ghcr.io/graalvm/native-image-community:25i6-25.0.5.1 AS build
# The database directory; Docker copies its owner into a new volume mounted on it, so the nonroot user can write.
RUN mkdir /data
WORKDIR /src
COPY . .
# outages.serverOnly keeps Gradle from configuring the Android modules, whose directories the build context drops and
# whose SDK this image lacks.
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew :server:nativeCompile --no-daemon -Poutages.serverOnly=true

FROM gcr.io/distroless/base-debian13:nonroot
COPY --from=build /src/server/build/native/nativeCompile/outages-server /src/server/build/native/nativeCompile/libsqlitejdbc.so /app/
COPY --from=build --chown=nonroot:nonroot /data /data
EXPOSE 8080
ENTRYPOINT ["/app/outages-server"]
