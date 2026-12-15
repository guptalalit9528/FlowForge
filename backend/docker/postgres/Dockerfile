FROM postgres:17-alpine3.24@sha256:df4939fd88f9ee26401fafed5288c170bd5898da6bf640aa904192aed8f18c1c
# The entrypoint only needs gosu when switching away from UID 0.
RUN apk upgrade --no-cache && rm /usr/local/bin/gosu
USER postgres
