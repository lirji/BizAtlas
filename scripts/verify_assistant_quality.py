"""Run the business question corpus against Java and the model configured for a local BizAtlas."""
import argparse
import concurrent.futures
import http.cookiejar
import json
import os
import re
import time
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DEEPSEEK_RELEASE = 27
DEEPSEEK_CASES = {
    "recovery": "scn.draw.retry@2",
    "metrics": "rule.analytics.ordered-closed-funnel@1",
}


def verify(item, base, password, real_model, deepseek=False):
    client = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

    def call(path, payload=None):
        headers = {}
        data = None
        if payload is not None:
            token = call("/session/csrf")
            headers = {"Content-Type": "application/json", token["headerName"]: token["token"]}
            data = json.dumps(payload, ensure_ascii=False).encode()
        with client.open(urllib.request.Request(base + path, data, headers), timeout=100) as response:
            return json.load(response)

    call("/session", {"username": "owner", "password": password})
    if deepseek:
        model = call("/assistant/model")
        if model["provider"] != "DEEPSEEK" or model["availability"] != "CONFIGURED":
            raise RuntimeError("The --deepseek checks require a configured DeepSeek deployment")
    started = time.monotonic()
    query = [("q", item["keywords"]), *(("topic", key) for key in item["topics"])]
    if deepseek:
        query.append(("release", DEEPSEEK_RELEASE))
    response = call("/assistant/answers?" + urllib.parse.urlencode(query), {
        "task": item["task"], "question": item["question"], "retrieveOnly": not real_model, "allowExternal": deepseek,
    })
    ids = [f"{result['ref']['id']}@{result['ref']['version']}" for result in response["knowledge"]]
    known = {result["reference"] for result in response["knowledge"]}
    findings = response["findings"]
    valid_refs = all(set(finding["references"]) <= known for finding in findings)
    expect = item["expect"]
    hit = set(expect) <= set(ids) if expect else response["status"] == "NO_MATCH" and not ids
    complete = (not real_model or not expect or response["status"] == "GENERATED") and valid_refs
    if deepseek:
        expect = [DEEPSEEK_CASES[item["id"]]]
        hit = set(expect) <= set(ids)
        if item["id"] == "recovery":
            complete = response["status"] == "RETRIEVAL_ONLY" and response.get("reason") == "EXTERNAL_CONTEXT_RESTRICTED" and not findings
        else:
            answer_text = " ".join(finding["text"] for finding in findings).replace("％", "%")
            complete = response["status"] == "GENERATED" and valid_refs and all(
                re.search(rate, answer_text) for rate in (r"62\.5\s*%", r"64(?:\.0+)?\s*%", r"40(?:\.0+)?\s*%", "窗口|观察窗")
            )
    version = response["release"]["sequence"]
    for entry in response["knowledge"]:
        ref = entry["ref"]
        detail = call(f"/knowledge/{ref['id']}/versions/{ref['version']}?release={version}")
        assert detail["summary"]["ref"] == ref
    return dict(id=item["id"], category=item["category"], release=version, status=response["status"], expect=expect, cards=ids,
                hit=hit, exact=valid_refs, output=complete, elapsedMillis=round((time.monotonic() - started) * 1000),
                usage=response.get("usage"), findings=findings, checks=item["checks"], humanRating=None,
                reason=response.get("reason"))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--origin", default="http://127.0.0.1:18701")
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--model", action="store_true", help="Run the marked questions using a local model")
    modes.add_argument("--deepseek", action="store_true", help="Authorize two public or constructed quality cases to use DeepSeek")
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args()
    password = os.getenv("BIZATLAS_LOCAL_PASSWORD")
    if password is None:
        password = next(line.split("=", 1)[1].strip() for line in (ROOT / ".runtime/local.env").read_text().splitlines()
                        if line.startswith("BIZATLAS_LOCAL_PASSWORD="))
    cases = json.loads((ROOT / "fixtures/assistant/business-questions.json").read_text())
    if args.model:
        cases = [item for item in cases if item.get("model")]
    elif args.deepseek:
        cases = [item for item in cases if item["id"] in DEEPSEEK_CASES]
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        rows = list(pool.map(lambda item: verify(item, args.origin + "/api/v1", password,
                                                  args.model or args.deepseek, args.deepseek), cases))
    mode = "deepseek" if args.deepseek else "real-model" if args.model else "retrieval-only"
    args.out.write_text(json.dumps({"mode": mode, "results": rows},
                                   ensure_ascii=False, indent=2) + "\n")
    for result in rows:
        print(result["id"], result["status"], "PASS" if result["hit"] and result["output"] else "CHECK",
              f"{result['elapsedMillis']}ms", ",".join(result["cards"]))
    if not all(item["hit"] and item["output"] for item in rows):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
