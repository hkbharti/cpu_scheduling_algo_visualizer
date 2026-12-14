"""Deploy an image digest to the configured Render service and wait for it to go live."""

import json
import os
import re
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


def render_request(path, api_key, payload=None):
    request = Request(
        "https://api.render.com/v1" + path,
        data=None if payload is None else json.dumps(payload).encode(),
        headers={
            "Authorization": f"Bearer {api_key}",
            "Accept": "application/json",
            "Content-Type": "application/json",
        },
    )
    with urlopen(request, timeout=20) as response:
        return json.load(response)


def deploy(image, service_id, api_key):
    if not re.fullmatch(r"srv-[a-zA-Z0-9]+", service_id):
        raise ValueError("RENDER_SERVICE_ID must be a Render web service ID (srv-…).")
    if not re.fullmatch(r"[^\s@]+@sha256:[0-9a-f]{64}", image):
        raise ValueError("Deployment requires the published image digest.")
    service_path = f"/services/{service_id}"
    service = render_request(service_path, api_key)
    url = service.get("serviceDetails", {}).get("url", "")
    if not service.get("imagePath") or not url.startswith("https://"):
        raise ValueError("Select an image-backed Render web service with an HTTPS URL.")

    deploy_path = f"{service_path}/deploys"
    deployment = render_request(deploy_path, api_key, {"imageUrl": image})
    deploy_id = deployment["id"]
    if not re.fullmatch(r"dep-[a-zA-Z0-9]+", deploy_id):
        raise ValueError("Render returned an invalid deploy ID.")

    pending = {"created", "queued", "build_in_progress", "pre_deploy_in_progress", "update_in_progress"}
    deadline = time.monotonic() + 600
    while time.monotonic() < deadline:
        status = deployment["status"]
        print(f"Render deploy {deploy_id}: {status}", file=sys.stderr)
        if status == "live":
            return url
        if status not in pending:
            raise ValueError(f"Render deploy {deploy_id} ended with status {status}.")
        time.sleep(10)
        deployment = render_request(f"{deploy_path}/{deploy_id}", api_key)
    raise TimeoutError(f"Render deploy {deploy_id} did not go live within 10 minutes.")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("Usage: python3 scripts/deploy-render.py IMAGE_DIGEST_REFERENCE")
    try:
        print(deploy(sys.argv[1], os.environ["RENDER_SERVICE_ID"], os.environ["RENDER_API_KEY"]))
    except HTTPError as error:
        sys.exit(f"Render API returned HTTP {error.code}; check service setup and API permissions.")
    except (URLError, KeyError, ValueError, TimeoutError) as error:
        sys.exit(f"Render deployment failed: {error}")
