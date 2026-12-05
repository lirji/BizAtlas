"""HTTP management for isolated reference Elasticsearch installations."""

import base64
import json
import os
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class Elasticsearch:
    def __init__(self, origin):
        parsed = urlsplit(origin)
        if (not parsed.hostname or parsed.username or parsed.password or parsed.path not in ("", "/")
                or parsed.query or parsed.fragment
                or not (parsed.scheme == "https" or parsed.scheme == "http" and parsed.hostname == "127.0.0.1")):
            raise ValueError("Elasticsearch 管理入口必须使用 HTTPS 或回环 HTTP")
        self.origin = origin.rstrip("/")
        pair = os.environ["BIZATLAS_V2_ES_ADMIN_USER"] + ":" + os.environ["BIZATLAS_V2_ES_ADMIN_PASSWORD"]
        self.authorization = "Basic " + base64.b64encode(pair.encode()).decode()
        self.opener = (build_opener(ProxyHandler({}), NoRedirect()) if parsed.hostname == "127.0.0.1"
                       else build_opener(NoRedirect()))

    def send(self, method, path, body=None, *, ndjson=False, missing=False):
        data = body if ndjson else json.dumps(body).encode() if body is not None else None
        headers = {"Authorization": self.authorization, "Content-Type": "application/x-ndjson" if ndjson else "application/json"}
        request = Request(self.origin + path, method=method, data=data, headers=headers)
        try:
            with self.opener.open(request, timeout=30) as response:
                return json.load(response)
        except HTTPError as error:
            with error:
                if missing and error.code == 404:
                    return {}
                raise RuntimeError(f"索引管理请求失败 {method} {path} HTTP {error.code}") from None
