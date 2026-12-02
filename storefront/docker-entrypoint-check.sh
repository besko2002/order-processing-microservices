#!/bin/sh
# Runs before nginx starts (official image entrypoint hook). Without GATEWAY_URL every /api call
# would fail at runtime, so fail at startup instead with a clear message.
set -eu
if [ -z "${GATEWAY_URL:-}" ]; then
    echo "storefront: GATEWAY_URL is not set (e.g. http://api-gateway:8080)" >&2
    exit 1
fi
