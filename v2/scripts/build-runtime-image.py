"""Package one verified executable V2 jar into a local, non-root OCI image."""

import argparse
import hashlib
import json
import shutil
import subprocess
import sys
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile


V2 = Path(__file__).resolve().parents[1]
SERVICES = ("gateway", "catalog-service", "search-service", "knowledge-authority", "graph-projection",
            "resource-projection", "assistant-service", "planning-service", "production-service", "projection-reconciliation")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("service", choices=SERVICES)
    parser.add_argument("--platform", choices=("linux/amd64", "linux/arm64"))
    args = parser.parse_args()
    artifact_name = "bizatlas-gateway" if args.service == "gateway" else args.service
    artifact = V2 / args.service / "target" / (artifact_name + "-2.0.0-SNAPSHOT.jar")
    if not artifact.is_file():
        parser.error("需要先构建所选服务的可执行制品")
    with TemporaryDirectory(prefix="bizatlas-v2-image-") as directory:
        staged_artifact = Path(directory) / "service.jar"
        shutil.copyfile(artifact, staged_artifact)
        with ZipFile(staged_artifact) as jar:
            manifest = jar.read("META-INF/MANIFEST.MF")
            if b"Spring-Boot-Classes:" not in manifest or b"Main-Class:" not in manifest:
                parser.error("镜像只接收可执行 Spring Boot 制品")
        with staged_artifact.open("rb") as stream:
            sha = hashlib.file_digest(stream, "sha256").hexdigest()
        image = f"bizatlas-v2/{args.service}:{sha[:12]}"
        build = ["docker", "build", "--file", str(V2 / "runtime" / "Dockerfile"), "--tag", image,
                 "--build-arg", f"BIZATLAS_SERVICE={args.service}", "--build-arg", f"BIZATLAS_ARTIFACT_SHA256={sha}"]
        if args.platform:
            build.extend(("--platform", args.platform))
        subprocess.run(build + [directory], check=True, stdout=sys.stderr)
    inspect = subprocess.check_output(["docker", "image", "inspect", image])
    installed = json.loads(inspect)[0]
    labels = installed["Config"]["Labels"]
    platform = installed["Os"] + "/" + installed["Architecture"]
    if labels.get("io.bizatlas.artifact-sha256") != sha or installed["Config"]["User"] != "10001:10001" or (
            args.platform is not None and args.platform != platform):
        raise RuntimeError("OCI 镜像与输入制品、运行用户或架构不符")
    print(json.dumps({"image": image, "imageId": installed["Id"], "artifactSha256": sha, "platform": platform}))


if __name__ == "__main__":
    main()
