"""查看项目运行目录用量，管理本机验收的冻结制品。"""
import argparse
import fcntl
import hashlib
import json
import os
import shutil
import stat
import subprocess
import sys
from contextlib import contextmanager
from pathlib import Path

RUNTIME = Path(__file__).resolve().parents[2] / ".runtime"
MARK = ".local-images-ready"


def capacity(root, limit_gb):
    """du 对同一文件的多个硬链接只计一次。容量告警不会触发额外删除。"""
    used = int(subprocess.check_output(["du", "-sk", str(root)]).split()[0]) * 1024 if root.exists() else 0
    if used > limit_gb * 10**9:
        print(f"运行目录超过 {limit_gb} GB，请检查历史验收与备份", file=sys.stderr)
    return used


def freeze_jar(source, target, reuse):
    """只共享同一用户的私有只读冻结包，不链接 Maven 可变输出。"""
    info = source.lstat()
    if not stat.S_ISREG(info.st_mode):
        raise ValueError("制品必须是普通文件")
    if reuse and info.st_uid == os.getuid() and stat.S_IMODE(info.st_mode) == 0o400:
        try:
            os.link(source, target, follow_symlinks=False)
            return
        except FileExistsError:
            raise
        except OSError:
            # 跨卷或不支持硬链接时保留独立副本。
            pass
    with source.open("rb") as original, target.open("xb") as new:
        shutil.copyfileobj(original, new, 1024 * 1024)
    target.chmod(0o400)


@contextmanager
def lease(candidate):
    """构建与复用期间持有共享锁，清理不会等待或抢占读者。"""
    with (candidate / "candidate.json").open("rb") as receipt:
        fcntl.flock(receipt, fcntl.LOCK_SH)
        yield


def managed(candidate, root):
    return (candidate.is_relative_to(root / "bizatlas-v2") and candidate.resolve() == candidate
            and candidate.name.startswith("candidate-") and not (candidate / "candidate.json").is_symlink())


def retire(candidate, paths):
    """只删除可信模块清单中的已校验制品，保留 Web、日志、回执和其他文件。"""
    receipt = candidate / "candidate.json"
    with receipt.open("rb") as stream:
        try:
            fcntl.flock(stream, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return 0
        if os.path.lexists(candidate / ".keep"):
            return 0
        data = stream.read()
        if (candidate / MARK).read_text() != hashlib.sha256(data).hexdigest():
            return 0
        jars = json.loads(data)["jars"]
        if set(jars) != set(paths):
            return 0
        files = []
        for name in paths:
            path = candidate / name
            if path.resolve() != path or not path.is_file():
                return 0
            with path.open("rb") as jar:
                if hashlib.file_digest(jar, "sha256").hexdigest() != jars[name]:
                    return 0
                files.append((path, os.fstat(jar.fileno())))
        if os.path.lexists(candidate / ".keep") or any(
                p.resolve() != p or not os.path.samestat(s, p.lstat()) or s.st_mtime_ns != p.stat().st_mtime_ns
                for p, s in files):
            return 0
        for path, _ in files:
            path.unlink()
        (candidate / MARK).unlink()
        return len(files)


def completed(candidate, paths, root=RUNTIME):
    """只登记本地非正式镜像成功使用的候选，按同目录完成时间保留最近两套。"""
    if not managed(candidate, root):
        return
    receipt = candidate / "candidate.json"
    data = receipt.read_bytes()
    if "v2/runtime/compose.formal.yaml" in json.loads(data)["configurationAndSnapshotSha256"]:
        return
    # 按父目录串行登记，避免两个验收项目同时滚动保留窗口。
    with (candidate.parent / ".candidate-retention.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        marker = candidate / MARK
        marker.unlink(missing_ok=True)
        with marker.open("x") as stream:
            stream.write(hashlib.sha256(data).hexdigest())
        others = [p for p in candidate.parent.glob("candidate-*") if p != candidate and managed(p, root)
                  and (p / MARK).is_file() and not (p / MARK).is_symlink()]
        others.sort(key=lambda p: (p / MARK).stat().st_mtime_ns, reverse=True)
        for old in others[1:]:
            count = retire(old, paths)
            if count:
                print(f"回收 {old.name} 的 {count} 个验收 JAR", file=sys.stderr)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--warn-gb", type=int, default=50)
    args = parser.parse_args()
    print(f"{RUNTIME}  {capacity(RUNTIME, args.warn_gb) / 10**9:.2f} GB")
