#!/usr/bin/env python3
"""Publish the latest CI build to the rolling `latest` GitHub release,
which installed launchers poll for self-updates (see NovaUpdater).

Run after CI goes green on main:
    GH_TOKEN=... python3 scripts/publish_update.py
Token source: $GH_TOKEN, else ~/.local/share/nova-ci/pat.txt.

Note: doing this from CI directly needs a token with the `workflow`
scope to commit .github/workflows changes; until then this host-side
script (contents-write only) is the publisher. The workflow change
that moves this into CI is small: a `release` job that downloads the
build artifact and runs `gh release upload latest --clobber`.
"""
import json
import os
import sys
import urllib.request
import urllib.error
import zipfile

REPO = "morelitojr-creator/nova-launcher"
API = "https://api.github.com"
UPLOADS = "https://uploads.github.com"


def token():
    tok = os.environ.get("GH_TOKEN", "").strip()
    if tok:
        return tok
    path = os.path.expanduser("~/.local/share/nova-ci/pat.txt")
    with open(path) as f:
        return f.read().strip()


TOK = token()


def req(method, url, data=None, headers=None, raw=False):
    h = {"Authorization": "token " + TOK, "Accept": "application/vnd.github+json"}
    if headers:
        h.update(headers)
    r = urllib.request.Request(url, data=data, method=method, headers=h)
    try:
        with urllib.request.urlopen(r, timeout=120) as resp:
            body = resp.read()
            return resp.status, (body if raw else body.decode("utf-8", "ignore"))
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "ignore")


def latest_successful_run():
    status, body = req("GET", f"{API}/repos/{REPO}/actions/runs?branch=main&status=success&per_page=1")
    if status != 200:
        raise SystemExit(f"list runs failed {status}: {body[:200]}")
    run = json.loads(body)["workflow_runs"][0]
    return run


def download_apk(run_id):
    # curl (not urllib): the zip endpoint redirects to signed storage and
    # the Authorization header must not be replayed there.
    import subprocess
    import tempfile
    status, body = req("GET", f"{API}/repos/{REPO}/actions/runs/{run_id}/artifacts")
    arts = json.loads(body)["artifacts"]
    art = [a for a in arts if a["name"] == "nova-launcher-debug-apk"][0]
    with tempfile.NamedTemporaryFile(suffix=".zip", delete=False) as tf:
        tmp = tf.name
    subprocess.run(["curl", "-sL", "-H", f"Authorization: Bearer {TOK}",
                    f"{API}/repos/{REPO}/actions/artifacts/{art['id']}/zip",
                    "-o", tmp], check=True)
    with zipfile.ZipFile(tmp) as zf:
        return zf.read("app-debug.apk")


def ensure_release():
    status, body = req("GET", f"{API}/repos/{REPO}/releases/tags/latest")
    if status == 200:
        return json.loads(body)
    payload = json.dumps({
        "tag_name": "latest",
        "name": "NOVA Launcher (latest)",
        "body": "Rolling build from main. Installed copies update themselves from here.",
        "draft": False,
        "prerelease": False,
    }).encode()
    status, body = req("POST", f"{API}/repos/{REPO}/releases", payload,
                       {"Content-Type": "application/json"})
    if status not in (200, 201):
        raise SystemExit(f"create release failed {status}: {body[:300]}")
    return json.loads(body)


def upload_asset(release_id, name, data, content_type):
    _, body = req("GET", f"{API}/repos/{REPO}/releases/{release_id}/assets?per_page=100")
    for asset in json.loads(body):
        if asset["name"] == name:
            req("DELETE", f"{API}/repos/{REPO}/releases/assets/{asset['id']}")
    status, body = req(
        "POST",
        f"{UPLOADS}/repos/{REPO}/releases/{release_id}/assets?name={name}",
        data, {"Content-Type": content_type})
    if status not in (200, 201):
        raise SystemExit(f"upload {name} failed {status}: {body[:300]}")
    print("uploaded", name, len(data), "bytes")


def main():
    run = latest_successful_run()
    version_code = run["run_number"]
    print(f"run {run['id']} sha={run['head_sha'][:12]} versionCode={version_code}")
    apk = download_apk(run["id"])
    rel = ensure_release()
    version_json = json.dumps({
        "versionCode": version_code,
        "versionName": "0.3.0",
        "sha": run["head_sha"],
    }).encode()
    upload_asset(rel["id"], "nova-launcher.apk", apk, "application/vnd.android.package-archive")
    upload_asset(rel["id"], "version.json", version_json, "application/json")
    print("published latest ->", version_code)


if __name__ == "__main__":
    main()
