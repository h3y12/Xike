"""Check the exact commit before tagging or publishing a Xike release."""
import json
import os
from pathlib import Path
import subprocess
from urllib.request import Request, urlopen


def github(path):
    headers = {"Accept": "application/vnd.github+json", "User-Agent": "Xike-release-check"}
    token = os.getenv("GH_TOKEN") or os.getenv("GITHUB_TOKEN")
    if token:
        headers["Authorization"] = "Bearer " + token
    request = Request("https://api.github.com/repos/h3y12/Xike/" + path, headers=headers)
    with urlopen(request, timeout=20) as response:
        return json.load(response)


def verify(sha, fetch=github):
    runs = fetch("actions/workflows/build.yml/runs?event=push&branch=main&head_sha=" + sha + "&per_page=1")
    if not runs["workflow_runs"]:
        raise SystemExit("No main push CI run for " + sha)
    run = runs["workflow_runs"][0]
    if (run["head_sha"] != sha or run["head_branch"] != "main" or run["event"] != "push"
            or run["status"] != "completed" or run["conclusion"] != "success"):
        raise SystemExit("CI not successful: " + run["html_url"])
    jobs = fetch(f"actions/runs/{run['id']}/jobs?filter=latest")["jobs"]
    passed = {job["name"] for job in jobs
              if job["status"] == "completed" and job["conclusion"] == "success"}
    required = {"Windows build and regression checks", "Android debug build, tests and lint"}
    if not required.issubset(passed):
        raise SystemExit("Missing successful jobs: " + str(required - passed))
    if fetch("git/ref/heads/main")["object"]["sha"] != sha:
        raise SystemExit("Remote main differs from local HEAD")
    return run["html_url"]


if __name__ == "__main__":
    os.chdir(Path(__file__).resolve().parents[1])
    if subprocess.check_output(["git", "status", "--porcelain"]):
        raise SystemExit("Commit and push reviewed changes before release")
    head = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    print("CI passed for", head, verify(head))
