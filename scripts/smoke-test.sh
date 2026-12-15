#!/usr/bin/env bash
set -euo pipefail

base_url=${1:?Usage: bash scripts/smoke-test.sh BASE_URL}
base_url=${base_url%/}

health=$(curl --fail --silent --show-error --max-time 5 \
    --retry 20 --retry-delay 2 --retry-max-time 45 --retry-all-errors \
    "$base_url/actuator/health")
python3 -c 'import json, sys; sys.exit(0 if json.load(sys.stdin)["status"] == "UP" else "Application health is not UP")' <<< "$health"

page=$(curl --fail --silent --show-error --max-time 10 "$base_url/")
if [[ $page != *'id="workload-form"'* ]]; then
    echo "The scheduling visualizer page did not load." >&2
    exit 1
fi

curl --fail --silent --show-error --max-time 10 \
    --header 'Content-Type: application/json' \
    --data-binary @- "$base_url/api/v1/simulations" <<'JSON' |
{
  "workload": [{"id":"A","arrival":0,"burst":4},{"id":"B","arrival":1,"burst":1}],
  "policies": [{"algorithm":"FCFS"},{"algorithm":"ROUND_ROBIN","quantum":2}]
}
JSON
    python3 -c '
import json
import sys

results = json.load(sys.stdin)["results"]
expected = [
    ("FCFS", [("A", 0, 4), ("B", 4, 5)], 1.5),
    ("ROUND_ROBIN", [("A", 0, 2), ("B", 2, 3), ("A", 3, 5)], 0.5),
]
actual = [
    (
        result["policy"]["algorithm"],
        [(segment["processId"], segment["start"], segment["end"]) for segment in result["timeline"]],
        result["averages"]["response"],
    )
    for result in results
]
if actual != expected:
    sys.exit(f"Unexpected comparison result: {actual!r}")
'

echo "Smoke test passed for $base_url"
