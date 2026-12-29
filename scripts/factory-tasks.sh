#!/usr/bin/env bash
# Lists Cloud Foundry tasks across the dashaun-cloud factory spaces
# (factory, opencode, codex, goose, tau).
#
# Usage:
#   scripts/factory-tasks.sh [STATES]
#
# Examples:
#   scripts/factory-tasks.sh
#   scripts/factory-tasks.sh SUCCEEDED,FAILED,RUNNING,PENDING,CANCELING
set -eo pipefail
org=$(cf org dashaun-cloud --guid)
spaces=$(cf curl "/v3/spaces?organization_guids=$org&per_page=1000"|jq -ce '[.resources[]|select(.name|IN("factory","opencode","codex","goose","tau"))]|map({key:.guid,value:.name})|from_entries')
ids=$(jq -rn --argjson sp "$spaces" '$sp|keys|join(",")')
test -n "$ids"
apps=$(cf curl "/v3/apps?space_guids=$ids&per_page=1000"|jq -ce --argjson sp "$spaces" '.resources|map({key:.guid,value:[$sp[.relationships.space.data.guid],.name]})|from_entries')
printf 'SPACE\tAPP\tID\tJOB\tSTATE\tCREATED (UTC)\n'
url="/v3/tasks?space_guids=$ids&states=${1:-RUNNING,PENDING}&per_page=100&order_by=-created_at"
while [ -n "$url" ]; do
 page=$(cf curl "$url" | jq -ce 'if .errors then error(.errors[0].title) else . end')
 jq -r --argjson apps "$apps" '.resources[]|($apps[.relationships.app.data.guid]//["?","?"])+[.sequence_id,.name,.state,.created_at]|@tsv' <<<"$page"
 url=$(jq -r '.pagination.next.href//""|sub("^https?://[^/]+";"")' <<<"$page")
done
