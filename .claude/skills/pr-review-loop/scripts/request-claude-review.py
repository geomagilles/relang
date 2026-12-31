#!/usr/bin/env python3
"""Add the manual review label once and print its unique REST event ID."""

import argparse
import json
import subprocess
import sys


def gh(*args):
    return json.loads(subprocess.check_output(["gh", "api", *args]))


def label_events(path):
    pages = gh("--paginate", "--slurp", path + "/events?per_page=100")
    return {event["id"]: event for page in pages for event in page
            if event["event"] == "labeled" and event["label"]["name"] == "claude-review"}


def request(pr, sha):
    repo = "repos/geomagilles/relang"
    path = f"{repo}/issues/{pr}"
    if gh("user")["login"] != "geomagilles":
        sys.exit("Only geomagilles can request a manual review.")
    before = label_events(path)
    pull = gh(f"{repo}/pulls/{pr}")
    if pull["state"] != "open" or pull["head"]["sha"] != sha:
        sys.exit("Expected an open PR at the specified SHA.")
    if any(label["name"] == "claude-review" for label in pull["labels"]):
        sys.exit("Review label already present. Inspect the active request.")
    gh("--method", "POST", path + "/labels", "-F", "labels[]=claude-review")
    after = label_events(path)
    added = after.keys() - before.keys()
    if len(added) != 1:
        sys.exit("Cannot identify a unique request. Inspect PR events before retrying.")
    event_id = added.pop()
    if after[event_id]["actor"]["login"] != "geomagilles":
        sys.exit("Unexpected label actor. Inspect PR events before retrying.")
    return event_id


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pr", type=int)
    parser.add_argument("sha")
    args = parser.parse_args()
    print(request(args.pr, args.sha))
