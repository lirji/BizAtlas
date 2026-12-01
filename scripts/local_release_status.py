"""Read the release through the currently selected local web entry."""
import http.cookiejar
import json
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path


def main():
    base = os.environ["BIZATLAS_WEB_ORIGIN"] + "/api/v1"
    client = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

    def request(route, body=None, headers=None):
        data = json.dumps(body).encode() if body is not None else None
        with client.open(urllib.request.Request(base + route, data=data, headers=headers or {}), timeout=8) as reply:
            return json.load(reply)

    try:
        csrf = request("/session/csrf")
        request("/session", {"username": "owner", "password": os.environ["BIZATLAS_LOCAL_PASSWORD"]},
                {"Content-Type": "application/json", csrf["headerName"]: csrf["token"]})
        release = request("/home")["release"]
    except (urllib.error.URLError, TimeoutError, ValueError, KeyError) as error:
        print(f"网页发行读取失败（{type(error).__name__}）。")
        return 1
    print(f"网页 {release['workspace']} · {release['channel']} R{release['sequence']}")
    if sys.argv[1] != f"R{release['sequence']}":
        print("网页与所选数据库的探索发行头不一致。")
        return 1
    latest = json.loads((Path(__file__).resolve().parents[1] / "knowledge-data/releases.json").read_text())[-1]["sequence"]
    if latest != release["sequence"]:
        print(f"工作区的最新种子为 R{latest}。请检查实例配置或执行受控重启。")
        return int("--require-current" in sys.argv[1:])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
