"""Replay authorized V1 reads against a restored local shadow and compare their observable contracts."""

import argparse
import hashlib
import json
import os
from urllib.parse import urlsplit
from urllib.request import HTTPCookieProcessor, Request, build_opener

READER = (
    "/home?workspace=reference&release=81",
    "/search?workspace=reference&release=81&q=PLM",
    "/maps/manufacturing?workspace=reference&release=80",
    "/knowledge/check.plm.engineering-change/versions/1?workspace=reference&release=81",
    "/knowledge/cap.plm.engineering-change/versions/1/relations?workspace=reference&release=81&depth=2",
    "/knowledge/check.plm.engineering-change/versions/1/illustration?workspace=reference&release=81",
)
OWNER = ("/projects", "/assistant/sessions")


def authenticated(origin, username, password):
    url = urlsplit(origin)
    if url.scheme != "http" or url.hostname != "127.0.0.1" or url.username or url.password or url.query or url.fragment or url.path:
        raise ValueError("基线回放只允许明确的本机地址")
    base = origin + "/api/v1"
    session = build_opener(HTTPCookieProcessor())
    with session.open(base + "/session/csrf", timeout=18) as response:
        csrf = json.load(response)
    login = Request(base + "/session", data=json.dumps({"username": username, "password": password}).encode(),
                    headers={"Content-Type": "application/json", csrf["headerName"]: csrf["token"]})
    with session.open(login, timeout=30) as response:
        if response.status != 200:
            raise RuntimeError("迁移比对的本机读账号验证失败")
    return session


def comparable(value):
    if isinstance(value, dict):
        return {key: bool(item) if key == "nextCursor" else comparable(item) for key, item in value.items()}
    if isinstance(value, list):
        return [comparable(item) for item in value]
    return value


def result(session, origin, path):
    with session.open(origin + "/api/v1" + path, timeout=35) as response:
        kind = response.headers.get_content_type()
        original = response.read()
        if kind == "application/json":
            original = json.dumps(comparable(json.loads(original)), sort_keys=True, ensure_ascii=False).encode()
        return response.status, kind, hashlib.sha256(original).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--original", required=True)
    parser.add_argument("--shadow", required=True)
    options = parser.parse_args()
    for user, variable, paths in (("reader", "BIZATLAS_READER_PASSWORD", READER), ("owner", "BIZATLAS_LOCAL_PASSWORD", OWNER)):
        password = os.environ[variable]
        original = authenticated(options.original, user, password)
        shadow = authenticated(options.shadow, user, password)
        for path in paths:
            expected = result(original, options.original, path)
            actual = result(shadow, options.shadow, path)
            if expected != actual or expected[0] != 200:
                raise RuntimeError(f"迁移读契约有差异 {user} {path}")
            print(f"PASS {user} {path} {actual[1]}", flush=True)


if __name__ == "__main__":
    main()
