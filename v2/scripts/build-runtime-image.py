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


def build_image(service, platform, artifact_path=None):
    artifact_name = "bizatlas-gateway" if service == "gateway" else service
    artifact = artifact_path or V2 / service / "target" / (artifact_name + "-2.0.0-SNAPSHOT.jar")
    if not artifact.is_file():
        raise ValueError(f"需要先构建 {service} 的可执行制品")
    with TemporaryDirectory(prefix="bizatlas-v2-image-") as directory:
        staged_artifact = Path(directory) / "service.jar"
        shutil.copyfile(artifact, staged_artifact)
        with ZipFile(staged_artifact) as jar:
            manifest = jar.read("META-INF/MANIFEST.MF")
            if b"Spring-Boot-Classes:" not in manifest or b"Main-Class:" not in manifest:
                raise ValueError(f"{service} 镜像只接收可执行 Spring Boot 制品")
        with staged_artifact.open("rb") as stream:
            sha = hashlib.file_digest(stream, "sha256").hexdigest()
        image = f"bizatlas-v2/{service}:{sha[:12]}"
        build = ["docker", "build", "--file", str(V2 / "runtime" / "Dockerfile"), "--tag", image,
                 "--build-arg", f"BIZATLAS_SERVICE={service}", "--build-arg", f"BIZATLAS_ARTIFACT_SHA256={sha}"]
        if platform:
            build.extend(("--platform", platform))
        subprocess.run(build + [directory], check=True, stdout=sys.stderr)
    inspect = subprocess.check_output(["docker", "image", "inspect", image])
    installed = json.loads(inspect)[0]
    labels = installed["Config"]["Labels"]
    installed_platform = installed["Os"] + "/" + installed["Architecture"]
    if labels.get("io.bizatlas.artifact-sha256") != sha or installed["Config"]["User"] != "10001:10001" or (
            platform is not None and platform != installed_platform):
        raise RuntimeError("OCI 镜像与输入制品、运行用户或架构不符")
    return {"image": image, "imageId": installed["Id"], "artifactSha256": sha, "platform": installed_platform}


def verify_image(receipt):
    run = ["docker", "run", "--rm", "--network", "none", "--read-only", "--memory", "384m", "--cpus", "1"]
    image = receipt["image"]
    java = subprocess.check_output(run + ["--entrypoint", "java", image, "-version"], stderr=subprocess.STDOUT, text=True)
    digest = subprocess.check_output(run + ["--entrypoint", "sha256sum", image, "/opt/bizatlas/service.jar"], text=True)
    if 'version "21.' not in java or digest.split()[0] != receipt["artifactSha256"]:
        raise RuntimeError(f"{image} 实际容器内的 Java 或制品摘要不符")
    return receipt | {"java": java.splitlines()[0], "jarVerifiedInsideContainer": True}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("service", choices=(*SERVICES, "all"))
    parser.add_argument("--platform", choices=("linux/amd64", "linux/arm64"))
    parser.add_argument("--verify", action="store_true", help="在无网络的受限容器里运行 Java 并核对 JAR")
    args = parser.parse_args()
    services = SERVICES if args.service == "all" else (args.service,)
    try:
        for service in services:
            receipt = build_image(service, args.platform)
            print(json.dumps(verify_image(receipt) if args.verify else receipt), flush=True)
    except ValueError as invalid:
        parser.error(str(invalid))


if __name__ == "__main__":
    main()
