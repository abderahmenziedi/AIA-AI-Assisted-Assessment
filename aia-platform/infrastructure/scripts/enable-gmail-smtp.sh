#!/usr/bin/env bash
# ==============================================================================
# AIA - enable Gmail SMTP for the mail layer, on the deployment host.
#
# Reads the Gmail App Password from STDIN so it never appears in the process
# list, in shell history, or in an argument. The wrapping PowerShell script
# feeds it in; you can also run this directly:
#
#   sudo bash enable-gmail-smtp.sh <gmail-address> [env-file]
#
# Gmail requires an APP PASSWORD. A normal account password is refused, because
# Google withdrew "Less secure app access" and SMTP now participates in 2-Step
# Verification. Create one at https://myaccount.google.com/apppasswords
# ==============================================================================
set -euo pipefail

GMAIL_ADDRESS="${1:?usage: enable-gmail-smtp.sh <gmail-address> [env-file]}"
ENV_FILE="${2:-/opt/aia/.env}"

log() { printf '\n>>> %s\n' "$1"; }
ok()  { printf '    OK   %s\n' "$1"; }
bad() { printf '    FAIL %s\n' "$1" >&2; }

if [[ ! -f "$ENV_FILE" ]]; then
  bad "environment file not found: $ENV_FILE"
  exit 1
fi

# ------------------------------------------------------------------------------
# 1. Read and validate the app password
# ------------------------------------------------------------------------------
log 'Reading the app password from stdin'
read -r RAW_PASSWORD

if [[ -z "${RAW_PASSWORD:-}" ]]; then
  bad 'no password received on stdin'
  exit 1
fi

# Google shows the password in groups of four ("abcd efgh ijkl mnop") but the
# spaces are formatting only - the value itself is 16 characters.
PASSWORD="$(printf '%s' "$RAW_PASSWORD" | tr -d '[:space:]')"
LEN=${#PASSWORD}

if [[ "$LEN" -ne 16 ]]; then
  bad "expected a 16-character App Password, got $LEN characters."
  printf '         A normal Gmail password will NOT work. Generate an app\n' >&2
  printf '         password at https://myaccount.google.com/apppasswords\n' >&2
  exit 1
fi
ok "received a 16-character value"

# ------------------------------------------------------------------------------
# 2. Update the environment file
#
# set_key replaces an existing key in place or appends it, so re-running is safe
# and never duplicates a key (duplicate keys would make the effective value
# depend on parse order - a genuinely confusing failure to debug).
# ------------------------------------------------------------------------------
log "Updating $ENV_FILE"

set_key() {
  local key="$1" value="$2"
  if grep -qE "^${key}=" "$ENV_FILE"; then
    # '|' as the delimiter: the values here contain ':' and '/'.
    sed -i "s|^${key}=.*|${key}=${value}|" "$ENV_FILE"
  else
    printf '%s=%s\n' "$key" "$value" >> "$ENV_FILE"
  fi
}

# Back up first: an interrupted edit to this file would take the stack down.
cp "$ENV_FILE" "${ENV_FILE}.bak"
chmod 600 "${ENV_FILE}.bak"

set_key MAIL_ENABLED      true
set_key MAIL_FROM         "$GMAIL_ADDRESS"
set_key SMTP_HOST         smtp.gmail.com
set_key SMTP_PORT         587
set_key SMTP_USERNAME     "$GMAIL_ADDRESS"
set_key SMTP_PASSWORD     "$PASSWORD"
set_key SMTP_AUTH         true
set_key SMTP_STARTTLS     true

chmod 600 "$ENV_FILE"
ok 'mail settings written'

# ------------------------------------------------------------------------------
# 3. Restart the backend only
#    The datastores and the TLS proxy do not depend on mail configuration, so
#    restarting them would add downtime for no reason.
# ------------------------------------------------------------------------------
log 'Restarting the backend'
cd "$(dirname "$ENV_FILE")" 2>/dev/null || cd /opt/aia

if docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d backend >/dev/null 2>&1; then
  ok 'backend recreated'
else
  bad 'could not recreate the backend - inspect: docker compose logs backend'
  exit 1
fi

log 'Waiting for the API to report healthy'
for _ in $(seq 1 40); do
  status=$(docker inspect -f '{{.State.Health.Status}}' aia-backend 2>/dev/null || echo unknown)
  if [[ "$status" == "healthy" ]]; then
    ok 'backend healthy'
    break
  fi
  printf '\r    status: %-12s' "$status"
  sleep 5
done
printf '\n'

log 'Done'
printf '    The mail layer is enabled. Send a test invitation from the UI,\n'
printf '    or confirm the wiring in the backend log:\n'
printf '      docker compose logs --tail 40 backend | grep -i mail\n'
printf '    Backup of the previous configuration: %s.bak\n' "$ENV_FILE"
