"""从已提交源码打包十个 Java 制品和 V2 Web，固定开窗输入的摘要。"""

import argparse
from hashlib import file_digest
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import subprocess
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
STORAGE = runpy.run_path(str(ROOT / "v2/scripts/runtime_storage.py"))
MODULES = ("gateway", "catalog-service", "search-service", "knowledge-authority", "graph-projection",
           "resource-projection", "assistant-service", "planning-service", "production-service",
           "projection-reconciliation")
FEATURES = ("READING", "ACCOUNT", "GOVERNANCE", "PLANNING", "ASSISTANT_HISTORY", "DIRECT_LOGIN",
            "UI_PILOT", "KNOWLEDGE_UI", "DISCOVERY_UI", "WORKSPACE_UI")
INPUTS = ("catalog.json", "search.json", "graph.json", "media/manifest.json", "realm.json", "xxl-job.sql")


def sha(path):
    with path.open("rb") as stream:
        return file_digest(stream, "sha256").hexdigest()


def revision():
    return subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()


def clean(rev):
    for args in (["git", "diff", "--quiet", rev, "--"], ["git", "diff", "--cached", "--quiet", rev, "--"]):
        subprocess.run(args, cwd=ROOT, check=True)
    for name in ("v2", "frontend", "backend", "shared", "scripts", "knowledge-data"):
        files = subprocess.check_output(["git", "ls-files", "--others", "--exclude-standard", "--", name], cwd=ROOT)
        if files:
            raise ValueError("构件源目录存在未提交内容，请先完成候选提交")


def reusable_build(candidate, commit):
    previous = json.loads((candidate / "candidate.json").read_bytes())
    source_commit = previous.get("buildCommit", previous["commit"])
    if not re.fullmatch(r"[0-9a-f]{40}", source_commit):
        raise ValueError("复用制品需要可追溯的编译提交")
    staged_only = ("docs", "CODEX_PROGRESS.md", "CHANGELOG.md", "ROADMAP.md", "v2/runtime", "v2/scripts",
                   "v2/elasticsearch", "frontend/scripts/rehearse-v2-cutover-governance.mjs")
    subprocess.run(["git", "diff", "--quiet", source_commit, commit, "--", ".",
                    *(f":(exclude){path}" for path in staged_only)], cwd=ROOT, check=True)
    root = candidate / "web"
    paths = list(root.rglob("*"))
    if root.is_symlink() or any(path.is_symlink() for path in paths):
        raise ValueError("已冻结 Web 文件包含符号链接")
    web = {path.relative_to(candidate).as_posix(): sha(path) for path in paths if path.is_file()}
    if web != previous["web"] or "web/index.html" not in web:
        raise ValueError("已冻结 Web 文件发生变化")
    return source_commit, previous["jars"]


def prepare_web_mount(root):
    # Nginx worker runs under a different UID. Only the mounted Web subtree is readable in the private bundle.
    if root.is_symlink() or not root.is_dir():
        raise ValueError("冻结 Web 输入目录无效")
    paths = [root, *root.rglob("*")]
    if any(path.is_symlink() or not (path.is_file() or path.is_dir()) for path in paths):
        raise ValueError("冻结 Web 目录仅支持普通文件和目录")
    for path in paths:
        path.chmod(0o755 if path.is_dir() else 0o644)


