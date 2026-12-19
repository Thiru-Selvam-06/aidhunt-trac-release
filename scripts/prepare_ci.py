"""Prepare synthetic Firebase config on disposable CI runners only."""
import json
import os
from pathlib import Path

DEMO_PROJECT = "demo-aidhunt-v16"
DEVICE_PACKAGE = "com.aistudio.aidhunttrac.cedlir.devicetest"
BASE_PACKAGE = "com.aistudio.aidhunttrac.cedlir"


def prepare(root):
    if os.environ.get("CI") != "true":
        raise ValueError("REFUSED: only disposable CI runners")
    template = json.loads((root / "app/src/deviceTest/google-services.json").read_text(encoding="utf-8-sig"))
    if template.get("project_info", {}).get("project_id") != DEMO_PROJECT:
        raise ValueError("Expected isolated demo Firebase project")
    clients = template.get("client", [])
    if len(clients) != 1 or clients[0].get("client_info", {}).get("android_client_info", {}).get("package_name") != DEVICE_PACKAGE:
        raise ValueError("Expected isolated deviceTest Android client")
    clients[0]["client_info"]["android_client_info"]["package_name"] = BASE_PACKAGE
    target = root / "app/google-services.json"
    if target.exists() and json.loads(target.read_text(encoding="utf-8-sig")) != template:
        raise ValueError("Existing Firebase configuration preserved; use a fresh disposable checkout")
    target.write_text(json.dumps(template, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    prepare(Path(__file__).resolve().parents[1])
    print("CI debug Firebase project: demo-aidhunt-v16; no live project credentials")
