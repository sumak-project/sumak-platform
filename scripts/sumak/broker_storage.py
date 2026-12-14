"""Resolve a static QA EFS mount for both deployment entry points."""
import json
import logging
import re
import sys

from access import _log, setup_logging


def volume_handle(broker: str, response: str) -> str:
    if broker not in ("rabbitmq", "kafka"):
        raise ValueError("unknown QA broker")
    tag = {"Key": "Name", "Value": "sumak-qa-" + broker}
    matches = [ap for ap in json.loads(response).get("AccessPoints", []) if tag in ap.get("Tags", [])]
    if len(matches) != 1 or matches[0].get("LifeCycleState") != "available":
        raise ValueError(f"expected one available access point for {broker}")
    point = matches[0]
    handle = f"{point.get('FileSystemId')}::{point.get('AccessPointId')}"
    if not re.fullmatch(r"fs-[0-9a-f]{17}::fsap-[0-9a-f]{17}", handle):
        raise ValueError("invalid EFS identifiers")
    _log(logging.INFO, "broker_storage", "Resolved QA storage", environment="qa", broker=broker)
    return handle


if __name__ == "__main__":
    setup_logging()
    print(volume_handle(sys.argv[1], sys.stdin.read()))