def bundle(args):
    commit = revision()
    clean(commit)
    inputs = {f"assets/{name}": sha(args.assets / name) for name in INPUTS}
    catalog = json.loads((args.assets / "catalog.json").read_bytes())
    if catalog["sequence"] != 81 or sha(args.assets / "search.json") != inputs["assets/catalog.json"]:
        raise ValueError("候选目录和 Search 启动快照必须来自同一 R81 发行")
    output = args.output.resolve()
    source = args.reuse_build.resolve() if args.reuse_build else ROOT
    build_commit, prior_jars = reusable_build(source, commit) if args.reuse_build else (commit, None)
    logs = output / "build.log"
    output.mkdir(mode=0o700)
    with logs.open("xb") as log:
        if prior_jars is not None:
            log.write(f"复用编译提交 {build_commit}\n".encode())
            shutil.copytree(source / "web", output / "web")
        else:
            subprocess.run(["mvn", "-B", "-ntp", "-f", "v2/pom.xml", "clean", "package", "-DskipTests"],
                           cwd=ROOT, check=True, stdout=log, stderr=subprocess.STDOUT)
            front = ROOT / "frontend"
            subprocess.run(["npm", "ci"], cwd=front, check=True, stdout=log, stderr=subprocess.STDOUT)
            flags = {f"VITE_BIZATLAS_V2_{feature}": "true" for feature in FEATURES}
            env = {key: value for key, value in os.environ.items() if not key.startswith("VITE_BIZATLAS_V2_")} | flags
            # Vite 在打包时也读取开发代理配置，线上候选由 Compose Web 按同源规则反代。
            env["BIZATLAS_V2_WEB_ORIGIN"] = "http://127.0.0.1:28811"
            subprocess.run(["npm", "run", "build", "--", "--outDir", str(output / "web")], cwd=front, env=env,
                           check=True, stdout=log, stderr=subprocess.STDOUT)
    prepare_web_mount(output / "web")
    if revision() != commit or any(sha(args.assets / name) != inputs[f"assets/{name}"] for name in INPUTS):
        raise ValueError("候选打包期间提交或输入发生了变化")
    clean(commit)
    jars = {}
    for module in MODULES:
        artifact = "bizatlas-gateway" if module == "gateway" else module
        path = Path("v2") / module / "target" / f"{artifact}-2.0.0-SNAPSHOT.jar"
        target = output / path
        target.parent.mkdir(parents=True)
        STORAGE["freeze_jar"](source / path, target, prior_jars is not None)
        with ZipFile(target) as jar:
            if b"Spring-Boot-Classes:" not in jar.read("META-INF/MANIFEST.MF"):
                raise ValueError(f"{module} 未生成可执行制品")
        jars[path.as_posix()] = sha(target)
    if prior_jars is not None and jars != prior_jars:
        raise ValueError("已冻结 JAR 文件发生变化")
    configuration = {"v2/runtime/compose.acceptance.yaml": sha(ROOT / "v2/runtime/compose.acceptance.yaml"),
                     "v2/runtime/compose.acceptance.local.yaml": sha(ROOT / "v2/runtime/compose.acceptance.local.yaml"),
                     "frontend/package-lock.json": sha(ROOT / "frontend/package-lock.json")}
    if args.formal:
        runtime = ROOT / "v2" / "runtime"
        sources = [runtime / name for name in ("compose.formal.yaml", "formal-runtime.py", "formal_identity.py",
                                               "formal_scheduler.py", "linux-acceptance.py",
                                               "disable-formal-identity.py")]
        sources.extend(path for path in (runtime / "acceptance").iterdir() if path.is_file())
        sources.extend((ROOT / "v2").glob("*/migrations/*.sql"))
        configuration.update({path.relative_to(ROOT).as_posix(): sha(path) for path in sorted(sources)})
    for module in MODULES:
        for path in (ROOT / "v2" / module / "src/main/resources").glob("application*.yml"):
            configuration[path.relative_to(ROOT).as_posix()] = sha(path)
    web = {path.relative_to(output).as_posix(): sha(path) for path in sorted((output / "web").rglob("*")) if path.is_file()}
    if "web/index.html" not in web:
        raise ValueError("缺少可部署的 Web 首页")
    report = {"commit": commit, "buildCommit": build_commit,
              "release": {"sequence": 81, "workspace": "reference", "channel": "EXPLORE"},
              "jars": jars, "configurationAndSnapshotSha256": configuration | inputs, "web": web}
    receipt = output / "candidate.json"
    with receipt.open("x", encoding="utf-8") as stream:
        json.dump(report, stream, ensure_ascii=False, indent=2)
        stream.write("\n")
    print(json.dumps({"candidate": str(receipt), "sha256": sha(receipt), "jars": len(jars), "webFiles": len(web)}))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--assets", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--formal", action="store_true", help="一并冻结日常拓扑、启动器及分域数据库迁移")
    parser.add_argument("--reuse-build", type=Path, help="仅验收运行文件变化时复用已冻结的编译输出")
    args = parser.parse_args()
    os.umask(0o077)
    try:
        runtime = ROOT / ".runtime"
        if args.output.resolve().is_relative_to(runtime):
            STORAGE["capacity"](runtime, 50)
        if args.reuse_build:
            with STORAGE["lease"](args.reuse_build.resolve()):
                bundle(args)
        else:
            bundle(args)
    except (OSError, ValueError, KeyError, subprocess.CalledProcessError) as failure:
        parser.exit(1, f"候选冻结失败 · {type(failure).__name__} · 查看私有 build.log\n")


if __name__ == "__main__":
    main()
