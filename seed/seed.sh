#!/usr/bin/env bash
# Loads the demo clients and documents (seed/dataset.json) into a running service through its API,
# so they are validated and indexed like any other data, then waits until the documents are searchable.
#
#   ./seed/seed.sh                          # http://localhost:8080
#   ./seed/seed.sh http://localhost:9090
#
# Needs curl and jq. Safe to re-run: a client that already exists (409) is skipped with its documents.
# Documents are indexed in the background, a few seconds each; the script waits for them (up to 5 minutes).
set -euo pipefail

base_url="${1:-http://localhost:8080}"
dataset="$(dirname "$0")/dataset.json"
uploaded=$(mktemp)
trap 'rm -f "$uploaded"' EXIT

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
			body=$(sed '$d' <<<"$response")
			[ "$status" = 201 ] || { echo "  document '$title': HTTP $status $body" >&2; exit 1; }
			echo "  document '$title'"
			echo "/clients/$client_id/documents/$(jq -r .id <<<"$body")" >>"$uploaded"
		done
done

[ -s "$uploaded" ] || exit 0

echo "waiting for indexing..."
deadline=$((SECONDS + 300))
while read -r path; do
	while :; do
		status=$(curl -sS "$base_url$path" | jq -r .status)
		[ "$status" != pending ] && break
		[ "$SECONDS" -lt "$deadline" ] || { echo "still pending after 5 minutes: $path (is Ollama running?)" >&2; exit 1; }
		sleep 1
	done
	[ "$status" = indexed ] || echo "not indexed ($status): $path" >&2
done <"$uploaded"
echo "done: $(wc -l <"$uploaded" | tr -d ' ') documents processed"
