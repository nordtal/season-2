# Caddy with the layer 4 app for port 25565 and the game_health HTTP handler.
#
#   docker build -t ghcr.io/nordtal/caddy:<tag> deploy/caddy
#
# `xcaddy` compiles `caddy-l4` and the local `gamehealth` module in. compose.yml holds the configuration.
#
# The tag is a hash of this directory, so a release that leaves it alone keeps the running Caddy and every
# player connected through it. Every input is pinned for the same reason. After a change here, `check`
# fails and names the new tag for compose.yml.
FROM caddy:2.11.9-builder-alpine@sha256:9b3b78b3c3217d80a9c3b1ed0bef225f88a08b13b6ab49d2acb9c25236ce2d8b AS builder

# Leaves cores for the servers on the same host.
ENV GOMAXPROCS=2

COPY gamehealth/ /src/gamehealth/
RUN cd /src/gamehealth && go test ./...

# The replacement takes a security fix that the module versions of this Caddy release do not include.
RUN xcaddy build --with github.com/mholt/caddy-l4@v0.1.3 --with eu.nordtal/gamehealth=/src/gamehealth --replace golang.org/x/net=golang.org/x/net@v0.64.0

FROM caddy:2.11.9-alpine@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0

# Requires Alpine security fixes that arrive before a new Caddy base image.
# Uses a lower bound because Alpine removes superseded package revisions from its index.
RUN apk add --no-cache \
    'busybox>=1.37.0-r35' \
    'busybox-binsh>=1.37.0-r35' \
    'libcrypto3>=3.5.10-r0' \
    'libssl3>=3.5.10-r0' \
    'ssl_client>=1.37.0-r35'

COPY --from=builder /usr/bin/caddy /usr/bin/caddy

# Fails the build when the binary is a stock Caddy without the layer 4 and game_health modules.
RUN caddy list-modules | grep -q '^layer4$' \
    && caddy list-modules | grep -q '^layer4.handlers.proxy$' \
    && caddy list-modules | grep -q '^http.handlers.game_health$'

# The website's icon, which Discord's embeds show. A copy of Steward's large icon.
COPY website/ /srv/website/
