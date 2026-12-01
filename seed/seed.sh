#!/usr/bin/env bash
# Loads the demo clients and documents (seed/dataset.json) into a running service through its API,
# so they are validated and embedded like any other data.
#
#   ./seed/seed.sh                          # http://localhost:8080
#   ./seed/seed.sh http://localhost:9090
#
# Needs curl and jq. Safe to re-run: a client that already exists (409) is skipped with its documents.
# Each document takes a few seconds: its embeddings are computed before the response.
set -euo pipefail

base_url="${1:-http://localhost:8080}"
dataset="$(dirname "$0")/dataset.json"

command -v jq >/dev/null || { echo "jq is required: https://jqlang.org/download/" >&2; exit 1; }

# POSTs JSON from stdin; prints the response body, then the status code on the last line.
post() {
	curl -sS -X POST "$base_url$1" -H 'Content-Type: application/json' --data-binary @- -w '\n%{http_code}'
}

jq -c '.clients[]' "$dataset" | while read -r client; do
	key=$(jq -r .key <<<"$client")
	email=$(jq -r .email <<<"$client")

	response=$(jq 'del(.key)' <<<"$client" | post /clients)
	status=$(tail -n1 <<<"$response")
	body=$(sed '$d' <<<"$response")
	case "$status" in
		201) ;;
		409) echo "client $email exists, skipped with its documents"; continue ;;
		*) echo "client $email: HTTP $status $body" >&2; exit 1 ;;
	esac
	client_id=$(jq -r .id <<<"$body")
	echo "client $email -> $client_id"

	jq -c --arg client "$key" '.documents[] | select(.client == $client) | {title, content}' "$dataset" |
		while read -r document; do
			title=$(jq -r .title <<<"$document")
			response=$(post "/clients/$client_id/documents" <<<"$document")
			status=$(tail -n1 <<<"$response")
			[ "$status" = 201 ] || { echo "  document '$title': HTTP $status $(sed '$d' <<<"$response")" >&2; exit 1; }
			echo "  document '$title'"
		done
done
